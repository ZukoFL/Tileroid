package ua.tileroid.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.res.painterResource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ua.tileroid.AppVm
import ua.tileroid.core.hex
import ua.tileroid.core.parseHex

val Accent = Color(0xFF6FE3A1)
val Mono = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 13.sp)

val TileroidColors = darkColorScheme(
    primary = Accent,
    onPrimary = Color(0xFF00341A),
    secondary = Color(0xFF9CC7FF),
    secondaryContainer = Color(0xFF2B3A4A),
    onSecondaryContainer = Color(0xFFD6E6FF),
    background = Color(0xFF111316),
    surface = Color(0xFF111316),
    surfaceVariant = Color(0xFF1E2227),
    surfaceContainer = Color(0xFF1A1D21),
)

@Composable
fun Section(title: String, content: @Composable ColumnScope.() -> Unit) {
    Card(
        Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 5.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, fontWeight = FontWeight.Bold, color = Accent, fontSize = 15.sp)
            content()
        }
    }
}

@Composable
fun Hint(text: String) {
    Text(text, fontSize = 12.sp, color = Color(0xFF9AA3AD), lineHeight = 16.sp)
}

@Composable
fun Btn(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    FilledTonalButton(
        onClick = onClick, enabled = enabled, modifier = modifier.heightIn(min = 38.dp),
        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
    ) { Text(text, fontSize = 13.sp, maxLines = 1) }
}

@Composable
fun OBtn(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    OutlinedButton(
        onClick = onClick, enabled = enabled, modifier = modifier.heightIn(min = 36.dp),
        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
    ) { Text(text, fontSize = 13.sp, maxLines = 1) }
}

/** Ряд кнопок, що прокручується вбік, якщо не влазить. */
@Composable
fun ScrollRow(center: Boolean = false, content: @Composable RowScope.() -> Unit) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        // center: якщо кнопки вміщаються — стоять посередині, якщо ні — прокручуються
        horizontalArrangement = if (center) Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally) else Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

/** Ряд кнопок, що переноситься на новий рядок, якщо не вміщається (для вузьких карток). */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun WrapRow(content: @Composable () -> Unit) {
    androidx.compose.foundation.layout.FlowRow(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) { content() }
}

@Composable
fun Field(
    value: String, onValue: (String) -> Unit, label: String, modifier: Modifier = Modifier,
    hexKeyboard: Boolean = false, number: Boolean = false, single: Boolean = true, onDone: (() -> Unit)? = null,
) {
    val focus = LocalFocusManager.current
    OutlinedTextField(
        value = value, onValueChange = onValue, label = { Text(label, fontSize = 12.sp) },
        modifier = modifier, singleLine = single, minLines = if (single) 1 else 3,
        textStyle = if (hexKeyboard) Mono.copy(fontSize = 15.sp) else TextStyle(fontSize = 15.sp),
        keyboardOptions = KeyboardOptions(
            keyboardType = when { number -> KeyboardType.Number; hexKeyboard -> KeyboardType.Ascii; else -> KeyboardType.Text },
            capitalization = if (hexKeyboard) KeyboardCapitalization.Characters else KeyboardCapitalization.None,
            autoCorrectEnabled = !hexKeyboard && !number,
            imeAction = if (single) ImeAction.Done else ImeAction.Default,
        ),
        keyboardActions = KeyboardActions(onDone = { focus.clearFocus(); onDone?.invoke() }),
    )
}

/** Поле hex-адреси, яке оновлюється, коли адреса змінюється ззовні. */
@Composable
fun HexAddrField(value: Int, label: String, modifier: Modifier = Modifier, onSet: (Int) -> Unit) {
    var text by remember { mutableStateOf(hex(value)) }
    var focused by remember { mutableStateOf(false) }
    LaunchedEffect(value) { if (!focused) text = hex(value) }
    val focus = LocalFocusManager.current
    OutlinedTextField(
        value = text, onValueChange = { text = it },
        label = { Text(label, fontSize = 11.sp) },
        modifier = modifier.onFocusChanged { focused = it.isFocused },
        singleLine = true, textStyle = Mono.copy(fontSize = 15.sp),
        keyboardOptions = KeyboardOptions(
            keyboardType = KeyboardType.Ascii, capitalization = KeyboardCapitalization.Characters,
            autoCorrectEnabled = false, imeAction = ImeAction.Go,
        ),
        keyboardActions = KeyboardActions(onGo = {
            parseHex(text)?.let(onSet); focus.clearFocus()
        }),
    )
}

@Composable
fun <T> Dropdown(label: String, items: List<T>, selected: T, text: (T) -> String, onSelect: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        OBtn("$label${text(selected)} ▾") { open = true }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            items.forEach {
                DropdownMenuItem(text = { Text(text(it), fontSize = 14.sp) }, onClick = { onSelect(it); open = false })
            }
        }
    }
}

