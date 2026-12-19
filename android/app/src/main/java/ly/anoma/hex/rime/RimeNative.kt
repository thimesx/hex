package ly.anoma.hex.rime

/** JNI bridge to the statically linked librime in libhexrime.so (cpp/rime/rime_jni.cc). */
internal object RimeNative {
    init { System.loadLibrary("hexrime") }

    @JvmStatic external fun nativeStart(shared: String, user: String, version: String): Boolean
    @JvmStatic external fun nativeStop()
    @JvmStatic external fun nativeBeginDeploy(shared: String, user: String, version: String)
    @JvmStatic external fun nativeDeploySchema(file: String): Boolean
    @JvmStatic external fun nativeDeployConfig(name: String, key: String): Boolean
    @JvmStatic external fun nativeCreateSession(): Long
    @JvmStatic external fun nativeDestroySession(session: Long)
    @JvmStatic external fun nativeSelectSchema(session: Long, schema: String): Boolean
    @JvmStatic external fun nativeSetInput(session: Long, input: String): Boolean
    @JvmStatic external fun nativeInput(session: Long): String
    @JvmStatic external fun nativeMenu(session: Long, limit: Int, spans: IntArray, comments: Array<String?>?): Array<String>?
    @JvmStatic external fun nativeClear(session: Long)
    @JvmStatic external fun nativeVersion(): String
}
