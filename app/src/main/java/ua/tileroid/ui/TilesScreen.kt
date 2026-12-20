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
                if (f.bpp < 8) OBtn("Палітра ${vm.palRow} ▾") { palDialog = true }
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
            // тайли — на всю ширину, але не більші, ніж треба, щоб по висоті влазило щонайменше 8 рядів
            val tilePx = maxOf(1, minOf(wPx / cols, hPx / 8f).toInt())
            val rows = maxOf(1, (hPx / tilePx).toInt())
            SideEffect { vm.viewRows = rows }
            val img = remember(vm.rev, vm.offset, vm.fmtId, cols, rows, vm.pal, vm.palRow, buf) {
                val px = TileRender.render(buf, vm.offset, f, cols, rows, vm.pal, vm.palRow)
                val w = cols * 8; val h = rows * 8
                Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { setPixels(px, 0, w, 0, 0, w, h) }.asImageBitmap()
            }
            val dw = with(density) { (cols * tilePx).toDp() }
            val dh = with(density) { (rows * tilePx).toDp() }
            Canvas(
                Modifier.size(dw, dh)
                    .pointerInput(cols, rows, tilePx, vm.fmtId, vm.selMode, vm.pasteMode) {
                        detectTapGestures(
                            onTap = { p ->
                                val tx = (p.x / tilePx).toInt().coerceIn(0, cols - 1)
                                val ty = (p.y / tilePx).toInt().coerceIn(0, rows - 1)
                                when {
                                    vm.pasteMode -> vm.pasteAt(tx, ty)
                                    vm.selMode -> vm.selectRect(tx, ty, tx, ty)
                                    else -> vm.cursor = vm.offset + (ty * cols + tx) * bpt
                                }
                            },
                            onLongPress = { p ->
                                val tx = (p.x / tilePx).toInt().coerceIn(0, cols - 1)
                                val ty = (p.y / tilePx).toInt().coerceIn(0, rows - 1)
                                if (!vm.pasteMode) vm.openEditor(tx, ty)
                            },
                        )
                    }
                    .pointerInput(cols, rows, tilePx, vm.fmtId, vm.selMode) {
                        if (vm.selMode) {
                            // у режимі виділення палець малює прямокутник
                            var ax = 0; var ay = 0
                            fun cell(o: Offset) = Pair(
                                (o.x / tilePx).toInt().coerceIn(0, cols - 1),
                                (o.y / tilePx).toInt().coerceIn(0, rows - 1),
                            )
                            detectDragGestures(
                                onDragStart = { p -> val (x, y) = cell(p); ax = x; ay = y; vm.selectRect(x, y, x, y) },
                            ) { ch, _ ->
                                ch.consume()
                                val (x, y) = cell(ch.position)
                                vm.selectRect(ax, ay, x, y)
                            }
                        } else {
                            var acc = 0f
                            detectVerticalDragGestures(onDragStart = { acc = 0f }) { ch, dy ->
                                ch.consume()
                                acc += dy
                                while (acc <= -tilePx) { acc += tilePx; vm.move(cols * bpt) }
                                while (acc >= tilePx) { acc -= tilePx; vm.move(-cols * bpt) }
                            }
                        }
                    },
            ) {
                drawImage(
                    img, dstSize = IntSize(cols * tilePx, rows * tilePx), filterQuality = FilterQuality.None,
                )
                if (vm.grid) {
                    val c = Color(0xB3FF2A2A)
                    for (x in 1 until cols) drawLine(c, Offset(x * tilePx.toFloat(), 0f), Offset(x * tilePx.toFloat(), size.height))
                    for (y in 1 until rows) drawLine(c, Offset(0f, y * tilePx.toFloat()), Offset(size.width, y * tilePx.toFloat()))
                }
                // курсор (виділений тайл)
                val rel = vm.cursor - vm.offset
                if (rel >= 0 && rel < cols * rows * bpt) {
                    val t = rel / bpt
                    drawRect(
                        Color(0xFFFFD54F), topLeft = Offset((t % cols) * tilePx.toFloat(), (t / cols) * tilePx.toFloat()),
                        size = Size(tilePx.toFloat(), tilePx.toFloat()), style = Stroke(2f),
                    )
                }
                // виділення
                vm.activeSel?.let { sl ->
                    val r = sl.origin - vm.offset
                    if (r % bpt == 0) {
                        val t0 = r / bpt
                        val x0 = Math.floorMod(t0, cols); val y0 = Math.floorDiv(t0, cols)
                        val tl = Offset(x0 * tilePx.toFloat(), y0 * tilePx.toFloat())
                        val sz = Size(sl.w * tilePx.toFloat(), sl.h * tilePx.toFloat())
                        drawRect(Color(0x3340C4FF), topLeft = tl, size = sz)
                        drawRect(Color(0xFF40C4FF), topLeft = tl, size = sz, style = Stroke(3f))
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
                append(if (s != null) "Виділено ${s.w}×${s.h} з 0x${hex(s.origin)}" else "Нічого не виділено")
                if (c != null) append(" • у буфері ${c.w}×${c.h}")
                if (vm.pasteMode) append(" • торкнись місця для вставки")
            },
            fontSize = 12.sp, color = Color(0xFFB8E6F5),
            modifier = Modifier.fillMaxWidth(), textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
        ScrollRow(center = true) {
            IconBtn(R.drawable.ic_sel_copy, "Копіювати", enabled = s != null) { vm.copySel() }
            IconBtn(R.drawable.ic_sel_cut, "Вирізати", enabled = s != null) { vm.copySel(cut = true) }
            IconBtn(R.drawable.ic_sel_paste, "Вставити", enabled = c != null, active = vm.pasteMode) { vm.pasteMode = !vm.pasteMode }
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
            IconBtn(
                R.drawable.ic_sel_fill, "Залити кольором ${vm.color}", enabled = s != null,
                badge = Color(vm.pal[(vm.palBase + vm.color) and 0xFF]),
            ) { vm.clearSel() }
            // рідші дії — у меню «⋯», щоб панель вміщалась на телефоні
            IconMenuBtn(
                R.drawable.ic_more, "Ще",
                listOf(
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
    Box {
        OBtn("${vm.fmt.short} ▾") { open = true }
        androidx.compose.material3.DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            Formats.all.forEach { f ->
                androidx.compose.material3.DropdownMenuItem(
                    text = { Text(f.title, fontSize = 14.sp, color = if (f.id == vm.fmtId) Accent else Color.Unspecified) },
                    onClick = { vm.setFormat(f.id); open = false },
                )
            }
        }
    }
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
