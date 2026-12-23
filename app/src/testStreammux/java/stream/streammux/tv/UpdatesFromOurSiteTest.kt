package stream.streammux.tv

import com.nuvio.tv.BuildConfig
import com.nuvio.tv.core.build.AppFeaturePolicy
import com.nuvio.tv.data.remote.api.GitHubReleaseApi
import com.nuvio.tv.updater.UpdateChannel
import com.nuvio.tv.updater.UpdateRepository
import com.nuvio.tv.updater.VersionUtils
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import kotlinx.coroutines.test.runTest
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import retrofit2.Retrofit
import retrofit2.converter.moshi.MoshiConverterFactory

/** The updater reads the answer of streammux.stream/updates (the portal's lib/app-files.ts). */
class UpdatesFromOurSiteTest {
    private var asked = ""

    private fun repository(code: Int, download: String = "https://streammux.stream/download/StreamMux-TV-9.9.9.apk"): UpdateRepository {
        val answer = """[{"tag_name":"9.9.9","name":"StreamMux 9.9.9","body":"Novidades\n\n<!-- nuvio-fork-version-code: $code -->",
            "draft":false,"prerelease":false,"html_url":null,"assets":[{"name":"app-full-universal-release.apk",
            "browser_download_url":"$download","size":42,"content_type":"application/vnd.android.package-archive"}]}]"""
        val site = Interceptor { chain ->
            asked = chain.request().url.toString()
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(answer.toResponseBody("application/json".toMediaType())).build()
        }
        return UpdateRepository(
            Retrofit.Builder().baseUrl(StreamMux.updates!!).client(OkHttpClient.Builder().addInterceptor(site).build())
                .addConverterFactory(MoshiConverterFactory.create(Moshi.Builder().addLast(KotlinJsonAdapterFactory()).build()))
                .build().create(GitHubReleaseApi::class.java)
        )
    }

    @Test
    fun `a newer version of ours is offered, whatever channel an older app chose`() = runTest {
        assertTrue(AppFeaturePolicy.inAppUpdatesEnabled)
        for (channel in UpdateChannel.entries) {
            val update = repository(BuildConfig.VERSION_CODE + 1).getLatestUpdate(channel).getOrThrow()
            assertEquals("Novidades", update.notes)
            assertEquals("https://streammux.stream/download/StreamMux-TV-9.9.9.apk", update.assetUrl)
            assertTrue(VersionUtils.isRemoteNewer(update.tag, BuildConfig.VERSION_NAME))
        }
        assertTrue(asked, Regex("https://streammux\\.stream/updates/[a-z]+/repos/streammux/tv/releases\\?.*").matches(asked))
    }

    @Test
    fun `files from elsewhere are not`() = runTest {
        assertTrue(repository(BuildConfig.VERSION_CODE + 1, "https://example.com/x.apk").getLatestUpdate(UpdateChannel.STABLE).isFailure)
    }
}
