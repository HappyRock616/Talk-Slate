package app.talkslate.tts.preprocessing

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * A table of texts with code in them and what is left to read, shared with a
 * command-line version of the same rules. Its "profile" rows run every rule;
 * its French row runs only the ones that don't write English words.
 *
 * `org.json` needs Robolectric (the plain-JVM stub returns empty objects).
 */
@RunWith(RobolectricTestRunner::class)
class CodeRuleParityTest {

    private val preprocessor = Preprocessor()

    private data class Row(val index: Int, val test: String, val run: String, val input: String, val want: String)

    private val rows: List<Row> by lazy {
        val stream = checkNotNull(javaClass.classLoader?.getResourceAsStream("preprocessing/code-rule.json")) {
            "missing test resource preprocessing/code-rule.json"
        }
        val cases = JSONObject(stream.use { it.readBytes().toString(Charsets.UTF_8) }).getJSONArray("cases")
        (0 until cases.length()).map { i ->
            val o = cases.getJSONObject(i)
            Row(i, o.getString("test"), o.getString("run"), o.getString("input"), o.getString("want"))
        }
    }

    private fun run(row: Row): String = when (row.run) {
        "profile" -> preprocessor.apply(row.input, CleanUp.ALL_RULES)
        "nonEnglish" -> preprocessor.apply(row.input, CleanUp.rules(setOf(CleanUp.Emoji)) + PreprocessingRules.CODE)
        else -> preprocessor.apply(row.input, row.run.split("+").toSet())
    }

    @Test
    fun `every row of the table gives its text`() {
        assertTrue("fixture table loaded", rows.size >= 90)
        val failures = rows.mapNotNull { row ->
            val got = run(row)
            if (got == row.want) null else "[${row.index}] ${row.test}\n  input: ${row.input}\n  want:  ${row.want}\n  got:   $got"
        }
        assertEquals("rows that differ:\n" + failures.joinToString("\n"), 0, failures.size)
    }
}
