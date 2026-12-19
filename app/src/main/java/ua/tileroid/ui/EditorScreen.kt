package ua.tileroid.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ua.tileroid.AppVm
import ua.tileroid.EditorTarget
import ua.tileroid.Tool
import ua.tileroid.core.hex
import kotlin.math.abs
import kotlin.math.max

@Composable
fun EditorScreen(vm: AppVm, t: EditorTarget) {
    BackHandler { vm.editor = null }
    val f = vm.fmt
    val n = t.bw * 8
    val m = t.bh * 8
    val px = remember(vm.rev, t, vm.fmtId) { vm.readBlock(t) }
    val pb = vm.palBase
    var showGrid by remember { mutableStateOf(true) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Редактор тайлів", fontWeight = FontWeight.Bold, color = Accent, fontSize = 17.sp)
                Text("0x${hex(vm.tileOff(t, 0, 0))} • ${t.bw}×${t.bh} • ${f.title}", fontSize = 12.sp, color = Color(0xFF9AA3AD))
            }
            Btn("Готово") { vm.editor = null }
        }

        // --- полотно ---
        BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
            // полотно не вище за ~60% екрана навіть для вузьких високих блоків
            val byW = minOf(maxWidth, 460.dp)
            val cw = if (byW * m / n > 420.dp) 420.dp * n / m else byW
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                Canvas(
                    Modifier.size(cw, cw * m / n).background(Color(0xFF222222))
                        .pointerInput(t, vm.fmtId, vm.tool) {
                            awaitEachGesture {
                                val down = awaitFirstDown()
                                val cell = size.width.toFloat() / n
                                fun cellAt(o: Offset) = Pair((o.x / cell).toInt(), (o.y / cell).toInt())
                                val (sx, sy) = cellAt(down.position)
                                down.consume()
                                if (sx !in 0 until n || sy !in 0 until m) return@awaitEachGesture
                                when (vm.tool) {
                                    Tool.PICK -> {
                                        val v = vm.readBlock(t)[sy * n + sx]
                                        if (v >= 0) vm.color = v
                                    }
                                    Tool.FILL -> vm.fill(t, sx, sy)
                                    Tool.PEN -> {
                                        vm.beginStroke(t)
                                        vm.setPixels(t, listOf(Triple(sx, sy, vm.color)))
                                        var lx = sx; var ly = sy
                                        while (true) {
                                            val ev = awaitPointerEvent()
                                            val ch = ev.changes.firstOrNull() ?: break
                                            if (!ch.pressed) break
                                            ch.consume()
                                            val (x, y) = cellAt(ch.position)
                                            if (x != lx || y != ly) {
                                                // лінія між точками, щоб не було пропусків
                                                val steps = max(abs(x - lx), abs(y - ly))
                                                val pts = ArrayList<Triple<Int, Int, Int>>()
                                                for (k in 1..steps) {
                                                    val ix = lx + (x - lx) * k / steps
                                                    val iy = ly + (y - ly) * k / steps
                                                    if (ix in 0 until n && iy in 0 until m) pts.add(Triple(ix, iy, vm.color))
                                                }
                                                if (pts.isNotEmpty()) vm.setPixels(t, pts)
                                                lx = x; ly = y
                                            }
                                        }
                                        vm.endStroke()
                                    }
                                }
                            }
                        },
                ) {
                    val cell = size.width / n
                    for (y in 0 until m) for (x in 0 until n) {
                        val v = px.getOrElse(y * n + x) { -1 }
                        val c = if (v < 0) Color(0xFF333333) else Color(vm.pal[(pb + v) and 0xFF])
                        drawRect(c, Offset(x * cell, y * cell), Size(cell + 0.5f, cell + 0.5f))
                    }
                    if (showGrid && cell >= 6f) {
                        val thin = Color(0x33FFFFFF); val thick = Color(0x99FFFFFF)
                        for (i in 1 until n) {
                            val c = if (i % 8 == 0) thick else thin
                            drawLine(c, Offset(i * cell, 0f), Offset(i * cell, size.height))
                        }
                        for (i in 1 until m) {
                            val c = if (i % 8 == 0) thick else thin
                            drawLine(c, Offset(0f, i * cell), Offset(size.width, i * cell))
                        }
                    }
                }
            }
        }

        // --- інструменти ---
        Column(Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            ScrollRow {
                Tool.entries.forEach { tl ->
                    if (vm.tool == tl) Btn("✓ ${tl.title}") {} else OBtn(tl.title) { vm.tool = tl }
                }
            }
            ScrollRow {
                OBtn("↶ Скасувати") { vm.undo() }
                OBtn("↷") { vm.redo() }
                OBtn("⇋ Дзеркало") { vm.flip(t, true) }
                OBtn("⇅ Перевернути") { vm.flip(t, false) }
                OBtn(if (showGrid) "Сітка ✓" else "Сітка") { showGrid = !showGrid }
            }
            ScrollRow {
                OBtn("◀ Попер. блок") { vm.editor = shift(vm, t, -1) }
                OBtn("Наст. блок ▶") { vm.editor = shift(vm, t, 1) }
            }

            // --- кольори ---
            if (f.bpp < 8) {
                val maxRow = 256 / f.colors - 1
                ScrollRow {
                    Text("Колір ${vm.color}", fontSize = 13.sp)
                    OBtn("◀") { vm.palRow = if (vm.palRow > 0) vm.palRow - 1 else maxRow }
                    Text("Палітра ${vm.palRow}", fontSize = 13.sp)
                    OBtn("▶") { vm.palRow = if (vm.palRow < maxRow) vm.palRow + 1 else 0 }
                }
            }
            val count = minOf(f.colors, 256)
            val perRow = if (count <= 4) count else if (count <= 16) 8 else 16
            for (r in 0 until (count + perRow - 1) / perRow) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    for (k in 0 until perRow) {
                        val i = r * perRow + k
                        if (i < count) {
                            val c = Color(vm.pal[(pb + i) and 0xFF])
                            Box(
                                Modifier.weight(1f).aspectRatio(if (count <= 16) 1.4f else 1f).background(c)
                                    .border(if (vm.color == i) 3.dp else 1.dp, if (vm.color == i) Accent else Color(0x44FFFFFF))
                                    .clickable { vm.color = i },
                                contentAlignment = Alignment.Center,
                            ) {
                                if (count <= 16) Text(
                                    "$i", fontSize = 11.sp,
                                    color = if (((vm.pal[(pb + i) and 0xFF] shr 8) and 255) > 140) Color.Black else Color.White,
                                )
                            }
                        } else Box(Modifier.weight(1f))
                    }
                }
            }
            Hint("Олівцем малюй пальцем. «Наст. блок» переходить до сусіднього блоку тайлів. Зміни одразу потрапляють у ROM (але на диск — лише після «Зберегти»).")
        }
    }
}

private fun shift(vm: AppVm, t: EditorTarget, dir: Int): EditorTarget {
    var tx = t.tx + dir * t.bw
    var ty = t.ty
    if (tx < 0) { ty -= t.bh; tx = maxOf(0, t.cols - t.bw) }
    if (tx + t.bw > t.cols) { tx = 0; ty += t.bh }
    var base = t.base
    if (ty < 0) { base -= t.cols * t.bh * vm.fmt.bytesPerTile; ty = 0 }
    return t.copy(base = maxOf(0, base), tx = tx, ty = ty)
}
