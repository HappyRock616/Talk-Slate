package app.talkslate.tts.audio.watermark

import java.io.File
import java.security.MessageDigest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/** The generator in the APK is the pinned export (tools/watermark/SHA256SUMS): a changed file must change both. */
class WatermarkAssetTest {

    @Test
    fun `shipped generator matches its recorded SHA-256`() {
        val asset = File("src/main/assets/${Watermark.ASSET}")
        val sha = MessageDigest.getInstance("SHA-256").digest(asset.readBytes()).joinToString("") { "%02x".format(it) }
        val recorded = File("../tools/watermark/SHA256SUMS").readLines()
            .first { it.endsWith("  ${asset.name}") }.substringBefore(' ')
        assertEquals(recorded, sha)
    }

    @Test
    fun `the mark is Talk Slate's own, never Marmalade's`() {
        val sha = MessageDigest.getInstance("SHA-256").digest(File("src/main/assets/${Watermark.ASSET}").readBytes())
            .joinToString("") { "%02x".format(it) }
        assertNotEquals("ca3eae4031bbbb422afeeec07bc20ef315bb8d12877e7ec6ad040bed65b96a66", sha)
    }
}
