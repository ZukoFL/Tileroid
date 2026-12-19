package ua.tileroid.core

import kotlin.math.roundToInt

/** Як кольори палітри записані в ROM. */
enum class PalType(val title: String, val bytesPerColor: Int) {
    BGR555("BGR555 — GBA / NDS / SNES", 2),
    MD("Sega Genesis / MD", 2),
    RGB24("RGB 24-біт", 3),
    NES("NES (індекси кольорів)", 1),
}

object Pal {
    /** Стандартна палітра NES (2C02). */
    val NES_MASTER = intArrayOf(
        0x7C7C7C, 0x0000FC, 0x0000BC, 0x4428BC, 0x940084, 0xA80020, 0xA81000, 0x881400,
        0x503000, 0x007800, 0x006800, 0x005800, 0x004058, 0x000000, 0x000000, 0x000000,
        0xBCBCBC, 0x0078F8, 0x0058F8, 0x6844FC, 0xD800CC, 0xE40058, 0xF83800, 0xE45C10,
        0xAC7C00, 0x00B800, 0x00A800, 0x00A844, 0x008888, 0x000000, 0x000000, 0x000000,
        0xF8F8F8, 0x3CBCFC, 0x6888FC, 0x9878F8, 0xF878F8, 0xF85898, 0xF87858, 0xFCA044,
        0xF8B800, 0xB8F818, 0x58D854, 0x58F898, 0x00E8D8, 0x787878, 0x000000, 0x000000,
        0xFCFCFC, 0xA4E4FC, 0xB8B8F8, 0xD8B8F8, 0xF8B8F8, 0xF8A4C0, 0xF0D0B0, 0xFCE0A8,
        0xF8D878, 0xD8F878, 0xB8F8B8, 0xB8F8D8, 0x00FCFC, 0xF8D8F8, 0x000000, 0x000000,
    ).map { it or 0xFF000000.toInt() }.toIntArray()

    fun argb(r: Int, g: Int, b: Int): Int =
        (0xFF shl 24) or ((r and 255) shl 16) or ((g and 255) shl 8) or (b and 255)

    fun r(c: Int) = (c shr 16) and 255
    fun g(c: Int) = (c shr 8) and 255
    fun b(c: Int) = c and 255

    private fun x5(v: Int) = (v * 255 + 15) / 31
    private fun x3(v: Int) = (v * 255 + 3) / 7

    fun fromBgr555(v: Int): Int = argb(x5(v and 31), x5((v shr 5) and 31), x5((v shr 10) and 31))
    fun toBgr555(c: Int): Int =
        ((r(c) * 31 + 127) / 255) or (((g(c) * 31 + 127) / 255) shl 5) or (((b(c) * 31 + 127) / 255) shl 10)

    /** Genesis: 0000 BBB0 GGG0 RRR0, big-endian. */
    fun fromMd(v: Int): Int = argb(x3((v shr 1) and 7), x3((v shr 5) and 7), x3((v shr 9) and 7))
    fun toMd(c: Int): Int =
        (((r(c) * 7 + 127) / 255) shl 1) or (((g(c) * 7 + 127) / 255) shl 5) or (((b(c) * 7 + 127) / 255) shl 9)

    fun nearestNes(c: Int): Int {
        var best = 0x0F; var bd = Int.MAX_VALUE
        for (i in 0 until 64) {
            if (i and 0x0F >= 0x0E) continue
            val m = NES_MASTER[i]
            val dr = r(c) - r(m); val dg = g(c) - g(m); val db = b(c) - b(m)
            val d = dr * dr + dg * dg + db * db
            if (d < bd) { bd = d; best = i }
        }
        return best
    }

    /** Сіра палітра: у кожному ряду кольорів від чорного до білого. */
    fun gray(bpp: Int): IntArray {
        val n = minOf(1 shl bpp, 256)
        return IntArray(256) {
            val i = it % n
            val v = if (n == 1) 0 else (i * 255.0 / (n - 1)).roundToInt()
            argb(v, v, v)
        }
    }

