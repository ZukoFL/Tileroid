package ua.tileroid.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ua.tileroid.AppVm
import ua.tileroid.core.FontSpec
import ua.tileroid.core.hex
import ua.tileroid.core.parseHex

/** Редактор шрифту: усі символи на одному полотні, у кожного — своя клітинка. */
@Composable
fun FontScreen(vm: AppVm, s: FontSpec) {
    BackHandler { vm.closeFont() }
    val m = vm.fontModel ?: return
    // рамки символів і позначка ширини (зелена лінія) поверх полотна
    LaunchedEffect(m) {
        m.overlay = { sc, px0, py0 ->
            val c = vm.fontCols
            val rev = vm.fontRev // читаємо, щоб перемальовувалось після зміни ширини
            if (rev >= 0) for (i in 0 until s.count) {
                val x0 = px0 + (i % c) * s.cellW * sc; val y0 = py0 + (i / c) * s.cellH * sc
                val cw = s.cellW * sc; val ch = s.cellH * sc
                if (x0 > size.width || y0 > size.height || x0 + cw < 0 || y0 + ch < 0) continue
                val sel = i == vm.fontGlyph
                drawRect(if (sel) Color(0xFFFFD54F) else Color(0x66FFFFFF), Offset(x0, y0), Size(cw, ch), style = Stroke(if (sel) 3f else 1f))
                if (s.widthByte >= 0 && sc >= 1.5f) {
                    val w = vm.fontWidth(i).coerceIn(0, s.cellW)
                    drawLine(Color(0xFF4CE08A), Offset(x0 + w * sc, y0), Offset(x0 + w * sc, y0 + ch), strokeWidth = 2f)
                }
            }
        }
    }
    Column(Modifier.fillMaxSize()) {
        val landscape = LocalConfiguration.current.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
        val g = vm.fontGlyph
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            val info = "0x${hex(s.base)} • ${s.count} символів • ${s.cellW}×${s.cellH}"
            if (landscape) Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                Text("Шрифт", fontWeight = FontWeight.Bold, color = Accent, fontSize = 16.sp)
                Text("   $info", fontSize = 12.sp, color = Color(0xFF9AA3AD), maxLines = 1)
            } else Column(Modifier.weight(1f)) {
                Text("Шрифт", fontWeight = FontWeight.Bold, color = Accent, fontSize = 17.sp)
                Text(info, fontSize = 12.sp, color = Color(0xFF9AA3AD), maxLines = 1)
            }
            Btn("Готово") { vm.closeFont() }
        }
        // вибраний символ і його ширина
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
        ) {
            RoundBtn("◀") { vm.fontGlyph = (g - 1).coerceAtLeast(0) }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("Символ №$g", fontSize = 13.sp, maxLines = 1)
                Text(hex(s.glyphOff(g)), fontSize = 11.sp, color = Color(0xFF9AA3AD), maxLines = 1)
            }
            RoundBtn("▶") { vm.fontGlyph = (g + 1).coerceAtMost(s.count - 1) }
            if (s.widthByte >= 0) {
                val rev = vm.fontRev
                val w = remember(rev, g) { vm.fontWidth(g) }
                Spacer(Modifier.width(10.dp))
                Text("Ширина", fontSize = 13.sp, color = Color(0xFF4CE08A))
                RoundBtn("−") { vm.setFontWidth(g, w - 1) }
                Text("$w", fontSize = 16.sp, fontWeight = FontWeight.Bold)
                RoundBtn("+") { vm.setFontWidth(g, w + 1) }
            }
        }
        key(m) { CanvasScreen(vm, m, editor = true) }
    }
}

/** Невелика кругла кнопка з текстом. */
@Composable
private fun RoundBtn(text: String, onClick: () -> Unit) {
    Box(
        Modifier.size(38.dp).clip(CircleShape).border(1.dp, Color(0xFF8A939C), CircleShape).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Text(text, fontSize = 16.sp, color = Accent) }
}

/** Діалог: де лежить шрифт і як він записаний. */
@Composable
fun FontDialog(vm: AppVm, onDismiss: () -> Unit) {
    val (last, lastCols) = remember { vm.lastFontSpec() }
    var addr by remember { mutableStateOf(hex(last.base)) }
    var count by remember { mutableStateOf(last.count.toString()) }
    var cols by remember { mutableStateOf(lastCols.toString()) }
    var cw by remember { mutableStateOf(last.cellW) }
    var ch by remember { mutableStateOf(last.cellH) }
    var le by remember { mutableStateOf(last.le) }
    var wb by remember { mutableStateOf(if (last.widthByte >= 0) last.widthByte.toString() else "") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Відкрити шрифт") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Hint("Шрифт, де кожен символ — клітинка 1 біт на піксель (як у Golden Sun). Адреса — початок першого символу.")
                WrapRow {
                    OBtn("Golden Sun") { cw = 16; ch = 16; le = true; wb = "4" }
                    OBtn("Від курсора") { addr = hex(vm.cursor) }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Field(addr, { addr = it }, "Адреса (hex)", Modifier.weight(1f), hexKeyboard = true)
                    Field(count, { count = it }, "Символів", Modifier.weight(1f), number = true)
                }
                Text("Розмір символу", fontSize = 13.sp)
                WrapRow {
                    listOf(8 to 8, 8 to 16, 16 to 16).forEach { (w, h) ->
                        FilterChip(cw == w && ch == h, { cw = w; ch = h }, label = { Text("$w×$h") })
                    }
                }
                Text("Порядок байтів у рядку", fontSize = 13.sp)
                WrapRow {
                    FilterChip(le, { le = true }, label = { Text("Молодший першим (GBA)") })
                    FilterChip(!le, { le = false }, label = { Text("Старший першим") })
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Field(wb, { wb = it }, "Байт ширини", Modifier.weight(1f), number = true)
                    Field(cols, { cols = it }, "У ряд", Modifier.weight(1f), number = true)
                }
                Hint("«Байт ширини» — номер байта в символі, де гра зберігає його ширину (у Golden Sun — 4). Порожнє — ширини немає.")
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val a = parseHex(addr)
                val n = count.toIntOrNull()
                if (a == null || n == null || n <= 0) { vm.toast("Вкажи адресу (hex) і кількість символів"); return@TextButton }
                val w = wb.toIntOrNull()?.takeIf { it in 0 until cw / 8 * ch } ?: -1
                onDismiss()
                vm.startFont(FontSpec(a, n, cw, ch, le, w), cols.toIntOrNull() ?: 16)
            }) { Text("Відкрити") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Скасувати") } },
    )
}