/** Кругла кнопка-значок (для панелей виділення). badge — маленький квадратик кольору в куті. */
@Composable
fun IconBtn(
    icon: Int, label: String, enabled: Boolean = true, active: Boolean = false,
    rotate: Float = 0f, badge: Color? = null, size: androidx.compose.ui.unit.Dp = 42.dp, onClick: () -> Unit,
) {
    Box(
        Modifier.size(size).clip(CircleShape)
            .background(if (active) Accent else Color.Transparent)
            .border(1.dp, if (enabled) Color(0xFF7D8790) else Color(0xFF3A4048), CircleShape)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painterResource(icon), contentDescription = label,
            tint = when { !enabled -> Color(0xFF4D555E); active -> Color.Black; else -> Accent },
            modifier = Modifier.size(22.dp).rotate(rotate),
        )
        if (badge != null) Box(
            Modifier.align(Alignment.BottomEnd).padding(6.dp).size(11.dp).background(badge).border(1.dp, Color.White),
        )
    }
}

/** Пункт меню кнопки-значка. checked != null — показує галочку (перемикач). */
class MenuItem(
    val text: String, val icon: Int? = null, val rotate: Float = 0f,
    val checked: Boolean? = null, val enabled: Boolean = true, val onClick: () -> Unit,
)

/** Кругла кнопка-значок, що відкриває меню з вибором. */
@Composable
fun IconMenuBtn(
    icon: Int, label: String, items: List<MenuItem>, enabled: Boolean = true, active: Boolean = false,
    rotate: Float = 0f, size: androidx.compose.ui.unit.Dp = 42.dp,
) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconBtn(icon, label, enabled = enabled, active = active, rotate = rotate, size = size) { open = true }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            items.forEach { item ->
                DropdownMenuItem(
                    text = { Text(item.text, fontSize = 15.sp) },
                    enabled = item.enabled,
                    leadingIcon = item.icon?.let { ic -> { Icon(painterResource(ic), null, modifier = Modifier.size(22.dp).rotate(item.rotate)) } },
                    trailingIcon = item.checked?.let { c -> { Text(if (c) "✓" else "", color = Accent, fontSize = 18.sp) } },
                    onClick = { open = false; item.onClick() },
                )
            }
        }
    }
}

@Composable
fun <T> Hits(items: List<T>, row: @Composable (T) -> Unit) {
    if (items.isEmpty()) return
    Column(Modifier.fillMaxWidth().background(Color(0xFF0B0D10)).padding(4.dp)) { items.forEach { row(it) } }
}

/**
 * Панель навігації по файлу: адреса, кнопки кроків і повзунок.
 * steps — пари (підпис, на скільки байтів зсунутись).
 */
@Composable
fun OffsetBar(
    vm: AppVm, steps: List<Pair<String, Int>>,
    leading: (@Composable RowScope.() -> Unit)? = null,
    extra: @Composable RowScope.() -> Unit = {},
) {
    val b = vm.buf ?: return
    val idx = vm.stepIdx.coerceIn(0, steps.size - 1)
    val (stepName, step) = steps[idx]
    Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 2.dp)) {
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally),
        ) {
            leading?.invoke(this)
            HexAddrField(vm.offset, "Адреса", Modifier.width(96.dp)) { vm.goto(it) }
            IconBtn(ua.tileroid.R.drawable.ic_sel_left, "Назад на $stepName", size = 40.dp) { vm.move(-step) }
            Dropdown("", steps.indices.toList(), idx, { steps[it].first }) { vm.stepIdx = it }
            IconBtn(ua.tileroid.R.drawable.ic_sel_right, "Вперед на $stepName", size = 40.dp) { vm.move(step) }
            extra()
        }
        if (b.size > 1) {
            val src = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
            val dragged by src.collectIsDraggedAsState()
            val pressed by src.collectIsPressedAsState()
            val frac = vm.offset.toFloat() / (b.size - 1)
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                Slider(
                    value = frac,
                    onValueChange = { v -> val o = (v * (b.size - 1)).toInt(); vm.goto(o - o % 16) },
                    interactionSource = src,
                    modifier = Modifier.fillMaxWidth().heightIn(max = 28.dp),
                )
                // адреса над пальцем, поки тягнеш повзунок
                if (dragged || pressed) {
                    val labelW = 96.dp
                    val x = ((maxWidth - labelW) * frac)
                    Text(
                        "0x${hex(vm.offset)}", style = Mono.copy(fontSize = 13.sp), color = Color.Black,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        modifier = Modifier.offset(x = x, y = (-26).dp).width(labelW)
                            .background(Accent, androidx.compose.foundation.shape.RoundedCornerShape(6.dp)).padding(vertical = 2.dp),
                    )
                }
            }
        }
    }
}
