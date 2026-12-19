package ua.tileroid.core

import kotlin.math.min

class RelHit(val off: Int, val delta: Int)
class CompHit(val off: Int, val type: CompType, val size: Int, val compSize: Int)

/** Як рахувати вказівник на зміщення в ROM. */
enum class PtrMode(val title: String, val bytes: Int) {
    GBA("GBA: 0x08000000 + адреса (4 байти)", 4),
    RAW32("Пряма адреса (4 байти)", 4),
    RAW24("Пряма адреса (3 байти)", 3),
    NES8000("NES: банк 16 КБ з 0x8000 (2 байти)", 2),
    NESC000("NES: банк 16 КБ з 0xC000 (2 байти)", 2),
    NES2K("NES: банк 8 КБ з 0x8000 (2 байти)", 2),
    SNESLO("SNES LoROM (3 байти)", 3),
    SNESHI("SNES HiROM (3 байти)", 3);

    /** Значення вказівника для зміщення off у файлі (NES: з урахуванням 16-байтного заголовка). */
    fun value(off: Int, nesHeader: Int = 16): Long = when (this) {
        GBA -> 0x08000000L + off
        RAW32, RAW24 -> off.toLong()
        NES8000 -> 0x8000L + ((off - nesHeader) and 0x3FFF)
        NESC000 -> 0xC000L + ((off - nesHeader) and 0x3FFF)
        NES2K -> 0x8000L + ((off - nesHeader) and 0x1FFF)
        SNESLO -> (((off shr 15).toLong() and 0x7F) shl 16) or 0x8000L or (off and 0x7FFF).toLong() or 0x800000L
        SNESHI -> (off.toLong() and 0x3FFFFF) or 0xC00000L
    }
}

object Search {
    private const val CHUNK = 1 shl 18

    /** Шукає байти; null у шаблоні = будь-який байт. */
    fun find(b: Buf, pattern: ByteArray, from: Int, limit: Int = 1, mask: BooleanArray? = null, stop: () -> Boolean = { false }): List<Int> {
        val res = ArrayList<Int>()
        val n = pattern.size
        if (n == 0) return res
        var pos = maxOf(0, from)
        while (pos <= b.size - n && !stop()) {
            val len = min(CHUNK + n - 1, b.size - pos)
            val d = b.read(pos, len)
            var i = 0
            val first = pattern[0]
            while (i <= len - n) {
                if ((mask != null && !mask[0]) || d[i] == first) {
                    var k = 1
                    while (k < n && (d[i + k] == pattern[k] || (mask != null && !mask[k]))) k++
                    if (k == n) { res.add(pos + i); if (res.size >= limit) return res }
                }
                i++
            }
            pos += len - n + 1
        }
        return res
    }

    /**
     * Відносний пошук: знаходить слово, навіть якщо гра кодує літери по-своєму.
     * Порівнюються різниці між кодами літер (B-A=1, C-A=2 ...).
     */
    fun relative(b: Buf, word: String, wide: Boolean, limit: Int = 200, stop: () -> Boolean = { false }): List<RelHit> {
        val codes = word.map { it.code }
        val diffs = codes.map { it - codes[0] }
        val res = ArrayList<RelHit>()
        val step = if (wide) 2 else 1
        val n = codes.size * step
        var pos = 0
        while (pos <= b.size - n && !stop()) {
            val len = min(CHUNK + n, b.size - pos)
            val d = b.read(pos, len)
            fun v(i: Int) = if (wide) (d[i].toInt() and 255) or ((d[i + 1].toInt() and 255) shl 8) else d[i].toInt() and 255
            var i = 0
            while (i <= len - n) {
                val b0 = v(i)
                var k = 1
                while (k < diffs.size && v(i + k * step) - b0 == diffs[k]) k++
                if (k == diffs.size) {
                    res.add(RelHit(pos + i, b0 - codes[0]))
                    if (res.size >= limit) return res
                }
                i++
            }
            pos += len - n + 1
        }
        return res
    }

    fun pointers(b: Buf, target: Int, mode: PtrMode, limit: Int = 500, stop: () -> Boolean = { false }): List<Int> {
        val v = mode.value(target)
        val pat = ByteArray(mode.bytes) { ((v shr (8 * it)) and 255).toByte() }
        return find(b, pat, 0, limit, stop = stop)
    }

    /** Шукає стиснуті блоки (LZ77/RLE) по всьому файлу. */
    fun compressed(
        b: Buf, types: Set<CompType>, align: Int, minSize: Int = 32, limit: Int = 1000,
        progress: (Float) -> Unit = {}, stop: () -> Boolean = { false },
    ): List<CompHit> {
        val res = ArrayList<CompHit>()
        var pos = 0
        while (pos < b.size - 4 && !stop()) {
            val len = min(CHUNK, b.size - pos)
            val d = b.read(pos, len + 4)
            var i = 0
            while (i < len) {
                val t = CompType.byId(d[i].toInt() and 255)
                if (t != null && t in types) {
                    val size = (d[i + 1].toInt() and 255) or ((d[i + 2].toInt() and 255) shl 8) or ((d[i + 3].toInt() and 255) shl 16)
                    if (size in minSize..(4 shl 20)) {
                        try {
                            val r = Compression.decompress(b, pos + i, size)
                            // справжні стиснуті дані майже завжди менші за розпаковані
                            if (r.compSize < size + size / 8 + 16) {
                                res.add(CompHit(pos + i, r.type, size, r.compSize))
                                if (res.size >= limit) return res
                            }
                        } catch (_: Exception) {}
                    }
                }
                i += align
            }
            pos += len
            progress(pos.toFloat() / b.size)
        }
        return res
    }
}
