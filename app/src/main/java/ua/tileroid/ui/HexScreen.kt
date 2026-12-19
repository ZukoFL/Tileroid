package ua.tileroid.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ua.tileroid.AppVm
import ua.tileroid.Tab
import ua.tileroid.core.hex
import ua.tileroid.core.parseHexBytes

@Composable
fun HexScreen(vm: AppVm) {
    val b = vm.buf ?: return
    val hc = vm.hexCols
    var rows by remember { mutableStateOf(16) }
    var edit by remember { mutableStateOf("") }
    var find by remember { mutableStateOf("") }
    var findText by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize()) {
        OffsetBar(vm, listOf("−ряд" to -hc, "+ряд" to hc, "−стор" to -hc * rows, "+стор" to hc * rows, "−1Б" to -1, "+1Б" to 1))
        ScrollRow {
            Text("  Ширина:", fontSize = 13.sp)
            listOf(8, 16).forEach { w -> if (hc == w) Btn("$w") {} else OBtn("$w") { vm.hexCols = w } }
            OBtn("Курсор → екран") { vm.goto(vm.cursor - vm.cursor % hc) }
            OBtn("Показати в тайлах") { vm.goto(vm.cursor); vm.tab = Tab.TILES }
        }

        BoxWithConstraints(
            Modifier.weight(1f).fillMaxWidth().background(Color(0xFF0B0D10)).padding(horizontal = 6.dp)
                .pointerInput(hc) {
                    var acc = 0f
                    val rowPx = 22.dp.toPx()
                    detectVerticalDragGestures(onDragStart = { acc = 0f }) { ch, dy ->
                        ch.consume(); acc += dy
                        while (acc <= -rowPx) { acc += rowPx; vm.move(hc) }
                        while (acc >= rowPx) { acc -= rowPx; vm.move(-hc) }
                    }
                },
        ) {
            val rowH = 22.dp
            val n = maxOf(1, (maxHeight / rowH).toInt())
            SideEffect { rows = n }
            val data = remember(vm.rev, vm.offset, hc, n, b) { b.read(vm.offset, hc * n) }
            val text = remember(data, vm.table) {
                (0 until n).map { r -> vm.decode(data.copyOfRange(r * hc, r * hc + hc)) }
            }
            val cellW = if (hc == 16) 19.dp else 24.dp
            val fs = if (hc == 16) 11.sp else 13.sp
            Column {
                for (r in 0 until n) {
                    val rowOff = vm.offset + r * hc
                    if (rowOff >= b.size) break
                    Row(Modifier.height(rowH), verticalAlignment = Alignment.CenterVertically) {
                        Text(hex(rowOff), style = Mono.copy(fontSize = fs), color = Color(0xFF7D8590), modifier = Modifier.width(if (hc == 16) 50.dp else 60.dp))
                        for (k in 0 until hc) {
                            val o = rowOff + k
                            val inside = o < b.size
                            val selected = o == vm.cursor
                            Text(
                                if (inside) hex(data[r * hc + k].toInt() and 255, 2) else "  ",
                                style = Mono.copy(fontSize = fs),
                                color = if (selected) Color.Black else if (inside && data[r * hc + k].toInt() == 0) Color(0xFF5C6370) else Color(0xFFE6EDF3),
                                modifier = Modifier.width(cellW)
                                    .background(if (selected) Accent else Color.Transparent)
                                    .clickable(enabled = inside) { vm.cursor = o }
                                    .padding(horizontal = 2.dp),
                            )
                        }
                        Text(
                            text[r].replace('\n', '↵'), style = Mono.copy(fontSize = fs), color = Color(0xFF9CC7FF),
                            maxLines = 1, overflow = TextOverflow.Clip, modifier = Modifier.padding(start = 6.dp),
                        )
                    }
                }
            }
        }

        // --- курсор і редагування ---
        Column(
            Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer).padding(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            val c = vm.cursor
            if (c < b.size) {
                val v8 = b[c]
                val v16 = if (c + 1 < b.size) b.u16(c) else 0
                val v32 = if (c + 3 < b.size) b.u32(c) else 0L
                Text(
                    "Курсор 0x${hex(c)} = ${hex(v8, 2)} ($v8) • u16 ${hex(v16, 4)} • u32 ${hex(v32, 8)}",
                    style = Mono.copy(fontSize = 12.sp), maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Field(edit, { edit = it }, "Байти, напр. A9 00 8D", Modifier.weight(1f), hexKeyboard = true)
                Btn("Записати") {
                    val bytes = parseHexBytes(edit)
                    if (bytes == null) vm.toast("Введи парну кількість hex-цифр")
                    else if (vm.write(vm.cursor, bytes)) { vm.cursor = minOf(vm.cursor + bytes.size, b.size - 1); edit = "" }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Field(find, { find = it }, if (findText) "Шукати текст" else "Шукати hex", Modifier.weight(1f), hexKeyboard = !findText)
                OBtn(if (findText) "Aa" else "HEX") { findText = !findText }
                Btn("Далі") {
                    val pat = if (findText) vm.encode(find) else parseHexBytes(find)
                    if (pat == null || pat.isEmpty()) vm.toast("Нічого шукати") else vm.searchHex(pat, vm.cursor + 1)
                }
            }
        }
    }
}
