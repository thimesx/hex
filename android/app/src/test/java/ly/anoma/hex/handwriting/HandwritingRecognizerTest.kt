package ly.anoma.hex.handwriting

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HandwritingRecognizerTest {
    private val charset = """
        {
          "version": 1,
          "num_classes": 3,
          "char_to_idx": {
            "你": 0,
            "好": 1,
            "中": 2
          },
          "freq": { "你": 11.5, "好": 10.0, "中": 9.0 }
        }
    """.trimIndent()

    @Test fun charsetMapsIndicesToCharactersAndIgnoresOtherObjects() {
        assertArrayEquals(arrayOf("你", "好", "中"), HandwritingRecognizer.parseCharset(charset))
    }

    @Test fun missingOrMalformedCharsetIsEmpty() {
        assertTrue(HandwritingRecognizer.parseCharset("{}").isEmpty())
        assertTrue(HandwritingRecognizer.parseCharset("""{"num_classes": 2, "char_to_idx": {"你": 0}}""").isEmpty())
        assertTrue(HandwritingRecognizer.parseCharset("""{"num_classes": 1, "char_to_idx": {"你": 5}}""").isEmpty())
        assertTrue(HandwritingRecognizer.parseCharset("""{"num_classes": 1, "char_to_idx": {"你": 0""").isEmpty())
    }

    @Test fun bundledCharsetHasAll3755Characters() {
        val dir = System.getProperty("user.dir")
        val candidates = listOf(java.io.File(dir, "src/main/assets/handwriting/charset.json"),
            java.io.File(dir, "app/src/main/assets/handwriting/charset.json"))
        val file = candidates.firstOrNull { it.isFile } ?: return
        val chars = HandwritingRecognizer.parseCharset(file.readText(Charsets.UTF_8))
        assertTrue(chars.size == 3755 && chars.all { it.isNotEmpty() })
    }
}
