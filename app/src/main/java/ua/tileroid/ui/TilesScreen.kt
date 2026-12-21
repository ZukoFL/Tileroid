package ua.tileroid.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.ui.unit.IntOffset
import kotlin.math.roundToInt
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.foundation.layout.RowScope
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ua.tileroid.AppVm
import ua.tileroid.R
import ua.tileroid.core.Formats
import ua.tileroid.core.TileRender
import ua.tileroid.core.hex

@Composable
fun TilesScreen(vm: AppVm) {
    val buf = vm.buf ?: return
    val f = vm.fmt
    val bpt = f.bytesPerTile
    var colsDialog by remember { mutableStateOf(false) }
    var palDialog by remember { mutableStateOf(false) }
    var bmDialog by remember { mutableStateOf(false) }
    val landscape = LocalConfiguration.current.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
    val toolbar: @Composable RowScope.() -> Unit = {
                FormatButton(vm)
                OBtn("${vm.cols} у ряд ▾") { colsDialog = true }
                IconBtn(R.drawable.ic_tool_sel_px, "Виділення", active = vm.selMode) {
                    if (vm.selMode) { vm.selMode = false; vm.pasteMode = false; vm.sel = null } else vm.selMode = true
                }
                IconMenuBtn(
                    R.drawable.ic_cv_view, "Вигляд",
                    listOf(
                        MenuItem("Сітка", R.drawable.ic_cv_grid, checked = vm.grid) { vm.grid = !vm.grid },
                        MenuItem("Блок редактора 1×1", checked = vm.block == 1) { vm.block = 1 },
                        MenuItem("Блок редактора 2×2", checked = vm.block == 2) { vm.block = 2 },
                        MenuItem("Блок редактора 4×4", checked = vm.block == 4) { vm.block = 4 },
                    ),
                )
                if (f.bpp < 8) OBtn("Пал. ${vm.palRow} ▾") { palDialog = true }
    }
    Column(Modifier.fillMaxSize()) {
        // --- налаштування перегляду (у ландшафті — в одному ряду з адресою) ---
        if (!landscape) Column(Modifier.padding(horizontal = 8.dp, vertical = 2.dp)) {
            ScrollRow(center = true, content = toolbar)
        }
        val savePng = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/png")) {
            it?.let { u -> vm.exportPng(u, vm.selBitmap()) }
        }
        if (vm.selMode) SelectionBar(vm) { savePng.launch("tiles_${hex(vm.activeSel?.origin ?: vm.offset)}.png") }
        val page = vm.cols * vm.viewRows * bpt
        OffsetBar(vm, listOf("байт" to 1, "тайл" to bpt, "ряд" to vm.cols * bpt, "екран" to page), leading = if (landscape) toolbar else null) {
            // закладки і «до курсора» — праворуч від стрілок
            IconMenuBtn(
                R.drawable.ic_bookmark, "Закладки", size = 40.dp,
                items = listOf(MenuItem("Додати закладку тут", R.drawable.ic_bookmark) { bmDialog = true }) +
                    vm.bookmarks.map { bm -> MenuItem("${bm.name} • 0x${hex(bm.off)}") { vm.goto(bm.off) } },
            )
            IconBtn(R.drawable.ic_to_cursor, "До курсора", size = 40.dp) {
                val row = vm.cols * bpt
                vm.goto(vm.cursor - Math.floorMod(vm.cursor - vm.offset, row))
            }
        }
        if (palDialog) PalRowDialog(vm) { palDialog = false }
        if (bmDialog) BookmarkDialog(vm) { bmDialog = false }
        if (colsDialog) ColsDialog(vm.cols, onDismiss = { colsDialog = false }) { vm.cols = it; colsDialog = false }
        // --- сітка тайлів ---
        BoxWithConstraints(
            Modifier.weight(1f).fillMaxWidth().clipToBounds().background(Color.Black),
            contentAlignment = Alignment.TopCenter,
        ) {
            val density = LocalDensity.current
            val wPx = with(density) { maxWidth.toPx() }
            val hPx = with(density) { maxHeight.toPx() }
            val cols = vm.cols
            // базовий розмір: тайли на всю ширину, але щоб по висоті влазило щонайменше 8 рядів; далі — масштаб щипком
            val baseTile = maxOf(1f, minOf(wPx / cols, hPx / 8f))
            val tilePx = maxOf(1, (baseTile * vm.tileZoom).toInt())
            val rows = maxOf(1, (hPx / tilePx).toInt())
            val gridW = cols * tilePx
            val maxPan = maxOf(0f, (gridW - wPx))
            val panX = vm.tilePanX.coerceIn(0f, maxPan)
            SideEffect { vm.viewRows = rows }
            val img = remember(vm.rev, vm.offset, vm.fmtId, cols, rows, vm.pal, vm.palRow, buf) {
                val px = TileRender.render(buf, vm.offset, f, cols, rows, vm.pal, vm.palRow)
                val w = cols * 8; val h = rows * 8
                Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { setPixels(px, 0, w, 0, 0, w, h) }.asImageBitmap()
            }
            // полотно завжди на весь простір, щоб координати пальців не «стрибали» під час масштабу
            fun tileNow() = maxOf(1, (baseTile * vm.tileZoom).toInt())
            fun originX(): Float {
                val gw = cols * tileNow()
                return if (gw <= wPx) (wPx - gw) / 2f else -vm.tilePanX.coerceIn(0f, gw - wPx)
            }
            Canvas(
                Modifier.fillMaxSize()
                    // ключі — лише те, що міняє сенс жесту; масштаб і зсув читаються наживо, тож жест не обривається
                    .pointerInput(cols, baseTile, wPx, vm.fmtId, vm.selMode, vm.pasteMode) {
                        fun cell(o: Offset): Pair<Int, Int> {
                            val tp = tileNow()
                            return Pair(
                                ((o.x - originX()) / tp).toInt().coerceIn(0, cols - 1),
                                (o.y / tp).toInt().coerceIn(0, maxOf(0, vm.viewRows - 1)),
                            )
                        }
                        awaitEachGesture {
                            val down = awaitFirstDown()
                            val (sx, sy) = cell(down.position)
                            // чекаємо: відпустив (дотик), рушив, другий палець або минув час утримання
                            val first = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                                var res = -1
                                while (res < 0) {
                                    val ev = awaitPointerEvent()
                                    val ch = ev.changes.first()
                                    res = when {
                                        ev.changes.count { it.pressed } >= 2 -> 2
                                        !ch.pressed -> 0
                                        (ch.position - down.position).getDistance() > viewConfiguration.touchSlop -> 1
                                        else -> -1
                                    }
                                }
                                res
                            }
                            when (first) {
                                null -> {
                                    // утримання — редактор тайлів
                                    if (!vm.pasteMode) vm.openEditor(sx, sy)
                                    do { val ev = awaitPointerEvent(); ev.changes.forEach { it.consume() } } while (ev.changes.any { it.pressed })
                                }
                                0 -> when {
                                    // дотик
                                    vm.pasteMode -> vm.pasteAt(sx, sy)
                                    vm.selMode -> { vm.tileSelGestureStart(); vm.selectRect(sx, sy, sx, sy) }
                                    else -> vm.cursor = vm.offset + (sy * cols + sx) * bpt
                                }
                                else -> {
                                    // рух одним пальцем: виділення або гортання; два пальці — масштаб і зсув убік
                                    var transform = first == 2
                                    var acc = 0f
                                    var lastY = down.position.y
                                    var accPan = 0f
                                    if (!transform && vm.selMode) { vm.tileSelGestureStart(); vm.selectRect(sx, sy, sx, sy) }
                                    while (true) {
                                        val ev = awaitPointerEvent()
                                        val pressed = ev.changes.filter { it.pressed }
                                        if (pressed.isEmpty()) break
                                        ev.changes.forEach { it.consume() }
                                        if (pressed.size >= 2) {
                                            transform = true
                                            val zoom = ev.calculateZoom(); val pan = ev.calculatePan(); val c = ev.calculateCentroid()
                                            val oldTile = baseTile * vm.tileZoom
                                            val nz = (vm.tileZoom * zoom).coerceIn(1f, 8f)
                                            val k = (baseTile * nz) / oldTile
                                            vm.tileZoom = nz
                                            val newMax = maxOf(0f, cols * baseTile * nz - wPx)
                                            val curX = if (cols * oldTile <= wPx) 0f else vm.tilePanX
                                            vm.tilePanX = ((curX + c.x) * k - c.x - pan.x).coerceIn(0f, newMax)
                                            // два пальці вгору-вниз — гортання рядів
                                            val tp = tileNow()
                                            accPan += pan.y
                                            while (accPan <= -tp) { accPan += tp; vm.move(cols * bpt) }
                                            while (accPan >= tp) { accPan -= tp; vm.move(-cols * bpt) }
                                            continue
                                        }
                                        if (transform) continue
                                        val ch = pressed[0]
                                        if (vm.selMode) {
                                            val (x, y) = cell(ch.position)
                                            vm.selectRect(sx, sy, x, y)
                                        } else {
                                            acc += ch.position.y - lastY; lastY = ch.position.y
                                            val tp = tileNow()
                                            while (acc <= -tp) { acc += tp; vm.move(cols * bpt) }
                                            while (acc >= tp) { acc -= tp; vm.move(-cols * bpt) }
                                        }
                                    }
                                }
                            }
                        }
                    },
            ) {
                val ox = if (gridW <= wPx) (wPx - gridW) / 2f else -panX
                drawImage(
                    img, dstOffset = IntOffset(ox.roundToInt(), 0),
                    dstSize = IntSize(gridW, rows * tilePx), filterQuality = FilterQuality.None,
                )
                if (vm.grid) {
                    val c = Color(0xB3FF2A2A)
                    for (x in 1 until cols) {
                        val X = ox + x * tilePx
                        if (X in 0f..size.width) drawLine(c, Offset(X, 0f), Offset(X, rows * tilePx.toFloat()))
                    }
                    val gx0 = maxOf(0f, ox); val gx1 = minOf(size.width, ox + gridW)
                    for (y in 1 until rows) drawLine(c, Offset(gx0, y * tilePx.toFloat()), Offset(gx1, y * tilePx.toFloat()))
                }
                // захищені тайли — затемнення й штриховка
                if (vm.protects.any { it.on }) {
                    val hatch = Color(0x99FFB300)
                    for (t in 0 until cols * rows) {
                        if (!vm.overlapsProtect(vm.offset + t * bpt, bpt)) continue
                        val x0 = ox + (t % cols) * tilePx; val y0 = (t / cols) * tilePx.toFloat()
                        if (x0 + tilePx < 0 || x0 > size.width) continue
                        drawRect(Color(0x66000000), topLeft = Offset(x0, y0), size = Size(tilePx.toFloat(), tilePx.toFloat()))
                        val tp = tilePx.toFloat()
                        drawLine(hatch, Offset(x0, y0 + tp), Offset(x0 + tp, y0), strokeWidth = 1.5f)
                        drawLine(hatch, Offset(x0, y0 + tp / 2), Offset(x0 + tp / 2, y0), strokeWidth = 1.5f)
                        drawLine(hatch, Offset(x0 + tp / 2, y0 + tp), Offset(x0 + tp, y0 + tp / 2), strokeWidth = 1.5f)
                    }
                }
                // курсор (виділений тайл)
                val rel = vm.cursor - vm.offset
                if (rel >= 0 && rel < cols * rows * bpt) {
                    val t = rel / bpt
                    drawRect(
                        Color(0xFFFFD54F), topLeft = Offset(ox + (t % cols) * tilePx, (t / cols) * tilePx.toFloat()),
                        size = Size(tilePx.toFloat(), tilePx.toFloat()), style = Stroke(2f),
                    )
                }
                // виділення: кожен вибраний тайл підсвічено, навколо — рамка
                vm.activeSel?.let { sl ->
                    val r = sl.origin - vm.offset
                    if (r % bpt == 0) {
                        val t0 = r / bpt
                        val x0 = Math.floorMod(t0, cols); val y0 = Math.floorDiv(t0, cols)
                        val tl = Offset(ox + x0 * tilePx, y0 * tilePx.toFloat())
                        val sz = Size(sl.w * tilePx.toFloat(), sl.h * tilePx.toFloat())
                        if (sl.mask == null) drawRect(Color(0x3340C4FF), topLeft = tl, size = sz)
                        else for (j in 0 until sl.h) for (i in 0 until sl.w) if (sl.has(i, j)) drawRect(
                            Color(0x5540C4FF), topLeft = Offset(tl.x + i * tilePx, tl.y + j * tilePx),
                            size = Size(tilePx.toFloat(), tilePx.toFloat()),
                        )
                        drawRect(Color(0xFF40C4FF), topLeft = tl, size = sz, style = Stroke(if (sl.mask == null) 3f else 1.5f))
                    }
                }
            }
        }
        // рядок стану по центру; підказка — кілька секунд після зміни режиму
        var showHint by remember { mutableStateOf(true) }
        LaunchedEffect(vm.selMode, vm.pasteMode) { showHint = true; kotlinx.coroutines.delay(3500); showHint = false }
        val hint = when {
            vm.pasteMode -> "Торкнись тайла — туди ляже лівий верхній кут вставки"
            vm.selMode -> "Проведи пальцем, щоб виділити • гортай стрілками або повзунком"
            else -> "Торкнись — курсор • утримуй — малювати • тягни — гортати"
        }
        Text(
            if (showHint || vm.pasteMode) hint else "Адреса 0x${hex(vm.offset)} • Курсор 0x${hex(vm.cursor)}",
            fontSize = 12.sp,
            color = if (showHint || vm.pasteMode) Color(0xFF9AA3AD) else Color(0xFFB8E6F5),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 3.dp),
            maxLines = 1, textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
    }
}

