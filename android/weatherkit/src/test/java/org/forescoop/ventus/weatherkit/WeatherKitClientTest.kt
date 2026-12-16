package org.forescoop.ventus.weatherkit

import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl
import org.forescoop.ventus.data.provider.ForecastLocation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.time.Instant
import java.util.concurrent.atomic.AtomicLong

class WeatherKitClientTest {
    private val bariloche = ForecastLocation(-41.1281, -71.348, "Bariloche", "Río Negro", "Argentina", "America/Argentina/Salta")
    private val hourly = WeatherKitTranslatorTest.fixtureText()
    private val attributionBody = WeatherKitTranslatorTest.fixtureText("weatherkit-attribution-sample.json")
    private val now = Instant.parse("2026-12-15T20:10:00Z")

    private class Tokens(private vararg val values: String?) : WeatherKitTokenProvider {
        val calls = mutableListOf<Boolean>()

        override suspend fun token(forceRefresh: Boolean): String? {
            calls.add(forceRefresh)
            return values.getOrNull(calls.size - 1) ?: values.lastOrNull()
        }
    }

    private class FakeClient(
        cache: WeatherKitCache = WeatherKitCache(),
        clock: () -> Long,
        private val status: (String?) -> Int = { 200 },
        private val body: () -> String,
        private val pause: Long = 0
    ) : WeatherKitClient(cache = cache, clock = clock, retryDelaysMillis = listOf(0, 0)) {
        val sent = mutableListOf<HttpUrl>()
        val tokens = mutableListOf<String?>()

        override suspend fun send(url: HttpUrl, token: String?): WeatherKitResponse {
            synchronized(sent) {
                sent.add(url)
                tokens.add(token)
            }
            if (pause > 0) delay(pause)
            val code = status(token)
            return WeatherKitResponse(code, if (code == 200) body() else "")
        }
    }

    private fun client(clock: AtomicLong = AtomicLong(now.toEpochMilli()), status: (String?) -> Int = { 200 }, pause: Long = 0, body: () -> String = { hourly }) =
        FakeClient(clock = { clock.get() }, status = status, body = body, pause = pause)

    private fun provider(client: WeatherKitClient, tokens: WeatherKitTokenProvider = Tokens("jwt-1")) =
        WeatherKitForecastProvider(tokens, client) { "en" }

    private inline fun <reified T : Throwable> assertThrows(block: () -> Unit): T {
        try {
            block()
        } catch (e: Throwable) {
            if (e is T) return e
            fail("Unexpected $e")
        }
        fail("Expected ${T::class.simpleName}")
        throw AssertionError()
    }

    @Test
    fun providerDescribesItself() {
        val provider = provider(client())
        assertEquals("weatherkit", provider.id)
        assertEquals("Apple Weather", provider.name)
        assertEquals("APL", provider.shortName)
        assertEquals(listOf("weatherkit"), provider.models.map { it.id })
        assertEquals(listOf("weatherkit"), provider.defaultModelIds)
        assertFalse(provider.requiresApiKey)
        assertTrue(provider.isMixable)
        assertEquals(WeatherKitForecastProvider.LEGAL_PAGE_URL, provider.logo.link)
        assertEquals("Apple Weather", provider.logo.contentDescription)
        assertTrue(provider.logo.isRemote)
        assertTrue(provider.recognizes("weatherkit"))
        listOf("en", "es", "de", "fr", "pt").forEach { assertTrue(it, WeatherKitModel.summaries[it]?.containsKey("weatherkit") == true) }
    }

    @Test
    fun forecastSendsTheTokenInTheHeaderAndTranslates() = runBlocking {
        val client = client()
        val spot = provider(client).forecast(bariloche, listOf("weatherkit"))
        assertEquals("Bariloche", spot.spotName)
        assertEquals("Argentina", spot.country)
        assertEquals(10.0, spot.forecasts.first().info!!.windSpeed("0")!!, 0.0)
        assertEquals(5.0, spot.forecasts.first().info!!.windSpeed("1")!!, 0.0)
        assertEquals(listOf("jwt-1"), client.tokens)
        val url = client.sent.single()
        assertEquals("/api/v1/weather/en/-41.1281/-71.3480", url.encodedPath)
        assertEquals("2026-12-15T20:00:00Z", url.queryParameter("hourlyStart"))
        assertEquals("2026-12-25T20:00:00Z", url.queryParameter("hourlyEnd"))
        assertEquals("America/Argentina/Salta", url.queryParameter("timezone"))
        assertFalse(url.toString().contains("jwt"))
    }

    @Test
    fun unauthorizedRefreshesTheTokenOnceAndRetries() = runBlocking {
        val client = client(status = { if (it == "old") 401 else 200 })
        val tokens = Tokens("old", "new")
        provider(client, tokens).forecast(bariloche, emptyList())
        assertEquals(listOf(false, true), tokens.calls)
        assertEquals(listOf("old", "new"), client.tokens)
    }

    @Test
    fun unauthorizedTwiceFails() = runBlocking {
        val client = client(status = { 401 })
        val tokens = Tokens("old", "still-bad")
        val error = assertThrows<WeatherKitException> { runBlocking { provider(client, tokens).forecast(bariloche, emptyList()) } }
        assertEquals(401, error.statusCode)
        assertEquals(listOf(false, true), tokens.calls)
        assertEquals(2, client.sent.size)
    }

