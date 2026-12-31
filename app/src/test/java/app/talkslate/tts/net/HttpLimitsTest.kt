package app.talkslate.tts.net

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.IOException

class HttpLimitsTest {

    @Test
    fun `readCapped returns a body up to the cap and fails past it`() {
        val body = ByteArray(40_000) { it.toByte() }
        assertArrayEquals(body, HttpLimits.readCapped(ByteArrayInputStream(body), 40_000))
        try {
            HttpLimits.readCapped(ByteArrayInputStream(body), 39_999)
            fail("expected an IOException past the cap")
        } catch (expected: IOException) {
            assertTrue(expected.message.orEmpty().contains("39999"))
        }
    }
}
