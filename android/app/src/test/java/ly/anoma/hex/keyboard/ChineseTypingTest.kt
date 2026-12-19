package ly.anoma.hex.keyboard

import android.content.SharedPreferences
import android.text.InputType
import android.view.inputmethod.EditorInfo
import java.io.BufferedReader
import java.io.StringReader
import ly.anoma.hex.pinyin.PinyinDictionary
import ly.anoma.hex.speech.Spoken
import ly.anoma.hex.typing.KeyGrid
import ly.anoma.hex.typing.KeyPoint
import ly.anoma.hex.typing.Suggestion
import ly.anoma.hex.typing.TypingPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 中文 (全拼): letters compose pinyin in the editor, the strip lists candidates, Space or a tap commits without a
 * space, and anything else (a mark, Backspace, a picked word) settles the composition first. */
class ChineseTypingTest {
    private class MemoryPrefs : SharedPreferences {
        private val map = HashMap<String, Any?>()
        override fun getAll(): MutableMap<String, *> = HashMap(map)
        override fun getString(key: String?, defValue: String?): String? = map[key] as? String ?: defValue
        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? =
            (map[key] as? Set<String>)?.toMutableSet() ?: defValues
        override fun getInt(key: String?, defValue: Int): Int = map[key] as? Int ?: defValue
        override fun getLong(key: String?, defValue: Long): Long = map[key] as? Long ?: defValue
        override fun getFloat(key: String?, defValue: Float): Float = map[key] as? Float ?: defValue
        override fun getBoolean(key: String?, defValue: Boolean): Boolean = map[key] as? Boolean ?: defValue
        override fun contains(key: String?): Boolean = map.containsKey(key)
        override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
            private val edits = HashMap<String, Any?>()
            private val removals = HashSet<String>()
            private var clearAll = false
            override fun putString(key: String?, value: String?) = apply { if (key != null) edits[key] = value }
            override fun putStringSet(key: String?, values: MutableSet<String>?) = apply { if (key != null) edits[key] = values?.toSet() }
            override fun putInt(key: String?, value: Int) = apply { if (key != null) edits[key] = value }
            override fun putLong(key: String?, value: Long) = apply { if (key != null) edits[key] = value }
            override fun putFloat(key: String?, value: Float) = apply { if (key != null) edits[key] = value }
            override fun putBoolean(key: String?, value: Boolean) = apply { if (key != null) edits[key] = value }
            override fun remove(key: String?) = apply { if (key != null) removals += key }
            override fun clear() = apply { clearAll = true }
            override fun commit(): Boolean { apply(); return true }
            override fun apply() {
                if (clearAll) map.clear()
                removals.forEach(map::remove)
                map.putAll(edits)
            }
        }
        override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {}
        override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {}
    }

    private class Editor : KeyboardTextTarget {
        val text = StringBuilder()
        var cursor = 0
        var composingStart = -1
        var composingEnd = -1
        override val connected = true
        override fun before(length: Int) = text.substring(0, cursor).takeLast(length)
        override fun after(length: Int) = text.substring(cursor, minOf(text.length, cursor + length))
        override fun selected() = ""
        var autoCaps = false
        override fun capsMode(mask: Int) = if (autoCaps) mask else 0
        override fun commit(value: String): Boolean {
            val lo = if (composingStart >= 0) composingStart else cursor
            val hi = if (composingStart >= 0) composingEnd else cursor
            text.replace(lo, hi, value)
            cursor = lo + value.length
            composingStart = -1; composingEnd = -1
            return true
        }
        override fun compose(value: String): Boolean {
            val lo = if (composingStart >= 0) composingStart else cursor
            val hi = if (composingStart >= 0) composingEnd else cursor
            text.replace(lo, hi, value)
            composingStart = lo; composingEnd = lo + value.length; cursor = composingEnd
            return true
        }
        override fun finishComposing() { composingStart = -1; composingEnd = -1 }
        /** Some editors (Compose's text field among them) treat the composing region as separate: a delete
         * before the cursor removes text before the composition, not its last letter. */
        var deletesBeforeComposingRegion = false
        override fun deleteBefore(length: Int): Boolean {
            if (deletesBeforeComposingRegion && composingStart >= 0) {
                val hi = composingStart
                val lo = (hi - length).coerceAtLeast(0)
                if (lo < hi) {
                    text.delete(lo, hi)
                    composingStart -= hi - lo; composingEnd -= hi - lo; cursor -= hi - lo
                }
                return true
            }
            val lo = (cursor - length).coerceAtLeast(0)
            text.delete(lo, cursor); cursor = lo
            if (composingStart >= lo) { composingStart = -1; composingEnd = -1 } else composingEnd = minOf(composingEnd, lo)
            return true
        }
        override fun deleteCodePointsBefore(count: Int): Boolean {
            if (deletesBeforeComposingRegion && composingStart >= 0) {
                var idx = composingStart
                repeat(count) { if (idx > 0) idx = Character.offsetByCodePoints(text, idx, -1) }
                val removed = composingStart - idx
                text.delete(idx, composingStart)
                composingStart -= removed; composingEnd -= removed; cursor -= removed
                return true
            }
            var idx = cursor
            repeat(count) { if (idx > 0) idx = Character.offsetByCodePoints(text, idx, -1) }
            text.delete(idx, cursor); cursor = idx
            if (composingStart >= idx) { composingStart = -1; composingEnd = -1 } else composingEnd = minOf(composingEnd, idx)
            return true
        }
        override fun beginBatch() {}
        override fun endBatch() {}
        override fun setSelection(start: Int, end: Int): Boolean { cursor = end; return true }
        override fun performEditorAction(id: Int) = true
        override fun defaultEditorAction() = true
        override fun sendKey(code: Int) {}
    }

    private class Surface : KeyboardSurface {
        var pinyin: List<String> = emptyList()
        var page: KeyboardPage? = null
        override fun showPage(page: KeyboardPage) { this.page = page }
        override fun shown(slots: List<Suggestion?>) {}
        // As StripView does: any other strip (a commit, a cleared row) ends the candidate row.
        override fun suggestions(slots: List<Suggestion>) { pinyin = emptyList() }
        override fun pinyin(candidates: List<String>) { pinyin = candidates }
        override fun undoDictation(shown: Boolean) {}
    }

    private class Harness(private val inputType: Int = InputType.TYPE_CLASS_TEXT) {
        val editor = Editor()
        val surface = Surface()
        private val dictionary = PinyinDictionary.load(BufferedReader(StringReader(listOf(
            "# test dictionary",
            "hao\t好\t400", "jie\t界\t200", "ni\t你\t500", "ni\t尼\t100", "nihao\t你好\t700",
            "shi\t是\t900", "shi\t世\t300", "shijie\t世界\t800", "wo\t我\t600", "zhongguo\t中国\t300",
        ).joinToString("\n"))))
        val engine = KeyboardEngine(
            target = editor,
            feedback = TypingPreferences(MemoryPrefs()),
            layoutLanguage = { Spoken.Chinese },
            typingLanguage = { null },
            loadDecoder = { error("中文 has no typing model") },
            clock = { 1_000L },
            main = null,
            pinyinDictionary = { dictionary },
        ).also {
            it.surface = surface
            it.startInput(EditorInfo().apply {
                inputType = this@Harness.inputType
                initialSelStart = 0; initialSelEnd = 0
            })
            it.configureTyping()
        }

        fun type(letters: String) { for (c in letters) engine.letter(c.toString(), 0.0, 0.0, grid) }
    }

    private companion object {
        val grid = KeyGrid(buildMap {
            for ((row, letters) in listOf("qwertyuiop", "asdfghjkl", "zxcvbnm").withIndex())
                for ((i, c) in letters.withIndex()) put(c, KeyPoint(201 + (i - (letters.length - 1) / 2.0) * 39.5, 66.5 + 56 * row))
        }, 39.5, 56.0)
    }

    @Test fun lettersComposePinyinAndSpaceCommitsTheFirstCandidate() {
        val h = Harness()
        h.type("nihao")
        assertEquals("nihao", h.editor.text.toString())
        assertEquals(0, h.editor.composingStart)
        assertEquals(listOf("你好", "你", "尼", "nihao"), h.surface.pinyin)
        h.engine.space()
        assertEquals("你好", h.editor.text.toString())
        assertEquals(-1, h.editor.composingStart)
        assertTrue(h.surface.pinyin.isEmpty())
        // Not a word field for the English model: no suggestion slots were filled while composing.
        assertEquals("你好", h.editor.text.toString())
    }

    @Test fun aPickKeepsTheLettersItDidNotUseComposed() {
        val h = Harness()
        h.type("nihaowo")
        val index = h.surface.pinyin.indexOf("你好")
        assertTrue(index >= 0)
        h.engine.pickPinyin(index)
        assertEquals("你好wo", h.editor.text.toString())
        assertEquals(2, h.editor.composingStart)
        assertEquals(listOf("我", "wo"), h.surface.pinyin)
        h.engine.space()
        assertEquals("你好我", h.editor.text.toString())
        assertTrue(h.surface.pinyin.isEmpty())
    }

    @Test fun backspaceShortensTheCompositionThenDeletesIt() {
        val h = Harness()
        h.type("nihao")
        h.engine.delete()
        assertEquals("niha", h.editor.text.toString())
        assertTrue("niha" in h.surface.pinyin)
        repeat(4) { h.engine.delete() }
        assertEquals("", h.editor.text.toString())
        assertEquals(-1, h.editor.composingStart)
        assertTrue(h.surface.pinyin.isEmpty())
    }

    @Test fun backspaceTakesThePinyinFirstEvenWhenTheEditorDeletesBeforeTheComposition() {
        val h = Harness()
        h.editor.deletesBeforeComposingRegion = true
        h.type("shijie")
        h.engine.pickPinyin(h.surface.pinyin.indexOf("世界"))
        assertEquals("世界", h.editor.text.toString())
        h.type("nihao")
        assertEquals("世界nihao", h.editor.text.toString())
        assertEquals(2, h.editor.composingStart)
        // 删除只缩短拼音，先不动已上屏的“界”“世”
        h.engine.delete()
        assertEquals("世界niha", h.editor.text.toString())
        assertEquals(2, h.editor.composingStart)
        assertTrue("niha" in h.surface.pinyin)
        repeat(3) { h.engine.delete() }
        assertEquals("世界n", h.editor.text.toString())
        assertEquals(2, h.editor.composingStart)
        // 最后一个拼音字母删掉后组合区清空，但“世界”还在
        h.engine.delete()
        assertEquals("世界", h.editor.text.toString())
        assertEquals(-1, h.editor.composingStart)
        assertTrue(h.surface.pinyin.isEmpty())
        // 拼音删完后再按删除才删已上屏的字
        h.engine.delete()
        assertEquals("世", h.editor.text.toString())
    }

    @Test fun aMarkCommitsTheWordFirst() {
        val h = Harness()
        h.type("nihao")
        h.engine.type("，")
        assertEquals("你好，", h.editor.text.toString())
        assertEquals(-1, h.editor.composingStart)
    }

    @Test fun theFieldsOwnCapitalisationDoesNotMakeTheFirstLetterATypedCapital() {
        val sentence = Harness(inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES)
        sentence.editor.autoCaps = true
        sentence.type("nihao")
        assertEquals("nihao", sentence.editor.text.toString())
        assertEquals(0, sentence.editor.composingStart)
        assertEquals(listOf("你好", "你", "尼", "nihao"), sentence.surface.pinyin)
        sentence.engine.space()
        assertEquals("你好", sentence.editor.text.toString())
    }

    @Test fun shiftTypesLatinLettersInsteadOfPinyin() {
        val h = Harness()
        h.engine.shiftDown()
        h.engine.letter("H", 0.0, 0.0, grid)
        h.engine.shiftUp()
        h.type("i")
        assertEquals("H", h.editor.text.toString().substring(0, 1))
        // The plain letter after the capital joins the pinyin composition, leaving the H as text.
        assertEquals("Hi", h.editor.text.toString())
        assertEquals(1, h.editor.composingStart)
    }

    @Test fun physicalKeyboardComposesPinyinAndBackspaceEditsIt() {
        val h = Harness()
        assertTrue(h.engine.hardwarePinyin)
        assertTrue(h.engine.hardwarePinyinLetter("n"))
        assertTrue(h.engine.hardwarePinyinLetter("i"))
        assertEquals("ni", h.editor.text.toString())
        assertEquals(0, h.editor.composingStart)
        assertEquals(listOf("你", "尼", "你好", "ni"), h.surface.pinyin)
        assertTrue(h.engine.hardwareBackspace())
        assertEquals("n", h.editor.text.toString())
        h.engine.hardwarePinyinLetter("i"); h.engine.hardwarePinyinLetter("h")
        h.engine.hardwarePinyinLetter("a"); h.engine.hardwarePinyinLetter("o")
        h.engine.hardwareFinish()
        assertEquals("你好", h.editor.text.toString())
        assertEquals(-1, h.editor.composingStart)
    }

    @Test fun chineseEnglishToggleTypesEnglishOnChinaKeysAndShiftUppercases() {
        val h = Harness()
        assertEquals(false, h.surface.page?.englishMode)
        assertEquals("，", h.surface.page?.commaText)
        h.engine.toggleChineseEnglish()
        assertEquals(true, h.surface.page?.englishMode)
        assertEquals(false, h.surface.page?.chinese)
        assertEquals(",", h.surface.page?.commaText)
        assertEquals(".", h.surface.page?.periodText)
        h.type("abc")
        assertEquals("abc", h.editor.text.toString())
        assertTrue(h.surface.pinyin.isEmpty())
        h.engine.shiftDown()
        assertTrue(h.engine.uppercase)
        h.engine.letter("A", 0.0, 0.0, grid)
        h.engine.shiftUp()
        assertEquals("abcA", h.editor.text.toString())
        h.type("d")
        assertEquals("abcAd", h.editor.text.toString())
        // Back to pinyin: the next letter composes instead of typing.
        h.engine.toggleChineseEnglish()
        assertEquals(false, h.surface.page?.englishMode)
        assertEquals("，", h.surface.page?.commaText)
        h.type("ni")
        assertEquals("abcAdni", h.editor.text.toString())
        assertEquals(5, h.editor.composingStart)
        assertEquals(listOf("你", "尼", "你好", "ni"), h.surface.pinyin)
    }
}
