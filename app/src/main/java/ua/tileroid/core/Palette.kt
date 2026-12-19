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

    /** Палітра за замовчуванням з Tile Layer Pro (256 кольорів). */
    val TILE_LAYER_PRO = intArrayOf(
        0x000000, 0x63CF63, 0x3933FF, 0xDCFFFF, 0x330086, 0xBF7300, 0x00CFFF, 0xEFEBB4, 0x930000, 0x51FF00, 0xFFAC00, 0xBC11A4, 0x000000, 0x598CF2, 0xB6009F, 0x83DC00,
        0x210009, 0xFFFFFF, 0x009FFF, 0x0300FF, 0xC2AFFF, 0x4B00F0, 0xFC36E1, 0x73046D, 0x000300, 0x4BF9FF, 0x00A39F, 0x006063, 0x000000, 0xF95CF0, 0x846BEF, 0x5DFF00,
        0x000000, 0x00E299, 0x4C2FFF, 0xD6FF5E, 0x242D00, 0x00FFFF, 0x34C24A, 0xF53848, 0xD60043, 0x0000FF, 0x0B89E8, 0x84FC00, 0x664000, 0x00D2FF, 0x6BD9BB, 0x6700FF,
        0x0069FF, 0x590033, 0x4BFFFF, 0xFBAC1B, 0xE3AA5E, 0xF95D4F, 0x8E2AB1, 0x74F66D, 0xE307EB, 0x6EB79E, 0xD65FEE, 0xBAF82B, 0x383372, 0x3C065D, 0x6F9CDC, 0x122BAA,
        0x996517, 0x1B67C6, 0x0DEC61, 0x940182, 0x128F97, 0xB5EA77, 0x36994A, 0xAF9F09, 0x586595, 0x72D90F, 0xA54CF2, 0xA2F747, 0x967906, 0xB4ABA1, 0x563063, 0x812DE0,
        0x36582A, 0xE0CA9D, 0x43C065, 0xD5B9C4, 0x83A911, 0x7DDBF6, 0xB14287, 0x1576B1, 0x7A8E21, 0x7E57F1, 0x953F94, 0xEDDDEA, 0x4ED7C0, 0x9040A8, 0x5292A7, 0x81EEF8,
        0x29CDBC, 0x76A30E, 0x01A1E5, 0x574428, 0x2D51B5, 0x53C62F, 0x3FA1EB, 0xA6FD2D, 0x619047, 0xDCBB41, 0x9735C5, 0xBE4C5F, 0x4967BF, 0x54AE78, 0x0CBDB5, 0xF94176,
        0xF7B469, 0x9F04D7, 0x7F487A, 0x20AD52, 0x527F6E, 0x33965A, 0xDB7D60, 0x5C3502, 0x7872F0, 0x01DEE8, 0x3598A1, 0x0EB9A0, 0x91EE98, 0xBD46BC, 0xCE67BD, 0xA27CE8,
        0xFB6C7B, 0x97CF0A, 0x2E68D3, 0x6AFB5C, 0xA93C24, 0xF243E9, 0x6F731D, 0x42F726, 0x1A8E7A, 0xFD08E7, 0xEB0640, 0xF0AEA2, 0xCB85F0, 0xC2DD22, 0xCB03EB, 0x189287,
        0x420F5E, 0x832F3E, 0x0A8873, 0x7B7056, 0xA42695, 0x373EA2, 0xBE5929, 0xE215B1, 0x1DF629, 0xC24BCA, 0x764823, 0xE5C72D, 0xC235C7, 0x8414F4, 0x1D7D6B, 0xAD4F1C,
        0xC3AA79, 0x4909A9, 0x7BCDF4, 0xAED07B, 0x81EA25, 0x235E2B, 0x6109B5, 0x47DC53, 0x418CF5, 0xE8DC41, 0xA43A42, 0x6438DE, 0xA6452A, 0x571F01, 0xB4A775, 0x261B62,
        0xC088DE, 0x685AC0, 0x99AEE9, 0xB6E781, 0x2C4F51, 0xA6729E, 0xC2F15E, 0x5A17F7, 0x9A21FD, 0x52F18E, 0xFC7121, 0x582250, 0x3AC688, 0xF84519, 0x21AA3C, 0x67A0D7,
        0xF2CC52, 0x00E44C, 0x98CC43, 0xF4DC1E, 0x0E6F07, 0x8891B7, 0x2B0FAF, 0x44D60A, 0x4353D8, 0xA3ECB6, 0xBB6206, 0x6A815A, 0x0EA626, 0x721EC2, 0x12C2DF, 0x216628,
        0xD6FAF6, 0x7DA22B, 0x126F5F, 0x186F30, 0x800CF8, 0xA76610, 0x4C78AC, 0xFA7592, 0xD3C628, 0xD8852C, 0x02F08E, 0x7125E1, 0xFB8A7A, 0x5E6B2B, 0x2A8673, 0x6FE744,
        0xF8CD9D, 0x935437, 0xD165EA, 0xF045D7, 0xE75233, 0xA348D6, 0xAD30DC, 0xD50F92, 0x2A57E9, 0x3CA935, 0xA9FC9B, 0x5DF337, 0x893E14, 0x05A57F, 0xFA5ED8, 0x30DF63,
        0xB8CCC8, 0xA20EDD, 0xD4281F, 0xB36DDF, 0xA7D7ED, 0x549990, 0x41BE88, 0xA7BC9D, 0x01381B, 0xA0A091, 0xF6D4CF, 0xD7CD76, 0x8A316D, 0x3BD022, 0xD35077, 0x803055,
    ).map { it or 0xFF000000.toInt() }.toIntArray()

    private fun repeat256(base: IntArray) = IntArray(256) { base[it % base.size] or 0xFF000000.toInt() }

    /** Game Boy: 4 зелені відтінки, колір 0 — найсвітліший (як у більшості ігор GB). Повторюється в кожному ряду. */
    val GAME_BOY = repeat256(intArrayOf(0x9BBC0F, 0x8BAC0F, 0x306230, 0x0F380F))

    /** Класичні 16 кольорів VGA / Windows. Повторюються в кожному ряду. */
    val VGA16 = repeat256(
        intArrayOf(
            0x000000, 0x0000AA, 0x00AA00, 0x00AAAA, 0xAA0000, 0xAA00AA, 0xAA5500, 0xAAAAAA,
            0x555555, 0x5555FF, 0x55FF55, 0x55FFFF, 0xFF5555, 0xFF55FF, 0xFFFF55, 0xFFFFFF,
        ),
    )

    /**
     * Контрастна: колір 0 — чорний, а сусідні номери максимально відрізняються
     * (відтінок крокує «золотим кутом», яскравість чергується). Щоб бачити, де який номер кольору.
     */
    val CONTRAST: IntArray = IntArray(256) { i ->
        if (i == 0) 0xFF000000.toInt() else {
            val h = (i * 0.618034f) % 1f
            val v = floatArrayOf(1f, 0.72f, 0.5f)[i % 3]
            hsv(h, 0.85f, v)
        }
    }

    private fun hsv(h: Float, s: Float, v: Float): Int {
        val k = h * 6f
        val sector = k.toInt() % 6
        val f = k - k.toInt()
        val p = v * (1 - s); val q = v * (1 - f * s); val t = v * (1 - (1 - f) * s)
        val (r, g, b) = when (sector) {
            0 -> Triple(v, t, p); 1 -> Triple(q, v, p); 2 -> Triple(p, v, t)
            3 -> Triple(p, q, v); 4 -> Triple(t, p, v); else -> Triple(v, p, q)
        }
        return argb((r * 255).toInt(), (g * 255).toInt(), (b * 255).toInt())
    }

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

    /** Зворотна сіра: у кожному ряду від білого до чорного. */
    fun grayReverse(bpp: Int): IntArray = gray(bpp).map { c -> val v = 255 - r(c); argb(v, v, v) }.toIntArray()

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
