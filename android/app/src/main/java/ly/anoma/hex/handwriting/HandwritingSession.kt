package ly.anoma.hex.handwriting

/**
 * The uncommitted characters on the handwriting pad, in writing order.
 *
 * The last group is open: strokes that come soon enough and close enough join it. A stroke that pauses
 * longer than the segmenter's threshold or lands beside the current character closes that character and
 * starts a new group. A closed character with a result commits its best candidate at once; one still being
 * recognized keeps its ink and commits as soon as its result returns, before any later character. Pure
 * state, no Android types: [HandwritingSessionTest] pins the 叠写 and commit rules.
 */
internal class HandwritingSession(private val segmenter: HandwritingSegmenter = HandwritingSegmenter()) {
    private companion object { const val OVERLAY_CONFIDENCE = 0.85f }
    internal class CharGroup internal constructor(val id: Int, first: InkStroke) {
        internal val strokes = arrayListOf(first)
        var bounds: InkBounds = first.bounds
            private set
        /** Null until a result for [version] arrives; an empty list when recognition found nothing. */
        var candidates: List<HandwritingRecognizer.Candidate>? = null
            internal set
        var closed: Boolean = false
            internal set
        var version: Int = 0
            internal set
        val best: HandwritingRecognizer.Candidate? get() = candidates?.firstOrNull()

        internal fun add(stroke: InkStroke) {
            strokes.add(stroke)
            bounds = bounds.union(stroke.bounds)
        }

        internal fun removeLast() {
            strokes.removeAt(strokes.lastIndex)
            bounds = InkBounds.unionOf(strokes)
        }
    }

    /** [committed] is what the view types now, in order; [group] is the open character after the stroke. */
    internal data class Step(
        val group: CharGroup,
        val joined: Boolean,
        val committed: List<String>,
    )

    /** [activeUpdated] is true when the open character got its candidates (the strip should refresh). */
    internal data class Update(
        val committed: List<String>,
        val activeUpdated: Boolean,
    )

    private val list = ArrayList<CharGroup>()
    private var nextId = 1
    private var lastCommitted: List<HandwritingRecognizer.Candidate> = emptyList()

    val groups: List<CharGroup> get() = list
    val active: CharGroup? get() = list.lastOrNull()?.takeIf { !it.closed }
    val activeCandidates: List<HandwritingRecognizer.Candidate> get() = active?.candidates.orEmpty()
    /** Only the open character's ink is drawn; finished or pending characters are already off the pad. */
    val visibleStrokes: List<InkStroke> get() = active?.strokes.orEmpty()
    /** Candidates of the character that was committed last by [drainClosed], for correcting it in the strip. */
    val lastCommittedCandidates: List<HandwritingRecognizer.Candidate> get() = lastCommitted
    val isEmpty: Boolean get() = list.isEmpty()

    fun find(id: Int): CharGroup? = list.firstOrNull { it.id == id }

    fun addStroke(stroke: InkStroke, canvasMin: Float): Step {
        val committed = ArrayList<String>()
        val last = list.lastOrNull()
        if (last != null && !last.closed) {
            // 叠写: once a confident result is showing, writing the next character over it starts a new
            // group at once, without waiting for the full character pause.
            val settled = last.candidates?.firstOrNull()?.let { it.probability >= OVERLAY_CONFIDENCE } == true
            val over = settled && segmenter.overlays(last.bounds, last.strokes.last().endTime, stroke, canvasMin)
            if (!over && segmenter.joins(last.bounds, last.strokes.last().endTime, stroke, canvasMin)) {
                last.add(stroke)
                last.version++
                last.candidates = null
                return Step(last, joined = true, committed = emptyList())
            }
            last.closed = true
            committed.addAll(drainClosed())
        }
        val group = CharGroup(nextId++, stroke)
        list.add(group)
        return Step(group, joined = false, committed = committed)
    }

    /**
     * The open character is done (the writer paused): take its ink off the pad and commit its best
     * candidate if it is already known; otherwise it commits as soon as its result arrives. Characters
     * before it still being recognized keep the commit in writing order.
     */
    fun finishActive(): List<String> {
        val group = active ?: return emptyList()
        group.closed = true
        return drainClosed()
    }

    /** A result for [groupId] at [version] returned; stale results are ignored. */
    fun applyResult(groupId: Int, version: Int, candidates: List<HandwritingRecognizer.Candidate>?): Update? {
        val group = find(groupId) ?: return null
        if (group.version != version || group.candidates != null) return null
        group.candidates = candidates.orEmpty()
        if (!group.closed) return Update(emptyList(), activeUpdated = true)
        return Update(drainClosed(), activeUpdated = false)
    }

    /** Commits the active character's best candidate and removes it. */
    fun takeActiveBest(): String? {
        val group = active ?: return null
        val text = group.best?.text
        list.remove(group)
        return text
    }

    /** Removes the last stroke of the open character; false when there is no open ink left. */
    fun removeLastStroke(): Boolean {
        val group = active ?: return false
        if (group.strokes.size > 1) {
            group.removeLast()
            group.version++
            group.candidates = null
        } else {
            list.remove(group)
        }
        return true
    }

    fun clear() = list.clear()

    /** Leading closed characters whose results are in, in writing order. */
    private fun drainClosed(): List<String> {
        val committed = ArrayList<String>()
        lastCommitted = emptyList()
        while (true) {
            val first = list.firstOrNull() ?: break
            if (!first.closed || first.candidates == null) break
            first.best?.text?.let { text ->
                committed.add(text)
                lastCommitted = first.candidates.orEmpty()
            }
            list.removeAt(0)
        }
        return committed
    }
}
