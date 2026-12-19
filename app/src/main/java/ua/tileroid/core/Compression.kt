package ua.tileroid.core

import java.io.ByteArrayOutputStream
import kotlin.math.min

/** Види стиснення BIOS GBA / NDS. */
enum class CompType(val id: Int, val title: String) {
    LZ10(0x10, "LZ77 (0x10) — GBA / NDS"),
    LZ11(0x11, "LZ77 розширений (0x11) — NDS"),
    RLE(0x30, "RLE (0x30)");

    companion object { fun byId(id: Int) = entries.firstOrNull { it.id == id } }
}

class Decompressed(val data: ByteArray, val compSize: Int, val type: CompType)

class CompressionException(msg: String) : Exception(msg)

object Compression {
    const val MAX_OUT = 16 shl 20

    /** Розпаковує блок, що починається на off. Кидає CompressionException якщо там не стиснуті дані. */
    fun decompress(b: Buf, off: Int, maxOut: Int = MAX_OUT): Decompressed {
        if (off < 0 || off + 4 > b.size) throw CompressionException("Зміщення поза файлом")
        val type = CompType.byId(b[off]) ?: throw CompressionException("Немає заголовка стиснення (0x10/0x11/0x30)")
        var size = b[off + 1] or (b[off + 2] shl 8) or (b[off + 3] shl 16)
        var p = off + 4
        if (size == 0 && type == CompType.LZ11) {
            size = b.u32(p).toInt(); p += 4
        }
        if (size <= 0 || size > maxOut) throw CompressionException("Дивний розмір: $size")
        val out = ByteArray(size)
        var q = 0
        val end = b.size
        fun next(): Int { if (p >= end) throw CompressionException("Дані обірвались"); return b[p++] }
        when (type) {
            CompType.LZ10, CompType.LZ11 -> while (q < size) {
                val flags = next()
                var bit = 0
                while (bit < 8 && q < size) {
                    if (flags and (0x80 shr bit) != 0) {
                        val len: Int; val disp: Int
                        if (type == CompType.LZ10) {
                            val b1 = next(); val b2 = next()
                            len = (b1 shr 4) + 3
                            disp = (((b1 and 15) shl 8) or b2) + 1
                        } else {
                            val b1 = next()
                            when (b1 shr 4) {
                                0 -> { val b2 = next(); val b3 = next()
                                    len = (((b1 and 15) shl 4) or (b2 shr 4)) + 0x11
                                    disp = (((b2 and 15) shl 8) or b3) + 1 }
                                1 -> { val b2 = next(); val b3 = next(); val b4 = next()
                                    len = (((b1 and 15) shl 12) or (b2 shl 4) or (b3 shr 4)) + 0x111
                                    disp = (((b3 and 15) shl 8) or b4) + 1 }
                                else -> { val b2 = next()
                                    len = (b1 shr 4) + 1
                                    disp = (((b1 and 15) shl 8) or b2) + 1 }
                            }
                        }
                        if (disp > q) throw CompressionException("Посилання за межі даних")
                        var k = 0
                        while (k < len && q < size) { out[q] = out[q - disp]; q++; k++ }
                    } else {
                        out[q++] = next().toByte()
                    }
                    bit++
                }
            }
            CompType.RLE -> while (q < size) {
                val f = next()
                if (f and 0x80 != 0) {
                    val n = (f and 0x7F) + 3; val v = next().toByte()
                    var k = 0; while (k < n && q < size) { out[q++] = v; k++ }
                } else {
                    val n = (f and 0x7F) + 1
                    var k = 0; while (k < n && q < size) { out[q++] = next().toByte(); k++ }
                }
            }
        }
        return Decompressed(out, p - off, type)
    }

    fun compress(src: ByteArray, type: CompType): ByteArray = when (type) {
        CompType.LZ10 -> lz(src, false)
        CompType.LZ11 -> lz(src, true)
        CompType.RLE -> rle(src)
    }

    private fun header(out: ByteArrayOutputStream, id: Int, n: Int) {
        out.write(id); out.write(n and 255); out.write((n shr 8) and 255); out.write((n shr 16) and 255)
    }

