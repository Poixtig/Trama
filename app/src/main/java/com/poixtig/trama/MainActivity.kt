package com.poixtig.trama

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import com.poixtig.trama.ui.TramaApp
import com.poixtig.trama.ui.theme.TramaTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val container = (application as TramaApplication).container
        setContent {
            TramaTheme {
                TramaApp(
                    container = container,
                    onExitApp = { finish() }
                )
            }
        }
    }
}
