package com.zenith.assistant

import android.os.Bundle
import android.provider.Settings
import androidx.lifecycle.lifecycleScope
import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import com.zenith.assistant.overlay.ZenithFloatingBubbleService
import com.zenith.assistant.voice.ZenithWakeWordService
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.zenith.assistant.domain.model.AppSettings
import com.zenith.assistant.ui.navigation.ZenithNavGraph
import com.zenith.assistant.ui.theme.ZenithTheme
import com.zenith.assistant.viewmodel.ZenithViewModelFactory

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
                super.onCreate(savedInstanceState)
        lifecycleScope.launch {
            val app = application as? ZenithApplication ?: return@launch
            val cfg = app.container.settingsRepository.settingsFlow.first()
            if (cfg.floatingBubbleEnabled && Settings.canDrawOverlays(this@MainActivity)) {
                ZenithFloatingBubbleService.start(this@MainActivity)
                }
                if (cfg.wakeWordEnabled && ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                    runCatching { ContextCompat.startForegroundService(this@MainActivity, Intent(this@MainActivity, ZenithWakeWordService::class.java)) }
            }
        }
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
        )

        val container = (application as ZenithApplication).container
        val factory = ZenithViewModelFactory(container)

        setContent {
            val settings by container.settingsRepository.settingsFlow
                .collectAsStateWithLifecycle(initialValue = AppSettings())

            ZenithTheme(themeStyle = settings.themeStyle) {
                ZenithNavGraph(factory = factory)
            }
        }
    }
}