    /** Розбирає кольори з байтів ROM. */
    fun decode(b: Buf, off: Int, count: Int, type: PalType): IntArray = IntArray(count) { i ->
        val o = off + i * type.bytesPerColor
        if (o + type.bytesPerColor > b.size || o < 0) 0xFF000000.toInt()
        else when (type) {
            PalType.BGR555 -> fromBgr555(b[o] or (b[o + 1] shl 8))
            PalType.MD -> fromMd((b[o] shl 8) or b[o + 1])
            PalType.RGB24 -> argb(b[o], b[o + 1], b[o + 2])
            PalType.NES -> NES_MASTER[b[o] and 0x3F]
        }
    }

    fun encode(colors: IntArray, type: PalType): ByteArray {
        val out = ByteArray(colors.size * type.bytesPerColor)
        colors.forEachIndexed { i, c ->
            val o = i * type.bytesPerColor
            when (type) {
                PalType.BGR555 -> { val v = toBgr555(c); out[o] = v.toByte(); out[o + 1] = (v shr 8).toByte() }
                PalType.MD -> { val v = toMd(c); out[o] = (v shr 8).toByte(); out[o + 1] = v.toByte() }
                PalType.RGB24 -> { out[o] = r(c).toByte(); out[o + 1] = g(c).toByte(); out[o + 2] = b(c).toByte() }
                PalType.NES -> out[o] = nearestNes(c).toByte()
            }
        }
        return out
    }

    /**
     * Читає файл палітри: JASC-PAL (.pal Paint Shop Pro / CrystalTile2), RIFF PAL,
     * GIMP .gpl, Adobe .act, YY-CHR (.pal 192 байти), або «сирі» BGR555/RGB байти.
     */
    fun parseFile(data: ByteArray): IntArray? {
        val head = String(data, 0, minOf(16, data.size), Charsets.ISO_8859_1)
        try {
            if (head.startsWith("JASC-PAL")) {
                val lines = String(data, Charsets.ISO_8859_1).lines().map { it.trim() }.filter { it.isNotEmpty() }
                val n = lines[2].toInt()
                return IntArray(n) { i ->
                    val p = lines[3 + i].split(Regex("\\s+")).map { it.toInt() }
                    argb(p[0], p[1], p[2])
                }
            }
            if (head.startsWith("GIMP Palette")) {
                val cols = String(data, Charsets.UTF_8).lines().mapNotNull { l ->
                    val p = l.trim().split(Regex("\\s+"))
                    if (p.size >= 3 && p.take(3).all { s -> s.toIntOrNull() != null }) argb(p[0].toInt(), p[1].toInt(), p[2].toInt()) else null
                }
                return cols.toIntArray()
            }
            if (head.startsWith("RIFF") && head.substring(8, 12) == "PAL ") {
                // шукаємо чанк "data"
                var p = 12
                while (p + 8 <= data.size) {
                    val id = String(data, p, 4, Charsets.ISO_8859_1)
                    val sz = (data[p + 4].toInt() and 255) or ((data[p + 5].toInt() and 255) shl 8) or
                        ((data[p + 6].toInt() and 255) shl 16)
                    if (id == "data") {
                        val n = (data[p + 10].toInt() and 255) or ((data[p + 11].toInt() and 255) shl 8)
                        return IntArray(n) { i ->
                            val o = p + 12 + i * 4
                            argb(data[o].toInt() and 255, data[o + 1].toInt() and 255, data[o + 2].toInt() and 255)
                        }
                    }
                    p += 8 + sz + (sz and 1)
                }
                return null
            }
        } catch (e: Exception) {
            return null
        }
        val mb = MemBuf(data)
        return when {
            data.size == 768 || data.size == 772 || data.size == 192 || data.size == 48 ->
                decode(mb, 0, minOf(256, data.size / 3), PalType.RGB24)
            data.size == 32 && data.all { (it.toInt() and 255) < 0x40 } -> decode(mb, 0, 32, PalType.NES)
            data.size % 2 == 0 && data.size <= 1024 -> decode(mb, 0, minOf(256, data.size / 2), PalType.BGR555)
            else -> null
        }
    }

    fun toJasc(colors: IntArray): String = buildString {
        append("JASC-PAL\r\n0100\r\n${colors.size}\r\n")
        for (c in colors) append("${r(c)} ${g(c)} ${b(c)}\r\n")
    }
}
