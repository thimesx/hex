package ly.anoma.hex.rime

import android.content.Context
import android.content.res.AssetManager
import android.os.Handler
import android.os.Looper
import android.util.Log
import ly.anoma.hex.pinyin.PinyinCandidate
import java.io.File
import java.util.concurrent.Executors

/** Rime (朙月拼音·简化字 luna_pinyin_simp) behind the Chinese keyboard.
 *
 *  The schema data ships under assets/rime and is unpacked into the app's private files on first use
 *  (and whenever [DATA_VERSION] changes); librime compiles it once into the user directory, then the
 *  session stays open for the process. Until [ready], [lookup] returns null and the keyboard falls
 *  back to the bundled dictionary. */
internal class RimeEngine(private val context: Context) {
    private val lock = Any()
    @Volatile private var session = 0L
    @Volatile private var preparing = false
    private val main = Handler(Looper.getMainLooper())
    private val queries = Executors.newSingleThreadExecutor { r -> Thread(r, "Hex rime query").apply { isDaemon = true } }
    val ready get() = session != 0L

    fun prepareAsync() {
        if (session != 0L || preparing) return
        preparing = true
        Thread({
            try { runCatching { prepare() }.onFailure { Log.w(TAG, "Rime unavailable: ${it.message}") } }
            finally { preparing = false }
        }, "Hex rime deploy").start()
    }

    private fun prepare() {
        synchronized(lock) {
            if (session != 0L) return
            val root = File(context.filesDir, "rime")
            val shared = File(root, "shared")
            val user = File(root, "user")
            val marker = File(root, ".version")
            if (!marker.isFile || marker.readText() != DATA_VERSION) {
                root.deleteRecursively()
                shared.mkdirs()
                user.mkdirs()
                copyAssets(context.assets, "rime", shared)
                val s = shared.absolutePath
                val u = user.absolutePath
                RimeNative.nativeBeginDeploy(s, u, VERSION)
                val deployed = RimeNative.nativeDeployConfig("default.yaml", "config_version") &&
                    RimeNative.nativeDeploySchema(File(shared, "luna_pinyin_simp.schema.yaml").absolutePath)
                if (!deployed) {
                    Log.w(TAG, "Rime deploy failed")
                    return
                }
                marker.writeText(DATA_VERSION)
            }
            val s = shared.absolutePath
            val u = user.absolutePath
            if (!RimeNative.nativeStart(s, u, VERSION)) {
                Log.w(TAG, "Rime start failed")
                return
            }
            val id = RimeNative.nativeCreateSession()
            if (id == 0L || !RimeNative.nativeSelectSchema(id, SCHEMA)) {
                if (id != 0L) RimeNative.nativeDestroySession(id)
                RimeNative.nativeStop()
                Log.w(TAG, "Rime session failed")
                return
            }
            session = id
        }
    }

    /** Candidates for [typed] from Rime, or null while Rime is unavailable. The last slot keeps the raw
     *  letters so an unknown spelling can still be committed as typed. */
    fun lookup(typed: String): List<PinyinCandidate>? {
        val s = session
        if (s == 0L || typed.isEmpty()) return null
        synchronized(lock) {
            if (session != s) return null
            return runCatching { query(s, typed) }.getOrNull()
        }
    }

    private fun query(s: Long, typed: String): List<PinyinCandidate>? {
        val limit = LIMIT
        RimeNative.nativeSetInput(s, typed)
        val spans = IntArray(limit + 1)
        val texts = RimeNative.nativeMenu(s, limit, spans, null) ?: return null
        val start = spans[0]
        val out = ArrayList<PinyinCandidate>(limit + 1)
        val seen = HashSet<String>()
        for (i in texts.indices) {
            if (out.size >= limit - 1) break
            val text = texts[i]
            val consumed = (spans[i + 1] - start).coerceIn(0, typed.length)
            if (consumed <= 0 || !seen.add(text)) continue
            out.add(PinyinCandidate(text, consumed))
        }
        if (out.isEmpty()) return null
        if (typed !in seen) out.add(PinyinCandidate(typed, typed.length))
        return out
    }

    /** Background lookup for the UI thread: [done] runs on the main thread; while Rime is not ready nothing is
     * called and the bundled dictionary stays shown. */
    fun lookupAsync(typed: String, done: (List<PinyinCandidate>?) -> Unit) {
        if (session == 0L || typed.isEmpty()) return
        try {
            queries.execute {
                val result = lookup(typed)
                main.post { done(result) }
            }
        } catch (_: java.util.concurrent.RejectedExecutionException) {}
    }

    fun stop() {
        queries.shutdownNow()
        synchronized(lock) {
            if (session != 0L) {
                runCatching { RimeNative.nativeDestroySession(session) }
                session = 0L
            }
            runCatching { RimeNative.nativeStop() }
        }
    }

    private fun copyAssets(assets: AssetManager, path: String, out: File) {
        val children = assets.list(path) ?: emptyArray()
        if (children.isEmpty()) {
            out.parentFile?.mkdirs()
            assets.open(path).use { input -> out.outputStream().use { input.copyTo(it) } }
            return
        }
        out.mkdirs()
        for (name in children) copyAssets(assets, "$path/$name", File(out, name))
    }

    private companion object {
        const val TAG = "HexRime"
        const val SCHEMA = "luna_pinyin_simp"
        const val LIMIT = 60
        const val VERSION = "1"
        const val DATA_VERSION = "luna-pinyin-simp-1"
    }
}
