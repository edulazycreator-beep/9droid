package com.ninedroid.app

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import com.ninedroid.app.di.LocalAppContainer
import com.ninedroid.app.ui.navigation.NineDroidNavHost
import com.ninedroid.app.ui.theme.NineColors
import com.ninedroid.app.ui.theme.NineDroidTheme

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        // Edge-to-edge: status & navigation bar transparan di atas PageGround #0A0A0C, ikon terang.
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT)
        )
        super.onCreate(savedInstanceState)
        val container = (application as NineDroidApplication).container

        setContent {
            CompositionLocalProvider(LocalAppContainer provides container) {
                NineDroidTheme {
                    Box(
                        Modifier
                            .fillMaxSize()
                            .background(NineColors.PageGround)
                    ) {
                        NineDroidNavHost()
                    }
                }
            }
        }
    }
}
