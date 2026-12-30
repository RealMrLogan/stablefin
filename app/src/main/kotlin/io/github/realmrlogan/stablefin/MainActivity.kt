package io.github.realmrlogan.stablefin

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import io.github.realmrlogan.stablefin.ui.AppRoot
import io.github.realmrlogan.stablefin.ui.StablefinTheme
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        val clear = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        enableEdgeToEdge(clear, clear)
        // An update can remove pages, so what another version saved is of no use.
        super.onCreate(savedInstanceState?.takeIf { it.getInt(VERSION) == BuildConfig.VERSION_CODE })
        val graph = (application as StablefinApp).graph
        setContent { StablefinTheme { AppRoot(graph) } }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(VERSION, BuildConfig.VERSION_CODE)
    }

    override fun onStart() {
        super.onStart()
        val graph = (application as StablefinApp).graph
        graph.scope.launch { graph.updates.checkSometimes() }
    }

    private companion object {
        const val VERSION = "version"
    }
}