@Composable
private fun SelectionBar(vm: AppVm, onPng: () -> Unit) {
    val s = vm.activeSel
    val c = vm.clip
    Column(Modifier.fillMaxWidth().background(Color(0xFF16303A)).padding(horizontal = 8.dp, vertical = 4.dp)) {
        Text(
            buildString {
                append(
                    if (s == null) "Нічого не виділено"
                    else if (s.mask != null) "Виділено ${s.count} тайлів"
                    else "Виділено ${s.w}×${s.h} з 0x${hex(s.origin)}",
                )
                if (c != null) append(" • у буфері ${c.w}×${c.h}")
                if (vm.pasteMode) append(" • торкнись місця для вставки")
            },
            fontSize = 12.sp, color = Color(0xFFB8E6F5),
            modifier = Modifier.fillMaxWidth(), textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
        ScrollRow(center = true) {
            // режим виділення: звичайне → додати → відняти
            IconBtn(
                when { vm.tileSelAdd -> R.drawable.ic_sel_add; vm.tileSelSub -> R.drawable.ic_sel_sub; else -> R.drawable.ic_tool_sel_tiles },
                "Режим виділення", active = vm.tileSelAdd || vm.tileSelSub,
            ) {
                when {
                    vm.tileSelAdd -> { vm.tileSelAdd = false; vm.tileSelSub = true; vm.toast("Віднімання: нові виділення вирізаються з наявного") }
                    vm.tileSelSub -> { vm.tileSelSub = false; vm.toast("Звичайне виділення") }
                    else -> { vm.tileSelAdd = true; vm.toast("Додавання: нові виділення приєднуються до наявного") }
                }
            }
            IconBtn(R.drawable.ic_sel_copy, "Копіювати", enabled = s != null) { vm.copySel() }
            IconBtn(R.drawable.ic_sel_cut, "Вирізати", enabled = s != null) { vm.copySel(cut = true) }
            // вставити: якщо щось виділено — одразу в лівий верхній тайл виділення, інакше — торкнись місця
            IconBtn(R.drawable.ic_sel_paste, "Вставити", enabled = c != null, active = vm.pasteMode) {
                if (vm.pasteMode) vm.pasteMode = false
                else if (!vm.pasteToSelection()) vm.pasteMode = true
            }
            IconBtn(R.drawable.ic_sel_edit, "Редагувати", enabled = s != null) { vm.editSel() }
            IconMenuBtn(
                R.drawable.ic_sel_flip, "Віддзеркалити / повернути", enabled = s != null,
                items = listOf(
                    MenuItem("Віддзеркалити по горизонталі", R.drawable.ic_sel_flip) { vm.flipSel(true) },
                    MenuItem("Віддзеркалити по вертикалі", R.drawable.ic_sel_flip, rotate = 90f) { vm.flipSel(false) },
                    MenuItem("Повернути на 90° вправо", R.drawable.ic_rot_cw) { vm.rotateSel(true) },
                    MenuItem("Повернути на 90° вліво", R.drawable.ic_rot_ccw) { vm.rotateSel(false) },
                ),
            )
            // рідші дії — у меню «⋯», щоб панель вміщалась на телефоні
            IconMenuBtn(
                R.drawable.ic_more, "Ще",
                listOf(
                    MenuItem("Залити кольором ${vm.color}", R.drawable.ic_sel_fill, enabled = s != null) { vm.clearSel() },
                    MenuItem("Виділити все на екрані", R.drawable.ic_sel_all) { vm.selectAllVisible() },
                    MenuItem("Зберегти PNG", R.drawable.ic_sel_png, enabled = s != null || c != null) { onPng() },
                    MenuItem("Зняти виділення", R.drawable.ic_sel_deselect, enabled = s != null) { vm.sel = null; vm.pasteMode = false },
                ),
            )
        }
    }
}

/** Скільки тайлів показувати в ряду. */
@Composable
private fun ColsDialog(c0: Int, onDismiss: () -> Unit, onApply: (Int) -> Unit) {
    var c by remember { mutableStateOf(c0) }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Тайлів у ряду") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    OBtn("−") { if (c > 1) c-- }
                    Text("$c", fontSize = 22.sp, color = Accent)
                    OBtn("+") { if (c < 64) c++ }
                }
                WrapRow { listOf(1, 2, 4, 8, 16, 32, 64).forEach { v -> if (v == c) Btn("$v") {} else OBtn("$v") { c = v } } }
                Hint("Більше тайлів у ряду — дрібніше видно. Для спрайтів часто зручно 2, 4 або 8.")
            }
        },
        confirmButton = { androidx.compose.material3.TextButton(onClick = { onApply(c) }) { Text("Готово") } },
        dismissButton = { androidx.compose.material3.TextButton(onClick = onDismiss) { Text("Скасувати") } },
    )
}

