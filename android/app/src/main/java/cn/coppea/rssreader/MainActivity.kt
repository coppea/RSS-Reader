package cn.coppea.rssreader

import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import ui.feice.mochi.utils.mochiEnableEdgeToEdge

class MainActivity : ComponentActivity() {
    private val container: AppContainer
        get() = (application as RssApplication).container

    override fun onCreate(savedInstanceState: Bundle?) {
        mochiEnableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent {
            RssReaderApp(container = container)
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        val handler = container.volumeScrollHandler
        val enabled = container.rssStore.state.value.prefs.volumeKeyScroll
        if (enabled && handler != null) {
            when (keyCode) {
                KeyEvent.KEYCODE_VOLUME_DOWN -> {
                    handler(true)
                    return true
                }
                KeyEvent.KEYCODE_VOLUME_UP -> {
                    handler(false)
                    return true
                }
            }
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        val handler = container.volumeScrollHandler
        val enabled = container.rssStore.state.value.prefs.volumeKeyScroll
        if (enabled && handler != null &&
            (keyCode == KeyEvent.KEYCODE_VOLUME_DOWN || keyCode == KeyEvent.KEYCODE_VOLUME_UP)
        ) {
            return true
        }
        return super.onKeyUp(keyCode, event)
    }
}
