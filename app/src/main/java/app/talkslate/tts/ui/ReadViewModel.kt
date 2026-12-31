package app.talkslate.tts.ui

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.talkslate.tts.audio.TextChunker
import app.talkslate.tts.data.SettingsRepository
import app.talkslate.tts.preprocessing.CleanUp
import app.talkslate.tts.preprocessing.Preprocessor
import app.talkslate.tts.reader.ArticleBlock
import app.talkslate.tts.reader.ArticleExtractor
import app.talkslate.tts.reader.ArticleFetcher
import app.talkslate.tts.reader.ExtractionResult
import app.talkslate.tts.reader.FetchResult
import app.talkslate.tts.reader.ReaderParseDispatcher
import app.talkslate.tts.reader.ReadingController
import app.talkslate.tts.reader.ReadingSource
import app.talkslate.tts.reader.ReadingState
import app.talkslate.tts.reader.SharedUrlDetector
import app.talkslate.tts.voice.Library
import app.talkslate.tts.voice.Voice
import app.talkslate.tts.voice.VoiceLibrary
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** An article, ready to show. */
data class Article(val url: String, val paragraphs: List<ShownParagraph>)

enum class ReaderProblem { NoLink, Network, Refused, NotAPage, NoText, NotPublic }

data class ReaderUi(
    val article: Article? = null,
    /** The page being fetched. */
    val loading: String? = null,
    val problem: ReaderProblem? = null,
)

