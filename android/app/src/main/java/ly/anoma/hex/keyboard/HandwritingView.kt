package ly.anoma.hex.keyboard

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import ly.anoma.hex.R
import ly.anoma.hex.handwriting.HandwritingRecognizer
import ly.anoma.hex.handwriting.HandwritingSegmenter
import ly.anoma.hex.handwriting.HandwritingSession
import ly.anoma.hex.handwriting.InkPoint
import ly.anoma.hex.handwriting.InkStroke
import ly.anoma.hex.useInter
import kotlin.math.PI
import kotlin.math.hypot
import kotlin.math.sin

/**
 * Labs › Keyboard › Handwriting input, laid out like Gboard's pad: candidates in the strip above, a rounded
 * white writing card, and a bottom row of ?123, space, delete, return and keyboard keys. Strokes are grouped
 * into characters by [HandwritingSession]: a character written over the previous one after a pause closes it
 * and commits its best candidate (also while it is still being recognized, without waiting for confidence or
 * a tap); characters written beside each other split by position. The active character's candidates sit in
 * the strip, where a tap commits that one.
 */
internal class HandwritingView(
    context: Context,
    private val ime: HexKeyboard,
    private val paints: KeyPaints,
    barHeight: Int,
    /** Shows the strip's candidate chips; the callback receives the picked index. */
    private val candidates: (List<String>, (Int) -> Unit) -> Unit,
    private val onBack: () -> Unit,
    private val onSymbols: () -> Unit,
) : LinearLayout(context) {
    private companion object {
        /** How long after a stroke ends recognition runs; a quick next stroke joins and restarts it. */
        const val RECOGNIZE_DELAY_MS = 140L
        /** A pause this long after the last stroke finishes the open character (same as the segmenter's split). */
        const val FINISH_DELAY_MS = HandwritingSegmenter.DEFAULT_PAUSE_MS
        /** While the model is still loading, try again this often (bounded to avoid a loop on a failed load). */
        const val RETRY_MS = 300L
        const val MAX_LOAD_RETRIES = 20
        const val TOP = HandwritingRecognizer.DEFAULT_LIMIT
        const val DISPLAY_STROKE_SHARE = 0.018f
    }

    /** A character already committed by itself, whose other candidates stay in the strip for a one-tap fix. */
    private data class Correction(
        val text: String,
        val candidates: List<HandwritingRecognizer.Candidate>,
    )

    private val density = resources.displayMetrics.density
    private val main = Handler(Looper.getMainLooper())
    private val session = HandwritingSession()
    private val current = ArrayList<InkPoint>()
    /** One pending debounce/retry runnable per character, and the version dispatched to the worker. */
    private val jobs = HashMap<Int, Runnable>()
    /** One pause timer per open character: when it fires the character commits and its ink leaves the pad. */
    private val finishTimers = HashMap<Int, Runnable>()
    private val inFlight = HashMap<Int, Int>()
    private val retries = HashMap<Int, Int>()
    private var worker: ExecutorService? = null
    private var correction: Correction? = null
    private val pad: Pad
    private val hint: String = context.getString(R.string.keyboard_handwriting_hint)

    init {
        orientation = VERTICAL
        pad = Pad(context)
        addView(pad, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f).apply {
            marginStart = dp(5); marginEnd = dp(5); topMargin = dp(4); bottomMargin = dp(2)
        })
        addView(bottomBar(), LayoutParams(LayoutParams.MATCH_PARENT, barHeight))
        visibility = GONE
    }

    private fun bottomBar(): View {
        val bar = LinearLayout(context).apply {
            orientation = HORIZONTAL
            setPadding(dp(4), dp(2), dp(4), dp(4))
        }
        fun addKey(weight: Float, description: String, fill: Int, click: () -> Unit, content: (FrameLayout) -> Unit) {
            val key = FrameLayout(context).apply {
                contentDescription = description
                isFocusable = true
                isClickable = true
                background = keyBackground(fill)
                setOnClickListener {
                    if (ime.feedback.haptics) tap(context, true, Tap.Press, ime.feedback.vibrationPercent)
                    click()
                }
            }
            content(key)
            bar.addView(key, LinearLayout.LayoutParams(0, LayoutParams.MATCH_PARENT, weight).apply {
                marginStart = dp(2); marginEnd = dp(2)
            })
        }
        fun textKey(label: String, description: String, weight: Float, fill: Int = paints.modifier,
                    textColor: Int = paints.ink, textSize: Float = 15f, click: () -> Unit) {
            addKey(weight, description, fill, click) { key ->
                key.addView(TextView(context).apply {
                    text = label
                    gravity = Gravity.CENTER
                    maxLines = 1
                    includeFontPadding = false
                    useInter(500)
                    setTextSize(TypedValue.COMPLEX_UNIT_DIP, textSize)
                    setTextColor(textColor)
                    isFocusable = false
                }, FrameLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER))
            }
        }
        fun iconKey(icon: Int, description: String, weight: Float, click: () -> Unit) {
            addKey(weight, description, paints.modifier, click) { key ->
                key.addView(ImageView(context).apply {
                    setImageResource(icon)
                    setColorFilter(paints.ink)
                    isFocusable = false
                }, FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER))
            }
        }
        textKey(context.getString(R.string.keyboard_numbers_label), context.getString(R.string.keyboard_numbers),
            weight = 1.3f) { onSymbols() }
        textKey(context.getString(R.string.keyboard_space), context.getString(R.string.keyboard_space),
            weight = 2.4f, fill = paints.key, textColor = paints.quiet) { space() }
        iconKey(R.drawable.ic_delete, context.getString(R.string.keyboard_delete), weight = 1.15f) { backspace() }
        iconKey(R.drawable.ic_enter, context.getString(R.string.keyboard_return), weight = 1.15f) { enter() }
        iconKey(R.drawable.ic_keyboard, context.getString(R.string.keyboard_handwriting_keys), weight = 1.15f) { onBack() }
        return bar
    }

    private fun keyBackground(fill: Int) = StateListDrawable().apply {
        val corner = 12f * density
        val normal = paints.glassFace(fill, false, corner)
        val down = paints.glassFace(fill, true, corner)
        if (normal != null && down != null) {
            addState(intArrayOf(android.R.attr.state_pressed), down)
            addState(intArrayOf(), normal)
            return@apply
        }
        fun shape(c: Int) = GradientDrawable().apply {
            cornerRadius = corner
            setColor(c)
        }
        addState(intArrayOf(android.R.attr.state_pressed), shape(paints.pressed))
        addState(intArrayOf(), shape(fill))
    }

    private fun dp(value: Int) = (value * density).toInt()

    /** The panel is shown: clear anything left from last time and make sure the model is loading. */
    fun open() {
        resetState()
        ime.handwriting.prepareAsync()
    }

    /** The panel is closing; [commit] puts the active character's best candidate in first. */
    fun close(commit: Boolean) {
        if (commit) session.active?.best?.let { ime.engine.type(it.text) }
        resetState()
    }

    /** The editor changed or the lab turned off: drop the ink and its candidates without typing anything. */
    fun discard() = resetState()

    private fun resetState() = clearInk()

    private fun showChips() {
        val active = session.active
        if (active != null) {
            candidates(active.candidates.orEmpty().map { it.text }) { index -> pick(index) }
            return
        }
        val fix = correction
        if (fix != null) candidates(fix.candidates.map { it.text }) { index -> pick(index) }
        else candidates(emptyList()) { index -> pick(index) }
    }

    private fun worker(): ExecutorService =
        worker ?: Executors.newSingleThreadExecutor { r -> Thread(r, "Hex handwriting").apply { isDaemon = true } }
            .also { worker = it }

    private fun pick(index: Int) {
        val active = session.active
        if (active != null) {
            val c = active.candidates.orEmpty().getOrNull(index) ?: return
            if (ime.feedback.haptics) tap(context, true, Tap.Press, ime.feedback.vibrationPercent)
            ime.engine.type(c.text)
            correction = Correction(c.text, active.candidates.orEmpty())
            clearInk(keepCorrection = true)
            return
        }
        val fix = correction ?: return
        val c = fix.candidates.getOrNull(index) ?: return
        if (c.text == fix.text) return
        if (ime.feedback.haptics) tap(context, true, Tap.Press, ime.feedback.vibrationPercent)
        ime.engine.delete()
        ime.engine.type(c.text)
        correction = fix.copy(text = c.text)
    }

    private fun clearInk(keepCorrection: Boolean = false) {
        for (job in jobs.values) main.removeCallbacks(job)
        for (timer in finishTimers.values) main.removeCallbacks(timer)
        jobs.clear(); finishTimers.clear(); inFlight.clear(); retries.clear()
        session.clear(); current.clear()
        if (!keepCorrection) correction = null
        pad.invalidate()
        showChips()
    }

    /** The strip's previous-character candidates no longer apply once another stroke or key starts. */
    private fun dropCorrection() {
        if (correction == null) return
        correction = null
        showChips()
    }

    private fun backspace() {
        dropCorrection()
        if (!session.removeLastStroke()) {
            ime.engine.delete()
            pruneJobs()
            return
        }
        val active = session.active
        if (active != null) {
            cancelJob(active.id)
            retries.remove(active.id)
            scheduleRecognition(active, RECOGNIZE_DELAY_MS)
            scheduleFinish(active)
        }
        pruneJobs()
        pad.invalidate()
        showChips()
    }

    private fun space() {
        val best = session.active?.best
        if (best != null) ime.engine.type(best.text) else ime.engine.space()
        clearInk()
    }

    private fun enter() {
        session.active?.best?.let { ime.engine.type(it.text) }
        ime.engine.enter()
        clearInk()
    }

    private fun cancelJob(id: Int) {
        jobs.remove(id)?.let { main.removeCallbacks(it) }
    }

    private fun pruneJobs() {
        val live = session.groups.mapTo(HashSet()) { it.id }
        val iterator = jobs.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            if (entry.key !in live) {
                main.removeCallbacks(entry.value)
                iterator.remove()
            }
        }
        val openId = session.active?.id
        val timers = finishTimers.entries.iterator()
        while (timers.hasNext()) {
            val entry = timers.next()
            if (entry.key != openId) {
                main.removeCallbacks(entry.value)
                timers.remove()
            }
        }
        inFlight.keys.retainAll(live)
        retries.keys.retainAll(live)
    }

    private fun scheduleFinish(group: HandwritingSession.CharGroup) {
        finishTimers.remove(group.id)?.let { main.removeCallbacks(it) }
        if (session.find(group.id) !== group || group.closed) return
        val timer = Runnable {
            finishTimers.remove(group.id)
            finishGroup(group)
        }
        finishTimers[group.id] = timer
        main.postDelayed(timer, FINISH_DELAY_MS)
    }

    /** The writer paused: finish the open character now; if its result is not in yet, commit it when it arrives. */
    private fun finishGroup(group: HandwritingSession.CharGroup) {
        if (session.find(group.id) !== group || group.closed) return
        val committed = session.finishActive()
        for (text in committed) ime.engine.type(text)
        if (committed.isNotEmpty() && session.active == null) {
            correction = Correction(committed.last(), session.lastCommittedCandidates)
        }
        pruneJobs()
        ensureClosedRecognition(group)
        pad.invalidate()
        showChips()
    }

    private fun jobFor(group: HandwritingSession.CharGroup): Runnable =
        jobs.getOrPut(group.id) { Runnable { startRecognition(group) } }

    private fun scheduleRecognition(group: HandwritingSession.CharGroup, delayMs: Long) {
        if (session.find(group.id) !== group || group.candidates != null) return
        val job = jobFor(group)
        main.removeCallbacks(job)
        main.postDelayed(job, delayMs)
    }

    /** A closed character still waiting on its debounce/retry starts right away (its result commits it). */
    private fun ensureClosedRecognition(group: HandwritingSession.CharGroup) {
        if (session.find(group.id) !== group || group.candidates != null) return
        val job = jobs[group.id]
        if (job != null) {
            main.removeCallbacks(job)
            startRecognition(group)
        } else if (inFlight[group.id] != group.version) {
            startRecognition(group)
        }
    }

    private fun startRecognition(group: HandwritingSession.CharGroup) {
        if (session.find(group.id) !== group || group.candidates != null) {
            jobs.remove(group.id)
            return
        }
        val version = group.version
        if (inFlight[group.id] == version) {
            jobs.remove(group.id)
            return
        }
        val width = pad.width
        val height = pad.height
        if (width <= 0 || height <= 0) {
            main.postDelayed(jobFor(group), RETRY_MS)
            return
        }
        if ((retries[group.id] ?: 0) >= MAX_LOAD_RETRIES) {
            jobs.remove(group.id)
            return
        }
        if (!ime.handwriting.ready) {
            ime.handwriting.prepareAsync()
            retries[group.id] = (retries[group.id] ?: 0) + 1
            main.postDelayed(jobFor(group), RETRY_MS)
            return
        }
        retries.remove(group.id)
        jobs.remove(group.id)
        inFlight[group.id] = version
        val strokes = group.strokes.toList()
        worker().execute {
            val result = runCatching { ime.handwriting.recognize(strokes, width, height, TOP) }.getOrNull()
            main.post { onResult(group.id, version, result) }
        }
    }

    private fun onResult(groupId: Int, version: Int, result: List<HandwritingRecognizer.Candidate>?) {
        if (inFlight[groupId] == version) inFlight.remove(groupId)
        val update = session.applyResult(groupId, version, result) ?: return
        for (text in update.committed) ime.engine.type(text)
        if (update.committed.isNotEmpty() && session.active == null) {
            correction = Correction(update.committed.last(), session.lastCommittedCandidates)
        }
        pruneJobs()
        pad.invalidate()
        showChips()
    }

    private fun strokeDown(x: Float, y: Float, t: Long) {
        dropCorrection()
        current.clear()
        current.add(InkPoint(x, y, t))
        pad.invalidate()
    }

    private fun strokeMove(x: Float, y: Float, t: Long) {
        if (current.isEmpty()) return
        val last = current.last()
        if (hypot(x - last.x, y - last.y) < 0.75f && current.size > 1) return
        current.add(InkPoint(x, y, t))
        pad.invalidate()
    }

    private fun strokeUp(x: Float, y: Float, t: Long) {
        if (current.isEmpty()) return
        val last = current.last()
        if (x != last.x || y != last.y) current.add(InkPoint(x, y, t))
        val stroke = InkStroke(current.toList())
        current.clear()
        val step = session.addStroke(stroke, minOf(pad.width, pad.height).toFloat())
        for (text in step.committed) ime.engine.type(text)
        if (step.joined) {
            cancelJob(step.group.id)
        } else {
            for (g in session.groups) if (g.closed && g.candidates == null) ensureClosedRecognition(g)
        }
        pruneJobs()
        scheduleRecognition(step.group, RECOGNIZE_DELAY_MS)
        scheduleFinish(step.group)
        pad.invalidate()
        showChips()
    }

    private fun cancelStroke() {
        current.clear()
        pad.invalidate()
    }

    override fun onDetachedFromWindow() {
        for (job in jobs.values) main.removeCallbacks(job)
        for (timer in finishTimers.values) main.removeCallbacks(timer)
        jobs.clear(); finishTimers.clear(); inFlight.clear(); retries.clear()
        session.clear(); current.clear(); correction = null
        worker?.shutdownNow()
        worker = null
        super.onDetachedFromWindow()
    }

    /** The rounded white writing card: collects touch points and draws the strokes as dark ink. */
    private inner class Pad(context: Context) : View(context) {
        private var activeId = MotionEvent.INVALID_POINTER_ID
        private val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val inkColors = intArrayOf(0xFF15171C.toInt(), 0xFF252A33.toInt(), 0xFF3F4858.toInt())
        private val inkPositions = floatArrayOf(0f, 0.45f, 1f)
        private val hintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(0x8D, 0x94, 0x9E)
            textAlign = Paint.Align.CENTER
            typeface = Typeface.DEFAULT
        }

        init {
            background = glassDrawable(context, GlassTone.Pad, 14f * density)
            clipToOutline = true
            contentDescription = context.getString(R.string.keyboard_handwriting_pad)
            isFocusable = true
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            if (width <= 0 || height <= 0) return
            val widthPx = maxOf(2.5f * density, minOf(width, height) * DISPLAY_STROKE_SHARE)
            val strokes = session.visibleStrokes
            if (strokes.isEmpty() && current.isEmpty()) {
                hintPaint.textSize = 16f * density
                canvas.drawText(hint, width / 2f, height / 2f, hintPaint)
                return
            }
            for (stroke in strokes) drawStroke(canvas, stroke.points, widthPx)
            if (current.isNotEmpty()) drawStroke(canvas, current, widthPx)
        }

        /** A smooth tapered brush stroke: widest mid-stroke, with a dark-to-slate ink gradient along its length. */
        private fun drawStroke(canvas: Canvas, points: List<InkPoint>, widthPx: Float) {
            if (points.isEmpty()) return
            val start = points.first()
            val end = points.last()
            val shader = if (points.size > 1 && (start.x != end.x || start.y != end.y))
                LinearGradient(start.x, start.y, end.x, end.y, inkColors, inkPositions, Shader.TileMode.CLAMP)
            else null
            ink.shader = shader
            if (shader == null) ink.color = inkColors[0]
            if (points.size == 1) {
                canvas.drawCircle(start.x, start.y, widthPx / 2f, ink)
                return
            }
            val n = points.size
            val left = FloatArray(n * 2)
            val right = FloatArray(n * 2)
            var lastDx = 0f; var lastDy = 0f
            for (i in 0 until n) {
                val p = points[i]
                val prev = points[if (i == 0) 0 else i - 1]
                val next = points[if (i == n - 1) n - 1 else i + 1]
                var dx = next.x - prev.x; var dy = next.y - prev.y
                val len = hypot(dx, dy)
                if (len < 0.001f) { dx = lastDx; dy = lastDy }
                else { dx /= len; dy /= len; lastDx = dx; lastDy = dy }
                val nx = -dy; val ny = dx
                val progress = i.toFloat() / (n - 1)
                val taper = 0.55f + 0.45f * sin(progress * Math.PI).toFloat()
                val half = widthPx * taper / 2f
                left[i * 2] = p.x + nx * half; left[i * 2 + 1] = p.y + ny * half
                right[i * 2] = p.x - nx * half; right[i * 2 + 1] = p.y - ny * half
            }
            val path = Path()
            path.moveTo(left[0], left[1])
            for (i in 1 until n) path.lineTo(left[i * 2], left[i * 2 + 1])
            for (i in n - 1 downTo 0) path.lineTo(right[i * 2], right[i * 2 + 1])
            path.close()
            canvas.drawPath(path, ink)
            val cap = widthPx * 0.55f / 2f
            canvas.drawCircle(start.x, start.y, cap, ink)
            canvas.drawCircle(end.x, end.y, cap, ink)
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    activeId = event.getPointerId(0)
                    strokeDown(event.x, event.y, event.eventTime)
                }
                MotionEvent.ACTION_MOVE -> {
                    val idx = event.findPointerIndex(activeId)
                    if (idx < 0) return true
                    val history = event.historySize
                    for (i in 0 until history) {
                        strokeMove(event.getHistoricalX(idx, i), event.getHistoricalY(idx, i), event.getHistoricalEventTime(i))
                    }
                    strokeMove(event.getX(idx), event.getY(idx), event.eventTime)
                }
                MotionEvent.ACTION_UP -> {
                    val idx = event.findPointerIndex(activeId)
                    if (idx >= 0) strokeUp(event.getX(idx), event.getY(idx), event.eventTime)
                    activeId = MotionEvent.INVALID_POINTER_ID
                }
                MotionEvent.ACTION_CANCEL -> {
                    cancelStroke()
                    activeId = MotionEvent.INVALID_POINTER_ID
                }
                MotionEvent.ACTION_POINTER_UP -> {
                    if (event.getPointerId(event.actionIndex) == activeId) {
                        cancelStroke()
                        activeId = MotionEvent.INVALID_POINTER_ID
                    }
                }
            }
            return true
        }
    }
}
