package ua.tileroid.core

import java.io.ByteArrayOutputStream
import java.util.zip.CRC32
import kotlin.math.min

class PatchException(msg: String) : Exception(msg)

/** Створення і накладання патчів IPS та BPS. */
object Patch {

    /** Діапазони, де ROM відрізняється від оригіналу. */
    fun diffRanges(rom: Rom): List<IntRange> {
        val res = ArrayList<IntRange>()
        var start = -1
        var lastEnd = -1
        for (pg in rom.dirtyPages()) {
            val s = pg shl Rom.PAGE_BITS
            val e = min(s + Rom.PAGE, rom.baseSize)
            if (start >= 0 && s != lastEnd) { res.add(start until lastEnd); start = -1 }
            for (i in s until e) {
                if (rom.original(i) != rom[i]) { if (start < 0) start = i }
                else if (start >= 0) { res.add(start until i); start = -1 }
            }
            lastEnd = e
        }
        if (start >= 0) res.add(start until lastEnd)
        val merged = res
        if (rom.extraSize > 0) merged.add(rom.baseSize until rom.size)
        return merged
    }

    fun createIps(rom: Rom): ByteArray {
        val out = ByteArrayOutputStream()
        out.write("PATCH".toByteArray())
        for (r in diffRanges(rom)) {
            var s = r.first
            val e = r.last + 1
            while (s < e) {
                var start = s
                if (start == 0x454F46) start-- // інакше зміщення читалося б як "EOF"
                val n = min(0xFFFF, e - start)
                if (start + n > 0xFFFFFF) throw PatchException("IPS працює лише з першими 16 МБ. Створи BPS-патч.")
                out.write(start shr 16); out.write((start shr 8) and 255); out.write(start and 255)
                out.write(n shr 8); out.write(n and 255)
                out.write(rom.read(start, n))
                s = start + n
            }
        }
        out.write("EOF".toByteArray())
        return out.toByteArray()
    }

    private class Writer {
        val o = ByteArrayOutputStream()
        fun num(n: Long) {
            var x = n
            while (true) {
                val b = (x and 0x7F).toInt()
                x = x shr 7
                if (x == 0L) { o.write(0x80 or b); break }
                o.write(b); x--
            }
        }
    }

    private fun crcOf(len: Int, reader: (Int, ByteArray, Int) -> Unit): Long {
        val c = CRC32(); val buf = ByteArray(1 shl 16); var p = 0
        while (p < len) { val n = min(buf.size, len - p); reader(p, buf, n); c.update(buf, 0, n); p += n }
        return c.value
    }

    fun createBps(rom: Rom): ByteArray {
        val w = Writer()
        w.o.write("BPS1".toByteArray())
        w.num(rom.baseSize.toLong()); w.num(rom.size.toLong()); w.num(0)
        var pos = 0
        for (r in diffRanges(rom)) {
            if (r.first > pos) { w.num(((r.first - pos - 1).toLong() shl 2) or 0); pos = r.first } // SourceRead
            val n = r.last + 1 - r.first
            w.num(((n - 1).toLong() shl 2) or 1) // TargetRead
            w.o.write(rom.read(r.first, n))
            pos += n
        }
        if (pos < rom.size) w.num(((rom.size - pos - 1).toLong() shl 2) or 0)
        val srcCrc = crcOf(rom.baseSize) { p, b, n -> rom.readOriginal(p, b, 0, n) }
        val dstCrc = crcOf(rom.size) { p, b, n -> rom.readInto(p, b, 0, n) }
        fun le32(v: Long) { for (k in 0 until 4) w.o.write(((v shr (8 * k)) and 255).toInt()) }
        le32(srcCrc); le32(dstCrc)
        val body = w.o.toByteArray()
        val pc = CRC32().apply { update(body) }.value
        le32(pc)
        return w.o.toByteArray()
    }

    /** Накладає IPS або BPS прямо на ROM. Повертає кількість змінених байтів. */
    fun apply(rom: Rom, patch: ByteArray): Int {
        val head = String(patch, 0, min(5, patch.size), Charsets.ISO_8859_1)
        return when {
            head.startsWith("PATCH") -> applyIps(rom, patch)
            head.startsWith("BPS1") -> applyBps(rom, patch)
            else -> throw PatchException("Це не IPS і не BPS патч")
        }
    }

    private fun applyIps(rom: Rom, p: ByteArray): Int {
        var i = 5; var changed = 0
        fun u(k: Int) = p[k].toInt() and 255
        while (i + 3 <= p.size) {
            if (u(i) == 0x45 && u(i + 1) == 0x4F && u(i + 2) == 0x46) break
            if (i + 5 > p.size) throw PatchException("Патч обірвався")
            val off = (u(i) shl 16) or (u(i + 1) shl 8) or u(i + 2); i += 3
            val n = (u(i) shl 8) or u(i + 1); i += 2
            if (n == 0) {
                val rl = (u(i) shl 8) or u(i + 1); val v = u(i + 2); i += 3
                rom.ensureSize(off + rl, 0)
                for (k in 0 until rl) rom[off + k] = v
                changed += rl
            } else {
                if (i + n > p.size) throw PatchException("Патч обірвався")
                rom.ensureSize(off + n, 0)
                rom.write(off, p.copyOfRange(i, i + n)); i += n
                changed += n
            }
        }
        return changed
    }

    private fun applyBps(rom: Rom, p: ByteArray): Int {
        var i = 4
        fun num(): Long {
            var data = 0L; var shift = 1L
            while (true) {
                if (i >= p.size) throw PatchException("Патч обірвався")
                val x = p[i++].toInt() and 255
                data += (x and 0x7F) * shift
                if (x and 0x80 != 0) break
                shift = shift shl 7
                data += shift
            }
            return data
        }
        fun le32(k: Int): Long = (0 until 4).fold(0L) { a, j -> a or ((p[k + j].toLong() and 255) shl (8 * j)) }
        val srcSize = num().toInt(); val dstSize = num().toInt(); val meta = num().toInt()
        i += meta
        if (srcSize != rom.baseSize) throw PatchException("Патч для іншого файлу (розмір не збігається)")
        val wantCrc = le32(p.size - 12)
        val srcCrc = crcOf(rom.baseSize) { q, b, n -> rom.readOriginal(q, b, 0, n) }
        if (srcCrc != wantCrc) throw PatchException("Патч для іншої версії ROM (CRC не збігається)")
        if (dstSize < rom.baseSize) throw PatchException("Патч зменшує файл — це поки не підтримується")
        rom.ensureSize(dstSize, 0)
        var out = 0; var srcRel = 0; var dstRel = 0; var changed = 0
        fun put(v: Int) { if (rom[out] != v) { rom[out] = v; changed++ }; out++ }
        val end = p.size - 12
        while (i < end) {
            val d = num(); val len = ((d shr 2) + 1).toInt()
            when ((d and 3).toInt()) {
                0 -> repeat(len) { put(rom.original(out)) }
                1 -> repeat(len) { put(p[i++].toInt() and 255) }
                2 -> { val x = num(); srcRel += ((if (x and 1L != 0L) -1 else 1) * (x shr 1)).toInt()
                    repeat(len) { put(rom.original(srcRel++)) } }
                3 -> { val x = num(); dstRel += ((if (x and 1L != 0L) -1 else 1) * (x shr 1)).toInt()
                    repeat(len) { put(rom[dstRel++]) } }
            }
        }
        return changed
    }
}
