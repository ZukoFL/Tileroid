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

enum class Tab(val title: String, val icon: Int) {
    TILES("Тайли", R.drawable.ic_tab_tiles),
    DRAFT("Чернетка", R.drawable.ic_tab_draft),
    PAL("Палітра", R.drawable.ic_tab_pal),
    TOOLS("Інше", R.drawable.ic_more),
}

enum class Tool(val title: String) { PEN("Олівець"), FILL("Заливка"), PICK("Піпетка") }

enum class DraftTool(val title: String, val icon: Int) {
    HAND("Рука", R.drawable.ic_tool_hand),
    SELECT("Виділення", R.drawable.ic_tool_sel_tiles),
    PEN("Олівець", R.drawable.ic_tool_pen),
    ERASER("Гумка", R.drawable.ic_tool_eraser),
    FILL("Заливка", R.drawable.ic_tool_fill),
    PICK("Піпетка", R.drawable.ic_tool_pick),
    SHAPE("Фігури", R.drawable.ic_tool_shapes),
    REPLACE("Заміна кольору", R.drawable.ic_tool_replace),
}

/** Фігура для інструмента «Фігури». */
enum class ShapeMode(val title: String, val hint: String, val icon: Int) {
    LINE("Лінія", "пряма між двома точками", R.drawable.ic_shape_line),
    RECT("Прямокутник", "лише контур", R.drawable.ic_shape_rect),
    RECT_FILL("Прямокутник", "заповнений", R.drawable.ic_shape_rect_fill),
    ELLIPSE("Коло / овал", "лише контур", R.drawable.ic_shape_ellipse),
    ELLIPSE_FILL("Коло / овал", "заповнене", R.drawable.ic_shape_ellipse_fill),
}

/** Спосіб вставки в чернетці. */
enum class PasteMode(val title: String, val hint: String, val icon: Int) {
    SIMPLE("Просто вставити", "торкнись місця — і готово", R.drawable.ic_tool_paste),
    MOVE("Вставити й рухати", "тягни шматок; виділи інше місце — узяти його; ✓ — готово", R.drawable.ic_tool_paste_move),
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

/**
 * Виділені тайли: origin — адреса лівого верхнього тайла рамки w×h;
 * mask (w×h) — які тайли рамки вибрані (null — усі), для додавання й віднімання виділення.
 */
data class TileSel(val origin: Int, val w: Int, val h: Int, val cols: Int, val mask: BooleanArray? = null) {
    fun has(i: Int, j: Int): Boolean = mask?.get(j * w + i) ?: true
    val count: Int get() = mask?.count { it } ?: (w * h)
}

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

/** Захищений від змін діапазон ROM: байти від start до end включно. */
data class Protect(val name: String, val start: Int, val end: Int, val on: Boolean = true)

/** Збережена чернетка в нотатнику. */
data class Note(val id: Long, val name: String, val w: Int, val h: Int)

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
    /** Масштаб сітки тайлів (1 — тайли на всю ширину) і зсув вигляду вбік у пікселях екрана. */
    var tileZoom by mutableFloatStateOf(1f)
    var tilePanX by mutableFloatStateOf(0f)
    var grid by mutableStateOf(false)

    // ---------- палітра і малювання ----------
    var pal by mutableStateOf(Pal.gray(4)); private set
    private var palIsDefault = true
    var palRow by mutableIntStateOf(0)
    var color by mutableIntStateOf(1)
    var tool by mutableStateOf(Tool.PEN)
    var editor by mutableStateOf<EditorTarget?>(null); private set
    val palBase: Int get() = TileRender.palBase(fmt, palRow)

    // ---------- різне ----------
    var message by mutableStateOf<String?>(null)
    var confirm by mutableStateOf<Confirm?>(null)
    var busy by mutableStateOf<String?>(null); private set
    var progress by mutableFloatStateOf(-1f)
    @Volatile private var stopFlag = false
    var ptrMode by mutableStateOf(PtrMode.GBA)
    val bookmarks = mutableStateListOf<Bookmark>()
    val protects = mutableStateListOf<Protect>()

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

    // ---------- полотна: чернетка і редактор тайлів ----------
    val draftModel = CanvasModel(this, Draft(32, 32), "Чернетка")
    private val draftFile get() = File(ctx.filesDir, "draft.bin")
    var editorModel by mutableStateOf<CanvasModel?>(null); private set

    // ---------- картинка (не тайлами) ----------
    var bitmap by mutableStateOf<BitmapSpec?>(null); private set
    var bitmapModel by mutableStateOf<CanvasModel?>(null); private set
    private var bitmapOld: ByteArray? = null
    private var bitmapPrevFmt: String? = null
    private var bitmapProtWarned = false

