package com.example

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.di.AppContainer
import com.example.ui.ForgeLocalApp
import com.example.ui.viewmodel.ForgeViewModel

class MainActivity : ComponentActivity() {

    private val appContainer by lazy { AppContainer(applicationContext) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
        )
        val repository = try {
            appContainer.repository
        } catch (_: IllegalStateException) {
            setContent {
                androidx.compose.material3.Text(
                    "Storage unavailable. Your files have been preserved. Unlock this device and reopen the app. If this is a restored device, use the original device to export your projects."
                )
            }
            return
        }
        setContent {
            val forgeViewModel: ForgeViewModel = viewModel(
                factory = ForgeViewModel.factory(repository)
            )
            ForgeLocalApp(viewModel = forgeViewModel)
        }
    }
}
