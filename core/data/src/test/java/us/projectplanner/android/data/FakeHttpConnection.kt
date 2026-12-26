package us.projectplanner.android.data

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL

/** The phone's HTTP client, faked: what was asked, and the answer or the failure it gives. No test calls the network. */
internal class FakeHttpConnection(url: URL, val status: Int = 200, val answer: String = "", val failure: IOException? = null) : HttpURLConnection(url) {
    val sent = ByteArrayOutputStream()
    val headers = mutableMapOf<String, String>()
    var closed = false

    /** The length the body is sent with, once: a body kept for a second try has none (-1). */
    val fixedLength get() = fixedContentLength

    override fun setRequestProperty(key: String, value: String) { headers[key] = value }
    override fun getOutputStream() = sent
    override fun getResponseCode(): Int = failure?.let { throw it } ?: status
    override fun getInputStream(): InputStream = ByteArrayInputStream(answer.toByteArray())
    override fun getErrorStream(): InputStream = getInputStream()
    override fun connect() = Unit
    override fun disconnect() { closed = true }
    override fun usingProxy() = false
}