    // ---------- редактор шрифту ----------
    var font by mutableStateOf<FontSpec?>(null); private set
    var fontModel by mutableStateOf<CanvasModel?>(null); private set
    /** Скільки символів у ряду на полотні шрифту. */
    var fontCols by mutableIntStateOf(16)
    /** Вибраний символ (останній, якого торкався палець). */
    var fontGlyph by mutableIntStateOf(0)
    /** Лічильник змін ширин — щоб екран перемальовувався. */
    var fontRev by mutableIntStateOf(0); private set
    private var fontOld: ByteArray? = null
    private var fontProtWarned = false
    // спільні налаштування інструментів (однакові для чернетки й редактора)
    private var toolState by mutableStateOf(DraftTool.HAND)
    /** Попередній інструмент — для подвійного дотику до круглої кнопки. */
    var prevTool = DraftTool.PEN
    var draftTool: DraftTool
        get() = toolState
        set(v) { if (v != toolState) { prevTool = toolState; toolState = v } }
    var draftShape by mutableStateOf(ShapeMode.LINE)
    /** Розмір пензля (1–3 пікселі) для олівця, гумки й контурів фігур. */
    var brushSize by mutableIntStateOf(1)
    /** Дзеркальне малювання: 0 вимк, 1 ліво↔право, 2 верх↕низ, 3 обидва. */
    var mirror by mutableIntStateOf(0)
    /** Кут круглої кнопки інструментів: 0 праворуч унизу, 1 ліворуч унизу, 2 праворуч угорі, 3 ліворуч угорі. */
    var toolCorner by mutableIntStateOf(0)
    var draftSelMode by mutableStateOf(SelMode.TILES)
    var draftPasteMode by mutableStateOf(PasteMode.SIMPLE)
    /** Режим «додати до виділення»: нове виділення об'єднується з наявним. */
    var draftSelAdd by mutableStateOf(false)
    /** Режим «відняти від виділення»: нове виділення вирізається з наявного. */
    var draftSelSub by mutableStateOf(false)
    /** Крок кнопок ◀ ▶ на вкладці «Тайли»: 0 байт, 1 тайл, 2 ряд, 3 сторінка. */
    var stepIdx by mutableIntStateOf(2)
    var draftGrid by mutableStateOf(true)

    /** Нотатник: збережені чернетки (файли в пам'яті програми). */
    val notes = mutableStateListOf<Note>()
    private val notesDir get() = File(ctx.filesDir, "notebook").apply { mkdirs() }

