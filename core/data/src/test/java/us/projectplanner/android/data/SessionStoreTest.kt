package us.projectplanner.android.data

import androidx.datastore.core.CorruptionException
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test

/** The session's own file on a full phone, or damaged: failed before with the `IOException` that closed the app as it opened. */
class SessionStoreTest {
    /** A phone whose file answers with [readFails] and [writeFails] while they are set. */
    private class Phone(val file: MemoryPreferences = MemoryPreferences()) : DataStore<Preferences> {
        var readFails: Exception? = null
        var writeFails: Exception? = null
        var leftOnceWritten = false
        override val data: Flow<Preferences> = flow { readFails?.let { throw it }; file.data.collect { emit(it) } }
        override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences {
            (readFails ?: writeFails)?.let { throw it }
            return file.updateData(transform).also { if (leftOnceWritten) throw CancellationException("left") }
        }
    }

    private val phone = Phone()
    private val full = IOException("No space left on device")

    private suspend fun SessionStore.said() = ownerUserId() to rememberedOrganizationId()

    @Test fun aFirstSignInOnAFullPhoneIsRememberedWhileTheAppIsOpen() = runTest {
        phone.writeFails = full
        val store = SessionStore(phone)
        store.setOwner("u1")
        store.rememberOrganization("orgB")
        assertEquals("u1" to "orgB", store.said())
        assertEquals("nothing is in the file", null to null, SessionStore(phone).said())
    }

    /** The company the last person left here is not read for the next one, although the file still names it. */
    @Test fun whatAFullPhoneCouldNotForgetIsForgottenWhileTheAppIsOpen() = runTest {
        val store = SessionStore(phone)
        store.setOwner("somebody-else")
        store.rememberOrganization("orgB")
        phone.writeFails = full
        store.forgetOrganization()
        store.setOwner("u1")
        assertEquals("u1" to null, store.said())
        assertEquals("the next start finds the last person's, and forgets it again", "somebody-else" to "orgB", SessionStore(phone).said())
    }

    @Test fun onceThereIsSpaceTheFileHasItAgain() = runTest {
        val store = SessionStore(phone)
        phone.writeFails = full
        store.rememberOrganization("orgA")
        phone.writeFails = null
        store.rememberOrganization("orgB")
        assertEquals("orgB", store.rememberedOrganizationId())
        assertEquals("orgB", SessionStore(phone).rememberedOrganizationId())
    }

    /** A switch of company that was left just as the file had it: what the full phone held before does not come back over it. */
    @Test fun anOlderCompanyNeverStandsOverTheNewerOneInTheFile() = runTest {
        val store = SessionStore(phone)
        phone.writeFails = full
        store.rememberOrganization("orgA")
        phone.writeFails = null
        phone.leftOnceWritten = true
        try {
            store.rememberOrganization("orgB")
            fail("went on after it was left")
        } catch (_: CancellationException) {
            assertEquals("orgB", store.rememberedOrganizationId())
        }
    }

    @Test fun aFileThatCannotBeReadRemembersNothing() = runTest {
        val store = SessionStore(phone)
        store.setOwner("u1")
        phone.readFails = CorruptionException("Unable to parse preferences proto.")
        assertEquals(null to null, store.said())
        store.setOwner("u2")
        store.forgetOrganization()
        assertEquals("u2" to null, store.said())
    }

    @Test fun aSessionThatIsLeftStillStops() = runTest {
        phone.writeFails = CancellationException("left")
        val store = SessionStore(phone)
        try {
            store.setOwner("u1")
            fail("went on after it was left")
        } catch (_: CancellationException) {
            phone.writeFails = null
            assertEquals(null, store.ownerUserId())
        }
    }
}
