package ua.tileroid.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ua.tileroid.AppVm
import ua.tileroid.Confirm
import ua.tileroid.Tab
import ua.tileroid.core.hex

@Composable
fun TextScreen(vm: AppVm) {
    val b = vm.buf ?: return
    var editTable by remember { mutableStateOf(false) }
    var tableText by remember { mutableStateOf(vm.table?.text ?: "") }
    var query by remember { mutableStateOf("") }
    var rel by remember { mutableStateOf(vm.relWord) }
    var wide by remember { mutableStateOf(false) }
    var insert by remember { mutableStateOf("") }
    var dumpLen by remember { mutableStateOf("1000") }
    var previewLen by remember { mutableIntStateOf(512) }

    val openTbl = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(vm::openTableFile) }
    val saveTbl = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) {
        it?.let { u -> vm.saveBytes(u, (vm.table?.text ?: "").toByteArray(), "Таблицю") }
    }
    val saveDump = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) {
        it?.let { u ->
            val len = (dumpLen.toIntOrNull() ?: 1000).coerceIn(1, 16 shl 20)
            vm.saveBytes(u, vm.decode(b.read(vm.offset, minOf(len, b.size - vm.offset))).toByteArray(), "Текст")
        }
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Section("Таблиця символів (.tbl)") {
            val t = vm.table
            Text(if (t == null) "Без таблиці: показую ASCII" else "Завантажено: ${t.size} символів", fontSize = 13.sp)
            ScrollRow {
                Btn("Відкрити .tbl") { openTbl.launch(arrayOf("*/*")) }
                OBtn("Зберегти") { saveTbl.launch("table.tbl") }
                OBtn(if (editTable) "Сховати" else "Редагувати") { tableText = vm.table?.text ?: ""; editTable = !editTable }
                OBtn("Без таблиці") { vm.setTableText(""); tableText = "" }
            }
            if (editTable) {
                Hint("Формат: 41=A (байт=символ), 8140=あ (кілька байтів), /FF=<END> (кінець рядка), *FE (новий рядок).")
                Field(tableText, { tableText = it }, "Текст таблиці", Modifier.fillMaxWidth(), single = false, hexKeyboard = false)
                Btn("Застосувати") { vm.setTableText(tableText) }
            }
        }

        Section("Текст з адреси 0x${hex(vm.offset)}") {
            ScrollRow {
                OBtn("◀ −$previewLen") { vm.move(-previewLen) }
                OBtn("+$previewLen ▶") { vm.move(previewLen) }
                OBtn("З курсора") { vm.goto(vm.cursor) }
                Dropdown("Байтів: ", listOf(256, 512, 2048), previewLen, { "$it" }) { previewLen = it }
            }
            val txt = remember(vm.rev, vm.offset, vm.table, previewLen, b) { vm.decode(b.read(vm.offset, minOf(previewLen, b.size - vm.offset))) }
            SelectionContainer {
                Text(
                    txt, style = Mono.copy(fontSize = 13.sp, lineHeight = 18.sp),
                    modifier = Modifier.fillMaxWidth().background(Color(0xFF0B0D10)).padding(8.dp),
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Field(dumpLen, { dumpLen = it }, "Байтів", Modifier.width(110.dp), number = true)
                OBtn("Вивантажити в .txt") { saveDump.launch("text_${hex(vm.offset)}.txt") }
            }
        }

        Section("Пошук тексту") {
            Hint("Шукає слово, закодоване поточною таблицею (або ASCII, якщо таблиці немає).")
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Field(query, { query = it }, "Текст", Modifier.weight(1f)) { vm.searchText(query) }
                Btn("Знайти") { vm.searchText(query) }
            }
            Hits(vm.textHits.take(100)) { o -> Text("0x${hex(o)}", style = Mono, modifier = Modifier.clickable { vm.goto(o); vm.cursor = o }.padding(4.dp)) }
        }

        Section("Відносний пошук") {
            Hint(
                "Знаходить текст, навіть коли не знаєш таблицю. Введи слово, яке точно є в грі " +
                    "(наприклад MEGA або Start), одними великими або одними малими літерами. Потім натисни «Таблиця», " +
                    "щоб автоматично створити .tbl для всього алфавіту.",
            )
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Field(rel, { rel = it }, "Слово", Modifier.weight(1f)) { vm.relativeSearch(rel.replace(" ", ""), wide) }
                Btn("Шукати") { vm.relativeSearch(rel.replace(" ", ""), wide) }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Switch(checked = wide, onCheckedChange = { wide = it })
                Text("  16 біт на символ (часто в NDS / японських іграх)", fontSize = 13.sp)
            }
            vm.relHits.take(60).forEach { h ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("0x${hex(h.off)}", style = Mono, modifier = Modifier.width(80.dp))
                    Text(
                        "«${vm.relWord.first()}» = ${hex((vm.relWord.first().code + h.delta) and if (vm.relWide) 0xFFFF else 0xFF, if (vm.relWide) 4 else 2)}",
                        fontSize = 12.sp, modifier = Modifier.weight(1f),
                    )
                    OBtn("Перейти") { vm.goto(h.off); vm.cursor = h.off; vm.tab = Tab.HEX }
                    OBtn("Таблиця") { vm.tableFromRelative(h); tableText = vm.table?.text ?: "" }
                }
            }
        }

        Section("Записати текст у курсор 0x${hex(vm.cursor)}") {
            Hint("Текст кодується таблицею. Сирий байт пиши як [FF]. Стежи, щоб новий текст не був довшим за старий, бо перезапише сусідні дані.")
            Field(insert, { insert = it }, "Новий текст", Modifier.fillMaxWidth(), single = false)
            val miss = ArrayList<Char>()
            val bytes = vm.encode(insert, miss)
            Text(
                "${bytes.size} байтів" + if (miss.isNotEmpty()) " • немає в таблиці: ${miss.distinct().joinToString("")}" else "",
                fontSize = 12.sp, color = if (miss.isEmpty()) Color(0xFF9AA3AD) else Color(0xFFFF8A80),
            )
            Btn("Записати", enabled = bytes.isNotEmpty()) {
                val old = vm.decode(b.read(vm.cursor, bytes.size))
                vm.confirm = Confirm(
                    "Записати текст?",
                    "${bytes.size} байтів у 0x${hex(vm.cursor)}.\n\nЗараз там: $old",
                    "Записати",
                ) { vm.write(vm.cursor, bytes) }
            }
        }
    }
}

@Composable
fun <T> Hits(items: List<T>, row: @Composable (T) -> Unit) {
    if (items.isEmpty()) return
    Column(Modifier.fillMaxWidth().background(Color(0xFF0B0D10)).padding(4.dp)) { items.forEach { row(it) } }
}
