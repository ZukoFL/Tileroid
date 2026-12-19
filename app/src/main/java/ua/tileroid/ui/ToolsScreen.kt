package ua.tileroid.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ua.tileroid.AppVm
import ua.tileroid.Confirm
import ua.tileroid.Tab
import ua.tileroid.core.CompType
import ua.tileroid.core.Nds
import ua.tileroid.core.PtrMode
import ua.tileroid.core.RomFile
import ua.tileroid.core.Tilemap
import ua.tileroid.core.hex

@Composable
fun ToolsScreen(vm: AppVm) {
    val r = vm.rom ?: return
    val b = vm.buf ?: return
    val bin = "application/octet-stream"
    val base = vm.romName.substringBeforeLast('.')

    val saveAs = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(bin)) { it?.let { u -> vm.saveRom(u) } }
    val mkIps = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(bin)) { it?.let { u -> vm.createPatch(u, false) } }
    val mkBps = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(bin)) { it?.let { u -> vm.createPatch(u, true) } }
    val applyP = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(vm::applyPatch) }
    val pngOut = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/png")) { it?.let { u -> vm.exportPng(u, null) } }
    val tmOut = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/png")) { it?.let { u -> vm.exportPng(u, vm.tmImage) } }
    val pngIn = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(vm::importPng) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        // ---------- ROM ----------
        Section("ROM") {
            vm.info?.let {
                Text("${it.system} • ${it.title}", fontSize = 14.sp)
            }
            Text("Розмір: ${r.size} байтів (0x${hex(r.size)})" + if (r.extraSize > 0) " • дописано ${r.extraSize}" else "", fontSize = 13.sp)
            ScrollRow {
                Btn("Зберегти", enabled = vm.canSaveInPlace) { vm.saveRom() }
                Btn("Зберегти як…") { saveAs.launch(vm.romName) }
                OBtn("Скасувати всі зміни") {
                    vm.confirm = Confirm("Скасувати всі зміни?", "ROM повернеться до стану, в якому ти його відкрив. Це не можна відмінити.", "Скасувати зміни") { vm.revertAll() }
                }
            }
        }

        // ---------- Патчі ----------
        Section("Патчі") {
            Hint("Патч містить лише твої зміни — ним зручно ділитися перекладом. IPS — для ROM до 16 МБ, BPS — для будь-яких (зокрема NDS).")
            ScrollRow {
                Btn("Створити IPS") { mkIps.launch("$base.ips") }
                Btn("Створити BPS") { mkBps.launch("$base.bps") }
                OBtn("Накласти патч") { applyP.launch(arrayOf("*/*")) }
            }
        }

        // ---------- Стиснення ----------
        CompressionSection(vm)

        // ---------- NDS ----------
        if (Nds.isNds(r)) NdsFiles(vm)

        // ---------- Вказівники ----------
        Section("Пошук вказівників") {
            Hint("Знаходить місця в ROM, які «показують» на адресу — щоб перенести текст чи графіку в інше місце.")
            var target by remember { mutableIntStateOf(vm.cursor) }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                HexAddrField(target, "На адресу", Modifier.width(130.dp)) { target = it }
                OBtn("З курсора") { target = vm.cursor }
                OBtn("З екрана") { target = vm.offset }
            }
            Dropdown("", PtrMode.entries, vm.ptrMode, { it.title }) { vm.ptrMode = it }
            Text("Шукатиму значення: 0x${hex(vm.ptrMode.value(target), vm.ptrMode.bytes * 2)}", fontSize = 12.sp, style = Mono)
            Btn("Шукати") { vm.findPointers(target) }
            Hits(vm.ptrHits.take(100)) { o ->
                Text("Вказівник у 0x${hex(o)}", style = Mono, modifier = Modifier.clickable { vm.cursor = o; vm.goto(o); vm.toast("Курсор на вказівнику 0x${hex(o)}") }.padding(4.dp))
            }
        }

        // ---------- Тайлмапа ----------
        Section("Тайлмапа (екран з тайлів)") {
            Hint("Збирає картинку з тайлів за мапою — так виглядають титульні екрани, фони, меню. Тайли беруться в поточному форматі й палітрі.")
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Field(vm.tmMap, { vm.tmMap = it }, "Адреса мапи", Modifier.weight(1f), hexKeyboard = true)
                Field(vm.tmTiles, { vm.tmTiles = it }, "Адреса тайлів", Modifier.weight(1f), hexKeyboard = true)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Field(vm.tmW, { vm.tmW = it }, "Ширина", Modifier.width(90.dp), number = true)
                Field(vm.tmH, { vm.tmH = it }, "Висота", Modifier.width(90.dp), number = true)
                Text("у тайлах", fontSize = 12.sp)
            }
            ScrollRow {
                Dropdown("", Tilemap.Kind.entries, vm.tmKind, { it.title }) { vm.tmKind = it }
                OBtn("Мапа = курсор") { vm.tmMap = hex(vm.cursor) }
                OBtn("Тайли = екран") { vm.tmTiles = hex(vm.offset) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Btn("Показати") { vm.renderTilemap() }
                OBtn("Зберегти PNG", enabled = vm.tmImage != null) { tmOut.launch("tilemap.png") }
            }
            vm.tmImage?.let { bmp ->
                val img = remember(bmp) { bmp.asImageBitmap() }
                Image(
                    img, null, filterQuality = FilterQuality.None, contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxWidth().aspectRatio(bmp.width.toFloat() / bmp.height).background(Color.Black),
                )
            }
        }

        // ---------- Картинки ----------
        Section("Картинки PNG") {
            Hint(
                "Експорт зберігає те, що зараз видно на вкладці «Тайли». Імпорт записує PNG у тайли з поточної адреси " +
                    "(0x${hex(vm.offset)}), підбираючи найближчі кольори поточної палітри. Найкраще імпортувати картинку, " +
                    "яку ти перед цим експортував і відредагував.",
            )
            ScrollRow {
                Btn("Експорт PNG") { pngOut.launch("tiles_${hex(vm.offset)}.png") }
                Btn("Імпорт PNG") {
                    vm.confirm = Confirm("Імпортувати картинку?", "Тайли будуть записані поверх даних починаючи з 0x${hex(vm.offset)}, у форматі ${vm.fmt.title}. Скасувати можна кнопкою ↶.", "Обрати PNG") {
                        pngIn.launch(arrayOf("image/*"))
                    }
                }
            }
        }

        // ---------- Закладки ----------
        Section("Закладки") {
            var name by remember { mutableStateOf("") }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Field(name, { name = it }, "Назва (напр. шрифт)", Modifier.weight(1f))
                Btn("+ 0x${hex(vm.offset)}") { vm.addBookmark(name); name = "" }
            }
            vm.bookmarks.forEach { bm ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "${bm.name}  •  0x${hex(bm.off)}", fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f).clickable { if (vm.lz != null) vm.closeLz(true); vm.goto(bm.off); vm.tab = Tab.TILES }.padding(6.dp),
                    )
                    OBtn("✕") { vm.removeBookmark(bm) }
                }
            }
        }

        Text(
            "Tileroid ${appVersion()} • зроблено для українського ромхакінгу",
            fontSize = 11.sp, color = Color(0xFF6B737C), modifier = Modifier.padding(16.dp),
        )
    }
}

