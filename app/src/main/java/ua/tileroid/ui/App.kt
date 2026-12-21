package ua.tileroid.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ua.tileroid.AppVm
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.foundation.layout.fillMaxHeight
import ua.tileroid.R
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.ui.res.painterResource
import androidx.compose.foundation.layout.size
import ua.tileroid.Tab
import ua.tileroid.core.hex

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun App(vm: AppVm) {
    val snack = remember { SnackbarHostState() }
    val landscape = LocalConfiguration.current.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
    LaunchedEffect(vm.message) {
        vm.message?.let { snack.showSnackbar(it); vm.message = null }
    }
    val openRom = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(vm::openRom) }
    val saveAs = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) {
        it?.let { u -> vm.saveRom(u) }
    }

    vm.confirm?.let { c ->
        AlertDialog(
            onDismissRequest = { vm.confirm = null },
            title = { Text(c.title) },
            text = { Text(c.text) },
            confirmButton = { TextButton(onClick = { vm.confirm = null; c.onYes() }) { Text(c.yes) } },
            dismissButton = { TextButton(onClick = { vm.confirm = null }) { Text("Скасувати") } },
        )
    }

    val bs = vm.bitmap
    if (bs != null && vm.buf != null) {
        Scaffold(snackbarHost = { SnackbarHost(snack) }) { pad ->
            Column(Modifier.padding(pad)) { BitmapScreen(vm, bs) }
        }
        return
    }
    val fs = vm.font
    if (fs != null && vm.buf != null) {
        Scaffold(snackbarHost = { SnackbarHost(snack) }) { pad ->
            Column(Modifier.padding(pad)) { FontScreen(vm, fs) }
        }
        return
    }
    val ed = vm.editor
    if (ed != null && vm.buf != null) {
        Scaffold(snackbarHost = { SnackbarHost(snack) }) { pad ->
            Column(Modifier.padding(pad)) { EditorScreen(vm, ed) }
        }
        return
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snack) },
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                // у ландшафті панель нижча, а назва й файл — в один рядок
                expandedHeight = if (landscape) 48.dp else TopAppBarDefaults.TopAppBarExpandedHeight,
                title = {
                    val mod = if (vm.rev >= 0 && vm.history.canUndo) " •" else ""
                    if (landscape) Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Tileroid", fontWeight = FontWeight.Bold, fontSize = 17.sp, color = Accent)
                        if (vm.rom != null) Text(
                            "   " + vm.romName + mod, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, color = Color(0xFFB0B8C0),
                        )
                    } else Column {
                        Text("Tileroid", fontWeight = FontWeight.Bold, fontSize = 18.sp, color = Accent)
                        if (vm.rom != null) {
                            Text(vm.romName + mod, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, color = Color(0xFFB0B8C0))
                        }
                    }
                },
                actions = {
                    if (vm.rom != null) {
                        BarIcon(R.drawable.ic_bar_undo, "Скасувати") { vm.undo() }
                        BarIcon(R.drawable.ic_bar_redo, "Повторити") { vm.redo() }
                        BarIcon(R.drawable.ic_bar_save, "Зберегти") {
                            if (vm.canSaveInPlace) vm.saveRom() else saveAs.launch(vm.romName)
                        }
                    }
                    BarIcon(R.drawable.ic_bar_open, "Відкрити ROM") { openRom.launch(arrayOf("*/*")) }
                },
            )
        },
        bottomBar = {
            if (vm.rom != null && !landscape) NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainer) {
                Tab.entries.forEach { t ->
                    NavigationBarItem(
                        selected = vm.tab == t,
                        onClick = { vm.tab = t },
                        icon = { Icon(painterResource(t.icon), contentDescription = t.title, modifier = Modifier.size(24.dp)) },
                        label = { Text(t.title, fontSize = 11.sp) },
                    )
                }
            }
        },
    ) { pad ->
        Row(Modifier.padding(pad).fillMaxSize()) {
        // у ландшафті вкладки — вертикальною смугою ліворуч
        if (landscape && vm.rom != null) NavigationRail(
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            windowInsets = androidx.compose.foundation.layout.WindowInsets(0, 0, 0, 0),
        ) {
            Tab.entries.forEach { t ->
                NavigationRailItem(
                    selected = vm.tab == t,
                    onClick = { vm.tab = t },
                    icon = { Icon(painterResource(t.icon), contentDescription = t.title, modifier = Modifier.size(24.dp)) },
                    label = { Text(t.title, fontSize = 11.sp) },
                )
            }
        }
        Column(Modifier.weight(1f).fillMaxHeight()) {
            vm.busy?.let { label ->
                Row(
                    Modifier.fillMaxWidth().background(Color(0xFF223322)).padding(horizontal = 10.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(label, fontSize = 13.sp)
                        if (vm.progress >= 0f) LinearProgressIndicator(progress = { vm.progress }, modifier = Modifier.fillMaxWidth())
                        else LinearProgressIndicator(Modifier.fillMaxWidth())
                    }
                    TextButton(onClick = vm::stop) { Text("Зупинити") }
                }
            }
            vm.lz?.let { v ->
                Column(Modifier.fillMaxWidth().background(Color(0xFF2B2440)).padding(horizontal = 10.dp, vertical = 6.dp)) {
                    Text(
                        "Розпаковані дані з 0x${hex(v.off)} • ${v.buf.size} байтів • ${v.type.title}",
                        fontSize = 12.sp,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Btn("Запакувати й записати") { vm.packLz() }
                        OBtn("← До ROM") { vm.closeLz() }
                    }
                }
            }
            if (vm.rom == null) Welcome { openRom.launch(arrayOf("*/*")) }
            else when (vm.tab) {
                Tab.TILES -> TilesScreen(vm)
                Tab.DRAFT -> DraftScreen(vm)
                Tab.PAL -> PaletteScreen(vm)
                Tab.TOOLS -> ToolsScreen(vm)
            }
        }
        }
    }
}

@Composable
private fun Welcome(onOpen: () -> Unit) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.height(30.dp))
        Text("Tileroid", fontSize = 40.sp, fontWeight = FontWeight.Bold, color = Accent)
        Text("тайловий редактор для ромхакінгу", fontSize = 15.sp, color = Color(0xFFB0B8C0))
        Spacer(Modifier.height(30.dp))
        Btn("Відкрити ROM", Modifier.fillMaxWidth(), onClick = onOpen)
        Spacer(Modifier.height(24.dp))
        Hint(
            "Підтримуються ROM будь-яких систем: NES, SNES, GB/GBC, GBA, NDS, Sega та інші.\n\n" +
                "• Тайли — перегляд графіки в 12 форматах; утримуй тайл, щоб малювати; виділення, копіювання і вставка\n" +
                "• Чернетка — полотно, щоб малювати й складати картинку з тайлів, а потім перенести в ROM\n" +
                "• Палітра — кольори з ROM або файлу, редагування\n" +
                "• Інше — збереження, закладки, нотатник, файли NDS, PNG, патчі IPS/BPS\n\n" +
                "Оригінальний файл не змінюється, доки ти не натиснеш «Зберегти».",
        )
    }
}

@Composable
private fun BarIcon(icon: Int, label: String, onClick: () -> Unit) {
    IconButton(onClick = onClick) {
        Icon(painterResource(icon), contentDescription = label, tint = Accent, modifier = Modifier.size(26.dp))
    }
}
