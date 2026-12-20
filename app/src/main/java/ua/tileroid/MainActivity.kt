package ua.tileroid

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import ua.tileroid.ui.App
import ua.tileroid.ui.TileroidColors

class MainActivity : ComponentActivity() {
    private val vm: AppVm by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // ROM можна відкрити й через «Відкрити за допомогою…» з файлового менеджера
        intent?.data?.let { if (savedInstanceState == null) vm.openRom(it) }
        setContent {
            // на планшеті (найкоротша сторона ≥ 600 dp) усе трохи більше: кнопки, значки, текст
            val conf = LocalConfiguration.current
            val base = LocalDensity.current
            val scale = if (conf.smallestScreenWidthDp >= 600) 1.25f else 1f
            CompositionLocalProvider(LocalDensity provides Density(base.density * scale, base.fontScale)) {
                MaterialTheme(colorScheme = TileroidColors) { App(vm) }
            }
        }
    }

    override fun onStop() {
        super.onStop()
        vm.persist()
    }
}
