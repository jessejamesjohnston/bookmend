package com.merrimentlabs.bookmend.update

import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL

/** A stand-in for GitHub's releases API: counts every connection, and answers [code] with [body], or fails. */
class FakeGitHub(var code: Int = 200, var body: String = """{"tag_name":"v0.1.0"}""", var offline: Boolean = false) {
    /** When set, the answer's body comes from here instead of [body]. */
    var stream: (() -> InputStream)? = null
    val asked = mutableListOf<String>()
    val headers = mutableListOf<Map<String, String>>()

    val checker get() = UpdateChecker { url -> asked += url; Connection(url) }

    /** A checker that gives up on the whole check after [totalMillis]. */
    fun checker(totalMillis: Long) = UpdateChecker(totalMillis = totalMillis) { url -> asked += url; Connection(url) }

    inner class Connection(url: String) : HttpURLConnection(URL(url)) {
        private val sent = mutableMapOf<String, String>()
        override fun setRequestProperty(key: String, value: String) { sent[key] = value }
        override fun connect() { if (offline) throw IOException("offline") }
        override fun getResponseCode(): Int { connect(); headers += sent.toMap(); return code }
        override fun getInputStream(): InputStream = stream?.invoke() ?: ByteArrayInputStream(body.toByteArray())
        override fun disconnect() {}
        override fun usingProxy() = false
    }
}
