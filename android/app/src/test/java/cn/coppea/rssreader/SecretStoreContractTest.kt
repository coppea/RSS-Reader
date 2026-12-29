package cn.coppea.rssreader

import cn.coppea.rssreader.core.security.EncryptingSecretStore
import cn.coppea.rssreader.core.security.KeyValueBackend
import cn.coppea.rssreader.core.security.SecretCrypto
import cn.coppea.rssreader.core.security.StoreCorrupt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.Base64

class SecretStoreContractTest {
    private class FakeCrypto : SecretCrypto {
        override fun encrypt(plaintext: ByteArray): String =
            "enc:" + Base64.getEncoder().encodeToString(plaintext)

        override fun decrypt(encoded: String): ByteArray {
            require(encoded.startsWith("enc:"))
            return Base64.getDecoder().decode(encoded.removePrefix("enc:"))
        }
    }

    private class FakeBackend : KeyValueBackend {
        val map = LinkedHashMap<String, String>()

        override fun getString(key: String): String? = map[key]

        override fun snapshot(keys: Collection<String>): Map<String, String?> =
            keys.associateWith { map[it] }

        override fun commitBatch(updates: Map<String, String?>): Boolean {
            for ((k, v) in updates) {
                if (v == null) map.remove(k) else map[k] = v
            }
            return true
        }

        override fun keysWithPrefix(prefix: String): Set<String> =
            map.keys.filter { it.startsWith(prefix) }.toSet()
    }

    @Test
    fun roundTripsAndClearsScope() {
        val store = EncryptingSecretStore(FakeCrypto(), FakeBackend())
        store.writeAtomic("rss", mapOf("base" to "https://rss.example.com", "token" to "secret-123"))
        assertEquals("https://rss.example.com", store.get("rss", "base"))
        assertEquals("secret-123", store.get("rss", "token"))
        store.clearScope("rss")
        assertNull(store.get("rss", "base"))
        assertNull(store.get("rss", "token"))
    }

    @Test(expected = StoreCorrupt::class)
    fun throwsStoreCorruptOnMalformedPayload() {
        val backend = FakeBackend().apply { map["rss::token"] = "broken" }
        val store = EncryptingSecretStore(FakeCrypto(), backend)
        store.get("rss", "token")
    }
}
