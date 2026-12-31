package cn.coppea.rssreader

import cn.coppea.rssreader.core.ui.isOpenableHttpUrl
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CustomTabsUrlTest {
    @Test
    fun acceptsHttpAndHttpsUrls() {
        assertTrue(isOpenableHttpUrl("https://example.com/article"))
        assertTrue(isOpenableHttpUrl("http://192.168.1.10:3000/post?id=1#top"))
        assertTrue(isOpenableHttpUrl("  https://example.com  "))
        assertTrue(isOpenableHttpUrl("HTTPS://Example.com/path"))
    }

    @Test
    fun rejectsNonHttpOrHostlessUrls() {
        assertFalse(isOpenableHttpUrl(""))
        assertFalse(isOpenableHttpUrl("   "))
        assertFalse(isOpenableHttpUrl("ftp://example.com/feed"))
        assertFalse(isOpenableHttpUrl("mailto:someone@example.com"))
        assertFalse(isOpenableHttpUrl("javascript:alert(1)"))
        assertFalse(isOpenableHttpUrl("https://"))
        assertFalse(isOpenableHttpUrl("https:///path"))
        assertFalse(isOpenableHttpUrl("https://exa mple.com"))
        assertFalse(isOpenableHttpUrl("example.com/article"))
    }
}
