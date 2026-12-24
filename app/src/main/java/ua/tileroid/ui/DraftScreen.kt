package ua.tileroid.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.material3.Icon
import androidx.compose.foundation.layout.Spacer
import androidx.compose.ui.res.painterResource
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.height
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.ui.draw.clip
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ua.tileroid.AppVm
import ua.tileroid.CanvasModel
import ua.tileroid.Confirm
import ua.tileroid.DraftTool
import ua.tileroid.R
import ua.tileroid.SelMode
import ua.tileroid.ShapeMode
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.widthIn
import kotlin.math.floor
import kotlin.math.roundToInt

@Composable
fun DraftScreen(vm: AppVm) = CanvasScreen(vm, vm.draftModel, editor = false)

/**
 * Полотно з інструментами — спільне для чернетки та редактора тайлів.
 * editor = true: розмір фіксований (це блок тайлів ROM), кожна зміна одразу йде в ROM.
 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun CanvasScreen(vm: AppVm, m: CanvasModel, editor: Boolean) {
    val d = m.draft
    // draftRev змінюється після кожної зміни полотна — читаємо його тут, щоб цифри розміру завжди оновлювались
    val rev = m.draftRev
    val dw = remember(rev) { d.w }
    val dh = remember(rev) { d.h }
    val pngIn = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(m::draftImportPng) }
    val pngOut = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/png")) {
        it?.let { u -> vm.exportPng(u, m.draftBitmap()) }
    }
    val sizes = listOf(4, 8, 16, 32, 64, 128)
    var toolsOpen by remember { mutableStateOf(false) }
    var sub by remember { mutableStateOf<DraftTool?>(null) }
    var sizeDialog by remember { mutableStateOf(false) }
    var pngMenu by remember { mutableStateOf(false) }

    // рядок стану: розмір полотна і виділення; підказка інструмента — кілька секунд після вибору
    val sel = m.draftSel
    val status = buildString {
        append(if (m.source == "Шрифт" || m.source == "Картинка") m.source else if (editor) "Блок ${dw}×${dh} тайлів" else "Полотно ${dw}×${dh} тайлів")
        if (sel != null) {
            append(" • Виділено ")
            append(
                when {
                    sel.mask != null && sel.tileAligned -> "${sel.count / 64} тайлів"
                    sel.mask != null -> "${sel.count} пікселів"
                    sel.tileAligned -> "${sel.w / 8}×${sel.h / 8} тайлів"
                    else -> "${sel.w}×${sel.h} пікселів"
                },
            )
        }
    }
    val toolHint = if (m.draftFloat != null) "Тягни шматок • виділи пальцем інше місце, щоб узяти його • ✓ — готово"
        else when (vm.draftTool) {
            DraftTool.SELECT -> when (vm.draftSelMode) {
                SelMode.TILES -> when {
                    vm.draftSelAdd -> "Додавання: проведи пальцем — тайли приєднаються до виділення"
                    vm.draftSelSub -> "Віднімання: проведи пальцем — тайли приберуться з виділення"
                    else -> "Проведи пальцем, щоб виділити тайли"
                }
                SelMode.PIXELS -> "Проведи пальцем, щоб виділити пікселі"
                SelMode.WAND -> "Торкнись кольору — виділяться суміжні пікселі цього кольору"
                SelMode.COLOR -> "Торкнись кольору — виділиться весь цей колір на полотні"
            }
            DraftTool.SHAPE -> "Проведи пальцем від кута до кута — ${vm.draftShape.title.lowercase()} (${vm.draftShape.hint})"
            DraftTool.REPLACE -> "Торкнись пікселя — увесь його колір стане вибраним кольором"
            DraftTool.HAND -> "Тягни полотно одним пальцем • два пальці — масштаб"
            else -> "Один палець — інструмент • два пальці — масштаб і зсув"
        }
    var showHint by remember { mutableStateOf(true) }
    LaunchedEffect(vm.draftTool, vm.draftSelMode, vm.draftSelAdd, vm.draftSelSub) {
        showHint = true; kotlinx.coroutines.delay(3500); showHint = false
    }
    val landscape = LocalConfiguration.current.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
    val hintOn = showHint || m.draftFloat != null
    Row(Modifier.fillMaxSize()) {
    Column(Modifier.weight(1f).fillMaxHeight()) {
        // --- інструменти ---
        Column(Modifier.padding(horizontal = 8.dp, vertical = 2.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            ScrollRow(center = true) {
                IconBtn(R.drawable.ic_bar_undo, "Скасувати") { m.draftUndo() }
                IconBtn(R.drawable.ic_bar_redo, "Повторити") { m.draftRedo() }
                IconMenuBtn(
                    R.drawable.ic_cv_view, "Вигляд",
                    listOf(
                        MenuItem("Сітка", R.drawable.ic_cv_grid, checked = vm.draftGrid) { vm.draftGrid = !vm.draftGrid },
                        MenuItem("Вмістити в екран", R.drawable.ic_cv_fit) { m.draftScale = 0f },
                    ),
                )
                // PNG: одна кнопка з вибором імпорту / експорту (у редакторі — лише експорт)
                Box {
                    IconBtn(R.drawable.ic_sel_png, "PNG") {
                        if (editor) pngOut.launch("tiles.png") else pngMenu = true
                    }
                    androidx.compose.material3.DropdownMenu(expanded = pngMenu, onDismissRequest = { pngMenu = false }) {
                        androidx.compose.material3.DropdownMenuItem(
                            text = { Text("Імпорт PNG") },
                            leadingIcon = { Icon(painterResource(R.drawable.ic_cv_import), null, modifier = Modifier.size(22.dp)) },
                            onClick = { pngMenu = false; pngIn.launch(arrayOf("image/*")) },
                        )
                        androidx.compose.material3.DropdownMenuItem(
                            text = { Text("Експорт PNG") },
                            leadingIcon = { Icon(painterResource(R.drawable.ic_cv_export), null, modifier = Modifier.size(22.dp)) },
                            onClick = { pngMenu = false; pngOut.launch("draft.png") },
                        )
                    }
                }
                IconMenuBtn(
                    R.drawable.ic_cv_size, "Полотно",
                    listOfNotNull(
                        if (!editor) MenuItem("Розмір полотна…", R.drawable.ic_cv_size) { sizeDialog = true } else null,
                        if (!editor) MenuItem(
                            if (m.draftSel != null) "Обрізати по виділенню" else "Обрізати порожні краї", R.drawable.ic_cv_crop,
                        ) { m.draftCrop() } else null,
                        MenuItem(if (editor) "Очистити блок" else "Очистити полотно", R.drawable.ic_cv_clear) {
                            vm.confirm = Confirm(
                                if (editor) "Очистити блок?" else "Очистити чернетку?",
                                if (editor) "Усі тайли блоку заповняться кольором 0. Скасувати можна кнопкою ↶." else "Усе полотно заповниться кольором 0. Скасувати можна кнопкою ↶.",
                                "Очистити",
                            ) { m.draftClear() }
                        },
                    ),
                )
            }
            if (sizeDialog) SizeDialog(dw, dh, sizes, onDismiss = { sizeDialog = false }) { w, h ->
                sizeDialog = false
                if (w != dw || h != dh) m.draftResize(w, h)
            }
            // панель виділення: коли щось виділено або вибрано інструмент «Виділення» (щоб можна було вставити)
            val s = m.draftSel
            if (s != null || m.draftFloat != null || vm.draftTool == DraftTool.SELECT) {
                Row(
                    Modifier.fillMaxWidth().background(Color(0xFF16303A)).padding(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val fl = m.draftFloat
                    ScrollRow(center = true) {
                        // перша кнопка: поки шматок рухається — ✓ закріпити; інакше — переміщення (вирізати або копіювати й рухати)
                        if (fl != null) IconBtn(R.drawable.ic_sel_done, "Готово", active = true) { m.commitFloat() }
                        else IconMenuBtn(
                            R.drawable.ic_tool_paste_move, "Перемістити пальцем", enabled = s != null,
                            items = listOf(
                                MenuItem("Вирізати й перемістити", R.drawable.ic_sel_cut) { m.liftSelection(copy = false) },
                                MenuItem("Копіювати й перемістити", R.drawable.ic_sel_copy) { m.liftSelection(copy = true) },
                            ),
                        )
                        // режим виділення: звичайне → додати → відняти → звичайне
                        IconBtn(
                            when { vm.draftSelAdd -> R.drawable.ic_sel_add; vm.draftSelSub -> R.drawable.ic_sel_sub; else -> R.drawable.ic_tool_sel_px },
                            "Режим виділення", active = vm.draftSelAdd || vm.draftSelSub,
                        ) {
                            when {
                                vm.draftSelAdd -> { vm.draftSelAdd = false; vm.draftSelSub = true; vm.toast("Віднімання: нові виділення вирізаються з наявного") }
                                vm.draftSelSub -> { vm.draftSelSub = false; vm.toast("Звичайне виділення: нове замінює старе") }
                                else -> { vm.draftSelAdd = true; vm.toast("Додавання: нові виділення приєднуються до наявного") }
                            }
                            if (vm.draftSelAdd || vm.draftSelSub) vm.draftTool = DraftTool.SELECT
                        }
                        IconBtn(R.drawable.ic_sel_copy, "Копіювати", enabled = s != null) { m.draftCopy() }
                        IconBtn(R.drawable.ic_sel_cut, "Вирізати", enabled = s != null) { m.draftCopy(cut = true) }
                        // вставка з буфера: шматок з'являється і його можна рухати пальцем
                        IconBtn(R.drawable.ic_tool_paste, "Вставити", enabled = vm.clip != null) { m.pasteFloatHere() }
                        IconBtn(R.drawable.ic_sel_fill, "Залити кольором ${vm.color}", enabled = s != null, badge = Color(vm.pal[(vm.palBase + vm.color) and 0xFF])) { m.draftFillSel() }
                        // рідші дії — у меню «⋯», щоб панель влазила на телефоні
                        IconMenuBtn(
                            R.drawable.ic_more, "Ще",
                            items = listOf(
                                MenuItem("Віддзеркалити по горизонталі", R.drawable.ic_sel_flip, enabled = s != null) { m.draftFlip(true) },
                                MenuItem("Віддзеркалити по вертикалі", R.drawable.ic_sel_flip, rotate = 90f, enabled = s != null) { m.draftFlip(false) },
                                MenuItem("Повернути на 90° вправо", R.drawable.ic_rot_cw, enabled = s != null) { m.draftRotate(true) },
                                MenuItem("Повернути на 90° вліво", R.drawable.ic_rot_ccw, enabled = s != null) { m.draftRotate(false) },
                                MenuItem("Зняти виділення", R.drawable.ic_sel_deselect, enabled = s != null) { m.commitFloat(); m.draftSel = null },
                            ),
                        )
                    }
                }
            }
        }

        // --- полотно ---
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().clipToBounds().background(Color(0xFF070809))) {
            val density = LocalDensity.current
            val wPx = with(density) { maxWidth.toPx() }
            val hPx = with(density) { maxHeight.toPx() }
            fun fit() {
                val sc = minOf(wPx / d.pw, hPx / d.ph).coerceIn(0.5f, 256f)
                m.draftScale = sc
                m.draftPanX = (wPx - d.pw * sc) / 2f
                m.draftPanY = (hPx - d.ph * sc) / 2f
                m.fitted = true
            }
            // після повороту екрана: якщо масштаб не чіпали — знову вмістити по центру,
            // інакше зберегти масштаб і лишити посередині ту саму частину полотна
            LaunchedEffect(wPx, hPx, d.w, d.h, m.draftScale <= 0f) {
                val sizeChanged = m.lastW != 0f && (m.lastW != wPx || m.lastH != hPx)
                if (m.draftScale <= 0f || (sizeChanged && m.fitted)) fit()
                else if (sizeChanged) {
                    m.draftPanX += (wPx - m.lastW) / 2f
                    m.draftPanY += (hPx - m.lastH) / 2f
                }
                m.lastW = wPx; m.lastH = hPx
            }

            val pb = vm.palBase
            val img = remember(m.draftRev, vm.pal, pb, d.w, d.h) { m.draftBitmap().asImageBitmap() }
            // підсвітка пікселів, вибраних за кольором
            val maskImg = remember(m.draftSel) {
                val s = m.draftSel; val m = s?.mask
                if (s == null || m == null) null
                else android.graphics.Bitmap.createBitmap(
                    IntArray(m.size) { if (m[it]) 0x8840C4FF.toInt() else 0 }, s.w, s.h, android.graphics.Bitmap.Config.ARGB_8888,
                ).asImageBitmap()
            }

            Canvas(
                Modifier.fillMaxSize().pointerInput(vm.draftTool, d.w, d.h) {
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        fun pix(o: Offset): Pair<Int, Int> {
                            val sc = m.draftScale.coerceAtLeast(0.01f)
                            return Pair(floor((o.x - m.draftPanX) / sc).toInt(), floor((o.y - m.draftPanY) / sc).toInt())
                        }
                        val (sx, sy) = pix(down.position)
                        // шрифт: дотик до іншої літери лише вибирає її (палець далі працює як «Рука»), малювання — у вибраній
                        val picked = m.onTouch?.invoke(sx, sy) == true
                        val tool = if (picked && m.draftFloat == null && vm.draftTool != DraftTool.SELECT) DraftTool.HAND else vm.draftTool
                        var lx = sx; var ly = sy
                        var transform = false
                        var drew = false
                        var moved = 0f
                        val col = if (tool == DraftTool.ERASER) 0 else m.drawValue(vm.color)
                        down.consume()
                        // плаваюча вставка: палець на шматку — тягнемо його, поза ним — торкання закріплює
                        val fl = m.draftFloat
                        val floatHit = fl != null && sx in fl.x until fl.x + fl.clip.pw && sy in fl.y until fl.y + fl.clip.ph
                        val fx0 = fl?.x ?: 0; val fy0 = fl?.y ?: 0
                        val mode = vm.draftSelMode
                        val rectSel = fl == null && tool == DraftTool.SELECT && (mode == SelMode.TILES || mode == SelMode.PIXELS)
                        // виділення до дотику — щоб повернути його, якщо це виявиться масштабуванням двома пальцями
                        val selBefore = m.draftSel
                        if (fl == null && tool == DraftTool.SELECT) m.selGestureStart()
                        if (rectSel) m.draftSelect(sx, sy, sx, sy, mode == SelMode.TILES)
                        val bs = vm.brushSize; val mr = vm.mirror
                        if (fl == null && (tool == DraftTool.PEN || tool == DraftTool.ERASER)) {
                            d.snapshot(); drew = true; d.plot(sx, sy, col, bs, mr); m.draftChanged()
                        }
                        // фігури: малюємо від точки дотику до пальця, перемальовуючи з «чистого» полотна
                        var shapeBase: IntArray? = null
                        fun drawShape(x: Int, y: Int) {
                            val b = shapeBase ?: return
                            System.arraycopy(b, 0, d.px, 0, b.size)
                            val c = m.drawValue(vm.color)
                            when (vm.draftShape) {
                                ShapeMode.LINE -> d.brushLine(sx, sy, x, y, c, bs, mr)
                                ShapeMode.RECT -> d.rect(sx, sy, x, y, c, false, bs, mr)
                                ShapeMode.RECT_FILL -> d.rect(sx, sy, x, y, c, true, bs, mr)
                                ShapeMode.ELLIPSE -> d.ellipse(sx, sy, x, y, c, false, bs, mr)
                                ShapeMode.ELLIPSE_FILL -> d.ellipse(sx, sy, x, y, c, true, bs, mr)
                            }
                            m.draftChanged()
                        }
                        if (fl == null && tool == DraftTool.SHAPE) {
                            d.snapshot(); drew = true; shapeBase = d.px.copyOf(); drawShape(sx, sy)
                        }

                        while (true) {
                            val ev = awaitPointerEvent()
                            val pressed = ev.changes.filter { it.pressed }
                            if (pressed.isEmpty()) break
                            if (pressed.size >= 2) {
                                // два пальці — масштаб і зсув; почату лінію скасовуємо
                                if (!transform) {
                                    transform = true
                                    if (drew) { d.cancelLast(); drew = false; m.draftChanged() }
                                    if (rectSel) m.draftSel = selBefore
                                    m.pickPreview = null
                                }
                                val zoom = ev.calculateZoom(); val pan = ev.calculatePan(); val c = ev.calculateCentroid()
                                val old = m.draftScale
                                val ns = (old * zoom).coerceIn(0.5f, 256f)
                                val k = ns / old
                                m.fitted = false
                                m.draftPanX = c.x - (c.x - m.draftPanX) * k + pan.x
                                m.draftPanY = c.y - (c.y - m.draftPanY) * k + pan.y
                                m.draftScale = ns
                                ev.changes.forEach { it.consume() }
                                continue
                            }
                            val ch = pressed[0]
                            ch.consume()
                            if (transform) continue
                            val delta = ch.position - ch.previousPosition
                            moved += delta.getDistance()
                            val (x, y) = pix(ch.position)
                            if (fl != null) {
                                if (floatHit) {
                                    val sc = m.draftScale.coerceAtLeast(0.01f)
                                    val tot = ch.position - down.position
                                    m.moveFloatTo(fx0 + (tot.x / sc).roundToInt(), fy0 + (tot.y / sc).roundToInt())
                                } else if (mode == SelMode.TILES || mode == SelMode.PIXELS) {
                                    // поза шматком — рамка нового виділення будь-якого розміру
                                    m.pickPreview = m.rectBetween(sx, sy, x, y, mode == SelMode.TILES)
                                }
                                continue
                            }
                            when (tool) {
                                DraftTool.PEN, DraftTool.ERASER -> if (x != lx || y != ly) {
                                    d.brushLine(lx, ly, x, y, col, bs, mr); lx = x; ly = y; m.draftChanged()
                                }
                                DraftTool.SHAPE -> if (x != lx || y != ly) { drawShape(x, y); lx = x; ly = y }
                                DraftTool.SELECT -> if (rectSel) m.draftSelect(sx, sy, x, y, mode == SelMode.TILES)
                                DraftTool.HAND -> { m.fitted = false; m.draftPanX += delta.x; m.draftPanY += delta.y }
                                else -> {}
                            }
                        }
                        if (fl != null) {
                            // поза шматком: закріпити його й узяти для переміщення нове виділення
                            if (!transform && !floatHit) {
                                if (mode == SelMode.TILES || mode == SelMode.PIXELS) {
                                    m.pickRegion(m.pickPreview ?: m.rectBetween(sx, sy, sx, sy, mode == SelMode.TILES))
                                } else if (moved < 24f) m.pickByColor(sx, sy, mode == SelMode.WAND)
                            }
                            m.pickPreview = null
                        } else if (!transform && moved < 24f) when (tool) {
                            DraftTool.FILL -> if (d[sx, sy] >= 0) { d.snapshot(); d.fill(sx, sy, m.drawValue(vm.color)); m.draftChanged() }
                            DraftTool.PICK -> { val v = d[sx, sy]; if (v >= 0) vm.color = m.pickIndex(v) }
                            DraftTool.REPLACE -> {
                                val from = d[sx, sy]
                                val to = m.drawValue(vm.color)
                                if (from >= 0 && from != to) {
                                    d.snapshot(); val n = d.replaceColor(from, to); m.draftChanged()
                                    vm.toast("Колір $from → ${vm.color}: замінено $n пікселів")
                                }
                            }
                            DraftTool.SELECT -> if (!rectSel) m.draftSelectColor(sx, sy, mode == SelMode.WAND)
                            else -> {}
                        }
                    }
                },
            ) {
                val sc = m.draftScale
                if (sc <= 0f) return@Canvas
                val px0 = m.draftPanX; val py0 = m.draftPanY
                val dw = d.pw * sc; val dh = d.ph * sc
                drawImage(
                    img, dstOffset = IntOffset(px0.roundToInt(), py0.roundToInt()),
                    dstSize = IntSize(dw.roundToInt(), dh.roundToInt()), filterQuality = FilterQuality.None,
                )
                drawRect(Color(0x55FFFFFF), Offset(px0, py0), Size(dw, dh), style = Stroke(1f))
                if (vm.draftGrid) {
                    val top = maxOf(py0, 0f); val bottom = minOf(py0 + dh, size.height)
                    val left = maxOf(px0, 0f); val right = minOf(px0 + dw, size.width)
                    // піксельна сітка — коли пікселі великі
                    if (sc >= 14f) {
                        val c = Color(0x33FF5050)
                        for (x in 1 until d.pw) { val X = px0 + x * sc; if (X in left..right && x % 8 != 0) drawLine(c, Offset(X, top), Offset(X, bottom)) }
                        for (y in 1 until d.ph) { val Y = py0 + y * sc; if (Y in top..bottom && y % 8 != 0) drawLine(c, Offset(left, Y), Offset(right, Y)) }
                    }
                    // сітка тайлів — червона
                    if (sc * 8 >= 5f && m.tileGrid) {
                        val c = Color(0xB3FF2A2A)
                        for (x in 1 until d.w) { val X = px0 + x * 8 * sc; if (X in left..right) drawLine(c, Offset(X, top), Offset(X, bottom)) }
                        for (y in 1 until d.h) { val Y = py0 + y * 8 * sc; if (Y in top..bottom) drawLine(c, Offset(left, Y), Offset(right, Y)) }
                    }
                }
                m.overlay?.invoke(this, sc, px0, py0)
                m.pickPreview?.let { s ->
                    val tl = Offset(px0 + s.x * sc, py0 + s.y * sc)
                    val sz = Size(s.w * sc, s.h * sc)
                    drawRect(Color(0x3340C4FF), tl, sz)
                    drawRect(Color(0xFF40C4FF), tl, sz, style = Stroke(3f))
                }
                m.draftSel?.let { s ->
                    val tl = Offset(px0 + s.x * sc, py0 + s.y * sc)
                    val sz = Size(s.w * sc, s.h * sc)
                    if (m.draftFloat != null) {
                        // шматок, який ще можна рухати — помаранчева рамка
                        drawRect(Color(0xFFFFB300), tl, sz, style = Stroke(4f))
                    } else if (maskImg != null) {
                        drawImage(
                            maskImg, dstOffset = IntOffset(tl.x.roundToInt(), tl.y.roundToInt()),
                            dstSize = IntSize(sz.width.roundToInt().coerceAtLeast(1), sz.height.roundToInt().coerceAtLeast(1)),
                            filterQuality = FilterQuality.None,
                        )
                        drawRect(Color(0xAA40C4FF), tl, sz, style = Stroke(1.5f))
                    } else {
                        drawRect(Color(0x3340C4FF), tl, sz)
                        drawRect(Color(0xFF40C4FF), tl, sz, style = Stroke(3f))
                    }
                }
            }

            // --- кругла кнопка й панель інструментів; кнопку можна перетягнути в будь-який кут (утримай і тягни) ---
            val corner = vm.toolCorner
            val top = corner >= 2
            val left = corner == 1 || corner == 3
            var drag by remember { mutableStateOf(Offset.Zero) }
            var dragEndAt by remember { mutableStateOf(0L) }
            var lastTap by remember { mutableStateOf(0L) }
            val padPx = with(density) { 37.dp.toPx() } // відступ 10 dp + половина кнопки 27 dp
            Column(
                Modifier.align(
                    when (corner) { 1 -> Alignment.BottomStart; 2 -> Alignment.TopEnd; 3 -> Alignment.TopStart; else -> Alignment.BottomEnd },
                ).offset { IntOffset(drag.x.roundToInt(), drag.y.roundToInt()) }.padding(10.dp),
                horizontalAlignment = if (left) Alignment.Start else Alignment.End,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val panels: @Composable () -> Unit = {
                    Row(verticalAlignment = if (top) Alignment.Top else Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        // друга панелька — підтипи «Виділення», «Вставити», «Фігури»
                        val subPanel: @Composable () -> Unit = {
                            when (sub) {
                                DraftTool.SELECT -> SubPanel(
                                    SelMode.entries.map { md ->
                                        SubItem(md.icon, md.title, md.hint, vm.draftTool == DraftTool.SELECT && vm.draftSelMode == md) {
                                            vm.draftSelMode = md; vm.draftTool = DraftTool.SELECT; sub = null; toolsOpen = false
                                        }
                                    },
                                )
                                DraftTool.SHAPE -> SubPanel(
                                    ShapeMode.entries.map { md ->
                                        SubItem(md.icon, md.title, md.hint, vm.draftTool == DraftTool.SHAPE && vm.draftShape == md) {
                                            vm.draftShape = md; vm.draftTool = DraftTool.SHAPE; sub = null; toolsOpen = false
                                        }
                                    },
                                )
                                else -> {}
                            }
                        }
                        if (!left) subPanel()
                        Card(
                            colors = CardDefaults.cardColors(containerColor = Color(0xF0202429)),
                            shape = RoundedCornerShape(14.dp),
                        ) {
                            Column(Modifier.width(IntrinsicSize.Max).verticalScroll(rememberScrollState()).padding(6.dp)) {
                                // розмір пензля і дзеркало
                                Row(
                                    Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Text("Пензель", fontSize = 13.sp, color = Color(0xFF9AA3AD))
                                    for (n in 1..3) {
                                        val on = vm.brushSize == n
                                        Box(
                                            Modifier.size(30.dp).clip(RoundedCornerShape(8.dp))
                                                .background(if (on) Accent else Color(0xFF2A2F35))
                                                .clickable { vm.brushSize = n },
                                            contentAlignment = Alignment.Center,
                                        ) { Text("$n", fontSize = 14.sp, color = if (on) Color.Black else Color.White) }
                                    }
                                }
                                Row(
                                    Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                                        .background(if (vm.mirror != 0) Accent.copy(alpha = 0.25f) else Color.Transparent)
                                        .clickable { vm.mirror = (vm.mirror + 1) % 4 }
                                        .padding(horizontal = 12.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Icon(
                                        painterResource(R.drawable.ic_sel_flip), contentDescription = "Дзеркало",
                                        tint = if (vm.mirror != 0) Accent else Color.White, modifier = Modifier.size(24.dp),
                                    )
                                    Spacer(Modifier.width(12.dp))
                                    Text(
                                        "Дзеркало: " + when (vm.mirror) { 1 -> "↔"; 2 -> "↕"; 3 -> "↔ ↕"; else -> "вимк." },
                                        fontSize = 15.sp, color = if (vm.mirror != 0) Accent else Color.White, maxLines = 1, softWrap = false,
                                    )
                                }
                                androidx.compose.material3.HorizontalDivider(Modifier.padding(vertical = 4.dp), color = Color(0x33FFFFFF))
                                DraftTool.entries.forEach { t ->
                                    val enabled = true
                                    val hasSub = t == DraftTool.SELECT || t == DraftTool.SHAPE
                                    val selected = vm.draftTool == t || sub == t
                                    Row(
                                        Modifier.fillMaxWidth()
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(if (selected) Accent.copy(alpha = 0.25f) else Color.Transparent)
                                            .clickable(enabled = enabled) {
                                                if (hasSub) sub = if (sub == t) null else t
                                                else { vm.draftTool = t; toolsOpen = false; sub = null }
                                            }
                                            .padding(horizontal = 12.dp, vertical = 7.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        val tint = if (!enabled) Color(0xFF6B737C) else if (selected) Accent else Color.White
                                        Icon(painterResource(toolIcon(vm, t)), contentDescription = t.title, tint = tint, modifier = Modifier.size(24.dp))
                                        Spacer(Modifier.width(12.dp))
                                        Text(
                                            t.title + if (hasSub) (if (left) "  ▸" else "  ◂") else "", fontSize = 15.sp, color = tint,
                                            maxLines = 1, softWrap = false,
                                        )
                                    }
                                }
                            }
                        }
                        if (left) subPanel()
                    }
                }
                val button: @Composable () -> Unit = {
                    Box(
                        Modifier.size(54.dp).clip(CircleShape)
                            .background(if (toolsOpen) Accent else Color(0xE6262B31))
                            .border(2.dp, Accent, CircleShape)
                            .pointerInput(corner) {
                                detectDragGesturesAfterLongPress(
                                    onDragStart = { toolsOpen = false; sub = null },
                                    onDrag = { ch, delta -> ch.consume(); drag += delta },
                                    onDragEnd = {
                                        // куди «прилипне» кнопка: до найближчого кута
                                        val baseX = if (left) padPx else wPx - padPx
                                        val baseY = if (top) padPx else hPx - padPx
                                        val cx = baseX + drag.x; val cy = baseY + drag.y
                                        val nl = cx < wPx / 2; val nt = cy < hPx / 2
                                        vm.toolCorner = (if (nt) 2 else 0) + (if (nl) 1 else 0)
                                        drag = Offset.Zero; dragEndAt = System.currentTimeMillis(); vm.savePrefs()
                                    },
                                    onDragCancel = { drag = Offset.Zero },
                                )
                            }
                            .clickable {
                                val now = System.currentTimeMillis()
                                // випадковий дотик одразу після перетягування кнопки — ігноруємо
                                if (now - dragEndAt < 500) return@clickable
                                if (now - lastTap < 350) {
                                    // подвійний дотик — повернутися до попереднього інструмента
                                    lastTap = 0L
                                    val p = vm.prevTool
                                    vm.draftTool = p; toolsOpen = false; sub = null
                                    vm.toast("Інструмент: ${p.title}")
                                } else {
                                    // звичайний дотик — панель відкривається одразу, без очікування
                                    lastTap = now
                                    toolsOpen = !toolsOpen; sub = null
                                }
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        if (toolsOpen) Text("✕", fontSize = 24.sp, color = Color.Black)
                        else Icon(
                            painterResource(toolIcon(vm, vm.draftTool)),
                            contentDescription = vm.draftTool.title, tint = Color.White, modifier = Modifier.size(28.dp),
                        )
                        // поточний колір — квадратик у кутку кнопки
                        if (!toolsOpen) Box(
                            Modifier.align(Alignment.BottomEnd).padding(7.dp).size(13.dp)
                                .background(Color(vm.pal[(vm.palBase + vm.color) and 0xFF])).border(1.dp, Color.White),
                        )
                    }
                }
                // панель бере лише місце, що лишилося після кнопки (кнопка завжди повного розміру)
                if (top) {
                    button(); if (toolsOpen) Box(Modifier.weight(1f, fill = false)) { panels() }
                } else {
                    if (toolsOpen) Box(Modifier.weight(1f, fill = false)) { panels() }; button()
                }
            }
        }

        // --- кольори (у ландшафті — у колонці праворуч) ---
        if (!landscape) ColorStrip(vm)
        if (!landscape) Text(
            if (hintOn) toolHint else status,
            fontSize = 12.sp,
            color = if (hintOn) Color(0xFF9AA3AD) else Color(0xFFB8E6F5),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 3.dp), maxLines = 1,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
    }
    // ландшафт: кольори і рядок стану — у вузькій колонці праворуч, полотно займає всю висоту
    if (landscape) Column(
        Modifier.width(200.dp).fillMaxHeight().background(Color(0xFF15181C)).padding(6.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        ColorGrid(vm)
        Text(status, fontSize = 12.sp, color = Color(0xFFB8E6F5))
        if (hintOn) Text(toolHint, fontSize = 12.sp, color = Color(0xFF9AA3AD))
    }
    }
}

/** Кольори сіткою (для ландшафту). */
@Composable
fun ColorGrid(vm: AppVm) {
    val f = vm.fmt
    val pb = vm.palBase
    val count = minOf(f.colors, 256)
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        if (f.bpp < 8) {
            val maxRow = 256 / f.colors - 1
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("◀", fontSize = 18.sp, modifier = Modifier.clickable { vm.palRow = if (vm.palRow > 0) vm.palRow - 1 else maxRow }.padding(4.dp))
                Text("Палітра ${vm.palRow}", fontSize = 12.sp)
                Text("▶", fontSize = 18.sp, modifier = Modifier.clickable { vm.palRow = if (vm.palRow < maxRow) vm.palRow + 1 else 0 }.padding(4.dp))
            }
        }
        val perRow = 8
        val shown = minOf(count, 64)
        for (r in 0 until (shown + perRow - 1) / perRow) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            for (k in 0 until perRow) {
                val i = r * perRow + k
                // квадратики розтягуються на всю ширину бічної колонки
                if (i >= shown) Box(Modifier.weight(1f)) else Box(
                    Modifier.weight(1f).aspectRatio(1f).background(Color(vm.pal[(pb + i) and 0xFF]))
                        .border(if (vm.color == i) 2.dp else 1.dp, if (vm.color == i) Accent else Color(0x44FFFFFF))
                        .clickable { vm.color = i },
                )
            }
        }
        if (count > 64) ColorStrip(vm)
    }
}

