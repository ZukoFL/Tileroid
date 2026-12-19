package ua.tileroid.core

/**
 * Таблиця символів (.tbl), як у CrystalTile2 / Thingy / WindHex:
 *   41=A        — один байт
 *   8140=あ     — кілька байтів
 *   /FF=<END>   — кінець рядка
 *   *FE         — перенесення рядка
 */
class Table(val text: String) {
    private val map = HashMap<String, String>()
    private val rev = HashMap<String, ByteArray>()
    var maxKey = 1; private set
    var maxVal = 1; private set
    val size get() = map.size

    init {
        for (raw in text.split('\n')) {
            var line = raw.removeSuffix("\r").removePrefix("\uFEFF")
            if (line.isEmpty() || line.startsWith(";") || line.startsWith("#")) continue
            var isEnd = false
            if (line.startsWith("/")) { isEnd = true; line = line.substring(1) }
            if (line.startsWith("*")) {
                val k = line.substring(1).trim().uppercase()
                if (isKey(k)) add(k, "\n")
                continue
            }
            val eq = line.indexOf('=')
            if (eq < 1) continue
            val k = line.substring(0, eq).trim().uppercase()
            if (!isKey(k)) continue
            var v = line.substring(eq + 1)
            if (v.isEmpty()) v = if (isEnd) "<END>" else " "
            v = v.replace("\\n", "\n")
            add(k, if (isEnd && !v.endsWith("\n")) v + "\n" else v)
        }
    }

    private fun isKey(k: String) = k.isNotEmpty() && k.length % 2 == 0 && k.all { it.isDigit() || it in 'A'..'F' }

    private fun add(k: String, v: String) {
        map[k] = v
        val bytes = ByteArray(k.length / 2) { k.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
        val vk = v.removeSuffix("\n").ifEmpty { v }
        if (!rev.containsKey(vk)) rev[vk] = bytes
        if (v == "\n" && !rev.containsKey("\n")) rev["\n"] = bytes
        maxKey = maxOf(maxKey, k.length / 2)
        maxVal = maxOf(maxVal, vk.length)
    }

    /** Символ для байтів у позиції i масиву d і скільки байтів він займає. */
    fun lookup(d: ByteArray, i: Int): Pair<String, Int>? {
        for (k in minOf(maxKey, d.size - i) downTo 1) {
            val key = buildString { for (j in 0 until k) append(hex(d[i + j].toInt() and 255, 2)) }
            map[key]?.let { return it to k }
        }
        return null
    }

    fun decode(d: ByteArray): String = buildString {
        var i = 0
        while (i < d.size) {
            val r = lookup(d, i)
            if (r != null) { append(r.first); i += r.second }
            else { append('[').append(hex(d[i].toInt() and 255, 2)).append(']'); i++ }
        }
    }

    /** Текст → байти. Нерозпізнані символи повертаються в списку missing. "[A0]" = сирий байт. */
    fun encode(s: String, missing: MutableList<Char>? = null): ByteArray = encodeWith(s, missing) { str, i ->
        for (l in minOf(maxVal, str.length - i) downTo 1) {
            rev[str.substring(i, i + l)]?.let { return@encodeWith it to l }
        }
        null
    }

    companion object {
        fun encodeAscii(s: String, missing: MutableList<Char>? = null): ByteArray = encodeWith(s, missing) { str, i ->
            val c = str[i]
            if (c.code in 0x0A..0x7E) byteArrayOf(c.code.toByte()) to 1 else null
        }

        fun decodeAscii(d: ByteArray): String = buildString {
            for (b in d) { val c = b.toInt() and 255; append(if (c in 0x20..0x7E) c.toChar() else '·') }
        }

        private inline fun encodeWith(
            s: String, missing: MutableList<Char>?, f: (String, Int) -> Pair<ByteArray, Int>?,
        ): ByteArray {
            val out = java.io.ByteArrayOutputStream()
            var i = 0
            val raw = Regex("^\\[([0-9A-Fa-f]{2})\\]")
            while (i < s.length) {
                if (s[i] == '[') {
                    val m = raw.find(s.substring(i, minOf(i + 4, s.length)))
                    if (m != null) { out.write(m.groupValues[1].toInt(16)); i += 4; continue }
                }
                val r = f(s, i)
                if (r != null) { out.write(r.first); i += r.second } else { missing?.add(s[i]); i++ }
            }
            return out.toByteArray()
        }

        /**
         * Будує таблицю з результату відносного пошуку: якщо слово "Mega" знайшлося
         * з delta = байт - код_символу, то кожна літера того ж алфавіту = код + delta.
         */
        fun fromRelative(sample: String, delta: Int, wide: Boolean): String = buildString {
            val ranges = ArrayList<CharRange>()
            if (sample.any { it in 'A'..'Z' }) ranges.add('A'..'Z')
            if (sample.any { it in 'a'..'z' }) ranges.add('a'..'z')
            if (sample.any { it in '0'..'9' }) ranges.add('0'..'9')
            if (sample.any { it in 'А'..'Я' }) ranges.add('А'..'Я')
            if (sample.any { it in 'а'..'я' }) ranges.add('а'..'я')
            if (ranges.isEmpty()) sample.toSet().forEach { ranges.add(it..it) }
            for (r in ranges) for (c in r) {
                val v = c.code + delta
                if (wide) { if (v in 0..0xFFFF) append(hex(v and 255, 2)).append(hex(v shr 8, 2)).append('=').append(c).append('\n') }
                else if (v in 0..255) append(hex(v, 2)).append('=').append(c).append('\n')
            }
        }
    }
}
