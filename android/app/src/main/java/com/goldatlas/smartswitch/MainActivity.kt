package com.goldatlas.smartswitch

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.goldatlas.smartswitch.ui.AppViewModel
import com.goldatlas.smartswitch.ui.SmartSwitchApp
import com.goldatlas.smartswitch.ui.theme.SmartSwitchTheme

class MainActivity : ComponentActivity() {
    private val viewModel: AppViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        // Follow the controllers only while the app is on screen.
        lifecycle.addObserver(LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> viewModel.setActive(true)
                Lifecycle.Event.ON_STOP -> viewModel.setActive(false)
                else -> Unit
            }
        })
        setContent {
            SmartSwitchTheme {
                SmartSwitchApp(viewModel)
            }
        }
    }
}
