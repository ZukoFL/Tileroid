package ua.tileroid.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ua.tileroid.AppVm
import ua.tileroid.R
import ua.tileroid.core.Pal
import ua.tileroid.core.PalType
import ua.tileroid.core.hex

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun PaletteScreen(vm: AppVm) {
    val f = vm.fmt
    val pb = vm.palBase
    val sel = (pb + vm.color) and 0xFF
    val group = if (f.bpp >= 8) 256 else f.colors
    var editIndex by remember { mutableStateOf<Int?>(null) }
    var romDialog by remember { mutableStateOf<Boolean?>(null) } // false — завантажити, true — записати

    val openPal = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(vm::openPaletteFile) }
    val savePal = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) {
        it?.let { u -> vm.saveBytes(u, Pal.toJasc(vm.pal).toByteArray(), "Палітру") }
    }

    val landscape = LocalConfiguration.current.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
    @Composable
    fun Grid(modifier: Modifier) {
        // --- сітка 16×16 ---
        Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            for (r in 0 until 16) Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                for (c in 0 until 16) {
                    val i = r * 16 + c
                    val inGroup = i >= pb && i < pb + group
                    Box(
                        Modifier.weight(1f).aspectRatio(1f).background(Color(vm.pal[i]))
                            .border(
                                if (i == sel) 3.dp else if (inGroup && f.bpp < 8) 1.dp else 0.dp,
                                if (i == sel) Accent else Color(0xAAFFFFFF),
                            )
                            .combinedClickable(
                                onClick = { vm.selectSwatch(i) },
                                onLongClick = { vm.selectSwatch(i); editIndex = i },
                            ),
                    )
                }
            }
        }

    }
    @Composable
    fun Controls() {
        // --- кнопки ---
        ScrollRow(center = true) {
            IconBtn(R.drawable.ic_pal_load, "Завантажити палітру з ROM") { romDialog = false }
            IconBtn(R.drawable.ic_pal_write, "Записати палітру в ROM") { romDialog = true }
            IconBtn(R.drawable.ic_bar_open, "Відкрити файл палітри") { openPal.launch(arrayOf("*/*")) }
            IconBtn(R.drawable.ic_bar_save, "Зберегти .pal") { savePal.launch("palette.pal") }
            IconMenuBtn(
                R.drawable.ic_tool_sel_color, "Стандартні палітри",
                listOf(
                    MenuItem("Сіра палітра") { vm.grayPalette() },
                    MenuItem("Сіра зворотна (білий → чорний)") { vm.grayReversePalette() },
                    MenuItem("Tile Layer Pro") { vm.loadPalette(Pal.TILE_LAYER_PRO, 0); vm.toast("Завантажено палітру Tile Layer Pro") },
                    MenuItem("Game Boy (зелена)") { vm.loadPalette(Pal.GAME_BOY, 0); vm.toast("Палітра Game Boy: 4 зелені відтінки в кожному ряду") },
                    MenuItem("VGA / Windows (16)") { vm.loadPalette(Pal.VGA16, 0); vm.toast("16 кольорів VGA в кожному ряду") },
                    MenuItem("Контрастна") { vm.loadPalette(Pal.CONTRAST, 0); vm.toast("Контрастна: сусідні номери кольорів дуже різні") },
                    MenuItem("Кольори NES (64)") { vm.loadPalette(Pal.NES_MASTER, 0); vm.toast("Завантажено 64 кольори NES у слоти 0–63") },
                ),
            )
        }
        val c = vm.pal[sel]
        Text(
            "Колір №$sel • #%06X • BGR555 0x${hex(Pal.toBgr555(c), 4)}".format(c and 0xFFFFFF),
            fontSize = 12.sp, color = Color(0xFFB8E6F5), textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
        )
        Column(Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) {
            Hint(
                "Торкнись кольору — малювати ним; утримуй — змінити колір. Рамкою виділено поточний ряд палітри.\n" +
                    "Значки: завантажити з ROM, записати в ROM, відкрити файл (.pal JASC / CrystalTile2 / RIFF, .act, .gpl), зберегти .pal, стандартні палітри.",
            )
        }
    }
    if (landscape) {
        // ландшафт: квадратна сітка на всю висоту ліворуч, кнопки й підказки праворуч
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val side = minOf(maxHeight - 20.dp, maxWidth * 0.55f)
            Row(Modifier.fillMaxSize()) {
                Grid(Modifier.padding(10.dp).width(side))
                Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()).padding(top = 10.dp)) { Controls() }
            }
        }
    } else {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            Grid(Modifier.padding(10.dp))
            Controls()
        }
    }

    editIndex?.let { i -> ColorEditorDialog(vm, i) { editIndex = null } }
    romDialog?.let { write -> RomPaletteDialog(vm, write) { romDialog = null } }
}