/** Формат тайлів: на кнопці — коротка назва, у меню — повні. */
@Composable
private fun FormatButton(vm: AppVm) {
    var open by remember { mutableStateOf(false) }
    var fontDialog by remember { mutableStateOf(false) }
    var bmpDialog by remember { mutableStateOf(false) }
    Box {
        OBtn("${vm.fmt.tiny} ▾") { open = true }
        androidx.compose.material3.DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            Formats.all.forEach { f ->
                androidx.compose.material3.DropdownMenuItem(
                    text = { Text(f.title, fontSize = 14.sp, color = if (f.id == vm.fmtId) Accent else Color.Unspecified) },
                    onClick = { vm.setFormat(f.id); open = false },
                )
            }
            androidx.compose.material3.HorizontalDivider()
            androidx.compose.material3.DropdownMenuItem(
                text = { Text("Шрифт 1bpp (символи 16×16, 8×16)…", fontSize = 14.sp, color = Accent) },
                onClick = { open = false; fontDialog = true },
            )
            androidx.compose.material3.DropdownMenuItem(
                text = { Text("Картинка (NDS текстури, 16 біт)…", fontSize = 14.sp, color = Accent) },
                onClick = { open = false; bmpDialog = true },
            )
        }
    }
    if (fontDialog) FontDialog(vm) { fontDialog = false }
    if (bmpDialog) BitmapDialog(vm) { bmpDialog = false }
}

