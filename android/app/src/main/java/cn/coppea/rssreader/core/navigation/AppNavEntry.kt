package cn.coppea.rssreader.core.navigation

import kotlinx.serialization.Serializable
import top.yukonga.miuix.kmp.nav.core.NavKey

/**
 * 返回栈里的一项：`route` 决定显示哪一页，`uid` 让「同一个页面的多次打开」各占一个独立条目。
 *
 * miuix-nav 以 contentKey 作为条目的唯一身份，重复的 contentKey 会在 reconcile 时抛异常；
 * 而本应用允许同一路由在栈里出现多次（例：文章 → 该源时间线 → 同源另一篇 → 再次打开该源），
 * 所以每次 push 都用递增的 uid 包一层，路由值本身仍然可以相等。
 */
@Serializable
data class AppNavEntry(
    val uid: Long,
    val route: AppRoute,
) : NavKey