    private fun pad(out: ByteArrayOutputStream): ByteArray {
        while (out.size() % 4 != 0) out.write(0)
        return out.toByteArray()
    }

    /** Пошук повторів через хеш-ланцюжки — швидко навіть на слабкому телефоні. */
    private class Matcher(val s: ByteArray, val minDisp: Int, val maxDisp: Int, val maxLen: Int) {
        val head = IntArray(1 shl 16) { -1 }
        val prev = IntArray(s.size)
        var len = 0; var disp = 0

        private fun h(p: Int): Int =
            (((s[p].toInt() and 255) shl 8) xor ((s[p + 1].toInt() and 255) shl 4) xor (s[p + 2].toInt() and 255)) and 0xFFFF

        fun insert(p: Int) {
            if (p + 2 < s.size) { val k = h(p); prev[p] = head[k]; head[k] = p }
        }

        fun find(p: Int) {
            len = 0; disp = 0
            if (p + 2 >= s.size) return
            val lim = min(maxLen, s.size - p)
            var c = head[h(p)]
            var chain = 0
            while (c >= 0 && p - c <= maxDisp && chain < 128) {
                val d = p - c
                if (d >= minDisp) {
                    var l = 0
                    while (l < lim && s[c + l] == s[p + l]) l++
                    if (l > len) { len = l; disp = d; if (l == lim) return }
                }
                c = prev[c]; chain++
            }
            // для мінімальної відстані 2 у VRAM-безпечному режимі ланцюжок може пропустити d=1; це нормально
        }
    }

    private fun lz(src: ByteArray, ext: Boolean): ByteArray {
        val out = ByteArrayOutputStream(src.size / 2 + 16)
        header(out, if (ext) 0x11 else 0x10, src.size)
        // LZ10: мінімальна відстань 2 — безпечно для запису у VRAM на GBA
        val m = Matcher(src, if (ext) 1 else 2, 4096, if (ext) 0x10110 else 18)
        var p = 0
        val block = ByteArray(1 + 8 * 4)
        while (p < src.size) {
            var flags = 0; var bl = 1
            var bit = 0
            while (bit < 8 && p < src.size) {
                m.find(p)
                if (m.len >= 3) {
                    flags = flags or (0x80 shr bit)
                    val d = m.disp - 1; val l = m.len
                    if (!ext) {
                        block[bl++] = (((l - 3) shl 4) or (d shr 8)).toByte(); block[bl++] = d.toByte()
                    } else if (l <= 0x10) {
                        block[bl++] = (((l - 1) shl 4) or (d shr 8)).toByte(); block[bl++] = d.toByte()
                    } else if (l <= 0x110) {
                        val x = l - 0x11
                        block[bl++] = (x shr 4).toByte()
                        block[bl++] = (((x and 15) shl 4) or (d shr 8)).toByte(); block[bl++] = d.toByte()
                    } else {
                        val x = l - 0x111
                        block[bl++] = (0x10 or (x shr 12)).toByte(); block[bl++] = (x shr 4).toByte()
                        block[bl++] = (((x and 15) shl 4) or (d shr 8)).toByte(); block[bl++] = d.toByte()
                    }
                    for (k in 0 until l) m.insert(p + k)
                    p += l
                } else {
                    block[bl++] = src[p]
                    m.insert(p); p++
                }
                bit++
            }
            block[0] = flags.toByte()
            out.write(block, 0, bl)
        }
        return pad(out)
    }

    private fun rle(src: ByteArray): ByteArray {
        val out = ByteArrayOutputStream(src.size + 16)
        header(out, 0x30, src.size)
        var p = 0
        val lit = ByteArrayOutputStream()
        fun flushLit() {
            val b = lit.toByteArray(); var i = 0
            while (i < b.size) { val n = min(128, b.size - i); out.write(n - 1); out.write(b, i, n); i += n }
            lit.reset()
        }
        while (p < src.size) {
            var run = 1
            while (p + run < src.size && run < 130 && src[p + run] == src[p]) run++
            if (run >= 3) { flushLit(); out.write(0x80 or (run - 3)); out.write(src[p].toInt() and 255); p += run }
            else { lit.write(src[p].toInt() and 255); p++ }
        }
        flushLit()
        return pad(out)
    }
}
