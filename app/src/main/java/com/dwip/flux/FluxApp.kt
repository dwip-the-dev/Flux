package com.dwip.flux

import android.app.Application
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import coil.memory.MemoryCache
import com.dwip.flux.data.CloudStreamClient
import com.dwip.flux.data.DownloadService
import com.dwip.flux.data.Http
import com.dwip.flux.data.NuvioPluginClient
import com.dwip.flux.data.Prefs
import com.dwip.flux.data.StreamResolver
import com.dwip.flux.data.TorrentStreamEngine
import java.io.File

class FluxApp : Application(), ImageLoaderFactory {
    lateinit var prefs: Prefs
        private set

    val resolver: StreamResolver by lazy { StreamResolver() }

    override fun onCreate() {
        super.onCreate()
        instance = this
        NuvioPluginClient.cacheDir = File(filesDir, "nuvio_plugins")
        CloudStreamClient.cacheDir = File(filesDir, "cloudstream_plugins")
        TorrentStreamEngine.init(cacheDir)
        prefs = Prefs(this)
        prefs.syncSources()
        DownloadService.initFromPrefs(this)
    }

    override fun newImageLoader(): ImageLoader =
        ImageLoader.Builder(this)
            .okHttpClient(Http.playerClient)
            .crossfade(160)
            .allowRgb565(true)
            .memoryCache {
                MemoryCache.Builder(this)
                    .maxSizePercent(0.28)
                    .build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(File(cacheDir, "flux_image_cache"))
                    .maxSizeBytes(220L * 1024L * 1024L)
                    .build()
            }
            .respectCacheHeaders(false)
            .build()

    companion object {
        lateinit var instance: FluxApp
            private set
    }
}
