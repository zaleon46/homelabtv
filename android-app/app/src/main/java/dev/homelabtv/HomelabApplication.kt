package dev.homelabtv

import android.app.Application
import coil.ImageLoader
import coil.ImageLoaderFactory
import dev.homelabtv.data.BoundedResponseInterceptor
import dev.homelabtv.data.MAX_ARTWORK_BYTES
import java.util.concurrent.TimeUnit
import okhttp3.OkHttpClient

/** Single Coil cache; do not follow image redirects outside the guide server. */
class HomelabApplication : Application(), ImageLoaderFactory {
    override fun newImageLoader(): ImageLoader =
        ImageLoader.Builder(this)
            .okHttpClient {
                OkHttpClient.Builder()
                    .followRedirects(false)
                    .followSslRedirects(false)
                    .addInterceptor(BoundedResponseInterceptor(MAX_ARTWORK_BYTES))
                    .connectTimeout(10, TimeUnit.SECONDS)
                    .readTimeout(25, TimeUnit.SECONDS)
                    .callTimeout(30, TimeUnit.SECONDS)
                    .build()
            }
            .build()
}
