package ua.tileroid

import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import ua.tileroid.core.Draft

/**
 * Полотно для малювання: чернетка або редактор тайлів ROM.
 * onChanged викликається після кожної зміни (редактор так записує пікселі назад у ROM).
 */
class CanvasModel(
    val vm: AppVm,
    val draft: Draft,
    val source: String,
    val onChanged: (() -> Unit)? = null,
) {
    var draftRev by mutableIntStateOf(0); private set
    var draftSel by mutableStateOf<DraftSel?>(null)
    private var selBase: DraftSel? = null
    var draftFloat by mutableStateOf<FloatPiece?>(null); private set
    /** Масштаб (екранних пікселів на піксель полотна); 0 = підігнати під екран. */
    var draftScale by mutableFloatStateOf(0f)
    var draftPanX by mutableFloatStateOf(0f)
    var draftPanY by mutableFloatStateOf(0f)
    /** Полотно зараз «вміщене» (масштаб не змінювали) і розмір області, під який рахувався зсув. */
    var fitted = false
    var lastW = 0f
    var lastH = 0f

    /** Своя палітра полотна (для шрифту: 0 — фон, решта — білий). */
    var palOverride: IntArray? = null
    /** Чи малювати червону сітку тайлів 8×8 (для шрифту — ні, там свої рамки символів). */
    var tileGrid = true
    /** Для картинок з прямим кольором: як показати значення пікселя (ARGB). */
    var colorFn: ((Int) -> Int)? = null
    /** Що записати в полотно, коли малюєш кольором палітри idx (для прямого кольору — сам колір). */
    var drawMap: ((Int) -> Int)? = null
    /** Піпетка: який номер палітри відповідає значенню пікселя. */
    var pickMap: ((Int) -> Int)? = null

    fun drawValue(idx: Int): Int = drawMap?.invoke(idx) ?: idx
    fun pickIndex(v: Int): Int = pickMap?.invoke(v) ?: v
    /** Викликається з координатами пікселя при кожному дотику до полотна. */
    var onTouch: ((Int, Int) -> Boolean)? = null
    /** Додаткове малювання поверх полотна: (масштаб, зсув X, зсув Y). */
    var overlay: (androidx.compose.ui.graphics.drawscope.DrawScope.(Float, Float, Float) -> Unit)? = null

    fun draftChanged() { draftRev++; onChanged?.invoke() }

    // ---------- плаваюча вставка ----------

    fun draftPasteFloat(px: Int, py: Int) {
        val c = vm.clip ?: run { vm.toast("Буфер порожній: скопіюй тайли з ROM або з чернетки"); return }
        commitFloat()
        draft.snapshot()
        val f = FloatPiece(0, 0, c, draft.px.copyOf())
        f.x = clampFloatX(f, if (c.tileAligned) Math.floorDiv(px, 8) * 8 else px)
        f.y = clampFloatY(f, if (c.tileAligned) Math.floorDiv(py, 8) * 8 else py)
        draftFloat = f
        applyFloat(f)
    }

    /**
     * Кнопка «Вставити» на панелі виділення: шматок з буфера з'являється й рухається пальцем.
     * Є виділення — у його лівий верхній кут, інакше — посередині видимої частини полотна.
     */
    fun pasteFloatHere() {
        val c = vm.clip ?: run { vm.toast("Буфер порожній: спершу скопіюй щось"); return }
        val s = draftSel
        if (s != null && draftFloat == null) { draftPasteFloat(s.x, s.y); return }
        val sc = draftScale.coerceAtLeast(0.01f)
        val cx = ((lastW / 2f - draftPanX) / sc).toInt() - c.pw / 2
        val cy = ((lastH / 2f - draftPanY) / sc).toInt() - c.ph / 2
        draftPasteFloat(cx.coerceAtLeast(0), cy.coerceAtLeast(0))
    }

    private fun clampFloatX(f: FloatPiece, x: Int) = x.coerceIn(0, maxOf(0, draft.pw - f.clip.pw))
    private fun clampFloatY(f: FloatPiece, y: Int) = y.coerceIn(0, maxOf(0, draft.ph - f.clip.ph))

    private fun applyFloat(f: FloatPiece) {
        if (f.base.size != draft.px.size) { draftFloat = null; return }
        System.arraycopy(f.base, 0, draft.px, 0, f.base.size)
        val c = f.clip
        draft.putRegion(f.x, f.y, c.pw, c.ph, c.px, c.mask)
        val cw = minOf(c.pw, draft.pw - f.x); val ch = minOf(c.ph, draft.ph - f.y)
        draftSel = DraftSel(f.x, f.y, cw, ch, c.mask?.let { m -> BooleanArray(cw * ch) { m[(it / cw) * c.pw + it % cw] } }, maskByTiles = c.tileAligned)
        draftChanged()
    }

    /** Ставить плаваючий шматок у нову позицію (у пікселях полотна). */
    fun moveFloatTo(x: Int, y: Int) {
        val f = draftFloat ?: return
        var nx = x; var ny = y
        if (f.clip.tileAligned) { nx = Math.floorDiv(nx + 4, 8) * 8; ny = Math.floorDiv(ny + 4, 8) * 8 }
        nx = clampFloatX(f, nx); ny = clampFloatY(f, ny)
        if (nx == f.x && ny == f.y) return
        f.x = nx; f.y = ny
        applyFloat(f)
    }

    /** Повертає виділене на 90° (рамка лишається в тому ж лівому верхньому куті). */
    fun draftRotate(clockwise: Boolean) {
        commitFloat()
        val s = draftSel ?: return
        val data = draft.region(s.x, s.y, s.w, s.h)
        val nw = s.h; val nh = s.w
        fun src(i: Int): Int {
            val x = i % nw; val y = i / nw
            return if (clockwise) (s.h - 1 - x) * s.w + y else x * s.w + (s.w - 1 - y)
        }
        val rd = IntArray(nw * nh) { data[src(it)] }
        val rm = s.mask?.let { m -> BooleanArray(nw * nh) { m[src(it)] } }
        // обрізаємо, якщо поворот виходить за край полотна
        val cw = minOf(nw, draft.pw - s.x); val ch = minOf(nh, draft.ph - s.y)
        val cd = IntArray(cw * ch) { rd[(it / cw) * nw + it % cw] }
        val cm = if (rm != null || cw < nw || ch < nh) BooleanArray(cw * ch) { rm?.get((it / cw) * nw + it % cw) ?: true } else null
        draft.snapshot()
        draft.fillRegion(s.x, s.y, s.w, s.h, 0, s.mask)
        draft.putRegion(s.x, s.y, cw, ch, cd, cm)
        draftSel = DraftSel(s.x, s.y, cw, ch, cm, maskByTiles = s.tileAligned)
        draftChanged()
    }

    /**
     * Робить виділене «плаваючим», щоб тягнути його пальцем.
     * copy = false — вирізати (на старому місці лишається колір 0), true — рухати копію, оригінал лишається.
     */
    fun liftSelection(copy: Boolean = false, quiet: Boolean = false) {
        liftCopy = copy
        commitFloat()
        val s = draftSel ?: return
        val piece = TileClip(s.w, s.h, draft.region(s.x, s.y, s.w, s.h), source, s.tileAligned, s.mask?.copyOf())
        draft.snapshot()
        if (!copy) draft.fillRegion(s.x, s.y, s.w, s.h, 0, s.mask)
        val f = FloatPiece(s.x, s.y, piece, draft.px.copyOf())
        draftFloat = f
        applyFloat(f)
        if (!quiet) vm.toast((if (copy) "Тягни копію" else "Тягни виділене") + " пальцем. Щоб узяти інший шматок — виділи його пальцем поза рамкою. ✓ — готово")
    }

    /** Чи останнє переміщення було «копіювати й перемістити» (щоб наступний шматок брався так само). */
    private var liftCopy = false

    /** Рамка нового виділення, яку малюєш пальцем поза «плаваючим» шматком (поки не відпустиш). */
    var pickPreview by mutableStateOf<DraftSel?>(null)

    /** Прямокутник між двома точками (у пікселях), snap — по сітці тайлів. */
    fun rectBetween(ax: Int, ay: Int, bx: Int, by: Int, snap: Boolean): DraftSel {
        var x0 = minOf(ax, bx); var x1 = maxOf(ax, bx); var y0 = minOf(ay, by); var y1 = maxOf(ay, by)
        if (snap) {
            x0 = Math.floorDiv(x0, 8) * 8; y0 = Math.floorDiv(y0, 8) * 8
            x1 = Math.floorDiv(x1, 8) * 8 + 7; y1 = Math.floorDiv(y1, 8) * 8 + 7
        }
        x0 = x0.coerceIn(0, draft.pw - 1); x1 = x1.coerceIn(0, draft.pw - 1)
        y0 = y0.coerceIn(0, draft.ph - 1); y1 = y1.coerceIn(0, draft.ph - 1)
        return DraftSel(x0, y0, x1 - x0 + 1, y1 - y0 + 1)
    }

    /** Закріпити поточний шматок і взяти для переміщення нове виділення (будь-якого розміру). */
    fun pickRegion(sel: DraftSel) {
        if (draftFloat == null) return
        commitFloat()
        draftSel = sel
        liftSelection(liftCopy, quiet = true)
    }

    /** Закріпити поточний шматок і взяти для переміщення пікселі кольору під пальцем. */
    fun pickByColor(x: Int, y: Int, contiguous: Boolean) {
        if (draftFloat == null) return
        val r = draft.colorMask(x, y, contiguous) ?: return
        commitFloat()
        val (b, m) = r
        draftSel = DraftSel(b[0], b[1], b[2], b[3], m)
        liftSelection(liftCopy, quiet = true)
    }

    /** Закріплює плаваючий шматок на полотні. */
    fun commitFloat() { draftFloat = null }

    fun draftUndo() { commitFloat(); if (draft.undo()) { clampDraftSel(); draftChanged() } else vm.toast("Нічого скасовувати") }
    fun draftRedo() { commitFloat(); if (draft.redo()) { clampDraftSel(); draftChanged() } else vm.toast("Нічого повторювати") }

    private fun clampDraftSel() {
        val s = draftSel ?: return
        if (s.x + s.w > draft.pw || s.y + s.h > draft.ph) draftSel = null
    }

    /** Викликається на початку жесту виділення: запам'ятовує, до чого додавати. */
    fun selGestureStart() {
        commitFloat()
        selBase = if (vm.draftSelAdd || vm.draftSelSub) draftSel else null
    }

    /** Об'єднання двох виділень у одне (рамка + маска). */
    private fun union(a: DraftSel, b: DraftSel): DraftSel {
        val x0 = minOf(a.x, b.x); val y0 = minOf(a.y, b.y)
        val x1 = maxOf(a.x + a.w, b.x + b.w); val y1 = maxOf(a.y + a.h, b.y + b.h)
        val w = x1 - x0; val h = y1 - y0
        val m = BooleanArray(w * h)
        for (s in listOf(a, b)) for (j in 0 until s.h) for (i in 0 until s.w) {
            if (s.mask == null || s.mask[j * s.w + i]) m[(s.y - y0 + j) * w + (s.x - x0 + i)] = true
        }
        return DraftSel(x0, y0, w, h, m, maskByTiles = a.tileAligned && b.tileAligned)
    }

    /** Різниця: a без пікселів b; null — якщо нічого не лишилось. */
    private fun subtract(a: DraftSel, b: DraftSel): DraftSel? {
        val m = BooleanArray(a.w * a.h) { i -> a.mask?.get(i) ?: true }
        for (j in 0 until b.h) for (i in 0 until b.w) {
            if (b.mask != null && !b.mask[j * b.w + i]) continue
            val x = b.x + i - a.x; val y = b.y + j - a.y
            if (x in 0 until a.w && y in 0 until a.h) m[y * a.w + x] = false
        }
        // підрізаємо рамку до того, що лишилось
        var x0 = a.w; var y0 = a.h; var x1 = -1; var y1 = -1
        for (i in m.indices) if (m[i]) {
            val x = i % a.w; val y = i / a.w
            if (x < x0) x0 = x; if (x > x1) x1 = x; if (y < y0) y0 = y; if (y > y1) y1 = y
        }
        if (x1 < 0) return null
        val w = x1 - x0 + 1; val h = y1 - y0 + 1
        val nm = BooleanArray(w * h) { m[(y0 + it / w) * a.w + x0 + it % w] }
        val tiles = a.tileAligned && b.tileAligned
        return DraftSel(a.x + x0, a.y + y0, w, h, nm, maskByTiles = tiles)
    }

    private fun setSel(n: DraftSel) {
        val base = selBase
        draftSel = when {
            base == null -> n
            vm.draftSelSub -> subtract(base, n)
            else -> union(base, n)
        }
    }

    /** Виділення між двома точками (у пікселях); snap — вирівняти по тайлах. */
    fun draftSelect(ax: Int, ay: Int, bx: Int, by: Int, snap: Boolean) {
        commitFloat()
        var x0 = minOf(ax, bx); var x1 = maxOf(ax, bx); var y0 = minOf(ay, by); var y1 = maxOf(ay, by)
        if (snap) {
            x0 = Math.floorDiv(x0, 8) * 8; y0 = Math.floorDiv(y0, 8) * 8
            x1 = Math.floorDiv(x1, 8) * 8 + 7; y1 = Math.floorDiv(y1, 8) * 8 + 7
        }
        x0 = x0.coerceIn(0, draft.pw - 1); x1 = x1.coerceIn(0, draft.pw - 1)
        y0 = y0.coerceIn(0, draft.ph - 1); y1 = y1.coerceIn(0, draft.ph - 1)
        setSel(DraftSel(x0, y0, x1 - x0 + 1, y1 - y0 + 1))
    }

    fun draftSelectColor(px: Int, py: Int, contiguous: Boolean) {
        commitFloat()
        val r = draft.colorMask(px, py, contiguous) ?: return
        val (b, m) = r
        setSel(DraftSel(b[0], b[1], b[2], b[3], m))
    }

    fun draftCopy(cut: Boolean = false) {
        commitFloat()
        val s = draftSel ?: run { vm.toast("Спершу виділи"); return }
        vm.clip = TileClip(s.w, s.h, draft.region(s.x, s.y, s.w, s.h), source, s.tileAligned, s.mask?.copyOf())
        if (cut) { draft.snapshot(); draft.fillRegion(s.x, s.y, s.w, s.h, 0, s.mask); draftChanged() }
        vm.toast((if (cut) "Вирізано" else "Скопійовано") + " ${s.w}×${s.h} пікс. Вставити можна тут або на вкладці «Тайли»")
    }

    /** Вставка: шматки, вирізані по тайлах, стають по сітці тайлів; інші — точно в піксель. */
    fun draftPaste(px: Int, py: Int) {
        commitFloat()
        val c = vm.clip ?: run { vm.toast("Буфер порожній: скопіюй тайли з ROM або з чернетки"); return }
        val x = if (c.tileAligned) Math.floorDiv(px, 8) * 8 else px
        val y = if (c.tileAligned) Math.floorDiv(py, 8) * 8 else py
        if (x !in 0 until draft.pw || y !in 0 until draft.ph) return
        draft.snapshot()
        draft.putRegion(x, y, c.pw, c.ph, c.px, c.mask)
        val cw = minOf(c.pw, draft.pw - x); val ch = minOf(c.ph, draft.ph - y)
        draftSel = DraftSel(x, y, cw, ch, c.mask?.let { m -> BooleanArray(cw * ch) { m[(it / cw) * c.pw + it % cw] } }, maskByTiles = c.tileAligned)
        draftChanged()
    }

    fun draftFillSel() {
        commitFloat()
        val s = draftSel ?: return
        draft.snapshot(); draft.fillRegion(s.x, s.y, s.w, s.h, drawValue(vm.color), s.mask); draftChanged()
    }

    fun draftFlip(horizontal: Boolean) {
        commitFloat()
        val s = draftSel ?: return
        val data = draft.region(s.x, s.y, s.w, s.h)
        fun src(i: Int): Int { val x = i % s.w; val y = i / s.w; return if (horizontal) y * s.w + (s.w - 1 - x) else (s.h - 1 - y) * s.w + x }
        val fd = IntArray(data.size) { data[src(it)] }
        val fm = s.mask?.let { m -> BooleanArray(m.size) { m[src(it)] } }
        draft.snapshot()
        draft.fillRegion(s.x, s.y, s.w, s.h, 0, s.mask)
        draft.putRegion(s.x, s.y, s.w, s.h, fd, fm)
        draftSel = s.copy(mask = fm)
        draftChanged()
    }

    // «Плаваюче» виділення: поки його рухаєш стрілками, те, що під ним, не псується
    private var floatBase: IntArray? = null
    private var floatData: IntArray? = null
    private var floatRev = -1

    /** Пересуває виділений шматок; на місці, звідки він поїхав, лишається колір 0. */
    fun draftNudge(dx: Int, dy: Int) {
        draftFloat?.let { f -> moveFloatTo(f.x + dx, f.y + dy); return }
        val s = draftSel ?: return
        val nx = (s.x + dx).coerceIn(0, draft.pw - s.w); val ny = (s.y + dy).coerceIn(0, draft.ph - s.h)
        if (nx == s.x && ny == s.y) return
        if (floatBase == null || floatRev != draftRev || floatBase!!.size != draft.px.size) {
            floatData = draft.region(s.x, s.y, s.w, s.h)
            draft.snapshot()
            draft.fillRegion(s.x, s.y, s.w, s.h, 0, s.mask)
            floatBase = draft.px.copyOf()
        }
        val base = floatBase!!
        System.arraycopy(base, 0, draft.px, 0, base.size)
        draft.putRegion(nx, ny, s.w, s.h, floatData!!, s.mask)
        draftSel = s.copy(x = nx, y = ny)
        draftChanged()
        floatRev = draftRev
    }

    fun draftResize(w: Int, h: Int) {
        commitFloat()
        draft.snapshot(); draft.resize(w, h); draftSel = null; draftScale = 0f; draftChanged()
    }

    /**
     * «Обрізати»: є виділення — полотно обрізається по ньому (до цілих тайлів),
     * немає — прибираються порожні краї (колір 0) навколо малюнка.
     */
    fun draftCrop() {
        commitFloat()
        val s = draftSel
        val r = if (s != null) intArrayOf(s.x / 8, s.y / 8, (s.x + s.w + 7) / 8, (s.y + s.h + 7) / 8)
        else draft.contentTiles() ?: run { vm.toast("Полотно порожнє — нічого обрізати"); return }
        val x0 = r[0].coerceIn(0, draft.w - 1); val y0 = r[1].coerceIn(0, draft.h - 1)
        val x1 = r[2].coerceIn(x0 + 1, draft.w); val y1 = r[3].coerceIn(y0 + 1, draft.h)
        if (x0 == 0 && y0 == 0 && x1 == draft.w && y1 == draft.h) {
            vm.toast(if (s != null) "Виділення вже на все полотно" else "Порожніх країв немає — обрізати нічого"); return
        }
        draft.snapshot(); draft.crop(x0, y0, x1 - x0, y1 - y0)
        draftSel = null; draftScale = 0f; draftChanged()
        vm.toast("Полотно обрізано до ${x1 - x0}×${y1 - y0} тайлів")
    }

    fun draftClear() { commitFloat(); draft.snapshot(); draft.clear(); draftSel = null; draftChanged() }

    fun draftBitmap(): Bitmap {
        val po = palOverride
        val pb = if (po != null) 0 else vm.palBase; val p = po ?: vm.pal
        val cf = colorFn
        val out = if (cf != null) IntArray(draft.px.size) { cf(draft.px[it]) }
        else IntArray(draft.px.size) { p[(pb + draft.px[it]) and 0xFF] }
        return Bitmap.createBitmap(draft.pw, draft.ph, Bitmap.Config.ARGB_8888).apply { setPixels(out, 0, draft.pw, 0, 0, draft.pw, draft.ph) }
    }


    fun draftImportPng(uri: Uri) = vm.canvasImportPng(this, uri)
}
