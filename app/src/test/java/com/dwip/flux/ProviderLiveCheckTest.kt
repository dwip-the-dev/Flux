package com.dwip.flux

import com.dwip.flux.data.FluxAniFamResolver
import com.dwip.flux.data.FluxCastleResolver
import com.dwip.flux.data.FluxMovieBoxResolver
import com.dwip.flux.data.FluxMxPlayerResolver
import com.dwip.flux.data.FluxPikaShowResolver
import com.dwip.flux.data.FluxServerCatalog
import com.dwip.flux.data.FluxStreamflixResolver
import com.dwip.flux.data.Sources
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Live end-to-end check of the app's real Kotlin providers. Gated behind
 * FLUX_LIVE_TESTS so normal CI stays deterministic; the provider-check
 * workflow sets it and prints one line per provider via Gradle --info.
 */
class ProviderLiveCheckTest {

    private val liveEnabled: Boolean
        get() = System.getenv("FLUX_LIVE_TESTS") == "1"

    @Test
    fun `inbuilt catalog sources respond to a live search`() = runBlocking {
        assumeTrue(liveEnabled)
        println("=== INBUILT SOURCES ===")
        for (source in Sources.all) {
            val t0 = System.currentTimeMillis()
            val result = runCatching { source.search("matrix") }
            val count = result.getOrDefault(emptyList()).size
            val err = result.exceptionOrNull()?.message ?: "-"
            println("LIVE_SOURCE ${source.id}: $count results in ${System.currentTimeMillis() - t0}ms (err=$err)")
        }
    }

    @Test
    fun `stream resolvers return native URLs for live titles`() = runBlocking {
        assumeTrue(liveEnabled)
        println("=== STREAM RESOLVERS ===")
        suspend fun check(name: String, block: suspend () -> List<com.dwip.flux.data.FileLink>) {
            val t0 = System.currentTimeMillis()
            val result = runCatching { block() }
            val links = result.getOrDefault(emptyList())
            println("LIVE_RESOLVER $name: ${links.size} streams in ${System.currentTimeMillis() - t0}ms " +
                "(first=${links.firstOrNull()?.url?.take(90) ?: "-"}) err=${result.exceptionOrNull()?.message ?: "-"}")
            assertTrue("$name returned no streams", links.isNotEmpty())
        }
        check("moviebox") { FluxMovieBoxResolver.resolve("The Matrix", "1999", 1, 1) }
        check("anifam") { FluxAniFamResolver.resolve("Naruto", 1, 1) }
        check("castle") { FluxCastleResolver.resolve("The Matrix", 1, 1) }
        check("pikashow") { FluxPikaShowResolver.resolve("The Matrix", 1, 1) }
        check("mxplayer") { FluxMxPlayerResolver.resolve("Sword Art Online", 1, 1) }
        check("streamflix") {
            FluxStreamflixResolver.resolve("603", "movie", 1, 1, "The Matrix", "1999", "tt0133093")
        }
        val urls = FluxServerCatalog.embedUrlsFor("603", "movie", "tt0133093", 1, 1, "The Matrix")
        println("LIVE_SERVER_CATALOG: ${urls.size} embed urls (${urls.firstOrNull()?.second ?: "-"})")
        assertTrue("server catalog empty", urls.isNotEmpty())
    }
}
