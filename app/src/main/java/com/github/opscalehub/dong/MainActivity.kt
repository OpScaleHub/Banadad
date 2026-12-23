package com.github.opscalehub.dong

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.github.opscalehub.dong.ui.AppViewModel
import com.github.opscalehub.dong.ui.DongRoot
import com.github.opscalehub.dong.ui.theme.DongTheme
import kotlinx.coroutines.delay

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val vm: AppViewModel = viewModel()
            val scale by vm.ui.textScale.collectAsState()
            // On every return to the app and each minute while it is open: has the day changed?
            val owner = LocalLifecycleOwner.current
            LaunchedEffect(owner) {
                owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                    while (true) { vm.refreshDay(); delay(60_000) }
                }
            }
            DongTheme(textScale = scale) { DongRoot(vm) }
        }
    }
}