/** Вибір ряду палітри: кожен ряд показано смужкою його кольорів. */
@Composable
private fun PalRowDialog(vm: AppVm, onDismiss: () -> Unit) {
    val f = vm.fmt
    val n = f.colors
    val rows = 256 / n
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Ряд палітри") },
        text = {
            androidx.compose.foundation.lazy.LazyColumn(Modifier.heightIn(max = 420.dp)) {
                items(rows) { r ->
                    Row(
                        Modifier.fillMaxWidth()
                            .background(if (r == vm.palRow) Accent.copy(alpha = 0.25f) else Color.Transparent)
                            .clickable { vm.palRow = r; onDismiss() }
                            .padding(vertical = 4.dp, horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("$r", fontSize = 13.sp, modifier = Modifier.width(34.dp), color = if (r == vm.palRow) Accent else Color.White)
                        Row(Modifier.weight(1f)) {
                            for (i in 0 until n) Box(Modifier.weight(1f).height(22.dp).background(Color(vm.pal[(r * n + i) and 0xFF])))
                        }
                    }
                }
            }
        },
        confirmButton = { androidx.compose.material3.TextButton(onClick = onDismiss) { Text("Закрити") } },
    )
}

/** Нова закладка на поточній адресі. */
@Composable
private fun BookmarkDialog(vm: AppVm, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf("") }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Закладка на 0x${hex(vm.offset)}") },
        text = { Field(name, { name = it }, "Назва (напр. шрифт)", Modifier.fillMaxWidth()) },
        confirmButton = { androidx.compose.material3.TextButton(onClick = { vm.addBookmark(name); onDismiss() }) { Text("Додати") } },
        dismissButton = { androidx.compose.material3.TextButton(onClick = onDismiss) { Text("Скасувати") } },
    )
}
