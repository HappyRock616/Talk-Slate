package app.talkslate.tts.service

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Test

/** Which Keep ready setting starts the service, and which loads the model. */
class KeepaliveCoordinatorTest {

    private val refreshed = ArrayList<KeepaliveMode>()
    private var warmed = 0

    /** Runs each launch inline, so its effects show at once. */
    private fun coordinator(
        installed: Boolean = true,
        refresh: (KeepaliveMode) -> Unit = { refreshed += it },
        mode: () -> KeepaliveMode,
    ) = KeepaliveCoordinator(
        keepaliveMode = { mode() },
        refresh = refresh,
        warm = { warmed++ },
        installed = { installed },
        scope = CoroutineScope(Dispatchers.Unconfined),
    )

    @Test
    fun `speech refreshes the service in every mode and loads the model only for Always`() {
        for (mode in KeepaliveMode.entries) {
            refreshed.clear()
            warmed = 0
            coordinator { mode }.onSynthCompleted()
            assertEquals(listOf(mode), refreshed)
            assertEquals("$mode", if (mode == KeepaliveMode.Persistent) 1 else 0, warmed)
        }
    }

    @Test
    fun `without a model nothing is loaded`() {
        coordinator(installed = false) { KeepaliveMode.Persistent }.onSynthCompleted()
        assertEquals(listOf(KeepaliveMode.Persistent), refreshed)
        assertEquals(0, warmed)
    }

    @Test
    fun `a changed setting is read anew`() {
        var mode = KeepaliveMode.Smart
        val coordinator = coordinator { mode }
        coordinator.onSynthCompleted()
        mode = KeepaliveMode.Off
        coordinator.onSynthCompleted()
        assertEquals(listOf(KeepaliveMode.Smart, KeepaliveMode.Off), refreshed)
    }

    @Test
    fun `only Always comes back when the app starts`() {
        coordinator { KeepaliveMode.Off }.onProcessStart()
        coordinator { KeepaliveMode.Smart }.onProcessStart()
        assertEquals(emptyList<KeepaliveMode>(), refreshed)
        assertEquals(0, warmed)

        coordinator { KeepaliveMode.Persistent }.onProcessStart()
        assertEquals(listOf(KeepaliveMode.Persistent), refreshed)
        assertEquals(1, warmed)
    }

    @Test
    fun `Always doesn't come back without a model`() {
        coordinator(installed = false) { KeepaliveMode.Persistent }.onProcessStart()
        assertEquals(emptyList<KeepaliveMode>(), refreshed)
        assertEquals(0, warmed)
    }

    /** Android refuses a service started from the background. */
    @Test
    fun `a refused service doesn't take the app down, and the next try goes through`() {
        var refuse = true
        val coordinator = coordinator(refresh = { if (refuse) error("refused") else refreshed += it }) { KeepaliveMode.Smart }
        coordinator.onSynthCompleted()
        refuse = false
        coordinator.onSynthCompleted()
        assertEquals(listOf(KeepaliveMode.Smart), refreshed)
    }
}
