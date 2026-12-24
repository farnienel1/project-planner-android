package us.projectplanner.android.ui.viewer

import android.content.Context
import android.content.pm.PackageManager
import androidx.core.content.FileProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Every file the app gives another app (Share, the photo the camera writes, an attachment opened elsewhere) goes through
 * one of its FileProviders. `FileProvider.getUriForFile` finds a provider's folders in the manifest and nowhere else:
 * without them it throws, and the button closes the app.
 */
@RunWith(AndroidJUnit4::class)
class FileProvidersTest {
    private val context: Context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun eachProviderGivesAReadableLinkToItsOwnFolder() {
        val folders = mapOf("viewerfiles" to "viewer", "cataloguefiles" to "catalogue", "overtimefiles" to "overtime", "timesheetfiles" to "timesheets")
        for ((provider, folder) in folders) {
            val file = File(File(context.cacheDir, folder).apply { mkdirs() }, "provider-test.txt").apply { writeText(provider) }
            try {
                val link = FileProvider.getUriForFile(context, "${context.packageName}.$provider", file)
                assertEquals(provider, context.contentResolver.openInputStream(link)!!.use { it.readBytes().decodeToString() })
            } finally {
                file.delete()
            }
        }
    }

    /** Also for a provider added later. */
    @Test fun everyFileProviderNamesItsFoldersInTheManifest() {
        val app = context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_PROVIDERS or PackageManager.GET_META_DATA)
        val ours = app.providers!!.filter { FileProvider::class.java.isAssignableFrom(Class.forName(it.name)) }
        assertTrue("found ${ours.map { it.name }}", ours.size >= 4)
        for (provider in ours) {
            assertTrue(provider.name, provider.metaData?.containsKey("android.support.FILE_PROVIDER_PATHS") == true)
        }
    }
}
