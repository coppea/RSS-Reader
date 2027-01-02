package cn.coppea.rssreader.core.network

import okhttp3.Cache
import okhttp3.OkHttpClient
import okhttp3.brotli.BrotliInterceptor
import java.io.File
import java.util.concurrent.TimeUnit

object HttpClientFactory {
    private const val DEFAULT_USER_AGENT =
        "Mozilla/5.0 (Linux; Android 15) AppleWebKit/537.36 (KHTML, like Gecko) Mobile Safari/537.36"

    fun createDefaultClient(): OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .addInterceptor(BrotliInterceptor)
        .addInterceptor { chain ->
            val request = chain.request()
            if (request.header("User-Agent") != null) {
                chain.proceed(request)
            } else {
                chain.proceed(
                    request.newBuilder()
                        .header("User-Agent", DEFAULT_USER_AGENT)
                        .build(),
                )
            }
        }
        .build()

    fun createImageClient(
        base: OkHttpClient,
        cacheDir: File,
        maxCacheBytes: Long = 96L * 1024L * 1024L,
    ): OkHttpClient = base.newBuilder()
        .cache(Cache(cacheDir, maxCacheBytes))
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()

    fun createStreamClient(base: OkHttpClient): OkHttpClient = base.newBuilder()
        .readTimeout(90, TimeUnit.SECONDS)
        .callTimeout(180, TimeUnit.SECONDS)
        .build()

    fun createRefreshClient(base: OkHttpClient): OkHttpClient = base.newBuilder()
        .readTimeout(60, TimeUnit.SECONDS)
        .build()
}
