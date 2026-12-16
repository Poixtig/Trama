package com.poixtig.trama

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.poixtig.trama.ui.TramaApp
import com.poixtig.trama.ui.theme.TramaTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val container = (application as TramaApplication).container
        setContent {
            val settings by container.libraryStore.settings.collectAsState()
            TramaTheme(reduceTransparency = settings.reduceTransparency, reduceMotion = settings.reduceMotion) {
                TramaApp(
                    container = container,
                    onExitApp = { finish() }
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        (application as TramaApplication).maybeEnforceCacheBudget()
    }
}
