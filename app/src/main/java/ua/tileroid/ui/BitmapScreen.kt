package ua.tileroid.ui

import androidx.activity.compose.BackHandler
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ua.tileroid.AppVm
import ua.tileroid.core.BitmapSpec
import ua.tileroid.core.BmpKind
import ua.tileroid.core.hex
import ua.tileroid.core.parseHex

/** Картинка, записана рядок за рядком (текстури NDS, 16-бітні фони): те саме полотно з інструментами. */
@Composable
fun BitmapScreen(vm: AppVm, s: BitmapSpec) {
    BackHandler { vm.closeBitmap() }
    val m = vm.bitmapModel ?: return
    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text("Картинка", fontWeight = FontWeight.Bold, color = Accent, fontSize = 17.sp)
                Text(
                    "0x${hex(s.base)} • ${s.w}×${s.h} • ${s.kind.title.substringBefore(" (")}",
                    fontSize = 12.sp, color = Color(0xFF9AA3AD), maxLines = 1,
                )
            }
            Btn("Готово") { vm.closeBitmap() }
        }
        key(m) { CanvasScreen(vm, m, editor = true) }
    }
}

/** Діалог: де лежить картинка, її розмір і формат. */
@Composable
fun BitmapDialog(vm: AppVm, onDismiss: () -> Unit) {
    val last = remember { vm.lastBitmapSpec() }
    var addr by remember { mutableStateOf(hex(last.base)) }
    var w by remember { mutableStateOf(last.w.toString()) }
    var h by remember { mutableStateOf(last.h.toString()) }
    var kind by remember { mutableStateOf(last.kind) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Відкрити картинку") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Hint("Для графіки, яка лежить не тайлами 8×8, а рядок за рядком: текстури NDS, 16-бітні фони й заставки.")
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Field(addr, { addr = it }, "Адреса (hex)", Modifier.weight(1f), hexKeyboard = true)
                    OBtn("Від курсора") { addr = hex(vm.cursor) }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Field(w, { w = it }, "Ширина, пікс.", Modifier.weight(1f), number = true)
                    Field(h, { h = it }, "Висота, пікс.", Modifier.weight(1f), number = true)
                }
                WrapRow {
                    listOf(8, 16, 32, 64, 128, 256).forEach { n -> OBtn("$n") { w = "$n"; h = "$n" } }
                }
                Text("Формат", fontSize = 13.sp)
                Column {
                    BmpKind.entries.forEach { k -> FilterChip(kind == k, { kind = k }, label = { Text(k.title) }) }
                }
                Hint(
                    when (kind) {
                        BmpKind.A3I5, BmpKind.A5I3 -> "Палітру для неї завантаж на вкладці «Палітра» (з ROM або файла). Змінені пікселі стають непрозорими, решта зберігає свою прозорість."
                        BmpKind.D16 -> "Колір записаний у кожному пікселі. Малюєш кольором з палітри — він перетворюється на 16-бітний."
                        else -> "Кольори беруться з поточної палітри."
                    },
                )
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val a = parseHex(addr); val ww = w.toIntOrNull(); val hh = h.toIntOrNull()
                if (a == null || ww == null || hh == null || ww <= 0 || hh <= 0) { vm.toast("Вкажи адресу (hex), ширину й висоту"); return@TextButton }
                onDismiss()
                vm.startBitmap(BitmapSpec(a, ww, hh, kind))
            }) { Text("Відкрити") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Скасувати") } },
    )
}
