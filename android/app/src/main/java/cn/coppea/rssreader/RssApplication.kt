package cn.coppea.rssreader

import android.app.Application

class RssApplication : Application() {
    val container: AppContainer by lazy { AppContainer(this) }
}