/** Ряд кольорів поточної палітри для малювання. */
@Composable
fun ColorStrip(vm: AppVm) {
    val f = vm.fmt
    val pb = vm.palBase
    val count = minOf(f.colors, 256)
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (f.bpp < 8) {
            val maxRow = 256 / f.colors - 1
            Text("◀", fontSize = 18.sp, modifier = Modifier.clickable { vm.palRow = if (vm.palRow > 0) vm.palRow - 1 else maxRow }.padding(4.dp))
            Text("${vm.palRow}", fontSize = 12.sp)
            Text("▶", fontSize = 18.sp, modifier = Modifier.clickable { vm.palRow = if (vm.palRow < maxRow) vm.palRow + 1 else 0 }.padding(4.dp))
        }
        val tablet = LocalConfiguration.current.smallestScreenWidthDp >= 600
        if (tablet && count <= 16) Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            // планшет: квадратики розтягуються на всю ширину
            for (i in 0 until count) Box(
                Modifier.weight(1f).height(36.dp)
                    .background(Color(vm.pal[(pb + i) and 0xFF]))
                    .border(if (vm.color == i) 3.dp else 1.dp, if (vm.color == i) Accent else Color(0x44FFFFFF))
                    .clickable { vm.color = i },
            )
        } else Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            for (i in 0 until count) {
                Box(
                    Modifier.size(if (count <= 16) 30.dp else 26.dp)
                        .background(Color(vm.pal[(pb + i) and 0xFF]))
                        .border(if (vm.color == i) 3.dp else 1.dp, if (vm.color == i) Accent else Color(0x44FFFFFF))
                        .clickable { vm.color = i },
                )
            }
        }
    }
}

