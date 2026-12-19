package io.github.kaboom420.replay

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import io.github.kaboom420.replay.ui.MarketReplay

/** Android host. All trading and rendering code is shared. */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        initializeReplay(applicationContext)
        enableEdgeToEdge()
        setContent { MarketReplay() }
    }
}
