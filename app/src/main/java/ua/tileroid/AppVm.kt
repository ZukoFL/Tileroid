package ua.tileroid

import android.app.Application
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import ua.tileroid.core.*
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.nio.channels.FileChannel

enum class Tab(val title: String, val icon: String) {
    TILES("Тайли", "▦"), DRAFT("Чернетка", "✎"), PAL("Палітра", "◐"), TOOLS("Інстр.", "⚙")
}

enum class Tool(val title: String) { PEN("Олівець"), FILL("Заливка"), PICK("Піпетка") }

enum class DraftTool(val title: String, val icon: Int) {
    PEN("Олівець", R.drawable.ic_tool_pen),
    ERASER("Гумка", R.drawable.ic_tool_eraser),
    FILL("Заливка", R.drawable.ic_tool_fill),
    PICK("Піпетка", R.drawable.ic_tool_pick),
    SELECT("Виділення", R.drawable.ic_tool_sel_tiles),
    PASTE("Вставити", R.drawable.ic_tool_paste),
    HAND("Рука", R.drawable.ic_tool_hand),
}

/** Спосіб вставки в чернетці. */
enum class PasteMode(val title: String, val hint: String, val icon: Int) {
    SIMPLE("Просто вставити", "торкнись місця — і готово", R.drawable.ic_tool_paste),
    MOVE("Вставити й рухати", "тягни шматок пальцем; торкнись поза ним — готово", R.drawable.ic_tool_paste_move),
}

/** Вставлений шматок, який ще можна рухати пальцем; base — полотно до вставки. */
class FloatPiece(var x: Int, var y: Int, val clip: TileClip, val base: IntArray)

/** Тип виділення в чернетці. */
enum class SelMode(val title: String, val hint: String, val icon: Int) {
    TILES("Тайли", "рамка по сітці тайлів", R.drawable.ic_tool_sel_tiles),
    PIXELS("Пікселі", "рамка до пікселя", R.drawable.ic_tool_sel_px),
    WAND("Паличка", "суміжні того ж кольору", R.drawable.ic_tool_sel_wand),
    COLOR("Увесь колір", "цей колір по всьому полотну", R.drawable.ic_tool_sel_color),
}

/** Виділення в чернетці, у пікселях; mask — для виділення за кольором (null = весь прямокутник). */
data class DraftSel(
    val x: Int, val y: Int, val w: Int, val h: Int, val mask: BooleanArray? = null,
    /** Маска складається з цілих тайлів (наприклад, кілька тайлових рамок разом). */
    val maskByTiles: Boolean = false,
) {
    val tileAligned get() = (mask == null || maskByTiles) && x % 8 == 0 && y % 8 == 0 && w % 8 == 0 && h % 8 == 0
    val count: Int get() = mask?.count { it } ?: (w * h)
}

/** Блок тайлів для редактора: bw×bh тайлів, лівий верхній — (tx, ty) у сітці з cols стовпців від base. */
data class EditorTarget(val base: Int, val tx: Int, val ty: Int, val cols: Int, val bw: Int, val bh: Int)

/** Виділений прямокутник тайлів: origin — адреса лівого верхнього тайла. */
data class TileSel(val origin: Int, val w: Int, val h: Int, val cols: Int)

/**
 * Буфер обміну: шматок картинки pw×ph пікселів (номери кольорів), тож вставляється
 * навіть в інший формат чи ROM. tileAligned — шматок вирізано рівно по тайлах.
 */
class TileClip(
    val pw: Int, val ph: Int, val px: IntArray, val source: String,
    val tileAligned: Boolean = true,
    /** Які пікселі належать шматку (для виділення за кольором); null — усі. */
    val mask: BooleanArray? = null,
) {
    val w: Int get() = (pw + 7) / 8
    val h: Int get() = (ph + 7) / 8

    /** Розбиття на тайли 8×8 (неповні краї доповнюються кольором 0). */
    val tiles: List<IntArray> by lazy {
        (0 until h).flatMap { j ->
            (0 until w).map { i ->
                IntArray(64) { k ->
                    val x = i * 8 + k % 8; val y = j * 8 + k / 8
                    if (x < pw && y < ph) px[y * pw + x] else 0
                }
            }
        }
    }

    companion object {
        fun fromTiles(w: Int, h: Int, tiles: List<IntArray>, source: String): TileClip {
            val pw = w * 8
            val px = IntArray(pw * h * 8)
            for (j in 0 until h) for (i in 0 until w) for (k in 0 until 64)
                px[(j * 8 + k / 8) * pw + i * 8 + k % 8] = tiles[j * w + i][k]
            return TileClip(pw, h * 8, px, source, true)
        }
    }
}

class LzView(val buf: MemBuf, val off: Int, val compSize: Int, val type: CompType) {
    val history = History()
}

data class Bookmark(val name: String, val off: Int)

class Confirm(val title: String, val text: String, val yes: String, val onYes: () -> Unit)

class AppVm(app: Application) : AndroidViewModel(app) {
    private val ctx: Context get() = getApplication()
    private val prefs = app.getSharedPreferences("tileroid", Context.MODE_PRIVATE)
    private val romFile get() = File(ctx.filesDir, "rom.bin")
    private val overlayFile get() = File(ctx.filesDir, "overlay.bin")

