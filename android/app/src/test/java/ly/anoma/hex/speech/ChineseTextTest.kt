package ly.anoma.hex.speech

import ly.anoma.hex.keyboard.insertion
import ly.anoma.hex.keyboard.isWide
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChineseTextTest {
    private fun options(style: Style, clean: Boolean = true, endWithPeriod: Boolean = true) = SpeechOptions(
        style = style, spoken = DictationLanguage.Chinese, clean = clean, translate = false, endWithPeriod = endWithPeriod)

    @Test fun chineseJoinsSpacesAndUsesFullWidthMarks() {
        assertEquals("你好，世界。今天天气不错。",
            SpokenText.format("你好 , 世界 . 今天 天气 不错 .", options(Style.Polished)))
        // Spaces Whisper puts between Chinese characters go; spaces between Latin words stay.
        assertEquals("你好 world 世界。", SpokenText.format("你 好 world 世 界 .", options(Style.Polished)))
        assertEquals("你好吗？", SpokenText.format("你好吗?", options(Style.Polished)))
    }

    @Test fun chineseAddsAFullStopAtTheLinesEnd() {
        assertEquals("你好。", SpokenText.format("你好", options(Style.Polished)))
        assertEquals("你好", SpokenText.format("你好", options(Style.Polished, endWithPeriod = false)))
    }

    @Test fun verbatimKeepsWhatWhisperWrote() {
        assertEquals("你好 世界.", SpokenText.format("你好 世界.", options(Style.Verbatim)))
    }

    @Test fun chineseCleanupPunctuationAndLists() {
        assertTrue(SpokenCleanup.supports("zh"))
        assertTrue(SpokenCleanup.supports("zh-CN"))
        assertEquals("我觉得不错。", SpokenCleanup.clean("嗯，我觉得不错。", "zh"))
        assertEquals("那个我觉得好。", SpokenCleanup.clean("那个那个我觉得好。", "zh"))
        assertEquals("你好，世界。", SpokenPunctuation.format("你好逗号世界句号", "zh"))
        assertEquals("1. 苹果。\n2. 香蕉。", SpokenLists.format("第一，苹果。第二，香蕉。", "zh"))
        assertEquals("1. 苹果。\n2. 香蕉。", SpokenLists.format("首先，苹果。最后，香蕉。", "zh"))
        assertEquals("你好，世界。", SpokenText.format("你好逗号世界句号", SpeechOptions(
            style = Style.Polished, spoken = DictationLanguage.Chinese, clean = true, translate = false, spokenPunctuation = true)))
        assertEquals("1. 苹果。\n2. 香蕉。", SpokenText.format("第一，苹果。第二，香蕉。", SpeechOptions(
            style = Style.Polished, spoken = DictationLanguage.Chinese, clean = true, translate = false, formatLists = true)))
    }

    @Test fun chineseLanguageIsSelectableForKeyboardAndDictation() {
        assertEquals(Spoken.Chinese, Spoken.matching("zh"))
        assertEquals(DictationLanguage.Chinese, DictationLanguage.matching("zh"))
        assertTrue(Spoken.Chinese in Spoken.available())
        assertEquals(DictationLanguage.Chinese, DictationLanguage.automatic(Spoken.Chinese, listOf("en")))
    }

    @Test fun dictationBesideChineseGetsNoSpaces() {
        assertEquals("你好世界", insertion("你好世界", 'a', null))
        assertEquals("你好世界", insertion("你好世界", null, 'a'))
        assertEquals("hello", insertion("hello", '好', null))
        assertEquals("给你hello", insertion("给你hello", 'a', '好').trim())
        assertEquals(" hello ", insertion("hello", 'a', 'b'))
        assertEquals("你好，世界", insertion("你好，世界", null, null))
        assertTrue(isWide('你'))
        assertTrue(isWide('，'))
        assertFalse(isWide('a'))
    }
}
