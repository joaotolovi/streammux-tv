package stream.streammux.tv

import com.google.gson.Gson
import com.google.gson.annotations.SerializedName
import com.nuvio.tv.data.local.CachedInProgressItem
import com.nuvio.tv.data.local.CachedNextUpItem
import com.nuvio.tv.data.local.CachedPremiereEnrichment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

/** What a box has saved must be read by the version it updates to, or the app closes each time it opens. */
class SavedByOlderVersionTest {
    @Test fun `continue watching saved by 1_0_1 is read`() {
        val item = Gson().fromJson(
            """{"contentId":"tt1","contentType":"series","name":"N","videoId":"tt1:1:2","season":1,"episode":2,"position":5,"duration":9,"lastWatched":7,"genres":["Drama"],"ratingVisible":true}""",
            CachedInProgressItem::class.java
        )
        assertEquals(listOf("tt1", "series", "N", "tt1:1:2", 2, 9L), listOf(item.contentId, item.contentType, item.name, item.videoId, item.episode, item.duration))
    }

    @Test fun `continue watching saved with shortened names is read`() {
        val item = Gson().fromJson("""{"a":"tt1","b":"movie","c":"N","g":"tt1","k":5,"l":9,"m":7,"r":[],"u":true}""", CachedInProgressItem::class.java)
        assertEquals(listOf("tt1", "movie", "N", "tt1", 9L, true), listOf(item.contentId, item.contentType, item.name, item.videoId, item.duration, item.ratingVisible))
        val next = Gson().fromJson("""{"a":"tt2","b":"series","c":"M","g":"tt2:1:3","h":1,"i":3,"t":8,"A":true}""", CachedNextUpItem::class.java)
        assertEquals(listOf("tt2", 3, 8L, true), listOf(next.contentId, next.episode, next.sortTimestamp, next.ratingVisible))
    }

    @Test fun `every saved name is fixed`() {
        val pending = listOf("PendingProgressUpsert", "PendingWatchedUpsert").map { Class.forName("com.nuvio.tv.core.sync.$it") }
        (pending + listOf(CachedInProgressItem::class.java, CachedNextUpItem::class.java, CachedPremiereEnrichment::class.java)).forEach { type ->
            type.declaredFields.filterNot { it.isSynthetic || java.lang.reflect.Modifier.isStatic(it.modifiers) }
                .forEach { assertNotNull("${type.simpleName}.${it.name}", it.getAnnotation(SerializedName::class.java)) }
        }
    }
}
