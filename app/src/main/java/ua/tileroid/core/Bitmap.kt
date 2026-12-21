package ua.tileroid.core

/** Як записані пікселі картинки (не тайлами, а рядок за рядком). */
enum class BmpKind(val title: String, val bits: Int, val direct: Boolean = false) {
    I4("4 біт (16 кольорів)", 4),
    I8("8 біт (256 кольорів)", 8),
    A3I5("A3I5 (NDS: 32 кольори + прозорість)", 8),
    A5I3("A5I3 (NDS: 8 кольорів + прозорість)", 8),
    D16("16 біт прямий колір (BGR555)", 16, true),
}

/** Картинка в ROM: адреса, розмір у пікселях і спосіб запису. */
data class BitmapSpec(val base: Int, val w: Int, val h: Int, val kind: BmpKind) {
    val bytes: Int get() = (w * h * kind.bits + 7) / 8
}

object BitmapCodec {
    /** Номер кольору пікселя (для D16 — сам колір BGR555, 15 біт). */
    fun decode(d: ByteArray, s: BitmapSpec): IntArray = IntArray(s.w * s.h) { i -> pixel(d, i, s.kind) }

    fun pixel(d: ByteArray, i: Int, k: BmpKind): Int = when (k) {
        BmpKind.I4 -> (d[i shr 1].toInt() shr ((i and 1) * 4)) and 15
        BmpKind.I8 -> d[i].toInt() and 0xFF
        BmpKind.A3I5 -> d[i].toInt() and 31
        BmpKind.A5I3 -> d[i].toInt() and 7
        BmpKind.D16 -> ((d[2 * i].toInt() and 0xFF) or ((d[2 * i + 1].toInt() and 0xFF) shl 8)) and 0x7FFF
    }

    /**
     * Записує пікселі назад. Незмінені пікселі лишаються байт у байт (разом з прозорістю);
     * змінені в A3I5/A5I3/D16 стають повністю непрозорими.
     */
    fun encode(px: IntArray, old: ByteArray, s: BitmapSpec): ByteArray {
        val out = old.copyOf()
        for (i in 0 until s.w * s.h) {
            val v = px[i]
            if (v == pixel(old, i, s.kind)) continue
            when (s.kind) {
                BmpKind.I4 -> {
                    val a = i shr 1; val sh = (i and 1) * 4
                    out[a] = ((out[a].toInt() and (15 shl sh).inv()) or ((v and 15) shl sh)).toByte()
                }
                BmpKind.I8 -> out[i] = v.toByte()
                BmpKind.A3I5 -> out[i] = ((7 shl 5) or (v and 31)).toByte()
                BmpKind.A5I3 -> out[i] = ((31 shl 3) or (v and 7)).toByte()
                BmpKind.D16 -> {
                    val c = (v and 0x7FFF) or 0x8000
                    out[2 * i] = c.toByte(); out[2 * i + 1] = (c shr 8).toByte()
                }
            }
        }
        return out
    }

    fun bgrToArgb(v: Int): Int {
        val r = (v and 31) * 255 / 31; val g = ((v shr 5) and 31) * 255 / 31; val b = ((v shr 10) and 31) * 255 / 31
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }

    fun argbToBgr(c: Int): Int {
        val r = ((c shr 16) and 0xFF) * 31 / 255; val g = ((c shr 8) and 0xFF) * 31 / 255; val b = (c and 0xFF) * 31 / 255
        return r or (g shl 5) or (b shl 10)
    }
}
