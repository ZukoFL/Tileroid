package ua.tileroid.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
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
import ua.tileroid.core.Formats
import ua.tileroid.core.TileRender
import ua.tileroid.core.hex

@Composable
fun TilesScreen(vm: AppVm) {
    val buf = vm.buf ?: return
    val f = vm.fmt
    val bpt = f.bytesPerTile
    Column(Modifier.fillMaxSize()) {
        // --- налаштування перегляду ---
        Column(Modifier.padding(horizontal = 8.dp, vertical = 2.dp)) {
            ScrollRow {
                Dropdown("", Formats.all, f, { it.title }) { vm.setFormat(it.id) }
                OBtn("−") { if (vm.cols > 1) vm.cols-- }
                Text("${vm.cols} у ряд", fontSize = 13.sp)
                OBtn("+") { if (vm.cols < 64) vm.cols++ }
                OBtn("Блок ${vm.block}×${vm.block}") { vm.block = when (vm.block) { 1 -> 2; 2 -> 4; else -> 1 } }
                OBtn(if (vm.grid) "Сітка ✓" else "Сітка") { vm.grid = !vm.grid }
                if (f.bpp < 8) {
                    val maxRow = 256 / f.colors - 1
                    OBtn("◀") { vm.palRow = if (vm.palRow > 0) vm.palRow - 1 else maxRow }
                    Text("Палітра ${vm.palRow}", fontSize = 13.sp)
                    OBtn("▶") { vm.palRow = if (vm.palRow < maxRow) vm.palRow + 1 else 0 }
                }
            }
        }
        val page = vm.cols * vm.viewRows * bpt
        OffsetBar(
            vm, listOf(
                "−1Б" to -1, "+1Б" to 1, "−тайл" to -bpt, "+тайл" to bpt,
                "−ряд" to -vm.cols * bpt, "+ряд" to vm.cols * bpt, "−стор" to -page, "+стор" to page,
            ),
        )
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
                    .pointerInput(cols, tilePx, vm.fmtId) {
                        detectTapGestures(
                            onTap = { p ->
                                val tx = (p.x / tilePx).toInt(); val ty = (p.y / tilePx).toInt()
                                if (tx < cols) vm.openEditor(tx, ty)
                            },
                            onLongPress = { p ->
                                val tx = (p.x / tilePx).toInt(); val ty = (p.y / tilePx).toInt()
                                val off = vm.offset + (ty * cols + tx) * bpt
                                vm.cursor = off
                                vm.toast("Курсор: 0x${hex(off)} (тайл ${ty * cols + tx})")
                            },
                        )
                    }
                    .pointerInput(cols, tilePx, vm.fmtId) {
                        var acc = 0f
                        detectVerticalDragGestures(onDragStart = { acc = 0f }) { ch, dy ->
                            ch.consume()
                            acc += dy
                            while (acc <= -tilePx) { acc += tilePx; vm.move(cols * bpt) }
                            while (acc >= tilePx) { acc -= tilePx; vm.move(-cols * bpt) }
                        }
                    },
            ) {
                drawImage(
                    img, dstSize = IntSize(cols * tilePx, rows * tilePx), filterQuality = FilterQuality.None,
                )
                if (vm.grid) {
                    val c = Color(0x55FFFFFF)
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
            }
        }
        val tileNo = vm.offset / bpt
        Text(
            "0x${hex(vm.offset)} / 0x${hex(buf.size)} • тайл $tileNo • торкнись — малювати, утримуй — курсор, тягни — гортати",
            fontSize = 11.sp, color = Color(0xFF9AA3AD), modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
            maxLines = 1,
        )
    }
}
