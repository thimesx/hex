package ly.anoma.hex.handwriting

/** One finger or stylus sample on the handwriting pad, in view pixels, with its event time in ms. */
internal data class InkPoint(val x: Float, val y: Float, val t: Long)

/** One pen stroke from touch-down to touch-up. */
internal data class InkStroke(val points: List<InkPoint>) {
    val startTime: Long get() = points.firstOrNull()?.t ?: 0L
    val endTime: Long get() = points.lastOrNull()?.t ?: startTime
    val bounds: InkBounds get() = InkBounds.of(points)
}

/** The rectangle a stroke or a group of strokes spans. */
internal data class InkBounds(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val width: Float get() = (right - left).coerceAtLeast(0f)
    val height: Float get() = (bottom - top).coerceAtLeast(0f)

    fun union(other: InkBounds) = InkBounds(
        minOf(left, other.left), minOf(top, other.top), maxOf(right, other.right), maxOf(bottom, other.bottom))

    /** Whether [other] lies within [margin] of this rectangle on both axes (overlapping counts as inside). */
    fun within(other: InkBounds, margin: Float): Boolean {
        val dx = maxOf(left - other.right, other.left - right, 0f)
        val dy = maxOf(top - other.bottom, other.top - bottom, 0f)
        return dx <= margin && dy <= margin
    }

    companion object {
        fun of(points: List<InkPoint>): InkBounds {
            if (points.isEmpty()) return InkBounds(0f, 0f, 0f, 0f)
            var left = points[0].x; var right = left
            var top = points[0].y; var bottom = top
            for (i in 1 until points.size) {
                val p = points[i]
                if (p.x < left) left = p.x
                if (p.x > right) right = p.x
                if (p.y < top) top = p.y
                if (p.y > bottom) bottom = p.y
            }
            return InkBounds(left, top, right, bottom)
        }

        fun unionOf(strokes: List<InkStroke>): InkBounds =
            strokes.drop(1).fold(strokes.first().bounds) { b, s -> b.union(s.bounds) }
    }
}
