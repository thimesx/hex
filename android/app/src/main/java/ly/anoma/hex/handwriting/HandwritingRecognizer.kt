package ly.anoma.hex.handwriting

import android.content.res.AssetManager

/** The bundled offline Chinese handwriting recognizer (Ismantic/Handwritten, Apache-2.0). */
internal class HandwritingRecognizer private constructor(
    handle: Long,
    private val chars: Array<String>,
) : AutoCloseable {
    private var handle = handle
    internal data class Candidate(val text: String, val probability: Float)

    /** Top [limit] candidates for the ink in [gray] (row-major luminance, 255 paper / 0 ink). */
    @Synchronized
    fun recognize(gray: ByteArray, width: Int, height: Int, limit: Int = DEFAULT_LIMIT): List<Candidate> {
        if (handle == 0L || limit <= 0) return emptyList()
        val indices = IntArray(limit)
        val probabilities = FloatArray(limit)
        val count = HandwritingNative.nativeRecognize(handle, gray, width, height, limit, indices, probabilities)
        if (count <= 0) return emptyList()
        val out = ArrayList<Candidate>(count)
        for (i in 0 until count) {
            val text = chars.getOrNull(indices[i]) ?: continue
            out.add(Candidate(text, probabilities[i]))
        }
        return out
    }

    @Synchronized
    override fun close() {
        if (handle != 0L) {
            HandwritingNative.nativeRelease(handle)
            handle = 0L
        }
    }

    companion object {
        const val DEFAULT_LIMIT = 20
        const val PARAM = "handwriting/model.ncnn.param"
        const val BIN = "handwriting/model.ncnn.bin"
        const val CHARSET = "handwriting/charset.json"

        /** Loads the assets and native model, or returns null (missing asset/library, bad checksum-less file). */
        fun load(assets: AssetManager): HandwritingRecognizer? = runCatching {
            val chars = assets.open(CHARSET).use { parseCharset(String(it.readBytes(), Charsets.UTF_8)) }
            require(chars.isNotEmpty()) { "empty charset" }
            val handle = HandwritingNative.nativeLoad(assets, PARAM, BIN)
            if (handle == 0L) null else HandwritingRecognizer(handle, chars)
        }.getOrNull()

        /** Reads `char_to_idx` from `charset.json` without needing Android's org.json (so JVM tests cover it). */
        internal fun parseCharset(json: String): Array<String> {
            val declared = Regex("\"num_classes\"\\s*:\\s*(\\d+)").find(json)?.groupValues?.get(1)?.toIntOrNull() ?: return emptyArray()
            val start = json.indexOf("\"char_to_idx\"")
            if (start < 0) return emptyArray()
            val open = json.indexOf('{', start)
            if (open < 0) return emptyArray()
            var depth = 0
            var end = -1
            for (i in open until json.length) {
                when (json[i]) {
                    '{' -> depth++
                    '}' -> { depth--; if (depth == 0) { end = i; break } }
                }
            }
            if (end < 0) return emptyArray()
            val chars = Array(declared) { "" }
            val entry = Regex("\"((?:\\\\.|[^\"\\\\])+)\"\\s*:\\s*(\\d+)")
            for (match in entry.findAll(json.substring(open + 1, end))) {
                val text = unescape(match.groupValues[1])
                val index = match.groupValues[2].toIntOrNull() ?: continue
                if (index in chars.indices) chars[index] = text
            }
            return if (chars.all { it.isNotEmpty() }) chars else emptyArray()
        }

        private fun unescape(s: String): String {
            if (!s.contains('\\')) return s
            return buildString(s.length) {
                var i = 0
                while (i < s.length) {
                    val c = s[i]
                    if (c == '\\' && i + 1 < s.length) {
                        i++
                        append(
                            when (val e = s[i]) {
                                'u' -> {
                                    val hex = s.substring(i + 1, minOf(i + 5, s.length))
                                    i += hex.length
                                    hex.toIntOrNull(16)?.toChar() ?: '?'
                                }
                                'n' -> '\n'
                                't' -> '\t'
                                else -> e
                            }
                        )
                    } else append(c)
                    i++
                }
            }
        }
    }
}