/** Редактор одного кольору палітри (відкривається утриманням кольору). */
@Composable
fun ColorEditorDialog(vm: AppVm, index: Int, onDismiss: () -> Unit) {
    val c = vm.pal[index]
    var hexText by remember { mutableStateOf("") }
    LaunchedEffect(index, c) { hexText = "%06X".format(c and 0xFFFFFF) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Колір №$index") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Box(Modifier.size(52.dp).background(Color(c)).border(1.dp, Color.White))
                    Column {
                        Text("RGB: ${Pal.r(c)}, ${Pal.g(c)}, ${Pal.b(c)}", fontSize = 13.sp)
                        Text(
                            "BGR555: 0x${hex(Pal.toBgr555(c), 4)} (у ROM: ${hex(Pal.toBgr555(c) and 255, 2)} ${hex(Pal.toBgr555(c) shr 8, 2)})",
                            style = Mono.copy(fontSize = 12.sp),
                        )
                    }
                }
                // повзунки по 32 рівні — як на GBA / NDS / SNES
                listOf("R" to 16, "G" to 8, "B" to 0).forEach { (name, sh) ->
                    val v = ((c shr sh) and 255) * 31 / 255
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("$name ${v.toString().padStart(2)}", style = Mono, modifier = Modifier.width(44.dp))
                        Slider(
                            value = v.toFloat(), valueRange = 0f..31f, steps = 30,
                            onValueChange = { nv ->
                                val x = (nv.toInt() * 255 + 15) / 31
                                vm.setPalColor(index, (c and (255 shl sh).inv()) or (x shl sh) or (0xFF shl 24))
                            },
                            modifier = Modifier.weight(1f).height(32.dp),
                        )
                    }
                }
                Field(hexText, { hexText = it }, "HEX RRGGBB", Modifier.fillMaxWidth(), hexKeyboard = true) {
                    hexText.removePrefix("#").toIntOrNull(16)?.let { vm.setPalColor(index, it or (0xFF shl 24)) }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                hexText.removePrefix("#").toIntOrNull(16)?.let { vm.setPalColor(index, it or (0xFF shl 24)) }
                onDismiss()
            }) { Text("Готово") }
        },
    )
}

/** Завантаження палітри з ROM або запис у ROM. */
@Composable
private fun RomPaletteDialog(vm: AppVm, write: Boolean, onDismiss: () -> Unit) {
    var addr by remember { mutableIntStateOf(vm.cursor) }
    var type by remember {
        mutableStateOf(if (vm.info?.system?.contains("Genesis") == true) PalType.MD else if (vm.fmtId == "2nes") PalType.NES else PalType.BGR555)
    }
    var count by remember { mutableIntStateOf(16) }
    val at = if (count >= 256) 0 else vm.palBase
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (write) "Записати палітру в ROM" else "Завантажити палітру з ROM") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    HexAddrField(addr, "Адреса", Modifier.width(110.dp)) { addr = it }
                    OBtn("Курсор") { addr = vm.cursor }
                    OBtn("Екран") { addr = vm.offset }
                }
                ScrollRow {
                    Dropdown("", PalType.entries, type, { it.title }) { type = it }
                }
                ScrollRow {
                    Text("Кольорів:", fontSize = 13.sp)
                    listOf(4, 16, 32, 256).forEach { v -> if (v == count) Btn("$v") {} else OBtn("$v") { count = v } }
                }
                Hint(
                    (if (write) "Візьму $count кольорів зі слота №$at і запишу ${count * type.bytesPerColor} байтів у 0x${hex(addr)}."
                    else "Кольори ляжуть у слоти з №$at.") +
                        "\nGBA/NDS: 32 байти на 16 кольорів (BGR555). NES: байти-номери кольорів, по 4 на ряд.",
                )
            }
        },
        confirmButton = {
            TextButton(onClick = {
                if (write) vm.writePalToBuf(addr, at, count, type) else vm.loadPalFromBuf(addr, count, type, at)
                onDismiss()
            }) { Text(if (write) "Записати" else "Завантажити") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Скасувати") } },
    )
}