@Composable
private fun appVersion(): String {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    return remember {
        try { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "" } catch (_: Exception) { "" }
    }
}

@Composable
private fun CompressionSection(vm: AppVm) {
    var addr by remember { mutableIntStateOf(vm.offset) }
    var align by remember { mutableIntStateOf(4) }
    var types by remember { mutableStateOf(setOf(CompType.LZ10, CompType.LZ11)) }
    Section("Стиснення LZ77 / RLE") {
        Hint(
            "Багато графіки в GBA і NDS стиснуто. Розпакуй блок — і він відкриється у вкладці «Тайли». " +
                "Після редагування натисни «Запакувати й записати» вгорі екрана.",
        )
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            HexAddrField(addr, "Адреса блоку", Modifier.width(130.dp)) { addr = it }
            OBtn("З екрана") { addr = vm.offset }
            OBtn("З курсора") { addr = vm.cursor }
        }
        Btn("Розпакувати", enabled = vm.lz == null) { vm.openLz(addr) }
        Text("Пошук стиснутих блоків у всьому ROM:", fontSize = 13.sp)
        ScrollRow {
            CompType.entries.forEach { t ->
                val on = t in types
                OBtn((if (on) "✓ " else "") + t.title.substringBefore(" —")) { types = if (on) types - t else types + t }
            }
        }
        ScrollRow {
            Text("Вирівнювання:", fontSize = 13.sp)
            listOf(1, 2, 4).forEach { a -> if (align == a) Btn("$a") {} else OBtn("$a") { align = a } }
        }
        Btn("Шукати", enabled = types.isNotEmpty() && vm.lz == null) { vm.scanCompressed(types, align) }
        Hits(vm.compHits.take(200)) { h ->
            Text(
                "0x${hex(h.off)}  ${h.type.name}  ${h.compSize} → ${h.size} Б",
                style = Mono, modifier = Modifier.fillMaxWidth().clickable { vm.openLz(h.off) }.padding(4.dp),
            )
        }
    }
}

@Composable
private fun NdsFiles(vm: AppVm) {
    var filter by remember { mutableStateOf("") }
    Section("Файли NDS") {
        Hint("Торкнись файлу: графіка (.NCGR) відкриється в «Тайлах», палітра (.NCLR) завантажиться, архіви .NARC розгорнуться, стиснуті файли розпакуються.")
        if (vm.ndsFiles == null) Btn("Показати файли") { vm.loadNdsFiles() }
        else {
            Field(filter, { filter = it }, "Фільтр (напр. .ncgr або font)", Modifier.fillMaxWidth())
            vm.narc?.let { (parent, list) ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Архів ${parent.path}", fontSize = 13.sp, color = Accent, modifier = Modifier.weight(1f))
                    OBtn("Закрити") { vm.narc = null }
                }
                FileList(vm, list, "")
            }
            FileList(vm, vm.ndsFiles!!, filter)
        }
    }
}

@Composable
private fun FileList(vm: AppVm, files: List<RomFile>, filter: String) {
    val shown = remember(files, filter) { files.filter { filter.isBlank() || it.path.contains(filter, true) }.take(300) }
    Hits(shown) { f ->
        Row(Modifier.fillMaxWidth().clickable { vm.openRomFile(f) }.padding(vertical = 5.dp, horizontal = 4.dp)) {
            Text(f.path, fontSize = 13.sp, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("${f.size} Б", fontSize = 12.sp, color = Color(0xFF9AA3AD))
        }
    }
}
