package com.reelcounter

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.reelcounter.ui.ReelCounterScreen
import com.reelcounter.ui.ReelViewModel
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val model by viewModels<ReelViewModel> {
        ReelViewModel.factory((application as ReelCounterApp).repository)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(SystemBarStyle.dark(Color.TRANSPARENT), SystemBarStyle.dark(Color.TRANSPARENT))
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) { model.refreshWhileVisible() }
        }
        setContent { ReelCounterScreen(model) }
    }
}
