package us.projectplanner.android.data

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The app's calls to the `sendEmail` function: the set-up email of an invitation and a material quote or order. Nothing here
 * calls the function. Real time ([runBlocking]): a call runs on its own thread, and the test clock would skip its time limit.
 */
class AppEmailCallTest {
    private val asked = mutableListOf<FakeHttpConnection>()
    private var signedIn: PhoneSignIn? = PhoneSignIn("u1") { "token-1" }

    private val invitations = FirebaseInviteEmailSender({ signedIn }, { "test-project" }, open = { url -> FakeHttpConnection(url, 200, """{"sentCount":1}""").also { asked += it } })

    private val orders = FirebaseMaterialEmailTransport({ signedIn }, { "test-project" }, open = { url -> FakeHttpConnection(url, 200, """{"sentCount":1}""").also { asked += it } })

    private val order = MaterialEmailRequest(
        organizationId = "org1", senderUid = "u1", requestType = "order", jobId = "j1", jobNumber = "P-1", siteName = "Site", siteAddress = "1 High Street",
        lines = listOf(JsonObject(emptyMap())), to = listOf("sam@supplies.test"), sendAsPlainText = false, deliveryRequiredAt = null, senderPhone = null, requestId = "r1-of-the-order",
    )

    /** A body kept for a second try is posted again by the phone's own client when a connection breaks: a second email. */
    @Test fun noEmailIsPostedTwiceByThePhonesOwnClient() = runBlocking {
        assertNull(invitations.send("org1", "New@Person.test", "invite-1"))
        assertEquals(MaterialEmailAnswer.Sent(1, emptyList(), deduped = false), orders.send(order))
        assertEquals(2, asked.size)
        for (call in asked) {
            assertEquals("https://us-central1-test-project.cloudfunctions.net/sendEmail", call.url.toString())
            assertEquals("Bearer token-1", call.headers["Authorization"])
            assertTrue(call.sent.size() > 0)
            assertEquals(call.sent.size(), call.fixedLength)
        }
    }

    /** The second try of an order comes by itself, seconds later: a colleague who signed in on this phone meanwhile does not send it. */
    @Test fun anOrderIsNeverSentUnderAnotherPersonsSignIn() = runBlocking {
        signedIn = PhoneSignIn("u2") { "token-2" }
        assertEquals(MaterialEmailAnswer.NotSignedIn, orders.send(order))
        signedIn = null
        assertEquals(MaterialEmailAnswer.NotSignedIn, orders.send(order))
        assertTrue(asked.isEmpty())
    }
}