    @Test
    fun serverErrorsAreRetried() = runBlocking {
        var calls = 0
        val client = client(status = { if (++calls < 3) 503 else 200 })
        provider(client).forecast(bariloche, emptyList())
        assertEquals(3, client.sent.size)
    }

    @Test
    fun badRequestIsNotRetried() = runBlocking {
        val client = client(status = { 400 })
        val error = assertThrows<WeatherKitException> { runBlocking { provider(client).forecast(bariloche, emptyList()) } }
        assertEquals(400, error.statusCode)
        assertEquals(1, client.sent.size)
    }

    @Test
    fun missingTokenFailsWithoutARequest() = runBlocking {
        val client = client()
        assertThrows<WeatherKitMissingTokenException> { runBlocking { provider(client, Tokens(" ")).forecast(bariloche, emptyList()) } }
        assertThrows<WeatherKitMissingTokenException> {
            runBlocking { provider(client, WeatherKitTokenProvider { throw IllegalStateException("signed out") }).forecast(bariloche, emptyList()) }
        }
        assertTrue(client.sent.isEmpty())
    }

    @Test
    fun forecastsAreCachedPerRoundedCoordinateForAnHour() = runBlocking {
        val clock = AtomicLong(now.toEpochMilli())
        val client = client(clock = clock) { hourly.replace("2026-12-15T22:00:00Z\",\n      \"latitude", "2026-12-15T20:20:00Z\",\n      \"latitude") }
        val provider = provider(client)
        provider.forecast(bariloche, emptyList())
        provider.forecast(ForecastLocation(-41.12812, -71.34801, "Bariloche"), emptyList())
        clock.addAndGet(59 * 60_000L)
        provider.forecast(bariloche, emptyList())
        assertEquals(1, client.sent.size)
        clock.addAndGet(2 * 60_000L)
        provider.forecast(bariloche, emptyList())
        assertEquals(2, client.sent.size)
        provider.forecast(ForecastLocation(-41.2, -71.348, "Elsewhere"), emptyList())
        assertEquals(3, client.sent.size)
    }

    @Test
    fun laterExpirationIsHonoured() = runBlocking {
        val clock = AtomicLong(now.toEpochMilli())
        val expires = now.plusSeconds(3 * 3600).toString()
        val client = client(clock = clock) { hourly.replace("2026-12-15T22:00:00Z\",\n      \"latitude", "$expires\",\n      \"latitude") }
        val provider = provider(client)
        provider.forecast(bariloche, emptyList())
        clock.addAndGet(2 * 3600_000L)
        provider.forecast(bariloche, emptyList())
        assertEquals(1, client.sent.size)
        clock.addAndGet(3600_000L + 1)
        provider.forecast(bariloche, emptyList())
        assertEquals(2, client.sent.size)
    }

    @Test
    fun earlierExpirationStillKeepsAnHour() {
        val at = now.toEpochMilli()
        assertEquals(at + 3600_000L, WeatherKitCache.expiry(at + 60_000L, at))
        assertEquals(at + 3600_000L, WeatherKitCache.expiry(null, at))
        assertEquals(at + 24 * 3600_000L, WeatherKitCache.expiry(at + 48 * 3600_000L, at))
    }

    @Test
    fun concurrentRequestsShareOneCall() = runBlocking {
        val client = client(pause = 100)
        val provider = provider(client)
        val first = async { provider.forecast(bariloche, emptyList()) }
        val second = async { provider.forecast(bariloche, emptyList()) }
        first.await()
        second.await()
        assertEquals(1, client.sent.size)
    }

    @Test
    fun failuresAreNotCached() = runBlocking {
        var fail = true
        val client = client(status = { if (fail) 400 else 200 })
        val provider = provider(client)
        assertThrows<WeatherKitException> { runBlocking { provider.forecast(bariloche, emptyList()) } }
        fail = false
        provider.forecast(bariloche, emptyList())
        assertEquals(2, client.sent.size)
    }

    @Test
    fun searchIsUnsupported() {
        assertThrows<WeatherKitException> { runBlocking { provider(client()).searchPlaces("Bariloche", "en") } }
    }

    @Test
    fun attributionIsLoadedOnceWithoutAToken() = runBlocking {
        val client = client { attributionBody }
        val provider = provider(client)
        val first = provider.attribution()
        val second = provider.attribution()
        assertEquals(first, second)
        assertEquals("https://weatherkit.apple.com/attribution/en", client.sent.single().toString())
        assertEquals(listOf<String?>(null), client.tokens)
        assertEquals("https://weatherkit.apple.com/assets/branding/en/dark-1x.png", first.logoUrl(dark = true))
    }

    @Test
    fun logoLoadsTheAppleWeatherMarks() = runBlocking {
        val provider = provider(client { attributionBody })
        val remote = provider.logo.loadRemote()!!
        assertEquals("https://weatherkit.apple.com/assets/branding/en/light-3x.png", remote.imageUrl(dark = false))
        assertEquals("https://weatherkit.apple.com/assets/branding/en/dark-3x.png", remote.imageUrl(dark = true))
        assertEquals(WeatherKitTranslator.LEGAL_PAGE_URL, provider.logo.destination(remote))
    }

    @Test
    fun logoIsNullWhenAttributionFails() = runBlocking {
        val provider = provider(client(status = { 400 }))
        assertEquals(null, provider.logo.loadRemote())
        assertEquals(WeatherKitForecastProvider.LEGAL_PAGE_URL, provider.logo.destination(null))
    }
}
