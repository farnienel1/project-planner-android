package us.projectplanner.android.walk

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.app.Instrumentation
import android.app.UiAutomation
import android.content.ContentValues
import android.graphics.Rect
import android.net.ConnectivityManager
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.provider.MediaStore
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo

/**
 * The phone around the app: the camera, the photo picker, the share sheet and the other pages that are another app's, seen
 * and touched as a person would (the words on the screen, then a finger where they are), and the phone's own switches:
 * aeroplane mode, its side, its Back. Through the test's [UiAutomation], so no library is added.
 */
internal class WalkPhone(private val instrumentation: Instrumentation) {
    /** One thing on the screen: its words, what it is called for a screen reader, its name in its app, where it is. */
    class Thing(val text: String, val says: String, val id: String, private val at: Rect, val works: Boolean) {
        val x get() = at.centerX()
        val y get() = at.centerY()
        fun isCalled(name: Regex) = listOf(text, says, id).any { it.isNotEmpty() && name.containsMatchIn(it) }
        override fun toString() = listOf(text, says, id.substringAfterLast('/')).filter { it.isNotBlank() }.distinct().joinToString(" | ") + if (works) "" else " (greyed out)"
    }

    private val app = instrumentation.targetContext
    private val automation: UiAutomation by lazy {
        instrumentation.uiAutomation.also { a ->
            a.serviceInfo = a.serviceInfo.apply { flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS or AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS }
        }
    }

    /** What the phone answers to one of `adb shell`'s commands. */
    fun shell(command: String): String =
        ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand(command)).use { it.readBytes().decodeToString() }

    private fun top(): AccessibilityNodeInfo? {
        if (Build.VERSION.SDK_INT >= 34) automation.clearCache()
        return automation.windows.filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }.maxByOrNull { it.layer }?.root ?: automation.rootInActiveWindow
    }

    /** The app whose page is on the screen; "" while one page makes way for the next. */
    fun appOnTop(): String = top()?.packageName?.toString().orEmpty()
    fun ourAppIsOnTop() = appOnTop() == app.packageName

    /** Everything to see on the page on top. */
    fun things(): List<Thing> {
        val all = mutableListOf<Thing>()
        fun look(node: AccessibilityNodeInfo?) {
            if (node == null || all.size > 800 || !node.isVisibleToUser) return
            val at = Rect().also(node::getBoundsInScreen)
            val thing = Thing(node.text?.toString().orEmpty(), node.contentDescription?.toString().orEmpty(), node.viewIdResourceName.orEmpty(), at, node.isEnabled)
            if (!at.isEmpty && (thing.text + thing.says + thing.id).isNotBlank()) all += thing
            for (i in 0 until node.childCount) look(node.getChild(i))
        }
        look(top())
        return all
    }

    fun touch(thing: Thing) {
        shell("input tap ${thing.x} ${thing.y}")
    }

    /** A finger up the middle of the screen: the page on top, or the sheet at its foot, shows what is further down. */
    fun swipeUp() {
        val screen = app.resources.displayMetrics
        shell("input swipe ${screen.widthPixels / 2} ${screen.heightPixels * 8 / 10} ${screen.widthPixels / 2} ${screen.heightPixels * 3 / 10} 400")
        Thread.sleep(1500)
    }

    fun back() {
        automation.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
        Thread.sleep(1000)
    }

    /** The phone on its side, or upright again. */
    fun turn(onItsSide: Boolean) {
        automation.setRotation(if (onItsSide) UiAutomation.ROTATION_FREEZE_90 else UiAutomation.ROTATION_FREEZE_0)
        Thread.sleep(2000)
    }

    fun isInAeroplaneMode() = shell("settings get global airplane_mode_on").trim() == "1"

    /** Turns aeroplane mode on or off, as the switch in the phone's settings does, and waits until the network has gone or come back. */
    fun aeroplaneMode(on: Boolean) {
        val said = shell("cmd connectivity airplane-mode ${if (on) "enable" else "disable"}").trim()
        val network = app.getSystemService(ConnectivityManager::class.java)
        val end = SystemClock.elapsedRealtime() + 60_000
        while ((network.activeNetwork == null) != on || isInAeroplaneMode() != on) {
            if (SystemClock.elapsedRealtime() > end) throw WalkRig.NotThere("Aeroplane mode ${if (on) "on" else "off"} did nothing to the network after 60 s: \"$said\", network ${network.activeNetwork}")
            Thread.sleep(500)
        }
    }

    /** An invented photo and PDF in the phone's own Pictures and Downloads, for the app to pick. */
    fun putFilesToPick() {
        put(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, PHOTO, "image/jpeg", WalkSeed.photo())
        put(MediaStore.Downloads.EXTERNAL_CONTENT_URI, DOCUMENT, "application/pdf", WalkSeed.pdf())
    }

    private fun put(where: Uri, name: String, type: String, bytes: ByteArray) {
        val files = app.contentResolver
        val there = files.query(where, arrayOf(MediaStore.MediaColumns._ID), "${MediaStore.MediaColumns.DISPLAY_NAME} = ?", arrayOf(name), null)?.use { it.count } ?: 0
        if (there > 0) return
        val file = checkNotNull(files.insert(where, ContentValues().apply { put(MediaStore.MediaColumns.DISPLAY_NAME, name); put(MediaStore.MediaColumns.MIME_TYPE, type) })) { "The phone would not keep $name" }
        checkNotNull(files.openOutputStream(file)).use { it.write(bytes) }
    }

    companion object {
        const val PHOTO = "walk-photo.jpg"
        const val DOCUMENT = "walk-document.pdf"
    }
}
