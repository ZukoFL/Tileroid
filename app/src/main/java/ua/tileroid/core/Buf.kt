package ua.tileroid.core

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import kotlin.math.min

/** Будь-який масив байтів, який можна дивитися і редагувати: ROM або розпаковані дані. */
interface Buf {
    val size: Int
    operator fun get(i: Int): Int
    operator fun set(i: Int, v: Int)

    /** Читає шматок; байти за межами файлу повертаються як 0. */
    fun read(off: Int, len: Int): ByteArray {
        val r = ByteArray(len)
        for (k in 0 until len) {
            val p = off + k
            if (p in 0 until size) r[k] = get(p).toByte()
        }
        return r
    }

    fun write(off: Int, data: ByteArray) {
        for (k in data.indices) {
            val p = off + k
            if (p in 0 until size) set(p, data[k].toInt() and 0xFF)
        }
    }

    fun u16(o: Int): Int = get(o) or (get(o + 1) shl 8)
    fun u32(o: Int): Long = (get(o).toLong()) or (get(o + 1).toLong() shl 8) or
        (get(o + 2).toLong() shl 16) or (get(o + 3).toLong() shl 24)
}

/** Дані в пам'яті (наприклад, розпакований LZ-блок). */
class MemBuf(var data: ByteArray) : Buf {
    override val size: Int get() = data.size
    override fun get(i: Int): Int = data[i].toInt() and 0xFF
    override fun set(i: Int, v: Int) { data[i] = v.toByte() }
    override fun read(off: Int, len: Int): ByteArray {
        val r = ByteArray(len)
        val s = maxOf(off, 0)
        val e = min(off + len, data.size)
        if (e > s) System.arraycopy(data, s, r, s - off, e - s)
        return r
    }
}

/**
 * ROM: оригінальний файл (тільки читання, зазвичай memory-mapped) +
 * змінені сторінки по 4 КБ + дописані в кінець байти.
 * Завдяки цьому навіть ROM на сотні мегабайт не займає оперативну пам'ять.
 */
class Rom(private val base: ByteBuffer) : Buf {
    companion object {
        const val PAGE_BITS = 12
        const val PAGE = 1 shl PAGE_BITS
    }

    val baseSize: Int = base.capacity()
    private val pages = HashMap<Int, ByteArray>()
    private var ext = ByteArray(0)
    private var extLen = 0

    override val size: Int get() = baseSize + extLen

    override fun get(i: Int): Int {
        if (i >= baseSize) return ext[i - baseSize].toInt() and 0xFF
        val p = pages[i ushr PAGE_BITS]
        return if (p != null) p[i and (PAGE - 1)].toInt() and 0xFF else base.get(i).toInt() and 0xFF
    }

    override fun set(i: Int, v: Int) {
        if (i >= baseSize) { ext[i - baseSize] = v.toByte(); return }
        val idx = i ushr PAGE_BITS
        var p = pages[idx]
        if (p == null) {
            p = ByteArray(PAGE)
            val start = idx shl PAGE_BITS
            val n = min(PAGE, baseSize - start)
            base.duplicate().apply { position(start) }.get(p, 0, n)
            pages[idx] = p
        }
        p[i and (PAGE - 1)] = v.toByte()
    }

    /** Байт оригінального файлу (до змін), або -1 якщо поза ним. */
    fun original(i: Int): Int = if (i in 0 until baseSize) base.get(i).toInt() and 0xFF else -1

    fun readOriginal(off: Int, dst: ByteArray, dstOff: Int, len: Int) {
        base.duplicate().apply { position(off) }.get(dst, dstOff, len)
    }

    /** Швидке читання шматками по сторінках. */
    fun readInto(off: Int, dst: ByteArray, dstOff: Int, len: Int) {
        var pos = off
        var d = dstOff
        var left = len
        while (left > 0) {
            if (pos >= baseSize) {
                val n = min(left, size - pos)
                if (n <= 0) return
                System.arraycopy(ext, pos - baseSize, dst, d, n)
                return
            }
            val idx = pos ushr PAGE_BITS
            val inPage = pos and (PAGE - 1)
            val n = min(min(left, PAGE - inPage), baseSize - pos)
            val p = pages[idx]
            if (p != null) System.arraycopy(p, inPage, dst, d, n)
            else base.duplicate().apply { position(pos) }.get(dst, d, n)
            pos += n; d += n; left -= n
        }
    }

    override fun read(off: Int, len: Int): ByteArray {
        val r = ByteArray(len)
        val s = maxOf(off, 0)
        val e = min(off + len, size)
        if (e > s) readInto(s, r, s - off, e - s)
        return r
    }

