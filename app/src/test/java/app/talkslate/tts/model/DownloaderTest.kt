package app.talkslate.tts.model

import app.talkslate.tts.net.HttpLimits
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DownloaderTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val body = ByteArray(100_000) { (it * 7).toByte() }

    private fun hex(algorithm: String, vararg parts: ByteArray) =
        MessageDigest.getInstance(algorithm).apply { parts.forEach(::update) }.digest().joinToString("") { "%02x".format(it) }

    private val file = RemoteFile("https://example.org/a.onnx", "a.onnx", body.size.toLong(), sha256 = hex("SHA-256", body))

    private fun FakeWeb.fetch(vararg files: RemoteFile, progress: (Long, Long) -> Unit = { _, _ -> }) =
        runBlocking { downloader.fetch(files.toList(), tmp.root, progress) }

    private fun saved(name: String = "a.onnx") = File(tmp.root, name)

    @Test
    fun `a file is fetched once, with the app's name and nothing about the phone`() {
        val web = FakeWeb { _, _ -> Answer(200, body) }
        val steps = ArrayList<Pair<Long, Long>>()
        web.fetch(file) { done, total -> steps += done to total }
        assertArrayEquals(body, saved().readBytes())
        assertEquals(100_000L to 100_000L, steps.last())
        assertEquals(steps.sortedBy { it.first }, steps)
        assertEquals(mapOf("User-Agent" to HttpLimits.USER_AGENT, "Accept-Encoding" to "identity"), web.headers.single())

        web.fetch(file)
        assertEquals("there already", 1, web.asked.size)
    }

    @Test
    fun `a file left from another version is fetched again`() {
        saved().writeBytes(ByteArray(100_000))
        val web = FakeWeb { _, _ -> Answer(200, body) }
        web.fetch(file)
        assertArrayEquals(body, saved().readBytes())
    }

    @Test
    fun `a download that broke off goes on where it stopped`() {
        val web = FakeWeb { _, from -> if (from == 0) Answer(200, body.copyOf(30_000)) else Answer(206, body.copyOfRange(from, body.size)) }
        web.fetch(file)
        assertEquals(listOf(0, 30_000), web.asked.map { it.second })
        assertArrayEquals(body, saved().readBytes())
    }

    @Test
    fun `a server that can't go on in the middle starts over`() {
        File(tmp.root, "a.onnx.part").writeBytes(body.copyOf(30_000))
        val web = FakeWeb { _, _ -> Answer(200, body) }
        web.fetch(file)
        assertEquals(listOf(30_000), web.asked.map { it.second })
        assertArrayEquals(body, saved().readBytes())
    }

    @Test
    fun `a damaged file is fetched again, and never gets its name`() {
        var tries = 0
        val web = FakeWeb { _, _ -> Answer(200, if (++tries == 1) ByteArray(body.size) else body) }
        web.fetch(file)
        assertArrayEquals(body, saved().readBytes())

        val bad = FakeWeb { _, _ -> Answer(200, ByteArray(body.size)) }
        assertThrows(IOException::class.java) { bad.fetch(file.copy(name = "b.onnx")) }
        assertFalse(saved("b.onnx").exists())
    }

    @Test
    fun `small files are checked with git's own checksum`() {
        val git = hex("SHA-1", "blob ${body.size}\u0000".toByteArray(), body)
        FakeWeb { _, _ -> Answer(200, body) }.fetch(file.copy(sha256 = null, gitSha1 = git))
        assertTrue(saved().isFile)
        assertFalse(Downloader.matches(saved(), file.copy(sha256 = null, gitSha1 = hex("SHA-1", body))))
    }

    @Test
    fun `a missing file is told at once`() {
        val web = FakeWeb { _, _ -> Answer(404) }
        val e = assertThrows(HttpStatusException::class.java) { web.fetch(file) }
        assertEquals(404, e.code)
        assertEquals(1, web.asked.size)
    }

    @Test
    fun `only https is used`() {
        val web = FakeWeb { _, _ -> Answer(200, body) }
        assertThrows(IllegalArgumentException::class.java) { web.fetch(file.copy(url = "http://example.org/a.onnx")) }
        assertTrue(web.asked.isEmpty())
    }
}
