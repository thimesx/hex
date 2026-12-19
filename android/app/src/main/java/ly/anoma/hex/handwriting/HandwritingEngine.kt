package ly.anoma.hex.handwriting

import android.content.Context
import android.util.Log

/** Loads and owns the offline handwriting recognizer for the keyboard process. Prepared in the background
 * only when Labs › Keyboard › Handwriting input is on; [recognize] returns null until it is ready. */
internal class HandwritingEngine(private val context: Context) {
    @Volatile private var recognizer: HandwritingRecognizer? = null
    @Volatile private var preparing = false
    @Volatile private var closed = false
    val ready get() = recognizer != null

    fun prepareAsync() {
        if (ready || preparing || closed) return
        preparing = true
        Thread({
            val loaded = runCatching { HandwritingRecognizer.load(context.assets) }.getOrNull()
            if (loaded == null) Log.w(TAG, "Handwriting model unavailable")
            synchronized(this) {
                if (loaded != null && closed) loaded.close()
                else if (loaded != null) recognizer = loaded
            }
            preparing = false
        }, "Hex handwriting load").apply { isDaemon = true }.start()
    }

    /** Recognizes one character from [strokes] drawn on a [width] x [height] pad; null while still loading. */
    fun recognize(strokes: List<InkStroke>, width: Int, height: Int,
                  limit: Int = HandwritingRecognizer.DEFAULT_LIMIT): List<HandwritingRecognizer.Candidate>? {
        val current = recognizer ?: return null
        val gray = InkRaster.render(strokes, width, height)
        return current.recognize(gray.pixels, gray.width, gray.height, limit)
    }

    fun close() {
        closed = true
        synchronized(this) {
            recognizer?.close()
            recognizer = null
        }
    }

    private companion object { const val TAG = "HexHandwriting" }
}