    // ---------- ROM і поточні дані ----------
    var rom by mutableStateOf<Rom?>(null); private set
    var romName by mutableStateOf(""); private set
    private var romUri: Uri? = null
    var info by mutableStateOf<RomInfo?>(null); private set
    var lz by mutableStateOf<LzView?>(null); private set
    private var romOffsetSaved = 0
    private val romHistory = History()

    val buf: Buf? get() = lz?.buf ?: rom
    val history: History get() = lz?.history ?: romHistory

    /** Лічильник змін: коли збільшується, екрани перемальовуються. */
    var rev by mutableIntStateOf(0); private set

    // ---------- перегляд ----------
    var tab by mutableStateOf(Tab.TILES)
    var offset by mutableIntStateOf(0); private set
    var cursor by mutableIntStateOf(0)
    var fmtId by mutableStateOf("4gba"); private set
    val fmt: TileFormat get() = Formats.byId(fmtId)
    var cols by mutableIntStateOf(16)
    var viewRows by mutableIntStateOf(16)
    var block by mutableIntStateOf(1)
    var grid by mutableStateOf(false)

    // ---------- палітра і малювання ----------
    var pal by mutableStateOf(Pal.gray(4)); private set
    private var palIsDefault = true
    var palRow by mutableIntStateOf(0)
    var color by mutableIntStateOf(1)
    var tool by mutableStateOf(Tool.PEN)
    var editor by mutableStateOf<EditorTarget?>(null)
    val palBase: Int get() = TileRender.palBase(fmt, palRow)

    // ---------- різне ----------
    var message by mutableStateOf<String?>(null)
    var confirm by mutableStateOf<Confirm?>(null)
    var busy by mutableStateOf<String?>(null); private set
    var progress by mutableFloatStateOf(-1f)
    @Volatile private var stopFlag = false
    var ptrMode by mutableStateOf(PtrMode.GBA)
    val bookmarks = mutableStateListOf<Bookmark>()

    // результати пошуків (живуть, поки відкрита програма)
    var ptrHits by mutableStateOf<List<Int>>(emptyList())
    var compHits by mutableStateOf<List<CompHit>>(emptyList())
    var ndsFiles by mutableStateOf<List<RomFile>?>(null)
    var narc by mutableStateOf<Pair<RomFile, List<RomFile>>?>(null)

    // тайлмапа
    var tmMap by mutableStateOf("0")
    var tmW by mutableStateOf("32")
    var tmH by mutableStateOf("32")
    var tmTiles by mutableStateOf("0")
    var tmKind by mutableStateOf(Tilemap.Kind.GBA16)
    var tmImage by mutableStateOf<Bitmap?>(null)

    // ---------- чернетка ----------
    val draft = Draft(32, 32)
    private val draftFile get() = File(ctx.filesDir, "draft.bin")
    var draftRev by mutableIntStateOf(0); private set
    var draftTool by mutableStateOf(DraftTool.PEN)
    var draftSel by mutableStateOf<DraftSel?>(null)
    var draftSelMode by mutableStateOf(SelMode.TILES)
    var draftPasteMode by mutableStateOf(PasteMode.SIMPLE)
    /** Режим «додати до виділення»: нове виділення об'єднується з наявним. */
    var draftSelAdd by mutableStateOf(false)
    private var selBase: DraftSel? = null
    var draftFloat by mutableStateOf<FloatPiece?>(null); private set
    var draftGrid by mutableStateOf(true)
    /** Масштаб (екранних пікселів на піксель полотна); 0 = підігнати під екран. */
    var draftScale by mutableFloatStateOf(0f)
    var draftPanX by mutableFloatStateOf(0f)
    var draftPanY by mutableFloatStateOf(0f)

    init { restore() }

    fun toast(s: String) { message = s }

    private suspend fun ui(block: () -> Unit) = withContext(Dispatchers.Main) { block() }

    /** Довга операція у фоні з індикатором і кнопкою «Зупинити». */
    private fun task(label: String, work: suspend CoroutineScope.() -> Unit) {
        if (busy != null) { toast("Зачекай, триває: $busy"); return }
        busy = label; progress = -1f; stopFlag = false
        viewModelScope.launch {
            try {
                withContext(Dispatchers.Default) { work() }
            } catch (e: CancellationException) {
                throw e
            } catch (e: OutOfMemoryError) {
                toast("Не вистачило пам'яті телефона")
            } catch (e: Throwable) {
                toast("Помилка: ${e.message ?: e.javaClass.simpleName}")
            } finally {
                busy = null; progress = -1f
            }
        }
    }

    fun stop() { stopFlag = true }
    private val stopped: () -> Boolean = { stopFlag }

    private fun changed() { rev++ }

    // ================= Навігація =================

    fun goto(off: Int) {
        val b = buf ?: return
        offset = off.coerceIn(0, maxOf(0, b.size - 1))
    }

    fun move(delta: Int) = goto(offset + delta)

    fun setFormat(id: String) {
        if (id != fmtId) { sel = null; pasteMode = false }
        fmtId = id
        if (palIsDefault) pal = Pal.gray(fmt.bpp)
        val maxRow = if (fmt.bpp >= 8) 0 else 256 / fmt.colors - 1
        palRow = palRow.coerceIn(0, maxRow)
        color = color.coerceIn(0, fmt.colors - 1)
    }