/** The Speak and Reader tabs: a text of the user's own, and a web page. Both are read by [ReadingController]. */
@HiltViewModel
class ReadViewModel @Inject constructor(
    private val saved: SavedStateHandle,
    private val reading: ReadingController,
    private val library: VoiceLibrary,
    private val settings: SettingsRepository,
    private val preprocessor: Preprocessor,
    private val fetcher: ArticleFetcher,
    private val extractor: ArticleExtractor,
    @ReaderParseDispatcher private val parsing: CoroutineDispatcher,
) : ViewModel() {

    val playing: StateFlow<ReadingState> = reading.state
    val voices: StateFlow<Library> = library.library
    val textSize: StateFlow<Int> =
        settings.readerTextSize.stateIn(viewModelScope, SharingStarted.Eagerly, SettingsRepository.DEFAULT_TEXT_SIZE)
    private val cleanUp = settings.cleanUp.stateIn(viewModelScope, SharingStarted.Eagerly, CleanUp.entries.toSet())

    fun useVoice(voice: Voice) = library.setOwn(voice.id)
    fun setTextSize(sp: Int) = viewModelScope.launch { settings.setReaderTextSize(sp) }

    /** For marking the sentence one hears. */
    fun sentences(paragraph: String): List<Sentence> {
        val rules = CleanUp.rules(cleanUp.value)
        return Sentences.of(paragraph) { preprocessor.prepare(it, rules).text }
    }

    // -- Speak ----------------------------------------------------------------------

    private val _text = MutableStateFlow(saved.get<String>(TEXT).orEmpty())
    val text: StateFlow<String> = _text.asStateFlow()

    private val _spoken = MutableStateFlow<Pair<String, List<ShownParagraph>>?>(null)

    /** The paragraphs being read, with the key they are read under. */
    val spoken: StateFlow<Pair<String, List<ShownParagraph>>?> = _spoken.asStateFlow()
    private var texts = 0

    fun setText(value: String) {
        _text.value = value
        // Android can't keep a book for the app between runs.
        saved[TEXT] = value.takeIf { it.length < 50_000 }
    }

    fun speak() {
        val paragraphs = paragraphsOf(_text.value)
        if (paragraphs.isEmpty()) return
        val key = "text ${texts++}"
        _spoken.value = key to paragraphs.map(::ShownParagraph)
        reading.open(ReadingSource.Speak, key, paragraphs, play = true)
    }

    fun toggle() = reading.toggle()
    fun stop() = reading.stop()
    fun playFrom(index: Int) = reading.playFrom(index)
    fun next() = reading.next()
    fun previous() = reading.previous()
    fun setSpeed(speed: Float) = reading.setSpeed(speed)

    // -- Reader ---------------------------------------------------------------------

    private val _reader = MutableStateFlow(ReaderUi())
    val reader: StateFlow<ReaderUi> = _reader.asStateFlow()
    private var fetching: Job? = null

    /** Fetch the page [link] leads to, and start reading it. */
    fun openLink(link: String) {
        val url = SharedUrlDetector.findUrl(link.trim().let { if ("://" in it || ' ' in it || '.' !in it) it else "https://$it" })
        if (url == null) {
            _reader.value = _reader.value.copy(problem = ReaderProblem.NoLink)
            return
        }
        if (_reader.value.article?.url == url) return playArticle()
        fetching?.cancel()
        _reader.value = ReaderUi(loading = url)
        fetching = viewModelScope.launch {
            val (article, problem) = load(url)
            _reader.value = ReaderUi(article, problem = problem)
            if (article != null) playArticle()
        }
    }

    fun closeArticle() {
        fetching?.cancel()
        if (reading.state.value.source == ReadingSource.Reader) reading.stop()
        _reader.value = ReaderUi()
    }

    fun playArticle() {
        val a = _reader.value.article ?: return
        reading.open(ReadingSource.Reader, a.url, a.paragraphs.map { it.text }, play = true)
    }

    fun toggleArticle() {
        if (reading.state.value.key == _reader.value.article?.url) reading.toggle() else playArticle()
    }

    fun readArticleFrom(index: Int) {
        val a = _reader.value.article ?: return
        reading.open(ReadingSource.Reader, a.url, a.paragraphs.map { it.text }, play = false)
        reading.playFrom(index)
    }

    private suspend fun load(url: String): Pair<Article?, ReaderProblem?> = when (val page = fetcher.fetch(url)) {
        is FetchResult.Success -> withContext(parsing) {
            when (val r = extractor.extract(page.bytes, page.finalUrl, page.contentType)) {
                is ExtractionResult.Success -> Article(url, shown(r)) to null
                ExtractionResult.ExtractionFailed -> null to ReaderProblem.NoText
            }
        }
        is FetchResult.HttpError -> null to ReaderProblem.Refused
        is FetchResult.NetworkError, FetchResult.TooManyRedirects -> null to ReaderProblem.Network
        is FetchResult.NotHtml, FetchResult.TooLarge -> null to ReaderProblem.NotAPage
        FetchResult.NotPublic -> null to ReaderProblem.NotPublic
    }

    private fun shown(r: ExtractionResult.Success): List<ShownParagraph> {
        val title = r.title?.trim().orEmpty()
        val body = r.blocks.map {
            ShownParagraph(
                it.text,
                when (it) {
                    is ArticleBlock.Heading -> ShownParagraph.Kind.Heading
                    is ArticleBlock.Quote -> ShownParagraph.Kind.Quote
                    is ArticleBlock.ListItem -> ShownParagraph.Kind.ListItem
                    is ArticleBlock.Paragraph -> ShownParagraph.Kind.Body
                },
            )
        }
        // Many pages repeat the title as their first heading.
        val rest = if (body.firstOrNull()?.text.equals(title, ignoreCase = true)) body.drop(1) else body
        return if (title.isEmpty()) body else listOf(ShownParagraph(title, ShownParagraph.Kind.Title)) + rest
    }

    companion object {
        private const val TEXT = "text"
        private const val MAX_PARAGRAPH = 2_000

        /** [text] in paragraphs, none too long to mark a place in. */
        internal fun paragraphsOf(text: String): List<String> =
            text.replace("\r\n", "\n").split(Regex("\\n\\s*\\n")).map { it.trim() }.filter { it.isNotEmpty() }
                .flatMap { p -> if (p.length <= MAX_PARAGRAPH) listOf(p) else TextChunker.splitToFit(p) { it.length <= MAX_PARAGRAPH } }
    }
}