private class SubItem(val icon: Int, val title: String, val hint: String, val selected: Boolean, val onClick: () -> Unit)

/** Друга панелька з підтипами; фіксована ширина, тож довгі підказки переносяться на новий рядок. */
@Composable
private fun SubPanel(items: List<SubItem>) {
    Card(
        colors = CardDefaults.cardColors(containerColor = Color(0xF0202429)),
        shape = RoundedCornerShape(14.dp),
    ) {
        Column(Modifier.width(178.dp).verticalScroll(rememberScrollState()).padding(6.dp)) {
            items.forEach { item ->
                Row(
                    Modifier.fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (item.selected) Accent.copy(alpha = 0.25f) else Color.Transparent)
                        .clickable(onClick = item.onClick)
                        .padding(horizontal = 8.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        painterResource(item.icon), contentDescription = item.title,
                        tint = if (item.selected) Accent else Color.White, modifier = Modifier.size(24.dp),
                    )
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(item.title, fontSize = 15.sp, color = if (item.selected) Accent else Color.White, lineHeight = 18.sp)
                        Text(item.hint, fontSize = 11.sp, color = Color(0xFF9AA3AD), lineHeight = 14.sp)
                    }
                }
            }
        }
    }
}

/** Вибір ширини й висоти полотна (у тайлах). */
@Composable
private fun SizeDialog(w0: Int, h0: Int, sizes: List<Int>, onDismiss: () -> Unit, onApply: (Int, Int) -> Unit) {
    var w by remember { mutableStateOf(w0) }
    var h by remember { mutableStateOf(h0) }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Розмір полотна") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Ширина: $w тайлів (${w * 8} пікс.)", fontSize = 14.sp)
                WrapRow { sizes.forEach { v -> if (v == w) Btn("$v") {} else OBtn("$v") { w = v } } }
                Text("Висота: $h тайлів (${h * 8} пікс.)", fontSize = 14.sp)
                WrapRow { sizes.forEach { v -> if (v == h) Btn("$v") {} else OBtn("$v") { h = v } } }
                Hint("Малюнок лишається в лівому верхньому куті; те, що не влізе, обріжеться (можна повернути кнопкою ↶).")
            }
        },
        confirmButton = { androidx.compose.material3.TextButton(onClick = { onApply(w, h) }) { Text("Готово") } },
        dismissButton = { androidx.compose.material3.TextButton(onClick = onDismiss) { Text("Скасувати") } },
    )
}

/** Значок інструмента з урахуванням вибраного підтипу. */
private fun toolIcon(vm: AppVm, t: DraftTool): Int = when (t) {
    DraftTool.SELECT -> vm.draftSelMode.icon
    DraftTool.SHAPE -> vm.draftShape.icon
    else -> t.icon
}
