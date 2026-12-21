package ua.tileroid.ui

import ua.tileroid.core.parseHex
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
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.ColumnScope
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
import ua.tileroid.Note
import ua.tileroid.R
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.runtime.produceState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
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

    BoxWithConstraints(Modifier.fillMaxSize()) {
    // на широкому екрані (планшет, ландшафт) — дві колонки
    val wide = maxWidth >= 600.dp
    val leftCol: @Composable ColumnScope.() -> Unit = {
        // ---------- ROM ----------
        Section("ROM") {
            vm.info?.let {
                Text("${it.system} • ${it.title}", fontSize = 14.sp)
            }
            Text("Розмір: ${r.size} байтів (0x${hex(r.size)})" + if (r.extraSize > 0) " • дописано ${r.extraSize}" else "", fontSize = 13.sp)
            WrapRow {
                Btn("Зберегти", enabled = vm.canSaveInPlace) { vm.saveRom() }
                Btn("Зберегти як…") { saveAs.launch(vm.romName) }
                OBtn("Скасувати всі зміни") {
                    vm.confirm = Confirm("Скасувати всі зміни?", "ROM повернеться до стану, в якому ти його відкрив. Це не можна відмінити.", "Скасувати зміни") { vm.revertAll() }
                }
            }
        }

        // ---------- Захист від змін ----------
        Section("Захист від змін") {
            Hint("Байти в цих діапазонах не змінюватимуться: вставка, заливка, редактор тайлів і запис палітри їх пропускають. На вкладці «Тайли» захищені тайли заштриховані.")
            var name by remember { mutableStateOf("") }
            var from by remember { mutableStateOf("") }
            var to by remember { mutableStateOf("") }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Field(from, { from = it }, "Від (hex)", Modifier.weight(1f), hexKeyboard = true)
                Field(to, { to = it }, "До (hex)", Modifier.weight(1f), hexKeyboard = true)
            }
            WrapRow {
                OBtn("Від курсора") { from = hex(vm.cursor) }
                OBtn("До курсора") { to = hex(vm.cursor + vm.fmt.bytesPerTile - 1) }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Field(name, { name = it }, "Назва", Modifier.weight(1f))
                Btn("+ Захистити") {
                    val a0 = parseHex(from); val b0 = parseHex(to)
                    if (a0 == null || b0 == null) vm.toast("Вкажи обидві адреси в hex, наприклад 10 і AFFF")
                    else { vm.addProtect(name, a0, b0); name = ""; from = ""; to = "" }
                }
            }
            vm.protects.forEach { p ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    androidx.compose.material3.Switch(checked = p.on, onCheckedChange = { vm.toggleProtect(p) })
                    Column(Modifier.weight(1f).padding(horizontal = 8.dp)) {
                        Text(p.name, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("0x${hex(p.start)} – 0x${hex(p.end)}", fontSize = 12.sp, color = Color(0xFF9AA3AD))
                    }
                    IconBtn(R.drawable.ic_trash, "Видалити захист") { vm.removeProtect(p) }
                }
            }
        }

        // ---------- Закладки ----------
        Section("Закладки") {
            var name by remember { mutableStateOf("") }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Field(name, { name = it }, "Назва", Modifier.weight(1f))
                Btn("+ 0x${hex(vm.offset)}") { vm.addBookmark(name); name = "" }
            }
            vm.bookmarks.forEach { bm ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "${bm.name}  •  0x${hex(bm.off)}", fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f).clickable { if (vm.lz != null) vm.closeLz(true); vm.goto(bm.off); vm.tab = Tab.TILES }.padding(6.dp),
                    )
                    IconBtn(R.drawable.ic_trash, "Видалити закладку") { vm.removeBookmark(bm) }
                }
            }
        }

    }
    val rightCol: @Composable ColumnScope.() -> Unit = {
        // ---------- Нотатник ----------
        Notebook(vm)

        // ---------- NDS ----------
        if (Nds.isNds(r)) NdsFiles(vm)

        // ---------- Картинки ----------
        Section("Картинки PNG") {
            Hint(
                "Експорт зберігає те, що зараз видно на вкладці «Тайли». Імпорт записує PNG у тайли з поточної адреси " +
                    "(0x${hex(vm.offset)}), підбираючи найближчі кольори поточної палітри. Найкраще імпортувати картинку, " +
                    "яку ти перед цим експортував і відредагував.",
            )
            WrapRow {
                Btn("Експорт PNG") { pngOut.launch("tiles_${hex(vm.offset)}.png") }
                Btn("Імпорт PNG") {
                    vm.confirm = Confirm("Імпортувати картинку?", "Тайли будуть записані поверх даних починаючи з 0x${hex(vm.offset)}, у форматі ${vm.fmt.title}. Скасувати можна кнопкою ↶.", "Обрати PNG") {
                        pngIn.launch(arrayOf("image/*"))
                    }
                }
            }
        }

        // ---------- Патчі ----------
        Section("Патчі") {
            Hint("Патч містить лише твої зміни — ним зручно ділитися перекладом. IPS — для ROM до 16 МБ, BPS — для будь-яких (зокрема NDS).")
            WrapRow {
                Btn("Створити IPS") { mkIps.launch("$base.ips") }
                Btn("Створити BPS") { mkBps.launch("$base.bps") }
                OBtn("Накласти патч") { applyP.launch(arrayOf("*/*")) }
            }
        }

    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        if (wide) Row(verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f), content = leftCol)
            Column(Modifier.weight(1f), content = rightCol)
        } else {
            leftCol()
            rightCol()
        }
        Text(
            "Tileroid ${appVersion()} • зроблено для українського ромхакінгу",
            fontSize = 11.sp, color = Color(0xFF6B737C), modifier = Modifier.padding(16.dp),
        )
    }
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
private fun Notebook(vm: AppVm) {
    var name by remember { mutableStateOf("") }
    var renaming by remember { mutableStateOf<Note?>(null) }
    var newName by remember { mutableStateOf("") }
    Section("Нотатник") {
        Hint("Тут зберігаються твої чернетки. Збережи поточну чернетку під назвою, а потім відкривай її будь-коли — навіть після закриття програми.")
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Field(name, { name = it }, "Назва", Modifier.weight(1f))
            Btn("Зберегти") { vm.saveNote(name); name = "" }
        }
        if (vm.notes.isEmpty()) Hint("Поки порожньо.")
        vm.notes.forEach { note ->
            val bmp by produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, note, vm.pal, vm.palBase) {
                value = withContext(Dispatchers.IO) { vm.noteBitmap(note)?.asImageBitmap() }
            }
            Column(
                Modifier.fillMaxWidth().background(Color(0xFF15181C)).padding(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                // мініатюра + назва й опис на всю ширину, значки — рядком нижче (влазить і у вузьку колонку)
                Row(
                    Modifier.fillMaxWidth().clickable { vm.openNote(note) },
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Box(Modifier.size(52.dp).background(Color.Black), contentAlignment = Alignment.Center) {
                        bmp?.let {
                            Image(it, null, filterQuality = FilterQuality.None, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
                        }
                    }
                    Column(Modifier.weight(1f)) {
                        Text(note.name, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            "${note.w}×${note.h} тайлів • " + java.text.SimpleDateFormat("dd.MM HH:mm", java.util.Locale.getDefault()).format(java.util.Date(note.id)),
                            fontSize = 11.sp, color = Color(0xFF9AA3AD), maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                    IconBtn(R.drawable.ic_sel_edit, "Перейменувати") { renaming = note; newName = note.name }
                    IconBtn(R.drawable.ic_bar_save, "Оновити поточною чернеткою") {
                        vm.confirm = Confirm("Оновити запис?", "«${note.name}» буде замінено поточною чернеткою.", "Оновити") { vm.updateNote(note) }
                    }
                    IconBtn(R.drawable.ic_trash, "Видалити") {
                        vm.confirm = Confirm("Видалити запис?", "«${note.name}» буде видалено з нотатника назавжди.", "Видалити") { vm.deleteNote(note) }
                    }
                }
            }
        }
    }
    renaming?.let { note ->
        AlertDialog(
            onDismissRequest = { renaming = null },
            title = { Text("Перейменувати") },
            text = { Field(newName, { newName = it }, "Назва", Modifier.fillMaxWidth()) },
            confirmButton = { TextButton(onClick = { vm.renameNote(note, newName); renaming = null }) { Text("Готово") } },
            dismissButton = { TextButton(onClick = { renaming = null }) { Text("Скасувати") } },
        )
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
