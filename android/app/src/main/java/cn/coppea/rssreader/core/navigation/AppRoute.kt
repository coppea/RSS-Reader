package cn.coppea.rssreader.core.navigation

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
sealed interface AppRoute {
    @Serializable
    @SerialName("timeline")
    data object Timeline : AppRoute

    @Serializable
    @SerialName("feeds")
    data object Feeds : AppRoute

    @Serializable
    @SerialName("article")
    data class Article(val entryId: Long) : AppRoute

    @Serializable
    @SerialName("settings")
    data object Settings : AppRoute
}
