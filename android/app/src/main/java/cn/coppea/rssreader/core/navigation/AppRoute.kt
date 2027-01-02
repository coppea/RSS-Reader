package cn.coppea.rssreader.core.navigation

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import top.yukonga.miuix.kmp.nav.core.NavKey

/** 应用的全部页面路由；实现 miuix-nav 的 [NavKey]，可直接进返回栈并随 `rememberNavController` 持久化。 */
@Serializable
sealed interface AppRoute : NavKey {
    @Serializable
    @SerialName("home")
    data object Home : AppRoute

    @Serializable
    @SerialName("scoped_timeline")
    data class ScopedTimeline(
        val feedId: Long? = null,
        val group: String? = null,
        val filterWire: String? = null,
        val title: String = "文章",
    ) : AppRoute

    @Serializable
    @SerialName("article")
    data class Article(val entryId: Long) : AppRoute

    @Serializable
    @SerialName("search")
    data object Search : AppRoute

    @Serializable
    @SerialName("server_settings")
    data object ServerSettings : AppRoute

    @Serializable
    @SerialName("reading_settings")
    data object ReadingSettings : AppRoute

    @Serializable
    @SerialName("cache_sync_settings")
    data object CacheSyncSettings : AppRoute

    @Serializable
    @SerialName("retention_settings")
    data object RetentionSettings : AppRoute

    @Serializable
    @SerialName("opml_settings")
    data object OpmlSettings : AppRoute

    @Serializable
    @SerialName("update_settings")
    data object UpdateSettings : AppRoute

    @Serializable
    @SerialName("ai_settings")
    data object AiSettings : AppRoute

    @Serializable
    @SerialName("rules")
    data object Rules : AppRoute

    @Serializable
    @SerialName("rule_editor")
    data class RuleEditor(
        val ruleId: Long? = null,
        val presetFeedId: Long? = null,
        val presetGroup: String? = null,
    ) : AppRoute
}