    fun openEditor(tx: Int, ty: Int) {
        val bl = minOf(block, cols)
        val x = tx.coerceIn(0, maxOf(0, cols - bl))
        val y = maxOf(0, ty)
        editor = EditorTarget(offset, x, y, cols, bl, bl)
    }

    // ================= Запис і скасування =================

    fun write(off: Int, data: ByteArray): Boolean {
        val b = buf ?: return false
        if (off < 0 || off >= b.size) { toast("Зміщення поза файлом"); return false }
        val len = minOf(data.size, b.size - off)
        val nw = data.copyOf(len)
        val old = b.read(off, len)
        b.write(off, nw)
        history.record(off, old, nw)
        changed()
        if (len < data.size) toast("Записано лише $len із ${data.size} байтів (кінець файлу)")
        return true
    }

    fun undo() { if (history.undo(buf ?: return) == null) toast("Нічого скасовувати") else changed() }
    fun redo() { if (history.redo(buf ?: return) == null) toast("Нічого повторювати") else changed() }

    // ================= Редактор тайлів =================

    fun tileOff(t: EditorTarget, tx: Int, ty: Int) = t.base + ((t.ty + ty) * t.cols + (t.tx + tx)) * fmt.bytesPerTile

    /** Пікселі блоку (індекси кольорів), -1 = поза файлом. */
    fun readBlock(t: EditorTarget): IntArray {
        val b = buf ?: return IntArray(0)
        val f = fmt; val n = t.bw * 8; val bpt = f.bytesPerTile
        val out = IntArray(n * t.bh * 8) { -1 }
        for (j in 0 until t.bh) for (i in 0 until t.bw) {
            val off = tileOff(t, i, j)
            if (off < 0 || off + bpt > b.size) continue
            val d = b.read(off, bpt)
            for (y in 0 until 8) for (x in 0 until 8) out[(j * 8 + y) * n + i * 8 + x] = f.get(d, 0, x, y)
        }
        return out
    }

    fun setPixels(t: EditorTarget, pts: List<Triple<Int, Int, Int>>) {
        val b = buf ?: return
        val f = fmt; val bpt = f.bytesPerTile
        val byTile = pts.groupBy { (x, y, _) -> tileOff(t, x / 8, y / 8) }
        for ((off, list) in byTile) {
            if (off < 0 || off + bpt > b.size) continue
            val d = b.read(off, bpt)
            for ((x, y, v) in list) f.set(d, 0, x % 8, y % 8, v)
            b.write(off, d)
        }
        changed()
    }

    private var strokeStart = 0
    private var strokeOld: ByteArray? = null

    private fun span(t: EditorTarget): IntRange {
        val b = buf ?: return IntRange.EMPTY
        val s = tileOff(t, 0, 0).coerceIn(0, b.size)
        val e = (tileOff(t, t.bw - 1, t.bh - 1) + fmt.bytesPerTile).coerceIn(0, b.size)
        return s until e
    }

    fun beginStroke(t: EditorTarget) {
        val b = buf ?: return
        val r = span(t)
        strokeStart = r.first
        strokeOld = b.read(r.first, r.count())
    }

    fun endStroke() {
        val old = strokeOld ?: return
        val b = buf ?: return
        history.record(strokeStart, old, b.read(strokeStart, old.size))
        strokeOld = null
        changed()
    }

    fun flip(t: EditorTarget, horizontal: Boolean) {
        val px = readBlock(t); val n = t.bw * 8; val m = t.bh * 8
        beginStroke(t)
        val pts = ArrayList<Triple<Int, Int, Int>>()
        for (y in 0 until m) for (x in 0 until n) {
            val v = if (horizontal) px[y * n + (n - 1 - x)] else px[(m - 1 - y) * n + x]
            if (v >= 0) pts.add(Triple(x, y, v))
        }
        setPixels(t, pts); endStroke()
    }

    fun fill(t: EditorTarget, sx: Int, sy: Int) {
        val px = readBlock(t); val n = t.bw * 8; val m = t.bh * 8
        val from = px[sy * n + sx]
        if (from < 0 || from == color) return
        val seen = BooleanArray(n * m)
        val stack = ArrayDeque<Int>(); stack.add(sy * n + sx)
        val pts = ArrayList<Triple<Int, Int, Int>>()
        while (stack.isNotEmpty()) {
            val p = stack.removeLast()
            if (seen[p] || px[p] != from) continue
            seen[p] = true
            val x = p % n; val y = p / n
            pts.add(Triple(x, y, color))
            if (x > 0) stack.add(p - 1); if (x < n - 1) stack.add(p + 1)
            if (y > 0) stack.add(p - n); if (y < m - 1) stack.add(p + n)
        }
        beginStroke(t); setPixels(t, pts); endStroke()
    }

    // ================= Виділення, копіювання, вставка =================

    var selMode by mutableStateOf(false)
    var pasteMode by mutableStateOf(false)
    var sel by mutableStateOf<TileSel?>(null)
    var clip by mutableStateOf<TileClip?>(null)

    /** Виділення, дійсне для поточної ширини ряду (якщо ширину змінили — його не видно). */
    val activeSel: TileSel? get() = sel?.takeIf { it.cols == cols }

    fun selectRect(ax: Int, ay: Int, bx: Int, by: Int) {
        val x0 = minOf(ax, bx); val x1 = maxOf(ax, bx); val y0 = minOf(ay, by); val y1 = maxOf(ay, by)
        sel = TileSel(offset + (y0 * cols + x0) * fmt.bytesPerTile, x1 - x0 + 1, y1 - y0 + 1, cols)
    }

