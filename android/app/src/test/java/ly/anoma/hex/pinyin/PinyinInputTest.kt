package ly.anoma.hex.pinyin

import java.io.BufferedReader
import java.io.StringReader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PinyinInputTest {
    private fun dictionary() = PinyinDictionary.load(BufferedReader(StringReader(listOf(
        "# test dictionary",
        "hao\t好\t400",
        "ni\t你\t500",
        "ni\t尼\t100",
        "nihao\t你好\t700",
        "shi\t是\t900",
        "wo\t我\t600",
        "zhongguo\t中国\t300",
    ).joinToString("\n"))))

    private fun input() = PinyinInput(dictionary())

    @Test fun exactMatchesComeFirstThenLongerWordsThenRaw() {
        val p = input()
        for (c in "nihao") assertTrue(p.letter(c))
        assertEquals(listOf("你好", "你", "尼", "nihao"), p.candidates.map { it.text })
        assertEquals(listOf(5, 2, 2, 5), p.candidates.map { it.consumed })
    }

    @Test fun longerWordsStartingWithTheTypedLettersAreOffered() {
        val p = input()
        for (c in "ni") p.letter(c)
        assertEquals(listOf("你", "尼", "你好", "ni"), p.candidates.map { it.text })
    }

    @Test fun pickingAWordKeepsTheUnusedLettersComposed() {
        val p = input()
        for (c in "nihaowo") p.letter(c)
        // Exact none: 你好 (consumes ni hao) then raw.
        val index = p.candidates.indexOfFirst { it.text == "你好" }
        assertEquals("你好", p.pick(index))
        assertEquals("wo", p.typed)
        assertEquals(listOf("我", "wo"), p.candidates.map { it.text })
        assertEquals("我", p.pick(0))
        assertFalse(p.active)
        assertEquals("", p.typed)
    }

    @Test fun backspaceShortensTheComposition() {
        val p = input()
        for (c in "nih") p.letter(c)
        assertTrue(p.backspace())
        assertEquals("ni", p.typed)
        assertTrue(p.backspace()); assertTrue(p.backspace())
        assertFalse(p.active)
        assertFalse(p.backspace())
    }

    @Test fun rawLettersCommitWhenNothingMatches() {
        val p = input()
        for (c in "zzz") assertTrue(p.letter(c))
        assertEquals(listOf("zzz"), p.candidates.map { it.text })
        assertEquals("zzz", p.takeDefault())
        assertFalse(p.active)
        assertEquals("", p.takeDefault())
    }

    @Test fun takingTheDefaultAdvancesThroughTheTypedLetters() {
        val p = input()
        for (c in "zhongguo") p.letter(c)
        assertEquals("中国", p.takeDefault())
        assertFalse(p.active)
    }

    @Test fun onlyLowercaseLettersAreAccepted() {
        val p = input()
        assertFalse(p.letter('1'))
        assertFalse(p.letter('你'))
        assertTrue(p.letter('a'))
    }

    @Test fun richerLookupTakesPrecedenceOverTheFallbackDictionary() {
        val p = PinyinInput(dictionary()) { typed ->
            if (typed == "ni") listOf(PinyinCandidate("呢", 2), PinyinCandidate("ni", 2)) else null
        }
        for (c in "ni") assertTrue(p.letter(c))
        assertEquals(listOf("呢", "ni"), p.candidates.map { it.text })
    }

    @Test fun backgroundLookupReplacesTheFallbackAndNotifiesOnce() {
        val callbacks = ArrayList<(List<PinyinCandidate>?) -> Unit>()
        var updates = 0
        val p = PinyinInput(dictionary(), asyncLookup = { _, done -> callbacks += done }, onAsync = { updates++ })
        for (c in "ni") assertTrue(p.letter(c))
        assertEquals(listOf("你", "尼", "你好", "ni"), p.candidates.map { it.text })
        callbacks.last()(listOf(PinyinCandidate("呢", 2), PinyinCandidate("ni", 2)))
        assertEquals(listOf("呢", "ni"), p.candidates.map { it.text })
        assertEquals(1, updates)
        // A stale answer for old letters is ignored.
        val stale = callbacks.last()
        p.backspace()
        val before = p.candidates.map { it.text }
        stale(listOf(PinyinCandidate("旧", 1)))
        assertEquals(before, p.candidates.map { it.text })
        assertEquals(1, updates)
    }

    @Test fun emptyOrMissingRicherLookupFallsBackToTheDictionary() {
        val p = PinyinInput(dictionary()) { emptyList() }
        for (c in "ni") assertTrue(p.letter(c))
        assertEquals(listOf("你", "尼", "你好", "ni"), p.candidates.map { it.text })

        var asked = ""
        val q = PinyinInput(dictionary()) { typed -> asked = typed; null }
        for (c in "hao") assertTrue(q.letter(c))
        assertEquals("hao", asked)
        assertEquals(listOf("好", "hao"), q.candidates.map { it.text })
    }
}
