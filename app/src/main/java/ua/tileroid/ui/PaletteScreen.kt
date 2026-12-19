package ua.tileroid.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import ua.tileroid.core.Pal
import ua.tileroid.core.PalType
import ua.tileroid.core.hex

@Composable
fun PaletteScreen(vm: AppVm) {
    val f = vm.fmt
    val pb = vm.palBase
    val sel = (pb + vm.color) and 0xFF
    val group = if (f.bpp >= 8) 256 else f.colors

    val openPal = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(vm::openPaletteFile) }
    val savePal = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) {
        it?.let { u -> vm.saveBytes(u, Pal.toJasc(vm.pal).toByteArray(), "Палітру") }
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        // --- сітка 16×16 ---
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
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
                            .clickable { vm.selectSwatch(i) },
                    )
                }
            }
        }
        Hint("  Торкнись кольору, щоб вибрати його для малювання. Рамкою виділено поточний ряд палітри.")

        ColorEditor(vm, sel)

        LoadFromRom(vm, pb)

        Section("Файли палітр") {
            Hint("Відкриває .pal (JASC / CrystalTile2 / RIFF), .act, .gpl, а також «сирі» BGR555-палітри.")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Btn("Відкрити файл") { openPal.launch(arrayOf("*/*")) }
                Btn("Зберегти .pal") { savePal.launch("palette.pal") }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OBtn("Сіра палітра") { vm.grayPalette() }
                OBtn("Кольори NES (64)") { vm.loadPalette(Pal.NES_MASTER, 0); vm.toast("Завантажено 64 кольори NES у слоти 0–63") }
            }
        }
    }
}

@Composable
private fun ColorEditor(vm: AppVm, sel: Int) {
    val c = vm.pal[sel]
    var hexText by remember { mutableStateOf("") }
    LaunchedEffect(sel, c) { hexText = "%06X".format(c and 0xFFFFFF) }
    Section("Колір №$sel") {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.size(56.dp).background(Color(c)).border(1.dp, Color.White))
            Column {
                Text("RGB: ${Pal.r(c)}, ${Pal.g(c)}, ${Pal.b(c)}", fontSize = 13.sp)
                Text("BGR555: 0x${hex(Pal.toBgr555(c), 4)}  (у ROM: ${hex(Pal.toBgr555(c) and 255, 2)} ${hex(Pal.toBgr555(c) shr 8, 2)})", fontSize = 13.sp, style = Mono)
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
                        val nc = (c and (255 shl sh).inv()) or (x shl sh) or (0xFF shl 24)
                        vm.setPalColor(sel, nc)
                    },
                    modifier = Modifier.weight(1f).height(32.dp),
                )
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Field(hexText, { hexText = it }, "HEX RRGGBB", Modifier.width(150.dp), hexKeyboard = true) {
                hexText.removePrefix("#").toIntOrNull(16)?.let { vm.setPalColor(sel, it or (0xFF shl 24)) }
            }
            OBtn("Застосувати") {
                hexText.removePrefix("#").toIntOrNull(16)?.let { vm.setPalColor(sel, it or (0xFF shl 24)) }
            }
        }
    }
}

@Composable
private fun LoadFromRom(vm: AppVm, pb: Int) {
    var addr by remember { mutableIntStateOf(vm.cursor) }
    var type by remember { mutableStateOf(if (vm.info?.system?.contains("Genesis") == true) PalType.MD else if (vm.fmtId == "2nes") PalType.NES else PalType.BGR555) }
    var count by remember { mutableIntStateOf(16) }
    Section("Палітра в ROM") {
        Hint(
            "Палітра GBA/NDS — це 32 байти на 16 кольорів (BGR555). У NES — 32 байти-номери кольорів " +
                "(по 4 на ряд). Торкнись тайла на вкладці «Тайли», щоб поставити туди курсор, і натисни «З курсора».",
        )
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            HexAddrField(addr, "Адреса", Modifier.width(130.dp)) { addr = it }
            OBtn("З курсора") { addr = vm.cursor }
            OBtn("З екрана") { addr = vm.offset }
        }
        ScrollRow {
            Dropdown("", PalType.entries, type, { it.title }) { type = it }
            Dropdown("К-сть: ", listOf(4, 16, 32, 256), count, { "$it" }) { count = it }
        }
        val at = if (count >= 256) 0 else pb
        Hint("Кольори ляжуть у слоти з №$at.")
        ScrollRow {
            Btn("Завантажити") { vm.loadPalFromBuf(addr, count, type, at) }
            Btn("Записати в ROM") {
                vm.confirm = ua.tileroid.Confirm(
                    "Записати палітру?",
                    "$count кольорів зі слота №$at будуть записані в ROM за адресою 0x${hex(addr)} (${count * type.bytesPerColor} байтів).",
                    "Записати",
                ) { vm.writePalToBuf(addr, at, count, type) }
            }
        }
    }
}