    fun selectAllVisible() { selectRect(0, 0, cols - 1, viewRows - 1) }

    private fun selTileOff(s: TileSel, i: Int, j: Int) = s.origin + (j * s.cols + i) * fmt.bytesPerTile

    private fun readSel(s: TileSel): List<IntArray> {
        val b = buf ?: return emptyList()
        val bpt = fmt.bytesPerTile
        return (0 until s.h).flatMap { j ->
            (0 until s.w).map { i ->
                val o = selTileOff(s, i, j)
                if (o >= 0 && o + bpt <= b.size) TileRender.tileIndices(b, o, fmt) else IntArray(64)
            }
        }
    }

    /** Записує тайли в прямокутник одним кроком історії (одне «Скасувати»). */
    private fun writeTiles(s: TileSel, tiles: List<IntArray>) {
        val b = buf ?: return
        val f = fmt; val bpt = f.bytesPerTile
        val start = s.origin.coerceIn(0, b.size)
        val end = (selTileOff(s, s.w - 1, s.h - 1) + bpt).coerceIn(0, b.size)
        if (end <= start) { toast("Поза файлом"); return }
        val old = b.read(start, end - start)
        val nw = old.copyOf()
        val mask = f.colors - 1
        for (j in 0 until s.h) for (i in 0 until s.w) {
            val o = selTileOff(s, i, j) - start
            if (o < 0 || o + bpt > nw.size) continue
            val px = tiles[j * s.w + i]
            for (k in 0 until 64) f.set(nw, o, k % 8, k / 8, px[k] and mask)
        }
        b.write(start, nw)
        history.record(start, old, nw)
        changed()
    }

    fun copySel(cut: Boolean = false) {
        val s = activeSel ?: run { toast("Спершу виділи тайли"); return }
        clip = TileClip.fromTiles(s.w, s.h, readSel(s), fmt.title)
        if (cut) writeTiles(s, List(s.w * s.h) { IntArray(64) })
        toast((if (cut) "Вирізано" else "Скопійовано") + " ${s.w}×${s.h} тайлів. Натисни «Вставити» і торкнись місця")
    }

    fun clearSel() {
        val s = activeSel ?: return
        writeTiles(s, List(s.w * s.h) { IntArray(64) { color } })
    }

    fun pasteAt(tx: Int, ty: Int) {
        val c = clip ?: run { toast("Буфер порожній"); return }
        val x = tx.coerceIn(0, maxOf(0, cols - 1))
        val w = minOf(c.w, cols - x)
        val s = TileSel(offset + (ty * cols + x) * fmt.bytesPerTile, w, c.h, cols)
        val existing = readSel(s)
        val tiles = (0 until c.h).flatMap { j ->
            (0 until w).map { i ->
                IntArray(64) { k ->
                    val px = i * 8 + k % 8; val py = j * 8 + k / 8
                    val inside = px < c.pw && py < c.ph && (c.mask == null || c.mask[py * c.pw + px])
                    if (inside) c.px[py * c.pw + px] else existing[j * w + i][k]
                }
            }
        }
        writeTiles(s, tiles)
        sel = s; pasteMode = false
        toast(if (w < c.w) "Вставлено, але обрізано справа: не влізло в ряд" else "Вставлено ${c.w}×${c.h} тайлів")
    }

    /** Дзеркалить виділення: міняє тайли місцями і віддзеркалює пікселі в них. */
    fun flipSel(horizontal: Boolean) {
        val s = activeSel ?: return
        val src = readSel(s)
        val out = ArrayList<IntArray>()
        for (j in 0 until s.h) for (i in 0 until s.w) {
            val t = if (horizontal) src[j * s.w + (s.w - 1 - i)] else src[(s.h - 1 - j) * s.w + i]
            out.add(IntArray(64) { k ->
                val x = k % 8; val y = k / 8
                if (horizontal) t[y * 8 + 7 - x] else t[(7 - y) * 8 + x]
            })
        }
        writeTiles(s, out)
    }

    fun editSel() {
        val s = activeSel ?: return
        if (s.w > 8 || s.h > 8) { toast("Для редактора виділи не більше 8×8 тайлів"); return }
        val rel = (s.origin - offset) / fmt.bytesPerTile
        val ty = Math.floorDiv(rel, cols); val tx = Math.floorMod(rel, cols)
        editor = EditorTarget(offset, tx, ty, cols, s.w, s.h)
    }

    /** Картинка з виділення (або з буфера), для збереження в PNG. */
    fun selBitmap(): Bitmap? {
        val s = activeSel
        val tiles: List<IntArray>; val w: Int; val h: Int
        if (s != null) { tiles = readSel(s); w = s.w; h = s.h }
        else { val c = clip ?: return null; tiles = c.tiles; w = c.w; h = c.h }
        val pw = w * 8; val px = IntArray(pw * h * 8); val pb = palBase
        for (j in 0 until h) for (i in 0 until w) for (k in 0 until 64)
            px[(j * 8 + k / 8) * pw + i * 8 + k % 8] = pal[(pb + tiles[j * w + i][k]) and 0xFF]
        return Bitmap.createBitmap(pw, h * 8, Bitmap.Config.ARGB_8888).apply { setPixels(px, 0, pw, 0, 0, pw, h * 8) }
    }

