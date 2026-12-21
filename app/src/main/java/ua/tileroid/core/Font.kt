package ua.tileroid.core

/**
 * Шрифт з символами-клітинками (1 біт на піксель), як у Golden Sun.
 * Кожен символ — cellW×cellH пікселів, рядок займає cellW/8 байтів.
 * le = true: байти рядка йдуть від молодшого до старшого (як на GBA), лівий піксель — старший біт.
 * widthByte — номер байта всередині символу, де записана ширина символу (-1 — немає).
 * Рядок, у якому лежить ширина, не малюється і при записі не змінюється.
 */
data class FontSpec(
    val base: Int,
    val count: Int,
    val cellW: Int = 16,
    val cellH: Int = 16,
    val le: Boolean = true,
    val widthByte: Int = 4,
) {
    val bpr: Int get() = cellW / 8
    val glyphBytes: Int get() = cellH * bpr
    val headerRow: Int get() = if (widthByte >= 0) widthByte / bpr else -1
    fun glyphOff(i: Int) = base + i * glyphBytes
}

object FontCodec {
    private fun rowValue(g: ByteArray, o: Int, s: FontSpec): Long {
        var v = 0L
        if (s.le) for (k in s.bpr - 1 downTo 0) v = (v shl 8) or (g[o + k].toLong() and 0xFF)
        else for (k in 0 until s.bpr) v = (v shl 8) or (g[o + k].toLong() and 0xFF)
        return v
    }

    /** Пікселі символу (0 або 1), cellW×cellH. Рядок з шириною — порожній. */
    fun decode(g: ByteArray, s: FontSpec): IntArray {
        val out = IntArray(s.cellW * s.cellH)
        val bits = s.bpr * 8
        for (y in 0 until s.cellH) {
            if (y == s.headerRow) continue
            val v = rowValue(g, y * s.bpr, s)
            for (x in 0 until s.cellW) out[y * s.cellW + x] = ((v shr (bits - 1 - x)) and 1L).toInt()
        }
        return out
    }

    /** Збирає байти символу з пікселів (ненульовий колір = піксель); рядок з шириною береться зі старих байтів. */
    fun encode(px: IntArray, old: ByteArray, s: FontSpec): ByteArray {
        val out = old.copyOf(s.glyphBytes)
        val bits = s.bpr * 8
        for (y in 0 until s.cellH) {
            if (y == s.headerRow) continue
            var v = 0L
            for (x in 0 until s.cellW) if (px[y * s.cellW + x] != 0) v = v or (1L shl (bits - 1 - x))
            for (k in 0 until s.bpr) {
                val b = if (s.le) (v shr (8 * k)) and 0xFF else (v shr (8 * (s.bpr - 1 - k))) and 0xFF
                out[y * s.bpr + k] = b.toByte()
            }
        }
        return out
    }

    fun width(g: ByteArray, s: FontSpec): Int = if (s.widthByte in 0 until g.size) g[s.widthByte].toInt() and 0xFF else s.cellW
}