    /** Збільшує ROM до newSize байтів (нові байти = fill). */
    fun ensureSize(newSize: Int, fill: Int = 0xFF) {
        if (newSize <= size) return
        val need = newSize - baseSize
        if (need > ext.size) {
            val n = ByteArray(maxOf(need, ext.size * 2, 4096))
            System.arraycopy(ext, 0, n, 0, extLen)
            ext = n
        }
        for (k in extLen until need) ext[k] = fill.toByte()
        extLen = need
    }

    /** Дописує дані в кінець (з вирівнюванням), повертає нове зміщення. */
    fun append(data: ByteArray, align: Int = 4): Int {
        var off = size
        while (off % align != 0) off++
        ensureSize(off + data.size)
        write(off, data)
        return off
    }

    val isModified: Boolean
        get() {
            if (extLen > 0) return true
            for ((idx, p) in pages) {
                val start = idx shl PAGE_BITS
                val n = min(PAGE, baseSize - start)
                for (k in 0 until n) if (p[k] != base.get(start + k)) return true
            }
            return false
        }

    fun dirtyPages(): List<Int> = pages.keys.sorted()
    val extraSize: Int get() = extLen

    fun revertAll() { pages.clear(); extLen = 0 }

    fun writeAll(out: OutputStream) {
        val buf = ByteArray(1 shl 16)
        var pos = 0
        while (pos < size) {
            val n = min(buf.size, size - pos)
            readInto(pos, buf, 0, n)
            out.write(buf, 0, n)
            pos += n
        }
    }

    /** Зберігає лише зміни (для відновлення сесії після закриття програми). */
    fun saveOverlay(out: DataOutputStream) {
        out.writeInt(0x544C5244) // "TLRD"
        out.writeInt(baseSize)
        out.writeInt(pages.size)
        for (idx in pages.keys.sorted()) { out.writeInt(idx); out.write(pages[idx]!!) }
        out.writeInt(extLen)
        out.write(ext, 0, extLen)
    }

    fun loadOverlay(inp: DataInputStream): Boolean {
        if (inp.readInt() != 0x544C5244) return false
        if (inp.readInt() != baseSize) return false
        pages.clear()
        repeat(inp.readInt()) {
            val idx = inp.readInt()
            val p = ByteArray(PAGE)
            inp.readFully(p)
            pages[idx] = p
        }
        val n = inp.readInt()
        ext = ByteArray(maxOf(n, 16))
        inp.readFully(ext, 0, n)
        extLen = n
        return true
    }
}

/** Історія змін для кнопок «Скасувати» / «Повторити». */
class History(private val max: Int = 300) {
    class Edit(val off: Int, val old: ByteArray, val new: ByteArray)

    private val undo = ArrayDeque<Edit>()
    private val redo = ArrayDeque<Edit>()

    val canUndo get() = undo.isNotEmpty()
    val canRedo get() = redo.isNotEmpty()

    fun record(off: Int, old: ByteArray, new: ByteArray) {
        if (old.contentEquals(new)) return
        undo.addLast(Edit(off, old, new))
        if (undo.size > max) undo.removeFirst()
        redo.clear()
    }

    fun undo(b: Buf): Edit? {
        val e = undo.removeLastOrNull() ?: return null
        b.write(e.off, e.old); redo.addLast(e); return e
    }

    fun redo(b: Buf): Edit? {
        val e = redo.removeLastOrNull() ?: return null
        b.write(e.off, e.new); undo.addLast(e); return e
    }

    fun clear() { undo.clear(); redo.clear() }
}

fun hex(v: Int, digits: Int = 6): String = v.toString(16).uppercase().padStart(digits, '0')
fun hex(v: Long, digits: Int = 8): String = v.toString(16).uppercase().padStart(digits, '0')

/** "0x1A2B", "1a2b", "$1A2B", "h1A2B" → число; null якщо помилка. */
fun parseHex(s: String): Int? {
    var t = s.trim().replace(" ", "").replace("_", "")
    if (t.startsWith("0x", true)) t = t.substring(2)
    else if (t.startsWith("$") || t.startsWith("h", true)) t = t.substring(1)
    if (t.isEmpty()) return null
    return t.toLongOrNull(16)?.takeIf { it in 0..Int.MAX_VALUE }?.toInt()
}

/** "A9 00 8D" або "A9008D" → байти; null якщо помилка. */
fun parseHexBytes(s: String): ByteArray? {
    val t = s.replace(Regex("[\\s,]"), "").removePrefix("0x")
    if (t.isEmpty() || t.length % 2 != 0) return null
    if (!t.all { it.isDigit() || it.lowercaseChar() in 'a'..'f' }) return null
    return ByteArray(t.length / 2) { t.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
}
