package app.talkslate.tts.voice

import android.util.AtomicFile
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements

/** Android renames over a file that is there; a Windows PC running the tests doesn't by itself. */
@Implements(AtomicFile::class)
class RenamingAtomicFile {
    companion object {
        @Implementation
        @JvmStatic
        fun rename(source: File, target: File) {
            Files.move(source.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(shadows = [RenamingAtomicFile::class])
class VoiceLibraryTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private lateinit var library: VoiceLibrary

    private fun file() = File(tmp.root, "voices.json")

    /** As after a restart of the app. */
    private fun readAgain() = VoiceLibrary(file()).now

    @Before
    fun setUp() {
        library = VoiceLibrary(file())
    }

    @Test
    fun `it starts empty`() {
        assertEquals(Library(), library.now)
        assertNull(library.now.default)
        assertNull(library.now.own)
    }

    @Test
    fun `the first voice speaks for everyone until told otherwise`() {
        val alba = library.addSound("alba", "Alba")
        val eve = library.addSound("eve", "Eve")
        assertEquals(alba, library.now.default)
        assertEquals("the app follows the default", alba, library.now.own)

        library.setDefault(eve.id)
        assertEquals(eve, library.now.default)
        assertEquals(eve, library.now.own)

        library.setOwn(alba.id)
        assertEquals(alba, library.now.own)
        assertEquals(eve, library.now.default)
    }

    @Test
    fun `a sound that is there already isn't added twice`() {
        val alba = library.addSound("alba", "Alba")
        assertEquals(alba, library.addSound("alba", "Another"))
        assertEquals(listOf(alba), library.now.voices)
    }

    @Test
    fun `names taken already get a number, whatever their case`() {
        assertEquals("Alba", library.addSound("a", " Alba ").name)
        assertEquals("alba 2", library.addSound("b", "alba").name)
        assertEquals("Alba 3", library.addSound("c", "Alba 2").name)
        assertEquals("Voice 2", library.addSound("d", "  ").name)
        assertEquals("Voice", library.freeName("Voice"))
    }

    @Test
    fun `a copy comes right after its voice, with everything but the name and id`() {
        val alba = library.addSound("alba", "Alba")
        val eve = library.addSound("eve", "Eve")
        val quick = alba.copy(speed = 1.5f, pauseMs = 250, effectId = "deep")
        library.save(quick)
        val copy = library.duplicate(quick)
        assertNotEquals(alba.id, copy.id)
        assertEquals(quick.copy(id = copy.id, name = "Alba 2"), copy)
        assertEquals(listOf(quick, copy, eve), library.now.voices)
        assertEquals("the default stays", quick, library.now.default)
    }

    @Test
    fun `a name another voice has gets a number, its own stays`() {
        library.addSound("alba", "Alba")
        val other = library.addSound("caro", "Caro")
        library.save(other.copy(name = "alba"))
        assertEquals("alba 2", library.now.byId(other.id)?.name)
        library.save(other.copy(name = "Caro", speed = 1.5f))
        library.save(other.copy(name = "caro"))
        assertEquals("caro", library.now.byId(other.id)?.name)
    }

    @Test
    fun `an emptied name keeps the old one`() {
        val alba = library.addSound("alba", "Alba")
        library.save(alba.copy(name = "  "))
        assertEquals("Alba", library.now.byId(alba.id)?.name)
        library.save(alba.copy(name = " Books "))
        assertEquals("Books", library.now.byId(alba.id)?.name)
    }

    @Test
    fun `each app gets the voice set for it, under any of its names`() {
        library.addSound("alba", "Alba")
        val eve = library.addSound("eve", "Eve")
        library.setRoute("org.example.maps", "Maps", eve.id)
        assertEquals(eve, library.now.forApp(listOf("org.example.other", "org.example.maps")))
        assertNull(library.now.forApp(listOf("org.example.other")))
        assertNull(library.now.forApp(emptyList()))

        library.setRoute("org.example.maps", "Maps", library.now.voices.first().id)
        assertEquals("replaced, not added", 1, library.now.routes.size)
        library.removeRoute("org.example.maps")
        assertNull(library.now.forApp(listOf("org.example.maps")))
    }

    @Test
    fun `removing a voice hands its jobs to the default`() {
        val alba = library.addSound("alba", "Alba")
        val eve = library.addSound("eve", "Eve")
        library.setDefault(eve.id)
        library.setOwn(eve.id)
        library.setRoute("org.example.maps", "Maps", eve.id)
        library.setRoute("org.example.mail", "Mail", alba.id)

        library.remove(eve.id)
        assertEquals(alba, library.now.default)
        assertEquals(alba, library.now.own)
        assertEquals(listOf("org.example.mail"), library.now.routes.map { it.packageName })

        library.remove(alba.id)
        assertEquals(Library(), library.now)
        library.addSound("eve", "Eve")
        assertEquals("the next one is the default again", "Eve", library.now.default?.name)
    }

    @Test
    fun `everything survives a restart`() {
        val alba = library.addSound("alba", "Alba \"the 1st\" é")
        val eve = library.addSound("eve", "Eve")
        library.save(eve.copy(speed = 1.25f, pauseMs = 500, effectId = "cave"))
        library.setDefault(eve.id)
        library.setOwn(alba.id)
        library.setRoute("org.example.maps", "Maps", eve.id)
        assertEquals(library.now, readAgain())

        library.remove(alba.id)
        assertEquals(library.now, readAgain())
    }

    @Test
    fun `an unreadable file starts over, and can be written again`() {
        file().writeText("{\"voices\":[{")
        val again = VoiceLibrary(file())
        assertEquals(Library(), again.now)
        again.addSound("alba", "Alba")
        assertEquals(again.now, readAgain())
    }

    @Test
    fun `a stored speed no voice can have is brought into range`() {
        file().writeText("""{"voices":[{"id":"1","name":"Alba","sound":"alba","speed":9}],"default":"gone"}""")
        val lib = readAgain()
        assertEquals(VoiceLibrary.MAX_SPEED, lib.voices.single().speed, 0f)
        assertEquals("a default that is gone", lib.voices.single(), lib.default)
    }

    @Test
    fun `nothing is written when nothing changes`() {
        val alba = library.addSound("alba", "Alba")
        assertTrue(file().setLastModified(1_000_000))
        library.save(alba)
        library.setDefault(alba.id)
        library.removeRoute("org.example.none")
        assertEquals(1_000_000, file().lastModified())
        library.setOwn(alba.id)
        assertFalse(file().lastModified() == 1_000_000L)
    }
}
