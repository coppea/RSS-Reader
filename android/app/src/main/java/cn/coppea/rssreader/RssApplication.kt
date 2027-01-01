package cn.coppea.rssreader

import android.app.Application
import cn.coppea.rssreader.feature.rss.ArticleHtmlBuilder

class RssApplication : Application() {
    val container: AppContainer by lazy { AppContainer(this) }

    override fun onCreate() {
        super.onCreate()
        // 正文 WebView 的静态样式/脚本只读一次，避免每次构建文章 HTML 都读 assets。
        val css = assets.open("article/article.css").bufferedReader().use { it.readText() }
        val js = assets.open("article/article.js").bufferedReader().use { it.readText() }
        ArticleHtmlBuilder.installAssets(css, js)
    }
}
