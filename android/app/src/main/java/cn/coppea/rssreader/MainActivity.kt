package cn.coppea.rssreader

import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import ui.feice.mochi.utils.mochiEnableEdgeToEdge

class MainActivity : ComponentActivity() {
    private val container: AppContainer
        get() = (application as RssApplication).container
    private var volumeKeyConsumed = false

    override fun onCreate(savedInstanceState: Bundle?) {
        mochiEnableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent {
            RssReaderApp(container = container)
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        val handler = container.volumeNavHandler
        val enabled = container.rssStore.state.value.prefs.volumeKeySwitch
        if (enabled && handler != null) {
            val down = when (keyCode) {
                KeyEvent.KEYCODE_VOLUME_DOWN -> true
                KeyEvent.KEYCODE_VOLUME_UP -> false
                else -> return super.onKeyDown(keyCode, event)
            }
            // 长按的重复事件也交给 handler 判断是否消费，但不会连续切换文章。
            val consumed = handler(down, event.repeatCount > 0)
            volumeKeyConsumed = consumed
            if (consumed) return true
        } else {
            volumeKeyConsumed = false
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_VOLUME_DOWN || keyCode == KeyEvent.KEYCODE_VOLUME_UP) {
            if (volumeKeyConsumed) {
                volumeKeyConsumed = false
                return true
            }
        }
        return super.onKeyUp(keyCode, event)
    }
}
