package ua.tileroid.core

import java.io.DataInputStream
import java.io.DataOutputStream

/**
 * Чернетка: полотно з w×h тайлів, де кожен піксель — номер кольору (0..255).
 * Не прив'язане до ROM: тут можна малювати, складати картинку з тайлів і копіювати її назад.
 */
class Draft(w: Int = 32, h: Int = 32) {
    var w = w; private set
    var h = h; private set
    var px = IntArray(w * 8 * h * 8); private set
    val pw get() = w * 8
    val ph get() = h * 8

    private class Snap(val w: Int, val h: Int, val px: IntArray)
    private val undo = ArrayDeque<Snap>()
    private val redo = ArrayDeque<Snap>()
    val canUndo get() = undo.isNotEmpty()
    val canRedo get() = redo.isNotEmpty()

    /** Запам'ятати стан перед зміною (для «Скасувати»). */
    fun snapshot() {
        undo.addLast(Snap(w, h, px.copyOf()))
        if (undo.size > 40) undo.removeFirst()
        redo.clear()
    }

    private fun restore(s: Snap) { w = s.w; h = s.h; px = s.px }

    fun undo(): Boolean {
        val s = undo.removeLastOrNull() ?: return false
        redo.addLast(Snap(w, h, px)); restore(s); return true
    }

    fun redo(): Boolean {
        val s = redo.removeLastOrNull() ?: return false
        undo.addLast(Snap(w, h, px)); restore(s); return true
    }

    /** Відкотити незавершену дію (наприклад, коли малювання переросло в масштабування двома пальцями). */
    fun cancelLast() { undo.removeLastOrNull()?.let { restore(it) } }

    operator fun get(x: Int, y: Int): Int = if (x in 0 until pw && y in 0 until ph) px[y * pw + x] else -1
    operator fun set(x: Int, y: Int, v: Int) { if (x in 0 until pw && y in 0 until ph) px[y * pw + x] = v }

    fun line(x0: Int, y0: Int, x1: Int, y1: Int, v: Int) {
        val steps = maxOf(kotlin.math.abs(x1 - x0), kotlin.math.abs(y1 - y0))
        if (steps == 0) { this[x0, y0] = v; return }
        for (k in 0..steps) this[x0 + (x1 - x0) * k / steps, y0 + (y1 - y0) * k / steps] = v
    }

    fun fill(sx: Int, sy: Int, v: Int) {
        val from = this[sx, sy]
        if (from < 0 || from == v) return
        val st = ArrayDeque<Int>(); st.add(sy * pw + sx)
        while (st.isNotEmpty()) {
            val p = st.removeLast()
            if (px[p] != from) continue
            px[p] = v
            val x = p % pw; val y = p / pw
            if (x > 0) st.add(p - 1); if (x < pw - 1) st.add(p + 1)
            if (y > 0) st.add(p - pw); if (y < ph - 1) st.add(p + pw)
        }
    }

    /** Тайли прямокутника (по 64 номери кольорів), рядками. */
    fun tiles(tx: Int, ty: Int, tw: Int, th: Int): List<IntArray> = (0 until th).flatMap { j ->
        (0 until tw).map { i -> IntArray(64) { k -> this[(tx + i) * 8 + k % 8, (ty + j) * 8 + k / 8].coerceAtLeast(0) } }
    }

    fun putTiles(tx: Int, ty: Int, tw: Int, th: Int, tiles: List<IntArray>) {
        for (j in 0 until th) for (i in 0 until tw) {
            val t = tiles[j * tw + i]
            for (k in 0 until 64) this[(tx + i) * 8 + k % 8, (ty + j) * 8 + k / 8] = t[k]
        }
    }

    fun fillRect(tx: Int, ty: Int, tw: Int, th: Int, v: Int) =
        putTiles(tx, ty, tw, th, List(tw * th) { IntArray(64) { v } })

    fun flip(tx: Int, ty: Int, tw: Int, th: Int, horizontal: Boolean) {
        val x0 = tx * 8; val y0 = ty * 8; val n = tw * 8; val m = th * 8
        val copy = IntArray(n * m) { this[x0 + it % n, y0 + it / n] }
        for (y in 0 until m) for (x in 0 until n) {
            this[x0 + x, y0 + y] = if (horizontal) copy[y * n + (n - 1 - x)] else copy[(m - 1 - y) * n + x]
        }
    }

    /** Прямокутник пікселів (x, y, w, h — у пікселях). Поза полотном — 0. */
    fun region(x: Int, y: Int, w: Int, h: Int): IntArray = IntArray(w * h) { this[x + it % w, y + it / w].coerceAtLeast(0) }

    fun putRegion(x: Int, y: Int, w: Int, h: Int, data: IntArray) {
        for (j in 0 until h) for (i in 0 until w) this[x + i, y + j] = data[j * w + i]
    }

    fun fillRegion(x: Int, y: Int, w: Int, h: Int, v: Int) {
        for (j in 0 until h) for (i in 0 until w) this[x + i, y + j] = v
    }

    fun flipRegion(x: Int, y: Int, w: Int, h: Int, horizontal: Boolean) {
        val c = region(x, y, w, h)
        for (j in 0 until h) for (i in 0 until w)
            this[x + i, y + j] = if (horizontal) c[j * w + (w - 1 - i)] else c[(h - 1 - j) * w + i]
    }

    /** Змінює розмір, зберігаючи малюнок у лівому верхньому куті. */
    fun resize(nw: Int, nh: Int) {
        val n = IntArray(nw * 8 * nh * 8)
        val npw = nw * 8
        for (y in 0 until minOf(ph, nh * 8)) for (x in 0 until minOf(pw, npw)) n[y * npw + x] = px[y * pw + x]
        w = nw; h = nh; px = n
    }

    fun setPixels(nw: Int, nh: Int, data: IntArray) { w = nw; h = nh; px = data }

    fun clear() { px = IntArray(pw * ph) }

    fun save(out: DataOutputStream) {
        out.writeInt(0x44524654); out.writeInt(w); out.writeInt(h)
        val b = ByteArray(px.size) { px[it].toByte() }
        out.write(b)
    }

    fun load(inp: DataInputStream): Boolean {
        if (inp.readInt() != 0x44524654) return false
        val nw = inp.readInt(); val nh = inp.readInt()
        if (nw !in 1..256 || nh !in 1..256) return false
        val b = ByteArray(nw * 8 * nh * 8); inp.readFully(b)
        setPixels(nw, nh, IntArray(b.size) { b[it].toInt() and 255 })
        undo.clear(); redo.clear()
        return true
    }
}
