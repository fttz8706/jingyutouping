// Jingyu Cast · GPL-3.0
package io.github.jqssun.airplay.library

import android.icu.text.AlphabeticIndex
import android.icu.text.Transliterator
import android.os.Build
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.text.Normalizer
import java.util.Locale

/** One loaded directory. Build the index on the first non-empty query, off the UI thread. */
internal class MovieSearch(private val entries: List<Entry>) {
    private data class Row(val movie: Entry, val title: String, val initials: String)

    private val videos by lazy { entries.filter { it.isVideo } }
    private val lock = Mutex()
    private var index: List<Row>? = null

    private suspend fun buildIndex(): List<Row> {
        val context = currentCoroutineContext()
        val letters = mutableMapOf<Char, Char>()
        return videos.map { movie ->
            context.ensureActive()
            // The 4 in .mp4 must not match a search for episode 4.
            val title = normalize(movie.name.substringBeforeLast('.'))
            val initials = buildString {
                for (ch in title) when {
                    Character.isIdeographic(ch.code) -> append(letters.getOrPut(ch) { initial(ch) })
                    ch.isLetterOrDigit() -> append(ch)
                }
            }
            Row(movie, title, initials)
        }
    }

    // A later keystroke cancels the previous pass. Keep the ICU transform local to one pass at a time.
    suspend fun matches(query: String): List<Entry> = lock.withLock {
        val text = normalize(query).trim()
        if (text.isEmpty()) return@withLock videos
        val terms = text.split(WHITESPACE)
        val rows = index ?: buildIndex().also { index = it }
        val context = currentCoroutineContext()
        rows.mapNotNull { row ->
            context.ensureActive()
            row.movie.takeIf {
                terms.all { term ->
                    row.title.hasTerm(term) || (!DIGITS.matches(term) && row.initials.hasTerm(term))
                }
            }
        }
    }

    // Match complete number runs even within a mixed query (S01E02 must not find S01E20).
    private fun String.hasTerm(term: String): Boolean {
        var at = indexOf(term)
        while (at >= 0) {
            val end = at + term.length
            val left = term.first().isDigit() && at > 0 && this[at - 1].isDigit()
            val right = term.last().isDigit() && end < length && this[end].isDigit()
            if (!left && !right) return true
            at = indexOf(term, at + 1)
        }
        return false
    }

    private val simplify by lazy<((String) -> String)?> {
        if (Build.VERSION.SDK_INT >= 29) {
            try {
                Transliterator.getInstance("Hant-Hans")::transliterate
            } catch (_: IllegalArgumentException) {
                null // Some TV builds omit this ICU transform. Keep literal names and initials.
            }
        } else null
    }

    private fun normalize(value: String): String {
        val folded = Normalizer.normalize(value, Normalizer.Form.NFKC).lowercase(Locale.ROOT)
        val text = if (folded.any { Character.isIdeographic(it.code) }) simplify?.invoke(folded) ?: folded else folded
        return DIGITS.replace(text) { it.value.trimStart('0').ifEmpty { "0" } }
    }

    private companion object {
        val WHITESPACE = Regex("\\s+")
        val DIGITS = Regex("[0-9]+")
        val pinyin by lazy {
            AlphabeticIndex<Unit>(Locale.SIMPLIFIED_CHINESE).addLabels(Locale.ENGLISH).buildImmutableIndex()
        }

        fun initial(ch: Char): Char {
            val bucket = pinyin.getBucket(pinyin.getBucketIndex(ch.toString()))
            return bucket?.label?.singleOrNull()?.takeIf { it in 'A'..'Z' }?.lowercaseChar() ?: ch
        }
    }
}