    // ================= Чернетка =================

    fun draftChanged() { draftRev++ }

    // ---------- плаваюча вставка ----------

    fun draftPasteFloat(px: Int, py: Int) {
        val c = clip ?: run { toast("Буфер порожній: скопіюй тайли з ROM або з чернетки"); return }
        commitFloat()
        draft.snapshot()
        val f = FloatPiece(0, 0, c, draft.px.copyOf())
        f.x = clampFloatX(f, if (c.tileAligned) Math.floorDiv(px, 8) * 8 else px)
        f.y = clampFloatY(f, if (c.tileAligned) Math.floorDiv(py, 8) * 8 else py)
        draftFloat = f
        applyFloat(f)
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

    /** Закріплює плаваючий шматок на полотні. */
    fun commitFloat() { draftFloat = null }

    fun draftUndo() { commitFloat(); if (draft.undo()) { clampDraftSel(); draftChanged() } else toast("Нічого скасовувати") }
    fun draftRedo() { commitFloat(); if (draft.redo()) { clampDraftSel(); draftChanged() } else toast("Нічого повторювати") }

    private fun clampDraftSel() {
        val s = draftSel ?: return
        if (s.x + s.w > draft.pw || s.y + s.h > draft.ph) draftSel = null
    }

    /** Викликається на початку жесту виділення: запам'ятовує, до чого додавати. */
    fun selGestureStart() {
        commitFloat()
        selBase = if (draftSelAdd) draftSel else null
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

    private fun setSel(n: DraftSel) { draftSel = selBase?.let { union(it, n) } ?: n }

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
        val s = draftSel ?: run { toast("Спершу виділи"); return }
        clip = TileClip(s.w, s.h, draft.region(s.x, s.y, s.w, s.h), "Чернетка", s.tileAligned, s.mask?.copyOf())
        if (cut) { draft.snapshot(); draft.fillRegion(s.x, s.y, s.w, s.h, 0, s.mask); draftChanged() }
        toast((if (cut) "Вирізано" else "Скопійовано") + " ${s.w}×${s.h} пікс. Вставити можна тут або на вкладці «Тайли»")
    }

    /** Вставка: шматки, вирізані по тайлах, стають по сітці тайлів; інші — точно в піксель. */
    fun draftPaste(px: Int, py: Int) {
        commitFloat()
        val c = clip ?: run { toast("Буфер порожній: скопіюй тайли з ROM або з чернетки"); return }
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
        draft.snapshot(); draft.fillRegion(s.x, s.y, s.w, s.h, color, s.mask); draftChanged()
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

    fun draftClear() { commitFloat(); draft.snapshot(); draft.clear(); draftSel = null; draftChanged() }

    fun draftBitmap(): Bitmap {
        val pb = palBase; val p = pal
        val out = IntArray(draft.px.size) { p[(pb + draft.px[it]) and 0xFF] }
        return Bitmap.createBitmap(draft.pw, draft.ph, Bitmap.Config.ARGB_8888).apply { setPixels(out, 0, draft.pw, 0, 0, draft.pw, draft.ph) }
    }

    fun draftImportPng(uri: Uri) {
        val p = pal; val base = palBase; val n = minOf(fmt.colors, 256)
        task("Імпортую картинку…") {
            val bmp = ctx.contentResolver.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it) }
                ?: throw IllegalStateException("Не вдалося прочитати картинку")
            val tw = ((bmp.width + 7) / 8).coerceIn(1, 256); val th = ((bmp.height + 7) / 8).coerceIn(1, 256)
            val src = IntArray(bmp.width * bmp.height)
            bmp.getPixels(src, 0, bmp.width, 0, 0, bmp.width, bmp.height)
            val pw = tw * 8
            val data = IntArray(pw * th * 8)
            for (y in 0 until minOf(bmp.height, th * 8)) for (x in 0 until minOf(bmp.width, pw))
                data[y * pw + x] = TileRender.nearest(src[y * bmp.width + x], p, base, n)
            ui {
                commitFloat(); draft.snapshot(); draft.setPixels(tw, th, data)
                draftSel = null; draftScale = 0f; draftChanged()
                toast("Картинку ${bmp.width}×${bmp.height} завантажено в чернетку (${tw}×${th} тайлів)")
            }
        }
    }

    // ================= Палітра =================

    fun selectSwatch(i: Int) {
        if (fmt.bpp >= 8) { color = i; return }
        palRow = i / fmt.colors
        color = i % fmt.colors
    }

    fun setPalColor(i: Int, c: Int) {
        pal = pal.copyOf().also { it[i and 0xFF] = c }
        palIsDefault = false
    }

    fun grayPalette() { pal = Pal.gray(fmt.bpp); palIsDefault = true }

    fun loadPalette(colors: IntArray, at: Int) {
        val p = pal.copyOf()
        for (i in colors.indices) if (at + i < 256) p[at + i] = colors[i]
        pal = p; palIsDefault = false
    }

    fun loadPalFromBuf(off: Int, count: Int, type: PalType, at: Int) {
        val b = buf ?: return
        loadPalette(Pal.decode(b, off, count, type), at)
        toast("Завантажено $count кольорів з 0x${hex(off)}")
    }

