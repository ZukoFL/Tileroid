package ua.tileroid.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ua.tileroid.AppVm
import ua.tileroid.EditorTarget
import ua.tileroid.core.hex

/** Редактор тайлів: блок тайлів ROM на такому ж полотні з інструментами, як у чернетці. */
@Composable
fun EditorScreen(vm: AppVm, t: EditorTarget) {
    BackHandler { vm.closeEditor() }
    val m = vm.editorModel ?: return
    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            val landscape = LocalConfiguration.current.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
            val info = "0x${hex(vm.tileOff(t, 0, 0))} • ${t.bw}×${t.bh} • ${vm.fmt.short}"
            if (landscape) Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                // у ландшафті — в один рядок, щоб полотну лишилось більше висоти
                Text("Редактор тайлів", fontWeight = FontWeight.Bold, color = Accent, fontSize = 16.sp)
                Text("   $info", fontSize = 12.sp, color = Color(0xFF9AA3AD), maxLines = 1)
            } else Column(Modifier.weight(1f)) {
                Text("Редактор тайлів", fontWeight = FontWeight.Bold, color = Accent, fontSize = 17.sp)
                Text(info, fontSize = 12.sp, color = Color(0xFF9AA3AD), maxLines = 1)
            }
            OBtn("◀") { vm.startEditor(shift(vm, t, -1)) }
            OBtn("▶") { vm.startEditor(shift(vm, t, 1)) }
            Btn("Готово") { vm.closeEditor() }
        }
        // key(m): для нового блоку — нове полотно (інакше екран тримав би старе)
        key(m) { CanvasScreen(vm, m, editor = true) }
    }
}

/** Сусідній блок тайлів (◀ / ▶). */
private fun shift(vm: AppVm, t: EditorTarget, dir: Int): EditorTarget {
    var tx = t.tx + dir * t.bw
    var ty = t.ty
    if (tx < 0) { ty -= t.bh; tx = maxOf(0, t.cols - t.bw) }
    if (tx + t.bw > t.cols) { tx = 0; ty += t.bh }
    var base = t.base
    if (ty < 0) { base -= t.cols * t.bh * vm.fmt.bytesPerTile; ty = 0 }
    return t.copy(base = maxOf(0, base), tx = tx, ty = ty)
}
