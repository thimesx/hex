package ly.anoma.hex.handwriting

import android.content.res.AssetManager

/** JNI bridge to libhexhandwriting.so (app/src/main/cpp/handwriting/hexhandwriting.cpp). */
internal object HandwritingNative {
    init { System.loadLibrary("hexhandwriting") }

    @JvmStatic external fun nativeLoad(assets: AssetManager, param: String, bin: String): Long
    @JvmStatic external fun nativeRecognize(handle: Long, gray: ByteArray, width: Int, height: Int, limit: Int,
                                            indices: IntArray, probabilities: FloatArray): Int
    @JvmStatic external fun nativeRelease(handle: Long)
}
