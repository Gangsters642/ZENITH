package com.zenith.assistant

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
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
        enableEdgeToEdge()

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
