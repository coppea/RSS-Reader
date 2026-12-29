package cn.coppea.rssreader

import android.content.Intent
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
        handleShareIntent(intent)
        setContent {
            RssReaderApp(container = container)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleShareIntent(intent)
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

    private fun handleShareIntent(intent: Intent?) {
        if (intent?.action != Intent.ACTION_SEND) return
        val fromExtra = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()?.trim().orEmpty()
        val fromClip = if (fromExtra.isEmpty()) {
            intent.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString()?.trim().orEmpty()
        } else {
            ""
        }
        val shared = fromExtra.ifEmpty { fromClip }
        if (shared.isNotEmpty()) {
            container.publishSharedText(shared)
            intent.removeExtra(Intent.EXTRA_TEXT)
            intent.clipData = null
        }
    }
}
