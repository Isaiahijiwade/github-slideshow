package app.cleanguard

import java.net.URLDecoder

/**
 * Scores on-screen words. One mild word is never enough on its own: a news story that says "porn"
 * once, or a page about quitting it, stays readable. Several different explicit terms together,
 * or one unmistakable one, cross the line.
 */
class TextScorer(lines: Sequence<String>) {
    private val explicit = HashMap<String, Int>()
    private val calming = HashSet<String>()
    private val longest: Int

    init {
        for (raw in lines) {
            val line = raw.substringBefore('#').trim()
            if (line.isEmpty()) continue
            val weight = line.substringBefore(' ')
            val term = normalise(line.substringAfter(' ')).joinToString(" ")
            if (weight == "ok") calming += term else explicit[term] = weight.toInt()
        }
        longest = (explicit.keys + calming).maxOfOrNull { t -> t.count { it == ' ' } + 1 } ?: 1
    }

    fun score(texts: Iterable<String>, extra: Set<String> = emptySet()): Int {
        val found = HashSet<String>()
        var total = 0
        var calm = 0
        for (text in texts) {
            val words = normalise(text)
            for (i in words.indices) {
                val sb = StringBuilder()
                for (n in 0 until minOf(maxOf(longest, 5), words.size - i)) {
                    if (n > 0) sb.append(' ')
                    sb.append(words[i + n])
                    val term = sb.toString()
                    if (term in found) continue
                    val w = if (term in extra) CUSTOM else explicit[term]
                    if (w != null) { found += term; total += w }
                    else if (term in calming) { found += term; calm++ }
                }
            }
        }
        return total - minOf(calm * 4, 12)
    }

    /** A web address or a typed search is short and deliberate, so it needs less to count. */
    fun isExplicitQuery(q: String, extra: Set<String> = emptySet(), limit: Int = QUERY_LIMIT): Boolean {
        val plain = try { URLDecoder.decode(q, "UTF-8") } catch (e: IllegalArgumentException) { q }
        return score(listOf(plain), extra) >= limit
    }

    companion object {
        const val QUERY_LIMIT = 4
        /** Half-typed text may still turn into "porn addiction help", so one mild word has to pass. */
        const val TYPING_LIMIT = 6
        const val SCREEN_LIMIT = 10
        private const val CUSTOM = 100

        fun normalise(s: String): List<String> {
            val out = ArrayList<String>()
            val sb = StringBuilder()
            for (c in s) {
                if (c.isLetterOrDigit()) sb.append(c.lowercaseChar())
                else if (c == '\'' || c == '’') continue
                else if (sb.isNotEmpty()) { out += sb.toString(); sb.clear() }
            }
            if (sb.isNotEmpty()) out += sb.toString()
            return out
        }
    }
}