    init { restore(); loadNotes() }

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
        startEditor(EditorTarget(offset, x, y, cols, bl, bl))
    }

    // ================= Запис і скасування =================

    // ---------- захист від змін ----------

    /** Чи захищений байт ROM за адресою a (захист діє лише на сам ROM, не на розпаковані дані). */
    fun isProtected(a: Int): Boolean {
        if (lz != null) return false
        for (p in protects) if (p.on && a >= p.start && a <= p.end) return true
        return false
    }

    /** Чи зачіпає захист байти [a, a+len). */
    fun overlapsProtect(a: Int, len: Int): Boolean {
        if (lz != null) return false
        val e = a + len - 1
        for (p in protects) if (p.on && a <= p.end && e >= p.start) return true
        return false
    }

    /**
     * Повертає в nw (з позиції o, довжиною len) старі значення захищених байтів (адреса в ROM = a).
     * Результат — чи довелося щось пропустити.
     */
    private fun guard(a: Int, nw: ByteArray, o: Int, len: Int, old: ByteArray, oldO: Int): Boolean {
        if (!overlapsProtect(a, len)) return false
        var hit = false
        for (k in 0 until len) if (isProtected(a + k) && nw[o + k] != old[oldO + k]) { nw[o + k] = old[oldO + k]; hit = true }
        return hit
    }

    private fun protectToast(n: Int, what: String) {
        if (n > 0) toast("Захищена зона: пропущено $n $what")
    }

    fun write(off: Int, data: ByteArray): Boolean {
        val b = buf ?: return false
        if (off < 0 || off >= b.size) { toast("Зміщення поза файлом"); return false }
        val len = minOf(data.size, b.size - off)
        val nw = data.copyOf(len)
        val old = b.read(off, len)
        if (guard(off, nw, 0, len, old, 0)) {
            protectToast(nw.indices.count { isProtected(off + it) }, "байтів")
            if (nw.contentEquals(old)) return false
        }
        b.write(off, nw)
        history.record(off, old, nw)
        changed()
        if (len < data.size) toast("Записано лише $len із ${data.size} байтів (кінець файлу)")
        return true
    }

    fun undo() { if (history.undo(buf ?: return) == null) toast("Нічого скасовувати") else changed() }
    fun redo() { if (history.redo(buf ?: return) == null) toast("Нічого повторювати") else changed() }

    // ================= Редактор тайлів =================

    private var editStart = 0
    private var editProtWarned = false
    private var editOld: ByteArray? = null

    /** Відкриває блок тайлів на полотні з інструментами (як у чернетці). */
    fun startEditor(t: EditorTarget) {
        closeEditor()
        val b = buf ?: return
        val px = readBlock(t)
        val d = Draft(t.bw, t.bh)
        d.setPixels(t.bw, t.bh, IntArray(px.size) { maxOf(0, px[it]) })
        val r = span(t)
        editStart = r.first
        editOld = b.read(r.first, r.count())
        editProtWarned = false
        editor = t
        editorModel = CanvasModel(this, d, "Редактор") { writeEditorBack() }
    }

    /** Записує пікселі полотна редактора в тайли ROM (без запису в історію — вона одна на весь сеанс). */
    private fun writeEditorBack() {
        val t = editor ?: return
        val m = editorModel ?: return
        val b = buf ?: return
        val f = fmt; val bpt = f.bytesPerTile; val mask = f.colors - 1
        val d = m.draft
        var skipped = 0
        for (j in 0 until t.bh) for (i in 0 until t.bw) {
            val off = tileOff(t, i, j)
            if (off < 0 || off + bpt > b.size) continue
            // починаємо зі старих байтів: у деяких форматах (Mode 7) не всі байти тайла — пікселі
            val bytes = b.read(off, bpt)
            for (k in 0 until 64) f.set(bytes, 0, k % 8, k / 8, d[i * 8 + k % 8, j * 8 + k / 8] and mask)
            if (overlapsProtect(off, bpt)) {
                if (guard(off, bytes, 0, bpt, b.read(off, bpt), 0)) skipped++
            }
            b.write(off, bytes)
        }
        if (skipped > 0 && !editProtWarned) {
            editProtWarned = true
            toast("Частина блоку в захищеній зоні — ці тайли в ROM не зміняться")
        }
        rev++
    }

    /** Закриває редактор: усі зміни сеансу стають одним кроком «Скасувати» для ROM. */
    fun closeEditor() {
        val old = editOld
        val b = buf
        if (editor != null && old != null && b != null) {
            editorModel?.commitFloat()
            writeEditorBack()
            history.record(editStart, old, b.read(editStart, old.size))
        }
        editOld = null
        editor = null
        editorModel = null
        changed()
    }

    // ================= Картинка (рядок за рядком) =================

    fun startBitmap(spec0: BitmapSpec) {
        closeEditor(); closeFont(); closeBitmap()
        val b = buf ?: return
        if (spec0.base < 0 || spec0.base >= b.size) { toast("Адреса поза файлом"); return }
        val w = spec0.w.coerceIn(1, 1024)
        var h = spec0.h.coerceIn(1, 1024)
        val rowBytes = (w * spec0.kind.bits + 7) / 8
        h = minOf(h, (b.size - spec0.base) / maxOf(1, rowBytes))
        if (h < 1) { toast("Замало даних для картинки"); return }
        val spec = spec0.copy(w = w, h = h)
        val old = b.read(spec.base, spec.bytes)
        val src = BitmapCodec.decode(old, spec)
        // полотно — кратне 8, зайве поза картинкою не записується
        val tw = (w + 7) / 8; val th = (h + 7) / 8
        val pw = tw * 8
        val px = IntArray(pw * th * 8)
        for (y in 0 until h) for (x in 0 until w) px[y * pw + x] = src[y * w + x]
        val d = Draft(tw, th); d.setPixels(tw, th, px)
        bitmapOld = old
        bitmapProtWarned = false
        // смужка кольорів і палітра мають відповідати картинці
        bitmapPrevFmt = fmtId
        fmtId = if (spec.kind == BmpKind.I4) "4gba" else "8gba"
        if (color == 0) color = 1
        bitmap = spec
        val m = CanvasModel(this, d, "Картинка") { bitmapWriteBack() }
        m.tileGrid = false
        if (spec.kind.direct) {
            m.colorFn = { BitmapCodec.bgrToArgb(it) }
            m.drawMap = { i -> BitmapCodec.argbToBgr(pal[i and 0xFF]) }
            m.pickMap = { v ->
                val c = BitmapCodec.bgrToArgb(v)
                TileRender.nearest(c, pal, 0, 256)
            }
        }
        bitmapModel = m
        prefs.edit().putInt("bmpBase", spec.base).putInt("bmpW", spec.w).putInt("bmpH", spec0.h)
            .putString("bmpKind", spec.kind.name).apply()
    }

    fun lastBitmapSpec() = BitmapSpec(
        prefs.getInt("bmpBase", cursor), prefs.getInt("bmpW", 64), prefs.getInt("bmpH", 64),
        BmpKind.entries.firstOrNull { it.name == prefs.getString("bmpKind", "") } ?: BmpKind.A3I5,
    )

    private fun bitmapWriteBack() {
        val s = bitmap ?: return
        val m = bitmapModel ?: return
        val b = buf ?: return
        val d = m.draft
        val px = IntArray(s.w * s.h) { i -> maxOf(0, d[i % s.w, i / s.w]) }
        val old = b.read(s.base, s.bytes)
        val nw = BitmapCodec.encode(px, old, s)
        if (nw.contentEquals(old)) return
        if (guard(s.base, nw, 0, nw.size, old, 0) && !bitmapProtWarned) {
            bitmapProtWarned = true
            toast("Частина картинки в захищеній зоні — там нічого не змінилось")
        }
        b.write(s.base, nw)
        rev++
    }

    fun closeBitmap() {
        val s = bitmap; val old = bitmapOld; val b = buf
        if (s != null && old != null && b != null) {
            bitmapModel?.commitFloat()
            bitmapWriteBack()
            val nw = b.read(s.base, old.size)
            if (!nw.contentEquals(old)) history.record(s.base, old, nw)
        }
        bitmapPrevFmt?.let { fmtId = it }
        bitmapPrevFmt = null
        bitmapOld = null
        bitmap = null
        bitmapModel = null
        changed()
    }

    // ================= Редактор шрифту =================

    /** Відкриває символи шрифту на полотні з інструментами. */
    fun startFont(spec0: FontSpec, cols: Int) {
        closeEditor(); closeFont()
        val b = buf ?: return
        if (spec0.base < 0 || spec0.base >= b.size) { toast("Адреса поза файлом"); return }
        val maxCount = (b.size - spec0.base) / spec0.glyphBytes
        val spec = spec0.copy(count = spec0.count.coerceIn(1, minOf(maxCount, 2048)))
        val c = cols.coerceIn(1, 64)
        val rows = (spec.count + c - 1) / c
        val pw = c * spec.cellW; val ph = rows * spec.cellH
        val px = IntArray(pw * ph)
        for (i in 0 until spec.count) {
            val g = FontCodec.decode(b.read(spec.glyphOff(i), spec.glyphBytes), spec)
            val ox = (i % c) * spec.cellW; val oy = (i / c) * spec.cellH
            for (y in 0 until spec.cellH) for (x in 0 until spec.cellW) px[(oy + y) * pw + ox + x] = g[y * spec.cellW + x]
        }
        val d = Draft(pw / 8, ph / 8)
        d.setPixels(pw / 8, ph / 8, px)
        fontOld = b.read(spec.base, spec.count * spec.glyphBytes)
        fontCols = c; fontGlyph = 0; fontProtWarned = false
        font = spec
        if (color == 0) color = 1
        val m = CanvasModel(this, d, "Шрифт") { fontWriteBack() }
        m.tileGrid = false
        m.palOverride = IntArray(256) { if (it == 0) 0xFF101418.toInt() else 0xFFFFFFFF.toInt() }
        // повертає true, якщо вибрано іншу літеру (тоді цей дотик не малює)
        m.onTouch = { x, y ->
            var changed = false
            if (x >= 0 && y >= 0) {
                val i = (y / spec.cellH) * c + x / spec.cellW
                if (x < c * spec.cellW && i < spec.count && i != fontGlyph) { fontGlyph = i; changed = true }
            }
            changed
        }
        fontModel = m
        prefs.edit().putInt("fontBase", spec.base).putInt("fontCount", spec.count).putInt("fontW", spec.cellW)
            .putInt("fontH", spec.cellH).putBoolean("fontLe", spec.le).putInt("fontWb", spec.widthByte).putInt("fontCols", c).apply()
    }

    /** Останні налаштування шрифту (щоб діалог пам'ятав їх). */
    fun lastFontSpec(): Pair<FontSpec, Int> = Pair(
        FontSpec(
            prefs.getInt("fontBase", cursor), prefs.getInt("fontCount", 224), prefs.getInt("fontW", 16),
            prefs.getInt("fontH", 16), prefs.getBoolean("fontLe", true), prefs.getInt("fontWb", 4),
        ),
        prefs.getInt("fontCols", 16),
    )

    /** Записує пікселі полотна шрифту назад у ROM (рядок з шириною не чіпає). */
    private fun fontWriteBack() {
        val s = font ?: return
        val m = fontModel ?: return
        val b = buf ?: return
        val d = m.draft; val c = fontCols
        var skipped = 0
        for (i in 0 until s.count) {
            val off = s.glyphOff(i)
            if (off + s.glyphBytes > b.size) break
            val ox = (i % c) * s.cellW; val oy = (i / c) * s.cellH
            val px = IntArray(s.cellW * s.cellH) { k -> d[ox + k % s.cellW, oy + k / s.cellW] }
            val old = b.read(off, s.glyphBytes)
            val nw = FontCodec.encode(px, old, s)
            if (nw.contentEquals(old)) continue
            if (guard(off, nw, 0, nw.size, old, 0)) skipped++
            b.write(off, nw)
        }
        if (skipped > 0 && !fontProtWarned) { fontProtWarned = true; toast("Частина символів у захищеній зоні — вони в ROM не зміняться") }
        rev++
    }

    fun fontWidth(i: Int): Int {
        val s = font ?: return 0
        val b = buf ?: return 0
        if (s.widthByte < 0) return s.cellW
        return b.read(s.glyphOff(i) + s.widthByte, 1)[0].toInt() and 0xFF
    }

    fun setFontWidth(i: Int, w: Int) {
        val s = font ?: return
        val b = buf ?: return
        if (s.widthByte < 0) return
        val a = s.glyphOff(i) + s.widthByte
        if (isProtected(a)) { toast("Цей символ у захищеній зоні"); return }
        b.write(a, byteArrayOf(w.coerceIn(0, 255).toByte()))
        fontRev++; rev++
    }

    /** Закриває редактор шрифту: усі зміни — один крок «Скасувати». */
    fun closeFont() {
        val s = font; val old = fontOld; val b = buf
        if (s != null && old != null && b != null) {
            fontModel?.commitFloat()
            fontWriteBack()
            val nw = b.read(s.base, old.size)
            if (!nw.contentEquals(old)) history.record(s.base, old, nw)
        }
        fontOld = null
        font = null
        fontModel = null
        changed()
    }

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
            val was = d.copyOf()
            for ((x, y, v) in list) f.set(d, 0, x % 8, y % 8, v)
            guard(off, d, 0, bpt, was, 0)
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

    /** Режими виділення на вкладці «Тайли»: додати до наявного / відняти від наявного. */
    var tileSelAdd by mutableStateOf(false)
    var tileSelSub by mutableStateOf(false)
    private var tileSelBase: TileSel? = null

    /** Початок жесту виділення: запам'ятати, до чого додавати чи від чого віднімати. */
    fun tileSelGestureStart() { tileSelBase = if (tileSelAdd || tileSelSub) activeSel else null }

    fun selectRect(ax: Int, ay: Int, bx: Int, by: Int) {
        val x0 = minOf(ax, bx); val x1 = maxOf(ax, bx); val y0 = minOf(ay, by); val y1 = maxOf(ay, by)
        val n = TileSel(offset + (y0 * cols + x0) * fmt.bytesPerTile, x1 - x0 + 1, y1 - y0 + 1, cols)
        val b = tileSelBase
        sel = when {
            b == null -> n
            tileSelSub -> tileCombine(b, n, add = false)
            else -> tileCombine(b, n, add = true) ?: n
        }
    }

    /** Колонка й рядок лівого верхнього тайла виділення відносно поточного вигляду (null — не по сітці). */
    private fun selCell(s: TileSel): Pair<Int, Int>? {
        val r = s.origin - offset
        if (r % fmt.bytesPerTile != 0) return null
        val t = r / fmt.bytesPerTile
        return Pair(Math.floorMod(t, cols), Math.floorDiv(t, cols))
    }

    /** Об'єднання (add) або різниця (a без b) двох виділень тайлів. */
    private fun tileCombine(a: TileSel, b: TileSel, add: Boolean): TileSel? {
        val ca = selCell(a) ?: return b
        val cb = selCell(b) ?: return b
        if (add) {
            val x0 = minOf(ca.first, cb.first); val y0 = minOf(ca.second, cb.second)
            val x1 = maxOf(ca.first + a.w, cb.first + b.w); val y1 = maxOf(ca.second + a.h, cb.second + b.h)
            val w = x1 - x0; val h = y1 - y0
            val m = BooleanArray(w * h)
            for (s in listOf(a to ca, b to cb)) for (j in 0 until s.first.h) for (i in 0 until s.first.w)
                if (s.first.has(i, j)) m[(s.second.second - y0 + j) * w + (s.second.first - x0 + i)] = true
            return TileSel(offset + (y0 * cols + x0) * fmt.bytesPerTile, w, h, cols, m)
        }
        val m = BooleanArray(a.w * a.h) { a.has(it % a.w, it / a.w) }
        for (j in 0 until b.h) for (i in 0 until b.w) {
            val x = cb.first + i - ca.first; val y = cb.second + j - ca.second
            if (b.has(i, j) && x in 0 until a.w && y in 0 until a.h) m[y * a.w + x] = false
        }
        var x0 = a.w; var y0 = a.h; var x1 = -1; var y1 = -1
        for (k in m.indices) if (m[k]) {
            val x = k % a.w; val y = k / a.w
            if (x < x0) x0 = x; if (x > x1) x1 = x; if (y < y0) y0 = y; if (y > y1) y1 = y
        }
        if (x1 < 0) return null
        val w = x1 - x0 + 1; val h = y1 - y0 + 1
        val nm = BooleanArray(w * h) { m[(y0 + it / w) * a.w + x0 + it % w] }
        return TileSel(offset + ((ca.second + y0) * cols + ca.first + x0) * fmt.bytesPerTile, w, h, cols, nm)
    }

    fun selectAllVisible() { tileSelBase = null; selectRect(0, 0, cols - 1, viewRows - 1) }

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
    private fun writeTiles(s: TileSel, tiles: List<IntArray>, only: BooleanArray? = null) {
        val b = buf ?: return
        val f = fmt; val bpt = f.bytesPerTile
        val start = s.origin.coerceIn(0, b.size)
        val end = (selTileOff(s, s.w - 1, s.h - 1) + bpt).coerceIn(0, b.size)
        if (end <= start) { toast("Поза файлом"); return }
        val old = b.read(start, end - start)
        val nw = old.copyOf()
        val mask = f.colors - 1
        var skipped = 0
        for (j in 0 until s.h) for (i in 0 until s.w) {
            if (only != null && !only[j * s.w + i]) continue
            val o = selTileOff(s, i, j) - start
            if (o < 0 || o + bpt > nw.size) continue
            val px = tiles[j * s.w + i]
            for (k in 0 until 64) f.set(nw, o, k % 8, k / 8, px[k] and mask)
            if (guard(start + o, nw, o, bpt, old, o)) skipped++
        }
        protectToast(skipped, "тайлів")
        if (nw.contentEquals(old)) { changed(); return }
        b.write(start, nw)
        history.record(start, old, nw)
        changed()
    }

    fun copySel(cut: Boolean = false) {
        val s = activeSel ?: run { toast("Спершу виділи тайли"); return }
        val base = TileClip.fromTiles(s.w, s.h, readSel(s), fmt.title)
        clip = if (s.mask == null) base else TileClip(
            base.pw, base.ph, base.px, fmt.title, true,
            BooleanArray(base.pw * base.ph) { s.has((it % base.pw) / 8, (it / base.pw) / 8) },
        )
        if (cut) writeTiles(s, List(s.w * s.h) { IntArray(64) }, s.mask)
        toast((if (cut) "Вирізано" else "Скопійовано") + " ${s.w}×${s.h} тайлів. Натисни «Вставити» і торкнись місця")
    }

    fun clearSel() {
        val s = activeSel ?: return
        writeTiles(s, List(s.w * s.h) { IntArray(64) { color } }, s.mask)
    }

    /** «Вставити»: якщо щось виділено — вставити буфер одразу в лівий верхній тайл виділення. */
    fun pasteToSelection(): Boolean {
        val s = activeSel ?: return false
        val c = selCell(s) ?: return false
        pasteAt(c.first, c.second)
        return true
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
        val nm = BooleanArray(s.w * s.h)
        for (j in 0 until s.h) for (i in 0 until s.w) {
            val si = if (horizontal) s.w - 1 - i else i
            val sj = if (horizontal) j else s.h - 1 - j
            nm[j * s.w + i] = s.has(si, sj)
            val t = src[sj * s.w + si]
            out.add(if (!s.has(si, sj)) IntArray(64) else IntArray(64) { k ->
                val x = k % 8; val y = k / 8
                if (horizontal) t[y * 8 + 7 - x] else t[(7 - y) * 8 + x]
            })
        }
        // пишемо туди, де тайли були або стали; звільнені місця — колір 0
        writeTiles(s, out, if (s.mask == null) null else BooleanArray(s.w * s.h) { s.mask[it] || nm[it] })
        if (s.mask != null) sel = s.copy(mask = nm)
    }

    /** Поворот виділених тайлів ROM на 90° (лише квадратне виділення: інакше не влізе в те саме місце). */
    fun rotateSel(clockwise: Boolean) {
        val s = activeSel ?: return
        if (s.w != s.h) { toast("Повернути можна лише квадратне виділення (наприклад 2×2)"); return }
        val n = s.w
        val src = readSel(s)
        val out = ArrayList<IntArray>()
        val nm = BooleanArray(n * n)
        for (j in 0 until n) for (i in 0 until n) {
            val si = if (clockwise) j else n - 1 - j
            val sj = if (clockwise) n - 1 - i else i
            nm[j * n + i] = s.has(si, sj)
            val t = src[sj * n + si]
            out.add(if (!s.has(si, sj)) IntArray(64) else IntArray(64) { k ->
                val x = k % 8; val y = k / 8
                if (clockwise) t[(7 - x) * 8 + y] else t[x * 8 + (7 - y)]
            })
        }
        writeTiles(s, out, if (s.mask == null) null else BooleanArray(n * n) { s.mask[it] || nm[it] })
        if (s.mask != null) sel = s.copy(mask = nm)
    }

    fun editSel() {
        val s = activeSel ?: return
        if (s.w > 8 || s.h > 8) { toast("Для редактора виділи не більше 8×8 тайлів"); return }
        val rel = (s.origin - offset) / fmt.bytesPerTile
        val ty = Math.floorDiv(rel, cols); val tx = Math.floorMod(rel, cols)
        startEditor(EditorTarget(offset, tx, ty, cols, s.w, s.h))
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

    // ================= Нотатник =================

    private fun loadNotes() {
        try {
            val list = notesDir.listFiles { f -> f.name.endsWith(".bin") }?.mapNotNull { f ->
                val id = f.name.removeSuffix(".bin").toLongOrNull() ?: return@mapNotNull null
                val d = readNoteDraft(id) ?: return@mapNotNull null
                val name = File(notesDir, "$id.txt").takeIf { it.exists() }?.readText() ?: "Чернетка"
                Note(id, name, d.w, d.h)
            } ?: emptyList()
            notes.clear(); notes.addAll(list.sortedByDescending { it.id })
        } catch (_: Exception) {}
    }

    private fun readNoteDraft(id: Long): Draft? = try {
        val d = Draft(1, 1)
        DataInputStream(File(notesDir, "$id.bin").inputStream().buffered()).use { if (d.load(it)) d else null }
    } catch (_: Exception) { null }

    private fun writeNote(id: Long, name: String) {
        val d = draftModel.draft
        DataOutputStream(File(notesDir, "$id.bin").outputStream().buffered()).use { d.save(it) }
        File(notesDir, "$id.txt").writeText(name)
    }

    /** Зберігає поточну чернетку в нотатник як новий запис. */
    fun saveNote(name: String) {
        draftModel.commitFloat()
        val id = System.currentTimeMillis()
        val n = name.trim().ifEmpty { "Чернетка ${notes.size + 1}" }
        try {
            writeNote(id, n)
            notes.add(0, Note(id, n, draftModel.draft.w, draftModel.draft.h))
            toast("Збережено в нотатник: $n")
        } catch (e: Exception) { toast("Не вдалося зберегти: ${e.message}") }
    }

    /** Перезаписує запис поточною чернеткою. */
    fun updateNote(note: Note) {
        draftModel.commitFloat()
        try {
            writeNote(note.id, note.name)
            val i = notes.indexOfFirst { it.id == note.id }
            if (i >= 0) notes[i] = note.copy(w = draftModel.draft.w, h = draftModel.draft.h)
            toast("«${note.name}» оновлено")
        } catch (e: Exception) { toast("Не вдалося зберегти: ${e.message}") }
    }

    /** Відкриває запис у вкладці «Чернетка» (поточну чернетку можна повернути кнопкою ↶). */
    fun openNote(note: Note) {
        val src = readNoteDraft(note.id) ?: run { toast("Не вдалося прочитати запис"); return }
        val m = draftModel
        m.commitFloat()
        m.draft.snapshot()
        m.draft.setPixels(src.w, src.h, src.px.copyOf())
        m.draftSel = null; m.draftScale = 0f; m.draftChanged()
        tab = Tab.DRAFT
        toast("Відкрито «${note.name}». Попередню чернетку можна повернути кнопкою ↶ над полотном")
    }

    fun renameNote(note: Note, name: String) {
        val n = name.trim().ifEmpty { return }
        try {
            File(notesDir, "${note.id}.txt").writeText(n)
            val i = notes.indexOfFirst { it.id == note.id }
            if (i >= 0) notes[i] = note.copy(name = n)
        } catch (_: Exception) {}
    }

    fun deleteNote(note: Note) {
        File(notesDir, "${note.id}.bin").delete(); File(notesDir, "${note.id}.txt").delete()
        notes.removeAll { it.id == note.id }
    }

    /** Мініатюра запису в поточній палітрі. */
    fun noteBitmap(note: Note): Bitmap? {
        val d = readNoteDraft(note.id) ?: return null
        val pb = palBase; val p = pal
        val out = IntArray(d.px.size) { p[(pb + d.px[it]) and 0xFF] }
        return Bitmap.createBitmap(d.pw, d.ph, Bitmap.Config.ARGB_8888).apply { setPixels(out, 0, d.pw, 0, 0, d.pw, d.ph) }
    }

    // ================= Імпорт картинки в полотно =================

    fun canvasImportPng(m: CanvasModel, uri: Uri) {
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
                m.commitFloat(); m.draft.snapshot(); m.draft.setPixels(tw, th, data)
                m.draftSel = null; m.draftScale = 0f; m.draftChanged()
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
    fun grayReversePalette() { pal = Pal.grayReverse(fmt.bpp); palIsDefault = false }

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
            lz = null; editor = null; editorModel = null; editOld = null
            rom = r; romName = name; romUri = uri; info = inf
            romHistory.clear()
            fmtId = inf.formatId; pal = Pal.gray(fmt.bpp); palIsDefault = true
            palRow = 0; color = 1; offset = 0; cursor = 0; ptrMode = inf.ptrMode
            ptrHits = emptyList(); compHits = emptyList()
            ndsFiles = null; narc = null; tmImage = null
            sel = null; pasteMode = false; selMode = false
            loadBookmarks(); loadProtects()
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
            ui { romHistory.clear(); changed(); toast("Патч накладено, змінено $n байтів" + (if (protects.any { it.on }) " (захист на патчі не діє)" else "") + ". Не забудь зберегти ROM") }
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
                goto(n.dataOff); cursor = n.dataOff
                toast("${f.path} — це тайлмапа (NSCR), а не графіка: 0x${hex(n.dataOff)}")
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

    /** Закладки зберігаються окремим файлом для кожного ROM (за назвою й розміром), тож повертаються при повторному відкритті. */
    private fun romDataFile(dir: String): File? {
        val r = rom ?: return null
        val key = romName.replace(Regex("[^A-Za-z0-9._-]"), "_") + "_" + r.size
        return File(File(ctx.filesDir, dir).apply { mkdirs() }, "$key.txt")
    }
    private fun bookmarkFile() = romDataFile("bookmarks")

    private fun saveProtects() {
        try {
            romDataFile("protect")?.writeText(protects.joinToString("\n") {
                "${it.start}|${it.end}|${if (it.on) 1 else 0}|${it.name.replace("\n", " ")}"
            })
        } catch (_: Exception) {}
    }

    private fun loadProtects() {
        protects.clear()
        try {
            val f = romDataFile("protect") ?: return
            if (!f.exists()) return
            f.readLines().forEach { l ->
                val p = l.split('|', limit = 4)
                if (p.size == 4) {
                    val a = p[0].toIntOrNull(); val e = p[1].toIntOrNull()
                    if (a != null && e != null) protects.add(Protect(p[3], a, e, p[2] == "1"))
                }
            }
        } catch (_: Exception) {}
    }

    /** Додає захищений діапазон (адреси включно). */
    fun addProtect(name: String, a: Int, b: Int) {
        val size = rom?.size ?: return
        val s0 = minOf(a, b).coerceIn(0, size - 1); val e0 = maxOf(a, b).coerceIn(0, size - 1)
        protects.add(Protect(name.ifBlank { "Захист ${protects.size + 1}" }, s0, e0))
        saveProtects(); changed()
        toast("Захищено 0x${hex(s0)}–0x${hex(e0)}")
    }

    fun toggleProtect(p: Protect) {
        val i = protects.indexOf(p); if (i < 0) return
        protects[i] = p.copy(on = !p.on); saveProtects(); changed()
    }

    fun removeProtect(p: Protect) { protects.remove(p); saveProtects(); changed() }

    private fun saveBookmarks() {
        try {
            bookmarkFile()?.writeText(bookmarks.joinToString("\n") { "${it.off}|${it.name.replace("\n", " ")}" })
        } catch (_: Exception) {}
    }

    private fun loadBookmarks() {
        bookmarks.clear()
        try {
            val f = bookmarkFile() ?: return
            if (!f.exists()) return
            f.readLines().forEach { l ->
                val i = l.indexOf('|')
                if (i > 0) l.substring(0, i).toIntOrNull()?.let { bookmarks.add(Bookmark(l.substring(i + 1), it)) }
            }
        } catch (_: Exception) {}
    }

    fun addBookmark(name: String) {
        bookmarks.add(Bookmark(name.ifBlank { "0x${hex(offset)}" }, offset)); saveBookmarks(); savePrefs()
    }

    fun removeBookmark(b: Bookmark) { bookmarks.remove(b); saveBookmarks(); savePrefs() }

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
            .putInt("brush", brushSize).putInt("mirror", mirror).putInt("corner", toolCorner)
            .putString("bookmarks", bookmarks.joinToString("\n") { "${it.off}|${it.name.replace("\n", " ")}" })
            .apply()
    }

    /** Викликається, коли програма йде у фон: зберігаємо зміни, щоб нічого не втратити. */
    fun persist() {
        savePrefs()
        try { DataOutputStream(draftFile.outputStream().buffered()).use { draftModel.draft.save(it) } } catch (_: Exception) {}
        val r = rom ?: return
        try {
            val tmp = File(ctx.filesDir, "overlay.tmp")
            DataOutputStream(tmp.outputStream().buffered()).use { r.saveOverlay(it) }
            overlayFile.delete(); tmp.renameTo(overlayFile)
        } catch (_: Exception) {}
    }

    private fun restore() {
        try {
            if (draftFile.exists()) DataInputStream(draftFile.inputStream().buffered()).use { draftModel.draft.load(it) }
        } catch (_: Exception) {}
        try {
            brushSize = prefs.getInt("brush", 1); mirror = prefs.getInt("mirror", 0); toolCorner = prefs.getInt("corner", 0)
            cols = prefs.getInt("cols", 16); block = prefs.getInt("block", 1); grid = prefs.getBoolean("grid", false)
            if (!romFile.exists()) return
            val r = mapRom()
            if (overlayFile.exists()) DataInputStream(overlayFile.inputStream().buffered()).use { r.loadOverlay(it) }
            romName = prefs.getString("name", "rom.bin") ?: "rom.bin"
            romUri = prefs.getString("uri", null)?.let { Uri.parse(it) }
            rom = r
            loadBookmarks(); loadProtects()
            if (bookmarks.isEmpty()) {
                // перенесення закладок зі старих версій
                prefs.getString("bookmarks", "")?.lines()?.forEach { l ->
                    val i = l.indexOf('|')
                    if (i > 0) l.substring(0, i).toIntOrNull()?.let { bookmarks.add(Bookmark(l.substring(i + 1), it)) }
                }
                if (bookmarks.isNotEmpty()) saveBookmarks()
            }
            info = RomInfo.detect(r, romName)
            fmtId = prefs.getString("fmt", "4gba") ?: "4gba"
            palIsDefault = prefs.getBoolean("palDefault", true)
            pal = prefs.getString("pal", null)?.split(",")?.mapNotNull { it.toLongOrNull(16)?.toInt() }
                ?.takeIf { it.size == 256 }?.toIntArray() ?: Pal.gray(fmt.bpp)
            palRow = prefs.getInt("palRow", 0); color = prefs.getInt("color", 1)
            offset = prefs.getInt("offset", 0).coerceIn(0, r.size - 1)
            cursor = prefs.getInt("cursor", 0).coerceIn(0, r.size - 1)
            ptrMode = PtrMode.entries.firstOrNull { it.name == prefs.getString("ptr", "") } ?: info!!.ptrMode
        } catch (e: Exception) {
            rom = null
            message = "Не вдалося відновити минулий ROM: ${e.message}"
        }
    }
}
