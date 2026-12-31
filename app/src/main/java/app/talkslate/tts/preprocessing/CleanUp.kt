package app.talkslate.tts.preprocessing

/** The clean-up a user can switch off, each a group of [PreprocessingRules]. */
enum class CleanUp(internal vararg val rules: String) {
    Numbers("currency", "percentage", "ordinal", "time", "date", "year", "number"),
    Links("url", "email", "filename", PreprocessingRules.CODE),
    Symbols("abbreviation", "ampersand", "number_sign", "hashtag", "math"),

    /** On: emoji are skipped. Off: their names are read. */
    Emoji("emoji");

    companion object {
        /** Layout and punctuation: without these every voice stumbles, so there is no switch. */
        private val ALWAYS = setOf(
            "linebreaks", "markdown", "html", "heart", "separators", "parens", "repeated_punctuation", "terminal_punctuation",
        )

        /** The rules to run when [on] is switched on. */
        fun rules(on: Set<CleanUp>): Set<String> =
            ALWAYS + on.flatMap { it.rules.asList() } + if (Emoji in on) emptySet() else setOf(PreprocessingRules.EMOJI_NAMES)

        val ALL_RULES: Set<String> = rules(entries.toSet())
    }
}
