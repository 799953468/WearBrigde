package com.alfred.wearbridge

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.alfred.wearbridge.ui.AppTheme
import com.alfred.wearbridge.ui.MainScreen
import com.alfred.wearbridge.ui.PermissionScreen

class MainActivity : ComponentActivity() {
    private val vm: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent {
            val theme by vm.theme.collectAsStateWithLifecycle()
            val onboarded by vm.onboarded.collectAsStateWithLifecycle()
            // True when reopened from "Tools → Permission checks"
            var reviewing by rememberSaveable { mutableStateOf(false) }

            AppTheme(theme) {
                val showChecks = !onboarded || reviewing
                BackHandler(enabled = reviewing) { reviewing = false }
                AnimatedContent(targetState = showChecks, label = "screen") { checks ->
                    if (checks) {
                        PermissionScreen(vm) {
                            vm.setOnboarded(true)
                            reviewing = false
                        }
                    } else {
                        MainScreen(vm, onOpenChecks = { reviewing = true })
                    }
                }
            }
        }
    }
}
