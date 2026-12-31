package app.talkslate.tts.model

import app.talkslate.tts.net.HttpLimits
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** A file to fetch. Its checksum is Hugging Face's own: SHA-256 for large files, git's SHA-1 for small ones. */
data class RemoteFile(
    val url: String,
    val name: String,
    val size: Long = 0,
    val sha256: String? = null,
    val gitSha1: String? = null,
)

/** The server answered, but not with the file. */
class HttpStatusException(val code: Int) : IOException("HTTP $code")

/**
 * Fetches files over https into a folder. A download that breaks off goes on
 * where it stopped, and a file gets its name only once its checksum is right.
 */
@Singleton
class Downloader internal constructor(private val open: (String) -> HttpURLConnection) {

    @Inject constructor() : this({ URL(it).openConnection() as HttpURLConnection })

    /** Fetch what isn't in [into] yet, or is there from another version; [progress] counts bytes over all [files]. */
    suspend fun fetch(files: List<RemoteFile>, into: File, progress: (done: Long, total: Long) -> Unit = { _, _ -> }) =
        withContext(Dispatchers.IO) {
            into.mkdirs()
            val total = files.sumOf { it.size }
            var before = 0L
            for (f in files) {
                val target = File(into, f.name)
                if (!target.isFile || !matches(target, f)) retrying { one(f, target) { progress(before + it, maxOf(total, before + it)) } }
                before += target.length()
                progress(before, maxOf(total, before))
            }
        }

    suspend fun text(url: String): String = withContext(Dispatchers.IO) {
        connected(url, 0) { c -> HttpLimits.readCapped(c.inputStream, MAX_TEXT).decodeToString() }
    }

    private suspend fun retrying(block: suspend () -> Unit) {
        for (attempt in 1..TRIES) {
            try {
                return block()
            } catch (e: IOException) {
                if (attempt == TRIES || (e is HttpStatusException && e.code < 500)) throw e
                delay(RETRY_MS * attempt)
            }
        }
    }

    private suspend fun one(f: RemoteFile, target: File, progress: (Long) -> Unit) {
        val part = File(target.path + ".part")
        if (f.size > 0 && part.length() > f.size) part.delete()
        if (f.size <= 0 || part.length() < f.size) {
            val from = part.length()
            connected(f.url, from) { c ->
                val resumed = from > 0 && c.responseCode == HttpURLConnection.HTTP_PARTIAL
                var done = if (resumed) from else 0L
                FileOutputStream(part, resumed).use { out ->
                    val buf = ByteArray(1 shl 16)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val n = c.inputStream.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        done += n
                        if (done > MAX_FILE || (f.size > 0 && done > f.size)) throw IOException("${f.name} is too large")
                        progress(done)
                    }
                    out.fd.sync()
                }
            }
        }
        if (f.size > 0 && part.length() != f.size) throw IOException("${f.name} broke off")
        if (!matches(part, f)) {
            part.delete()
            throw IOException("${f.name} arrived damaged")
        }
        Files.move(part.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
    }

    private suspend fun <T> connected(url: String, from: Long, use: suspend (HttpURLConnection) -> T): T {
        require(url.startsWith("https://")) { "not an https link" }
        val c = open(url)
        try {
            c.connectTimeout = TIMEOUT_MS
            c.readTimeout = TIMEOUT_MS
            c.setRequestProperty("User-Agent", HttpLimits.USER_AGENT)
            c.setRequestProperty("Accept-Encoding", "identity")
            if (from > 0) c.setRequestProperty("Range", "bytes=$from-")
            if (c.responseCode !in 200..299) throw HttpStatusException(c.responseCode)
            return use(c)
        } finally {
            c.disconnect()
        }
    }

    companion object {
        private const val TRIES = 4
        private const val RETRY_MS = 1_000L
        private const val TIMEOUT_MS = 30_000
        private const val MAX_TEXT = 4 shl 20
        private const val MAX_FILE = 2_000_000_000L

        internal fun matches(file: File, f: RemoteFile): Boolean {
            val (digest, wanted) = when {
                f.sha256 != null -> MessageDigest.getInstance("SHA-256") to f.sha256
                f.gitSha1 != null ->
                    MessageDigest.getInstance("SHA-1").apply { update("blob ${file.length()}\u0000".toByteArray()) } to f.gitSha1
                else -> return true
            }
            file.inputStream().use { input ->
                val buf = ByteArray(1 shl 16)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    digest.update(buf, 0, n)
                }
            }
            return digest.digest().joinToString("") { "%02x".format(it) } == wanted
        }
    }
}
