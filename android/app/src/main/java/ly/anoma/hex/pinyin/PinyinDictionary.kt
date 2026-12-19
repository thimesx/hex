package ly.anoma.hex.pinyin

import android.content.res.AssetManager
import java.io.BufferedReader
import java.io.InputStream
import java.io.InputStreamReader

/** One strip candidate: the text a pick commits, and how many letters of the typed pinyin it consumes
 * (every candidate matches the start of the typed letters, leaving the rest for the next word). */
internal data class PinyinCandidate(val text: String, val consumed: Int)

/** Offline pinyin dictionary built by scripts/build-pinyin-dict.py: `pinyin<TAB>text<TAB>frequency` lines,
 * sorted by pinyin. Lookups binary-search the sorted keys, so a keystroke never scans the whole list. */
internal class PinyinDictionary private constructor(
    private val keys: Array<String>,
    private val items: Array<Array<Item>>,
) {
    internal class Item(val text: String, val freq: Int)

    /** Candidates for the typed pinyin, best first: exact full matches, then longer words starting with it
     * (consuming all typed letters), then words whose pinyin is a prefix of what was typed (consuming their
     * own letters), and finally the raw letters themselves. [limit] caps the strip. */
    fun lookup(typed: String, limit: Int = LIMIT): List<PinyinCandidate> {
        if (typed.isEmpty()) return emptyList()
        val out = ArrayList<PinyinCandidate>(limit)
        val seen = HashSet<String>()
        // One slot is kept for the raw letters, so an unknown spelling can always be committed as typed.
        val words = (limit - 1).coerceAtLeast(1)
        fun add(text: String, consumed: Int): Boolean {
            if (!seen.add(text)) return false
            out.add(PinyinCandidate(text, consumed))
            return true
        }
        fun addAt(index: Int, consumed: Int, cap: Int) {
            var added = 0
            for (item in items[index]) {
                if (added >= cap || out.size >= words) return
                if (add(item.text, consumed)) added++
            }
        }
        // Exact matches: single characters and words whose whole pinyin was typed.
        val exact = indexOf(typed)
        if (exact >= 0) addAt(exact, typed.length, EXACT_CAP)
        // Longer words whose pinyin starts with the typed letters.
        if (out.size < words) {
            val longer = ArrayList<Item>()
            var i = lowerBound(typed)
            while (i < keys.size && keys[i].startsWith(typed)) {
                if (keys[i] != typed) for (item in items[i]) if (item.text !in seen) longer.add(item)
                i++
            }
            longer.sortByDescending { it.freq }
            for (item in longer) {
                if (out.size >= words) break
                add(item.text, typed.length)
            }
        }
        // Words whose pinyin is a prefix of what was typed ("nihao" offers 你好, then 你).
        if (out.size < words) {
            for (len in typed.length - 1 downTo 1) {
                val index = indexOf(typed.substring(0, len))
                if (index >= 0) addAt(index, len, PREFIX_CAP)
                if (out.size >= words) break
            }
        }
        add(typed, typed.length)
        return out
    }

    private fun lowerBound(key: String): Int {
        var lo = 0; var hi = keys.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (keys[mid] < key) lo = mid + 1 else hi = mid
        }
        return lo
    }

    private fun indexOf(key: String): Int {
        val i = lowerBound(key)
        return if (i < keys.size && keys[i] == key) i else -1
    }

    companion object {
        private const val PATH = "pinyin/dict.txt"
        private const val LIMIT = 60
        private const val EXACT_CAP = 20
        private const val PREFIX_CAP = 8

        @Volatile private var cached: PinyinDictionary? = null

        /** The bundled dictionary, read once per process; an unreadable asset leaves an empty one. */
        fun shared(assets: AssetManager): PinyinDictionary = cached ?: synchronized(this) {
            cached ?: runCatching { assets.open(PATH).use(::load) }.getOrNull()?.also { cached = it } ?: EMPTY
        }

        fun load(input: InputStream): PinyinDictionary = load(BufferedReader(InputStreamReader(input, Charsets.UTF_8)))

        fun load(reader: BufferedReader): PinyinDictionary {
            val keys = ArrayList<String>()
            val groups = ArrayList<ArrayList<Item>>()
            reader.forEachLine { line ->
                if (line.isEmpty() || line[0] == '#') return@forEachLine
                val a = line.indexOf('\t')
                if (a <= 0) return@forEachLine
                val b = line.indexOf('\t', a + 1)
                if (b <= a + 1) return@forEachLine
                val key = line.substring(0, a)
                val text = line.substring(a + 1, b)
                val freq = line.substring(b + 1).toIntOrNull() ?: 0
                if (keys.lastOrNull() == key) groups.last().add(Item(text, freq))
                else { keys.add(key); groups.add(arrayListOf(Item(text, freq))) }
            }
            return PinyinDictionary(keys.toTypedArray(), groups.map { it.toTypedArray() }.toTypedArray())
        }

        val EMPTY = PinyinDictionary(emptyArray(), emptyArray())
    }
}

/** The letters composing a Chinese word: typed pinyin, ranked candidates, and the part left after a pick. */
internal class PinyinInput(
    private val dictionary: PinyinDictionary?,
    /** Background lookup (Rime) tried before the fallback dictionary; its callback runs on the main thread. */
    private val asyncLookup: ((String, (List<PinyinCandidate>?) -> Unit) -> Unit)? = null,
    /** Called on the main thread when an asynchronous lookup replaces the fallback candidates. */
    private val onAsync: ((PinyinInput) -> Unit)? = null,
    /** Synchronous richer lookup, used by tests and callers without a background worker. */
    private val lookup: ((String) -> List<PinyinCandidate>?)? = null,
) {
    var typed = ""
        private set
    var candidates: List<PinyinCandidate> = emptyList()
        private set
    val active get() = typed.isNotEmpty()

    fun letter(c: Char): Boolean {
        if (c !in 'a'..'z' || typed.length >= MAX_LETTERS) return false
        typed += c
        refresh()
        return true
    }

    fun backspace(): Boolean {
        if (typed.isEmpty()) return false
        typed = typed.dropLast(1)
        refresh()
        return true
    }

    /** Commits candidate [index]; the letters it did not consume stay composed. Null when out of range. */
    fun pick(index: Int): String? {
        val c = candidates.getOrNull(index) ?: return null
        typed = typed.substring(c.consumed.coerceIn(0, typed.length))
        refresh()
        return c.text
    }

    /** Commits the first candidate, or the raw letters when nothing matches (or [raw] is asked for). */
    fun takeDefault(raw: Boolean = false): String {
        val first = if (raw) null else candidates.firstOrNull()
        if (first != null) {
            typed = typed.substring(first.consumed.coerceIn(0, typed.length))
            refresh()
            return first.text
        }
        val letters = typed
        clear()
        return letters
    }

    fun clear() { typed = ""; candidates = emptyList() }

    private fun refresh() {
        if (typed.isEmpty()) { candidates = emptyList(); return }
        val query = typed
        val background = asyncLookup
        if (background != null) {
            // The bundled dictionary answers at once; Rime replaces it when its background lookup returns.
            candidates = dictionary?.lookup(query).orEmpty()
            background(query) { result ->
                if (typed == query) {
                    val looked = result?.takeIf { it.isNotEmpty() }
                    if (looked != null) {
                        candidates = looked
                        onAsync?.invoke(this@PinyinInput)
                    }
                }
            }
            return
        }
        candidates = lookup?.invoke(typed)?.takeIf { it.isNotEmpty() } ?: dictionary?.lookup(typed).orEmpty()
    }

    private companion object { const val MAX_LETTERS = 48 }
}