    fun writePalToBuf(off: Int, from: Int, count: Int, type: PalType) {
        val cols = IntArray(count) { pal[(from + it) and 0xFF] }
        if (write(off, Pal.encode(cols, type))) toast("Записано $count кольорів у 0x${hex(off)}")
    }

    // ================= Файли =================

    private fun queryName(uri: Uri): String {
        try {
            ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0)?.let { return it }
            }
        } catch (_: Exception) {}
        return uri.lastPathSegment?.substringAfterLast('/') ?: "rom.bin"
    }

    private fun mapRom(): Rom {
        RandomAccessFile(romFile, "r").use { f ->
            val len = f.length()
            if (len == 0L) throw IllegalStateException("Файл порожній")
            if (len > Int.MAX_VALUE) throw IllegalStateException("Файл більший за 2 ГБ")
            return Rom(f.channel.map(FileChannel.MapMode.READ_ONLY, 0, len))
        }
    }

    fun openRom(uri: Uri) = task("Відкриваю ROM…") {
        val cr = ctx.contentResolver
        try {
            cr.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        } catch (_: Exception) {
            try { cr.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) {}
        }
        val name = queryName(uri)
        val tmp = File(ctx.filesDir, "rom.tmp")
        cr.openInputStream(uri)!!.use { inp -> tmp.outputStream().use { inp.copyTo(it, 1 shl 16) } }
        romFile.delete(); tmp.renameTo(romFile); overlayFile.delete()
        val r = mapRom()
        val inf = RomInfo.detect(r, name)
        ui {
            lz = null; editor = null
            rom = r; romName = name; romUri = uri; info = inf
            romHistory.clear()
            fmtId = inf.formatId; pal = Pal.gray(fmt.bpp); palIsDefault = true
            palRow = 0; color = 1; offset = 0; cursor = 0; ptrMode = inf.ptrMode
            ptrHits = emptyList(); compHits = emptyList()
            ndsFiles = null; narc = null; tmImage = null
            sel = null; pasteMode = false; selMode = false
            bookmarks.clear()
            tab = Tab.TILES
            changed(); savePrefs()
            toast("${inf.system}: ${inf.title}")
        }
    }

    val canSaveInPlace: Boolean get() = romUri != null

    fun saveRom(uri: Uri? = romUri) {
        val r = rom ?: return
        if (uri == null) { toast("Обери, куди зберегти"); return }
        if (lz != null && lz!!.history.canUndo) toast("Увага: розпаковані дані ще не запаковані назад у ROM")
        task("Зберігаю ROM…") {
            ctx.contentResolver.openOutputStream(uri, "wt")!!.buffered(1 shl 16).use { r.writeAll(it) }
            ui { toast("Збережено: ${queryName(uri)}") }
        }
    }

    fun saveBytes(uri: Uri, data: ByteArray, what: String) = task("Зберігаю…") {
        ctx.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(data) }
        ui { toast("$what збережено") }
    }

    fun readUri(uri: Uri, max: Int = 64 shl 20): ByteArray {
        ctx.contentResolver.openInputStream(uri)!!.use { s ->
            val d = s.readBytes()
            if (d.size > max) throw IllegalStateException("Файл завеликий")
            return d
        }
    }

    fun openPaletteFile(uri: Uri) = task("Читаю палітру…") {
        val c = Pal.parseFile(readUri(uri, 1 shl 20)) ?: throw IllegalStateException("Невідомий формат палітри")
        ui { loadPalette(c, if (c.size <= fmt.colors) palBase else 0); toast("Палітра: ${c.size} кольорів") }
    }

    fun applyPatch(uri: Uri) {
        val r = rom ?: return
        task("Накладаю патч…") {
            val p = readUri(uri)
            val n = Patch.apply(r, p)
            ui { romHistory.clear(); changed(); toast("Патч накладено, змінено $n байтів. Не забудь зберегти ROM") }
        }
    }

    fun createPatch(uri: Uri, bps: Boolean) {
        val r = rom ?: return
        task("Створюю патч…") {
            val p = if (bps) Patch.createBps(r) else Patch.createIps(r)
            ctx.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(p) }
            ui { toast("Патч збережено (${p.size} байтів)") }
        }
    }

    fun revertAll() {
        rom?.revertAll(); romHistory.clear(); lz = null; changed(); toast("Усі зміни скасовано")
    }

    // ================= Стиснення =================

    fun openLz(off: Int) {
        val r = rom ?: return
        val src: Buf = lz?.buf ?: r
        if (lz != null) { toast("Спершу повернись до ROM"); return }
        task("Розпаковую…") {
            val d = Compression.decompress(src, off)
            val mb = MemBuf(d.data)
            val inner = Nds.identify(mb, 0)
            ui {
                romOffsetSaved = offset
                lz = LzView(mb, off, d.compSize, d.type)
                sel = null; pasteMode = false
                offset = 0; cursor = 0
                when (inner) {
                    is Nitro.Graphics -> { setFormat(if (inner.bpp == 8) "8gba" else "4gba"); offset = inner.dataOff }
                    is Nitro.Palette -> loadPalette(Pal.decode(mb, inner.dataOff, inner.count, PalType.BGR555), 0)
                    else -> {}
                }
                tab = Tab.TILES
                changed()
                toast("Розпаковано ${d.data.size} байтів (${d.type.title})")
            }
        }
    }

    fun closeLz(force: Boolean = false) {
        val v = lz ?: return
        if (!force && v.history.canUndo) {
            confirm = Confirm("Вийти без запису?", "Зміни в розпакованих даних ще не записані в ROM. Вийти і втратити їх?", "Вийти") { closeLz(true) }
            return
        }
        lz = null; offset = romOffsetSaved; sel = null; pasteMode = false; changed()
    }

    fun packLz() {
        val v = lz ?: return
        val r = rom ?: return
        task("Стискаю…") {
            val c = Compression.compress(v.buf.data, v.type)
            ui {
                if (c.size <= v.compSize) {
                    val old = r.read(v.off, c.size)
                    r.write(v.off, c); romHistory.record(v.off, old, c)
                    v.history.clear(); changed()
                    toast("Записано на старе місце: ${c.size} із ${v.compSize} байтів")
                } else {
                    confirm = Confirm(
                        "Не влазить на старе місце",
                        "Нові стиснуті дані займають ${c.size} байтів, а на старому місці є лише ${v.compSize}.\n\n" +
                            "Можна дописати їх у кінець ROM і замінити всі вказівники (${ptrMode.title}) зі старої адреси 0x${hex(v.off)} на нову.",
                        "Дописати в кінець",
                    ) { appendLz(c) }
                }
            }
        }
    }

    private fun appendLz(c: ByteArray) {
        val v = lz ?: return
        val r = rom ?: return
        task("Дописую і шукаю вказівники…") {
            val newOff = r.append(c, 4)
            val mode = ptrMode
            val ptrs = Search.pointers(r, v.off, mode, 1000)
            val nv = mode.value(newOff)
            val bytes = ByteArray(mode.bytes) { ((nv shr (8 * it)) and 255).toByte() }
            ui {
                for (p in ptrs) { val old = r.read(p, bytes.size); r.write(p, bytes); romHistory.record(p, old, bytes) }
                lz = LzView(v.buf, newOff, c.size, v.type)
                changed()
                toast("Дописано в 0x${hex(newOff)}. Оновлено вказівників: ${ptrs.size}" +
                    if (ptrs.isEmpty()) ". Вказівник доведеться змінити вручну!" else "")
            }
        }
    }

    fun scanCompressed(types: Set<CompType>, align: Int) {
        val b = rom ?: return
        task("Шукаю стиснуті блоки…") {
            val r = Search.compressed(b, types, align, progress = { progress = it }, stop = stopped)
            ui { compHits = r; toast("Знайдено блоків: ${r.size}") }
        }
    }

    // ================= Вказівники =================

    fun findPointers(target: Int) {
        val b = buf ?: return
        val mode = ptrMode
        task("Шукаю вказівники…") {
            val r = Search.pointers(b, target, mode, 500, stopped)
            ui { ptrHits = r; toast(if (r.isEmpty()) "Вказівників на 0x${hex(target)} не знайдено" else "Знайдено: ${r.size}") }
        }
    }

    // ================= NDS =================

    fun loadNdsFiles() {
        val b = rom ?: return
        task("Читаю файли NDS…") {
            val f = Nds.files(b)
            ui { ndsFiles = f; toast("Файлів: ${f.size}") }
        }
    }

    fun openRomFile(f: RomFile) {
        val b = rom ?: return
        if (lz != null) closeLz(true)
        when (val n = Nds.identify(b, f.start)) {
            is Nitro.Graphics -> {
                setFormat(if (n.bpp == 8) "8gba" else "4gba")
                if (n.widthTiles in 1..64) cols = n.widthTiles
                goto(n.dataOff); cursor = n.dataOff; tab = Tab.TILES
                toast("Графіка ${f.path}: ${n.bpp}bpp")
            }
            is Nitro.Palette -> {
                loadPalette(Pal.decode(b, n.dataOff, n.count, PalType.BGR555), 0)
                toast("Палітру ${f.path} завантажено (${n.count} кольорів)")
            }
            is Nitro.Screen -> {
                tmMap = hex(n.dataOff); tmW = (n.widthPx / 8).toString(); tmH = (n.heightPx / 8).toString()
                tmKind = Tilemap.Kind.GBA16; cursor = n.dataOff
                toast("Мапу ${f.path} підставлено в розділ «Тайлмапа». Вкажи там адресу тайлів")
            }
            is Nitro.Archive -> { narc = f to n.files; toast("Архів ${f.path}: ${n.files.size} файлів") }
            is Nitro.Compressed -> openLz(f.start)
            Nitro.Unknown -> { goto(f.start); cursor = f.start; toast("${f.path}: 0x${hex(f.start)}, ${f.size} байтів") }
        }
    }

    // ================= Картинки =================

    fun renderPage(): Bitmap? {
        val b = buf ?: return null
        val px = TileRender.render(b, offset, fmt, cols, viewRows, pal, palRow)
        val w = cols * 8; val h = viewRows * 8
        return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { setPixels(px, 0, w, 0, 0, w, h) }
    }

    fun exportPng(uri: Uri, bmp: Bitmap?) {
        val b = bmp ?: renderPage() ?: return
        task("Зберігаю PNG…") {
            ctx.contentResolver.openOutputStream(uri, "wt")!!.use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
            ui { toast("PNG збережено (${b.width}×${b.height})") }
        }
    }

    fun importPng(uri: Uri) {
        val b = buf ?: return
        val f = fmt; val p = pal; val base = palBase; val n = minOf(f.colors, 256); val at = offset
        task("Імпортую картинку…") {
            val bmp = ctx.contentResolver.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it) }
                ?: throw IllegalStateException("Не вдалося прочитати картинку")
            val tw = bmp.width / 8; val th = bmp.height / 8
            if (tw == 0 || th == 0) throw IllegalStateException("Картинка менша за 8×8")
            val px = IntArray(bmp.width * bmp.height)
            bmp.getPixels(px, 0, bmp.width, 0, 0, bmp.width, bmp.height)
            val out = ByteArray(tw * th * f.bytesPerTile)
            for (ty in 0 until th) for (tx in 0 until tw) {
                val t = ty * tw + tx
                for (y in 0 until 8) for (x in 0 until 8) {
                    val c = px[(ty * 8 + y) * bmp.width + tx * 8 + x]
                    f.set(out, t * f.bytesPerTile, x, y, TileRender.nearest(c, p, base, n))
                }
            }
            ui {
                if (write(at, out)) toast("Імпортовано ${tw * th} тайлів у 0x${hex(at)}. Порядок тайлів: рядками зліва направо")
            }
        }
    }

    fun renderTilemap() {
        val b = buf ?: return
        val mo = parseHex(tmMap); val to = parseHex(tmTiles)
        val w = tmW.toIntOrNull(); val h = tmH.toIntOrNull()
        if (mo == null || to == null || w == null || h == null || w !in 1..256 || h !in 1..256) {
            toast("Перевір адреси й розміри"); return
        }
        val px = Tilemap.render(b, mo, w, h, tmKind, b, to, fmt, pal, palRow)
        tmImage = Bitmap.createBitmap(w * 8, h * 8, Bitmap.Config.ARGB_8888).apply { setPixels(px, 0, w * 8, 0, 0, w * 8, h * 8) }
    }

    // ================= Закладки =================

    fun addBookmark(name: String) {
        bookmarks.add(Bookmark(name.ifBlank { "0x${hex(offset)}" }, offset)); savePrefs()
    }

    fun removeBookmark(b: Bookmark) { bookmarks.remove(b); savePrefs() }

    // ================= Збереження сесії =================

    fun savePrefs() {
        prefs.edit()
            .putString("name", romName)
            .putString("uri", romUri?.toString())
            .putString("fmt", fmtId)
            .putInt("cols", cols).putInt("block", block).putBoolean("grid", grid)
            .putInt("offset", if (lz != null) romOffsetSaved else offset)
            .putInt("cursor", cursor).putInt("palRow", palRow).putInt("color", color)
            .putString("pal", pal.joinToString(",") { Integer.toHexString(it) })
            .putBoolean("palDefault", palIsDefault)
            .putString("ptr", ptrMode.name)
            .putString("bookmarks", bookmarks.joinToString("\n") { "${it.off}|${it.name.replace("\n", " ")}" })
            .apply()
    }

    /** Викликається, коли програма йде у фон: зберігаємо зміни, щоб нічого не втратити. */
    fun persist() {
        savePrefs()
        try { DataOutputStream(draftFile.outputStream().buffered()).use { draft.save(it) } } catch (_: Exception) {}
        val r = rom ?: return
        try {
            val tmp = File(ctx.filesDir, "overlay.tmp")
            DataOutputStream(tmp.outputStream().buffered()).use { r.saveOverlay(it) }
            overlayFile.delete(); tmp.renameTo(overlayFile)
        } catch (_: Exception) {}
    }

    private fun restore() {
        try {
            if (draftFile.exists()) DataInputStream(draftFile.inputStream().buffered()).use { draft.load(it) }
        } catch (_: Exception) {}
        try {
            cols = prefs.getInt("cols", 16); block = prefs.getInt("block", 1); grid = prefs.getBoolean("grid", false)
            if (!romFile.exists()) return
            val r = mapRom()
            if (overlayFile.exists()) DataInputStream(overlayFile.inputStream().buffered()).use { r.loadOverlay(it) }
            romName = prefs.getString("name", "rom.bin") ?: "rom.bin"
            romUri = prefs.getString("uri", null)?.let { Uri.parse(it) }
            rom = r
            info = RomInfo.detect(r, romName)
            fmtId = prefs.getString("fmt", "4gba") ?: "4gba"
            palIsDefault = prefs.getBoolean("palDefault", true)
            pal = prefs.getString("pal", null)?.split(",")?.mapNotNull { it.toLongOrNull(16)?.toInt() }
                ?.takeIf { it.size == 256 }?.toIntArray() ?: Pal.gray(fmt.bpp)
            palRow = prefs.getInt("palRow", 0); color = prefs.getInt("color", 1)
            offset = prefs.getInt("offset", 0).coerceIn(0, r.size - 1)
            cursor = prefs.getInt("cursor", 0).coerceIn(0, r.size - 1)
            ptrMode = PtrMode.entries.firstOrNull { it.name == prefs.getString("ptr", "") } ?: info!!.ptrMode
            prefs.getString("bookmarks", "")?.lines()?.forEach { l ->
                val i = l.indexOf('|')
                if (i > 0) l.substring(0, i).toIntOrNull()?.let { bookmarks.add(Bookmark(l.substring(i + 1), it)) }
            }
        } catch (e: Exception) {
            rom = null
            message = "Не вдалося відновити минулий ROM: ${e.message}"
        }
    }
}
