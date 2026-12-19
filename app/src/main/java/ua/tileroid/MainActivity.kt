package ua.tileroid

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.material3.MaterialTheme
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
            MaterialTheme(colorScheme = TileroidColors) { App(vm) }
        }
    }

    override fun onStop() {
        super.onStop()
        vm.persist()
    }
}
