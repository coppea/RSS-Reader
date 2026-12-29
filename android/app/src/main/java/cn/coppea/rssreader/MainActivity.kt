package cn.coppea.rssreader

import android.content.Intent
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import ui.feice.mochi.utils.mochiEnableEdgeToEdge

class MainActivity : ComponentActivity() {
    private val container by lazy { AppContainer(applicationContext) }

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

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val handler = container.volumeScrollHandler
        val enabled = container.rssStore.state.value.prefs.volumeKeyScroll
        if (enabled && handler != null) {
            when (event.keyCode) {
                KeyEvent.KEYCODE_VOLUME_DOWN -> {
                    if (event.action == KeyEvent.ACTION_DOWN) handler(true)
                    return true
                }
                KeyEvent.KEYCODE_VOLUME_UP -> {
                    if (event.action == KeyEvent.ACTION_DOWN) handler(false)
                    return true
                }
            }
        }
        return super.dispatchKeyEvent(event)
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
