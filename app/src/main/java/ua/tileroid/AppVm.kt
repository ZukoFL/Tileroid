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
    TILES("Тайли", "▦"), PAL("Палітра", "◐"), HEX("Hex", "#"), TEXT("Текст", "Aa"), TOOLS("Інстр.", "⚙")
}

enum class Tool(val title: String) { PEN("Олівець"), FILL("Заливка"), PICK("Піпетка") }

/** Блок тайлів для редактора: bw×bh тайлів, лівий верхній — (tx, ty) у сітці з cols стовпців від base. */
data class EditorTarget(val base: Int, val tx: Int, val ty: Int, val cols: Int, val bw: Int, val bh: Int)

/** Виділений прямокутник тайлів: origin — адреса лівого верхнього тайла. */
data class TileSel(val origin: Int, val w: Int, val h: Int, val cols: Int)

/** Скопійовані тайли: зберігаються як номери кольорів, тож вставляються навіть в інший формат чи ROM. */
class TileClip(val w: Int, val h: Int, val tiles: List<IntArray>, val fmtTitle: String)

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
    private val tableFile get() = File(ctx.filesDir, "table.tbl")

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
    var hexCols by mutableIntStateOf(8)

    // ---------- палітра і малювання ----------
    var pal by mutableStateOf(Pal.gray(4)); private set
    private var palIsDefault = true
    var palRow by mutableIntStateOf(0)
    var color by mutableIntStateOf(1)
    var tool by mutableStateOf(Tool.PEN)
    var editor by mutableStateOf<EditorTarget?>(null)
    val palBase: Int get() = TileRender.palBase(fmt, palRow)

    // ---------- текст ----------
    var table by mutableStateOf<Table?>(null); private set

    // ---------- різне ----------
    var message by mutableStateOf<String?>(null)
    var confirm by mutableStateOf<Confirm?>(null)
    var busy by mutableStateOf<String?>(null); private set
    var progress by mutableFloatStateOf(-1f)
    @Volatile private var stopFlag = false
    var ptrMode by mutableStateOf(PtrMode.GBA)
    val bookmarks = mutableStateListOf<Bookmark>()

    // результати пошуків (живуть, поки відкрита програма)
    var textHits by mutableStateOf<List<Int>>(emptyList())
    var relHits by mutableStateOf<List<RelHit>>(emptyList())
    var relWord by mutableStateOf("")
    var relWide by mutableStateOf(false)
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
        clip = TileClip(s.w, s.h, readSel(s), fmt.title)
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
        val tiles = (0 until c.h).flatMap { j -> (0 until w).map { i -> c.tiles[j * c.w + i] } }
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

    // ================= Таблиці й текст =================

    fun setTableText(text: String) {
        table = if (text.isBlank()) null else Table(text)
        try { if (text.isBlank()) tableFile.delete() else tableFile.writeText(text) } catch (_: Exception) {}
        table?.let { toast("Таблиця: ${it.size} символів") }
    }

    fun decode(d: ByteArray): String = table?.decode(d) ?: Table.decodeAscii(d)
    fun encode(s: String, missing: MutableList<Char>? = null): ByteArray =
        table?.encode(s, missing) ?: Table.encodeAscii(s, missing)

    fun searchText(q: String) {
        val b = buf ?: return
        val miss = ArrayList<Char>()
        val pat = encode(q, miss)
        if (miss.isNotEmpty()) { toast("Немає в таблиці: ${miss.distinct().joinToString("")}"); return }
        if (pat.isEmpty()) return
        task("Шукаю текст…") {
            val r = Search.find(b, pat, 0, 500, stop = stopped)
            ui { textHits = r; toast(if (r.isEmpty()) "Не знайдено" else "Знайдено: ${r.size}") }
        }
    }

    fun searchHex(pat: ByteArray, from: Int) {
        val b = buf ?: return
        task("Шукаю…") {
            val r = Search.find(b, pat, from, 1, stop = stopped).firstOrNull()
                ?: Search.find(b, pat, 0, 1, stop = stopped).firstOrNull()?.takeIf { it < from }
            ui {
                if (r == null) toast("Не знайдено")
                else { cursor = r; goto(r - r % hexCols); if (r < from) toast("Пошук почався з початку файлу") }
            }
        }
    }

    fun relativeSearch(word: String, wide: Boolean) {
        val b = buf ?: return
        if (word.length < 3) { toast("Введи хоча б 3 літери"); return }
        if (word.toSet().size < 2) { toast("Потрібні різні літери"); return }
        task("Відносний пошук…") {
            val r = Search.relative(b, word, wide, 300, stopped)
            ui { relHits = r; relWord = word; relWide = wide; toast(if (r.isEmpty()) "Не знайдено. Спробуй інше слово або 16 біт" else "Знайдено: ${r.size}") }
        }
    }

    fun tableFromRelative(h: RelHit) {
        setTableText(Table.fromRelative(relWord, h.delta, relWide))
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
            textHits = emptyList(); relHits = emptyList(); ptrHits = emptyList(); compHits = emptyList()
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

    fun openTableFile(uri: Uri) = task("Читаю таблицю…") {
        val d = readUri(uri, 4 shl 20)
        val text = if (d.size >= 2 && d[0] == 0xFF.toByte() && d[1] == 0xFE.toByte()) String(d, Charsets.UTF_16LE)
        else {
            val u = String(d, Charsets.UTF_8)
            if (u.contains('\uFFFD')) String(d, charset("Shift_JIS")) else u
        }
        ui { setTableText(text) }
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
            .putInt("hexCols", hexCols)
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
        val r = rom ?: return
        try {
            val tmp = File(ctx.filesDir, "overlay.tmp")
            DataOutputStream(tmp.outputStream().buffered()).use { r.saveOverlay(it) }
            overlayFile.delete(); tmp.renameTo(overlayFile)
        } catch (_: Exception) {}
    }

    private fun restore() {
        try {
            cols = prefs.getInt("cols", 16); block = prefs.getInt("block", 1); grid = prefs.getBoolean("grid", false)
            hexCols = prefs.getInt("hexCols", 8)
            if (tableFile.exists()) table = Table(tableFile.readText())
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
