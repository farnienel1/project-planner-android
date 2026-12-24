package us.projectplanner.android.ui.materials

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test
import us.projectplanner.android.data.MaterialHistory
import us.projectplanner.android.data.MaterialSend
import us.projectplanner.android.data.ReadState
import us.projectplanner.android.ui.components.PageState

/** A job's quotes and orders: "none yet" only when the server said so (parity A48). */
class MaterialHistoryModelTest {
    private val send = MaterialSend(JsonObject(mapOf("id" to JsonPrimitive("s1"), "requestType" to JsonPrimitive("order"), "sentBy" to JsonPrimitive("Ada Admin"))), emptyList())

    private fun page(vararg sends: MaterialSend, fromCache: Boolean = false, failedSources: Int = 0) =
        materialHistoryUi(ReadState.Ready(MaterialHistory.Sends(sends.toList()), fromCache, failedSources), "Europe/London") as PageState.Ready

    /** Before, a phone with no signal and nothing stored said "No quotes or orders for this job yet". */
    @Test fun nothingHeldIsNoneOnlyWhenTheServerSaidSo() {
        assertEquals(false, page().offline)
        assertEquals("the read failed", true, page(failedSources = 1).offline)
        assertEquals("only this phone's empty copy", true, page(fromCache = true).offline)
    }

    @Test fun whatIsHeldIsShownAlsoOffline() {
        for (ui in listOf(page(send), page(send, fromCache = true), page(send, failedSources = 1))) assertEquals(listOf("s1"), ui.value.sends.map { it.id })
        assertEquals("the phone's own copy is shown without a word, as before", false, page(send, fromCache = true).offline)
    }
}
