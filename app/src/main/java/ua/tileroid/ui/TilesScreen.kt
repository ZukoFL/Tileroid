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
    Column(Modifier.fillMaxSize()) {
        // --- налаштування перегляду ---
        Column(Modifier.padding(horizontal = 8.dp, vertical = 2.dp)) {
            ScrollRow {
                Dropdown("", Formats.all, f, { it.title }) { vm.setFormat(it.id) }
                OBtn("${vm.cols} у ряд ▾") { colsDialog = true }
                if (vm.selMode) Btn("✓ Виділення") { vm.selMode = false; vm.pasteMode = false; vm.sel = null }
                else OBtn("Виділити") { vm.selMode = true }
                IconMenuBtn(
                    R.drawable.ic_cv_view, "Вигляд",
                    listOf(
                        MenuItem("Сітка", R.drawable.ic_cv_grid, checked = vm.grid) { vm.grid = !vm.grid },
                        MenuItem("Блок редактора 1×1", checked = vm.block == 1) { vm.block = 1 },
                        MenuItem("Блок редактора 2×2", checked = vm.block == 2) { vm.block = 2 },
                        MenuItem("Блок редактора 4×4", checked = vm.block == 4) { vm.block = 4 },
                    ),
                )
                if (f.bpp < 8) {
                    val maxRow = 256 / f.colors - 1
                    OBtn("◀") { vm.palRow = if (vm.palRow > 0) vm.palRow - 1 else maxRow }
                    Text("Палітра ${vm.palRow}", fontSize = 13.sp)
                    OBtn("▶") { vm.palRow = if (vm.palRow < maxRow) vm.palRow + 1 else 0 }
                }
            }
        }
        val savePng = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/png")) {
            it?.let { u -> vm.exportPng(u, vm.selBitmap()) }
        }
        if (vm.selMode) SelectionBar(vm) { savePng.launch("tiles_${hex(vm.activeSel?.origin ?: vm.offset)}.png") }
        val page = vm.cols * vm.viewRows * bpt
        OffsetBar(vm, listOf("байт" to 1, "тайл" to bpt, "ряд" to vm.cols * bpt, "сторінка" to page))
        if (colsDialog) ColsDialog(vm.cols, onDismiss = { colsDialog = false }) { vm.cols = it; colsDialog = false }
        // --- сітка тайлів ---
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().background(Color.Black)) {
            val density = LocalDensity.current
            val wPx = with(density) { maxWidth.toPx() }
            val hPx = with(density) { maxHeight.toPx() }
            val cols = vm.cols
            val tilePx = maxOf(1, (wPx / cols).toInt())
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
        val hint = when {
            vm.pasteMode -> "Торкнись тайла — туди ляже лівий верхній кут вставки"
            vm.selMode -> "Проведи пальцем, щоб виділити прямокутник • гортай кнопками або повзунком"
            else -> "торкнись — курсор, утримуй — малювати, тягни — гортати"
        }
        Text(
            "0x${hex(vm.offset)} / 0x${hex(buf.size)} • курсор 0x${hex(vm.cursor)} • $hint",
            fontSize = 11.sp, color = Color(0xFF9AA3AD), modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
            maxLines = 1,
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
        )
        ScrollRow {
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
            IconBtn(R.drawable.ic_sel_all, "Виділити все на екрані") { vm.selectAllVisible() }
            IconBtn(R.drawable.ic_sel_png, "Зберегти PNG", enabled = s != null || c != null) { onPng() }
            IconBtn(R.drawable.ic_sel_deselect, "Закрити панель виділення") { vm.sel = null; vm.pasteMode = false; vm.selMode = false }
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
                ScrollRow { listOf(1, 2, 4, 8, 16, 32, 64).forEach { v -> if (v == c) Btn("$v") {} else OBtn("$v") { c = v } } }
                Hint("Більше тайлів у ряду — дрібніше видно. Для спрайтів часто зручно 2, 4 або 8.")
            }
        },
        confirmButton = { androidx.compose.material3.TextButton(onClick = { onApply(c) }) { Text("Готово") } },
        dismissButton = { androidx.compose.material3.TextButton(onClick = onDismiss) { Text("Скасувати") } },
    )
}
