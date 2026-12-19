package ly.anoma.hex.handwriting

/**
 * Groups strokes of continuous or overlapping (叠写) Chinese handwriting into characters.
 *
 * A new stroke starts a new character when:
 * - it begins at least [pauseMs] after the previous stroke ended (a pause marks a character end, even
 *   when the next character is written on top of the previous one), or
 * - it lands farther than the character's own bounds allow: left-right radicals of one character (你, 明) may
 *   sit apart while their joined box stays roughly square, vertically stacked strokes (二, 三) may share a
 *   horizontal span, and two characters written side by side are wider than tall and split by position.
 *
 * Otherwise it joins the current character, so a character written in several strokes stays one group.
 * Pure rules, no Android types: unit tests pin the behaviour.
 */
internal class HandwritingSegmenter(
    private val pauseMs: Long = DEFAULT_PAUSE_MS,
    private val marginShare: Float = DEFAULT_MARGIN_SHARE,
    private val overlayPauseMs: Long = OVERLAY_PAUSE_MS,
) {
    internal data class Group(val strokes: List<InkStroke>, val bounds: InkBounds)

    /** 叠写: a new stroke written over a settled character starts the next one even before [pauseMs] has
     * passed, as long as most of its samples lie inside the previous character's box. */
    fun overlays(bounds: InkBounds, lastEnd: Long, stroke: InkStroke, canvasMin: Float): Boolean {
        if (stroke.startTime - lastEnd < overlayPauseMs) return false
        val pad = canvasMin.coerceAtLeast(1f) * 0.08f
        val points = stroke.points
        if (points.isEmpty()) return false
        val inside = points.count { it.x in bounds.left - pad..bounds.right + pad && it.y in bounds.top - pad..bounds.bottom + pad }
        return inside >= points.size * 0.6f
    }

    /** Whether [stroke] continues the character with [bounds] ending at [lastEnd]. */
    fun joins(bounds: InkBounds, lastEnd: Long, stroke: InkStroke, canvasMin: Float): Boolean {
        if (stroke.startTime - lastEnd >= pauseMs) return false
        val other = stroke.bounds
        val base = canvasMin.coerceAtLeast(1f) * marginShare
        val dx = maxOf(bounds.left - other.right, other.left - bounds.right, 0f)
        val dy = maxOf(bounds.top - other.bottom, other.top - bounds.bottom, 0f)
        val union = bounds.union(other)
        val overlapX = minOf(bounds.right, other.right) - maxOf(bounds.left, other.left)
        val minWidth = minOf(bounds.width, other.width).coerceAtLeast(1f)
        // Vertically stacked strokes inside one character (二, 三): allow a gap while they share a span.
        if (dy > base) {
            if (overlapX < minWidth * 0.3f || dy > minWidth * 0.9f) return false
            if (union.height > 0f && union.width < union.height * 0.5f) return false
        }
        if (dx <= base) return true
        // Left-right radicals of one character may sit apart; two characters side by side are wider than tall.
        val allowed = maxOf(base, minOf(union.width, union.height) * 0.7f)
        return dx <= allowed && (union.height <= 0f || union.width <= union.height * 1.5f)
    }

    fun segment(strokes: List<InkStroke>, canvasMin: Float): List<Group> {
        if (strokes.isEmpty()) return emptyList()
        val groups = ArrayList<ArrayList<InkStroke>>()
        var lastEnd = Long.MIN_VALUE
        for (stroke in strokes) {
            val current = groups.lastOrNull()
            if (current != null && joins(InkBounds.unionOf(current), lastEnd, stroke, canvasMin)) current.add(stroke)
            else groups.add(arrayListOf(stroke))
            lastEnd = maxOf(lastEnd, stroke.endTime)
        }
        return groups.map { Group(it, InkBounds.unionOf(it)) }
    }

    internal companion object {
        const val DEFAULT_PAUSE_MS = 650L
        const val DEFAULT_MARGIN_SHARE = 0.05f
        const val OVERLAY_PAUSE_MS = 200L
    }
}
