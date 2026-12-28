package stream.streammux.tv.look

import com.nuvio.tv.domain.model.CatalogRow
import com.nuvio.tv.domain.model.ContentType
import com.nuvio.tv.domain.model.MetaPreview
import io.mockk.every
import io.mockk.mockk
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EndlessRowTest {
    private fun row(titles: Int, more: Boolean = true, id: String = "tt") = CatalogRow(
        addonId = "a", addonName = "a", addonBaseUrl = "https://a.test", catalogId = "c", catalogName = "c", type = ContentType.MOVIE,
        items = List(titles) { n -> mockk<MetaPreview> { every { this@mockk.id } returns "$id$n" } }, hasMore = more, supportsSkip = true
    )

    @Test fun `the next titles are asked for before the end is seen`() {
        assertFalse(row(40).wantsMore(6))
        assertFalse(row(40).wantsMore(26))
        assertTrue(row(40).wantsMore(27))
        assertTrue(row(40).wantsMore(39))
    }

    @Test fun `a short first page is followed at once`() = assertTrue(row(8).wantsMore(5))

    @Test fun `nothing is asked for at the end of the list`() = assertFalse(row(40, more = false).wantsMore(39))

    @Test fun `nor while the first titles are still on their way`() {
        assertFalse(row(8, id = "__placeholder_").wantsMore(7))
        assertFalse(row(0).wantsMore(0))
    }
}
