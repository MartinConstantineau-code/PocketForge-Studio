package com.example

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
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
        } catch (e: com.example.data.local.LegacyDatabaseMigration.MigrationRecoveryRequiredException) {
            // Round-8 P0-01: dedicated localized recovery-required experience — startup
            // paused to protect data, recovery material preserved, safe retry available.
            // Never recommends clearing app data or reinstalling.
            setContent {
                androidx.compose.material3.MaterialTheme {
                    androidx.compose.material3.Surface(
                        modifier = androidx.compose.ui.Modifier.fillMaxSize()
                    ) {
                        androidx.compose.foundation.layout.Column(
                            modifier = androidx.compose.ui.Modifier.fillMaxSize(),
                            verticalArrangement = androidx.compose.foundation.layout.Arrangement.Center,
                            horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally
                        ) {
                            androidx.compose.material3.Text(
                                text = androidx.compose.ui.res.stringResource(com.example.R.string.recovery_required_title),
                                style = androidx.compose.material3.MaterialTheme.typography.headlineSmall
                            )
                            androidx.compose.material3.Text(
                                text = androidx.compose.ui.res.stringResource(com.example.R.string.recovery_required_body),
                                style = androidx.compose.material3.MaterialTheme.typography.bodyMedium
                            )
                            androidx.compose.material3.Text(
                                text = androidx.compose.ui.res.stringResource(com.example.R.string.recovery_required_actions),
                                style = androidx.compose.material3.MaterialTheme.typography.bodySmall
                            )
                            androidx.compose.material3.Button(onClick = {
                                recreate()
                            }) {
                                androidx.compose.material3.Text(
                                    androidx.compose.ui.res.stringResource(com.example.R.string.recovery_required_retry)
                                )
                            }
                        }
                    }
                }
            }
            return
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
