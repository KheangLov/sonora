package com.sonora.music.data.youtube

import okhttp3.OkHttpClient
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeNoException
import org.junit.BeforeClass
import org.junit.Test
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException
import org.schabi.newpipe.extractor.exceptions.SignInConfirmNotBotException
import org.schabi.newpipe.extractor.search.SearchInfo
import org.schabi.newpipe.extractor.services.youtube.linkHandler.YoutubeSearchQueryHandlerFactory
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import java.util.concurrent.TimeUnit

/**
 * Live check that YouTube still works with the pinned NewPipeExtractor:
 * search, resolve an audio stream the way [YouTubeRepository.resolveAudio] does,
 * and download its first bytes the way the player does.
 *
 * It talks to the real YouTube, so it is opt-in: run it with
 * `./gradlew :app:testDebugUnitTest -Psonora.smoke=true`.
 * If YouTube bot-checks the machine (common on CI servers), the test is skipped, not failed,
 * so a red result means the extractor itself is broken and needs an update.
 */
class YouTubePlaybackSmokeTest {

    companion object {
        private lateinit var http: OkHttpClient

        @JvmStatic
        @BeforeClass
        fun setUp() {
            http = OkHttpClient.Builder()
                .connectTimeout(20, TimeUnit.SECONDS)
                .readTimeout(30, TimeUnit.SECONDS)
                .addInterceptor(StreamHeadersInterceptor())
                .build()
            NewPipe.init(NewPipeDownloader(http))
        }

        /** Long-lived official uploads, so the check doesn't depend on one video staying up. */
        private val KNOWN_IDS = listOf("dQw4w9WgXcQ", "kJQP7kiw5Fk", "JGwWNGJdvx8")
    }

    private inline fun <T> skipIfBotChecked(block: () -> T): T? = try {
        block()
    } catch (e: ReCaptchaException) {
        println("WARNING: YouTube bot-checked this machine (reCAPTCHA); skipping. $e")
        assumeNoException(e); null
    } catch (e: SignInConfirmNotBotException) {
        println("WARNING: YouTube asked this machine to sign in; skipping. $e")
        assumeNoException(e); null
    }

    @Test
    fun musicSearchReturnsSongs() {
        val yt = ServiceList.YouTube
        val handler = yt.searchQHFactory.fromQuery(
            "billie eilish", listOf(YoutubeSearchQueryHandlerFactory.MUSIC_SONGS), "",
        )
        val info = skipIfBotChecked { SearchInfo.getInfo(yt, handler) } ?: return
        val songs = info.relatedItems.filterIsInstance<StreamInfoItem>()
        println("YouTube Music search returned ${songs.size} songs")
        assertTrue("YouTube Music search returned no songs", songs.isNotEmpty())
    }

    @Test
    fun audioStreamResolvesAndDownloads() {
        val yt = ServiceList.YouTube
        var lastError: Throwable? = null
        for (id in KNOWN_IDS) {
            val info = try {
                skipIfBotChecked { StreamInfo.getInfo(yt, "https://www.youtube.com/watch?v=$id") } ?: return
            } catch (e: org.schabi.newpipe.extractor.exceptions.ContentNotAvailableException) {
                // That one video is gone or blocked here; try the next.
                lastError = e; continue
            }
            val stream = info.audioStreams
                .filter { it.isUrl && it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP }
                .maxByOrNull { if (it.averageBitrate > 0) it.averageBitrate else it.bitrate }
            assertTrue("No progressive audio stream for $id", stream != null)

            val request = okhttp3.Request.Builder()
                .url(stream!!.content)
                .header("Range", "bytes=0-65535")
                .build()
            http.newCall(request).execute().use { response ->
                val bytes = response.body?.bytes()?.size ?: 0
                println("Audio for $id: HTTP ${response.code}, $bytes bytes, ${stream.format?.suffix}")
                assertTrue("Audio download for $id failed with HTTP ${response.code}", response.code in 200..206)
                assertTrue("Audio download for $id returned no data", bytes > 0)
            }
            return
        }
        throw AssertionError("None of the known videos could be opened", lastError)
    }
}
