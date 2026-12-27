package us.projectplanner.android.data

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** A signature's picture that is a document of its own (RULEBOOK §1, 1.198.0): read in the open company, and never taken for "none" when it could not be. */
class SignaturePicturesTest {
    private val asked = mutableListOf<String>()
    private var answer: DocumentRead = DocumentRead.Missing
    private val reader = object : DocumentReader {
        override suspend fun serverThenCache(path: String): DocumentRead = answer.also { asked += path }
        override suspend fun serverOnly(path: String): DocumentRead = error("not asked")
    }
    private val path = "settings/healthSafety_projects_P1_signature_i1__u1"

    @Test fun itIsReadInTheOpenCompany() = runTest {
        answer = DocumentRead.Found(mapOf("signatureImageBase64" to "aW5r"), fromCache = false)
        assertEquals(SignaturePictureRead.Read("aW5r"), SignaturePictures(reader, "orgA").read(path))
        assertEquals(SignaturePictureRead.Read("aW5r"), SignaturePictures(reader, "orgB").read(path))
        assertEquals(listOf("organizations/orgA/$path", "organizations/orgB/$path"), asked)
    }

    @Test fun oneThatIsNotThereIsASignatureWithoutAPicture() = runTest {
        assertEquals(SignaturePictureRead.Read(null), SignaturePictures(reader, "orgA").read(path))
        answer = DocumentRead.Found(emptyMap(), fromCache = true)
        assertEquals(SignaturePictureRead.Read(null), SignaturePictures(reader, "orgA").read(path))
    }

    @Test fun oneThatCannotBeReadIsNotLoaded() = runTest {
        answer = DocumentRead.Failed(IllegalStateException("offline"))
        assertEquals(SignaturePictureRead.NotLoaded, SignaturePictures(reader, "orgA").read(path))
        asked.clear()
        for (odd in listOf("", "settings", "settings/", "settings/a/b/c")) assertEquals(odd, SignaturePictureRead.NotLoaded, SignaturePictures(reader, "orgA").read(odd))
        assertTrue("nothing else is ever read", asked.isEmpty())
    }
}
