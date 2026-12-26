package us.projectplanner.android.rulebook

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

/**
 * My Profile's photo wrappers (ProfilePhotoRules.kt; parity A18, RULEBOOK §12 P58, §24) answer from the real packed
 * rulebook, as web `lib/canonical/profilePhoto.ts` and `crossPlatformContract.samples.ts` say.
 */
@RunWith(AndroidJUnit4::class)
class ProfilePhotoRulesTest {
    private val engine get() = TestEngine.engine

    @Test fun thePhotoHasOneFixedPathPerPersonAndOrganisation() = runTest {
        assertEquals("organizations/org/userProfiles/u1/profile.jpg", engine.profilePhotoStoragePath("org", "u1"))
        assertEquals("organizations/org/userProfiles/u1/profile.jpg", engine.profilePhotoStoragePath(" org ", " u1 "))
    }

    @Test fun noOrganisationOrUserOrASlashGivesNoPath() = runTest {
        assertNull(engine.profilePhotoStoragePath("", "u1"))
        assertNull(engine.profilePhotoStoragePath("org", ""))
        assertNull(engine.profilePhotoStoragePath("a/b", "u1"))
    }

    @Test fun aNewPhotoSetsTheUrlWithServerTimesAndMetadata() = runTest {
        val write = engine.profilePhotoWriteFields(" https://firebasestorage.googleapis.com/x ")
        assertEquals(
            ProfilePhotoWrite(
                set = JsonObject(mapOf("profilePhotoURL" to JsonPrimitive("https://firebasestorage.googleapis.com/x"))),
                remove = emptyList(),
                serverTimeFields = listOf("profilePhotoUpdatedAt", "updatedAt"),
                withWriteMetadata = true,
            ),
            write,
        )
    }

    @Test fun aBlankUrlRemovesThePhoto() = runTest {
        val write = engine.profilePhotoWriteFields("  ")
        assertEquals(JsonObject(emptyMap()), write!!.set)
        assertEquals(listOf("profilePhotoURL"), write.remove)
        assertEquals(listOf("profilePhotoUpdatedAt", "updatedAt"), write.serverTimeFields)
    }

    /** §24, "the person or an admin": who Edit user offers another person's photo to (parity A56, `mayReplaceProfilePhoto`). */
    @Test fun aPersonsPhotoIsTheirsOrAnAdmins() = runTest {
        suspend fun may(viewer: String, vararg fields: Pair<String, Boolean>): Boolean? {
            val role = engine.taskViewerRole(JsonObject(fields.associate { (k, v) -> k to JsonPrimitive(v) } + ("id" to JsonPrimitive(viewer))))!!
            return engine.fileDeletePermission(engine.profilePhotoStoragePath("org", "u1")!!, "org", viewer, role, nowMs = 1, uploadedAtMs = null)
        }
        assertEquals(true, may("a1", "adminAccess" to true))
        assertEquals(true, may("s1", "isSuperAdmin" to true))
        assertEquals(true, may("u1", "operativeMode" to true))
        assertEquals("a manager with the Operatives permission", false, may("m1", "manager" to true, "operatives" to true))
    }

    @Test fun theMessagesAndTheCapAreTheRulebooks() = runTest {
        assertEquals("Profile photo is too large. It must be 2 MB or smaller.", engine.profilePhotoTooLargeMessage())
        assertEquals("Failed to process image", engine.profilePhotoProcessFailedMessage())
        assertEquals(2L * 1024 * 1024, engine.uploadMaxBytes("profile_photo"))
        assertNull(engine.uploadMaxBytes("not_a_kind"))
    }

    /** 1.172.0, P263: the iPhone's numbers, aiming at the 2 MB a profile photo may be; 1.187.0: 512 px, as the website. */
    @Test fun theRedrawNumbers() = runTest {
        assertEquals(PhotoRedraw(512, 2L * 1024 * 1024, 0.82, listOf(0.6, 0.45, 0.3, 0.2, 0.12), 0.75, 0.7, 6, 480), engine.profilePhotoRedraw())
    }
}
