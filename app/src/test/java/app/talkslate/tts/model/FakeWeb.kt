package app.talkslate.tts.model

import java.io.ByteArrayInputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL

/** A web server's answer. */
class Answer(val code: Int, val body: ByteArray = ByteArray(0)) {
    constructor(body: String) : this(200, body.toByteArray())
}

/** Stands in for the network: [answer] gets each address with the byte it asks to go on from. */
class FakeWeb(private val answer: (url: String, from: Int) -> Answer) {

    /** Every address asked for, with where in the file. */
    val asked = ArrayList<Pair<String, Int>>()
    val headers = ArrayList<Map<String, String>>()

    val downloader = Downloader(::open)

    private fun open(url: String): HttpURLConnection = object : HttpURLConnection(URL(url)) {
        private val sent = HashMap<String, String>()
        private val answered by lazy {
            val from = sent["Range"]?.removePrefix("bytes=")?.removeSuffix("-")?.toInt() ?: 0
            asked += url to from
            headers += sent
            answer(url, from)
        }

        private val stream by lazy { ByteArrayInputStream(answered.body) }

        override fun setRequestProperty(key: String, value: String) {
            sent[key] = value
        }

        override fun getResponseCode(): Int = answered.code
        override fun getInputStream(): InputStream = stream
        override fun connect() = Unit
        override fun disconnect() = Unit
        override fun usingProxy(): Boolean = false
    }
}
