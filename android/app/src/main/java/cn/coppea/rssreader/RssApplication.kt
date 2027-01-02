package cn.coppea.rssreader

import android.app.Application
import cn.coppea.rssreader.feature.rss.ArticleHtmlBuilder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class RssApplication : Application() {
    val container: AppContainer by lazy { AppContainer(this) }
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        // 正文 WebView 静态样式/脚本改在后台线程预读；若极早触发则通过绑定 loader 按需兜底加载。
        ArticleHtmlBuilder.bindAssetLoader { fileName ->
            assets.open("article/$fileName").bufferedReader().use { it.readText() }
        }
        appScope.launch {
            runCatching { ArticleHtmlBuilder.preloadAssets() }
        }
    }
}
