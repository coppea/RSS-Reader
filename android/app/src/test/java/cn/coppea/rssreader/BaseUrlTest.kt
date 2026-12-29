package cn.coppea.rssreader

import cn.coppea.rssreader.core.network.BaseUrl
import cn.coppea.rssreader.core.network.BaseUrlErrorCode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BaseUrlTest {
    @Test
    fun acceptsHttpsAndLocalHttp() {
        assertEquals("https://rss.o9o.cn", BaseUrl.normalize("https://rss.o9o.cn/"))
        assertEquals("https://rss.o9o.cn", BaseUrl.normalize("rss.o9o.cn"))
        assertEquals("http://127.0.0.1:3020", BaseUrl.normalize("http://127.0.0.1:3020"))
        assertEquals("http://192.168.1.10:3000", BaseUrl.normalize("http://192.168.1.10:3000"))
    }

    @Test
    fun rejectsPublicHttpAndInvalidInputs() {
        val insecure = BaseUrl.parse("http://rss.o9o.cn")
        assertEquals(BaseUrlErrorCode.INSECURE, insecure.code)
        assertFalse(BaseUrl.isLocalHost("10.example.com"))
        assertTrue(BaseUrl.isLocalHost("10.0.0.5"))
        assertEquals(BaseUrlErrorCode.EMPTY, BaseUrl.parse("   ").code)
        assertEquals(BaseUrlErrorCode.INVALID, BaseUrl.parse("https://rss.o9o.cn/api", strict = true).code)
    }
}
