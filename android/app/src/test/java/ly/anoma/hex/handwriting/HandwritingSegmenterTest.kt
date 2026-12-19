package ly.anoma.hex.handwriting

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HandwritingSegmenterTest {
    private fun stroke(x: Float, y: Float, start: Long, end: Long = start + 60L) = InkStroke(listOf(
        InkPoint(x, y, start), InkPoint(x + 40f, y + 4f, (start + end) / 2), InkPoint(x + 80f, y, end)))

    // A character is written in three short strokes close together and without a pause: one group.
    @Test fun strokesCloseTogetherAndQuicklyStayOneCharacter() {
        val groups = HandwritingSegmenter().segment(listOf(
            stroke(100f, 100f, 0L), stroke(110f, 130f, 120L), stroke(100f, 160f, 240L)), canvasMin = 800f)
        assertEquals(1, groups.size)
        assertEquals(3, groups[0].strokes.size)
    }

    // A character written in two strokes with a gap inside it (like 二): still one character with no long pause.
    @Test fun verticallySeparatedStrokesInsideOneCharacterJoin() {
        val groups = HandwritingSegmenter().segment(listOf(
            stroke(100f, 100f, 0L), stroke(100f, 140f, 150L)), canvasMin = 800f)
        assertEquals(1, groups.size)
    }

    // 叠写: a new character written on top of the previous one, after a pause, is split by time.
    @Test fun pauseSplitsAnOverlappingCharacter() {
        val groups = HandwritingSegmenter(pauseMs = 450L).segment(listOf(
            stroke(100f, 100f, 0L, 80L), stroke(104f, 106f, 600L, 660L)), canvasMin = 800f)
        assertEquals(2, groups.size)
        assertEquals(1, groups[0].strokes.size)
        assertEquals(1, groups[1].strokes.size)
    }

    // 你: the left radical and right part sit apart horizontally but stay one character (not 个尔).
    @Test fun leftRightRadicalsJoinWithoutPause() {
        val tall = { x: Float, y: Float, start: Long, end: Long ->
            InkStroke(listOf(InkPoint(x, y, start), InkPoint(x + 18f, y + 70f, start + 40), InkPoint(x, y + 140f, end)))
        }
        val groups = HandwritingSegmenter().segment(listOf(
            tall(100f, 100f, 0L, 120L), tall(170f, 100f, 200L, 320L)), canvasMin = 800f)
        assertEquals(1, groups.size)
        assertEquals(2, groups.single().strokes.size)
    }

    // 三: horizontally-stacked strokes with a larger vertical gap are still one character.
    @Test fun verticalStrokesWithWiderGapJoin() {
        val bar = { y: Float, start: Long ->
            InkStroke(listOf(InkPoint(100f, y, start), InkPoint(175f, y + 2f, start + 30), InkPoint(250f, y, start + 60)))
        }
        val groups = HandwritingSegmenter().segment(listOf(
            bar(100f, 0L), bar(220f, 100L)), canvasMin = 800f)
        assertEquals(1, groups.size)
        assertEquals(2, groups.single().strokes.size)
    }

    // Characters written side by side without pause: split by position.
    @Test fun charactersWrittenSideBySideWithoutPauseSplit() {
        val groups = HandwritingSegmenter(marginShare = 0.05f).segment(listOf(
            stroke(100f, 100f, 0L), stroke(400f, 100f, 90L)), canvasMin = 800f)
        assertEquals(2, groups.size)
        assertEquals(100f, groups[0].bounds.left, 0.01f)
        assertEquals(400f, groups[1].bounds.left, 0.01f)
    }

    // Bounds cover every stroke of the group.
    @Test fun groupBoundsCoverAllItsStrokes() {
        val groups = HandwritingSegmenter().segment(listOf(
            stroke(100f, 100f, 0L), stroke(120f, 128f, 120L)), canvasMin = 800f)
        assertEquals(1, groups.size)
        assertEquals(100f, groups[0].bounds.left, 0.01f)
        assertEquals(100f, groups[0].bounds.top, 0.01f)
        assertEquals(200f, groups[0].bounds.right, 0.01f)
        assertEquals(132f, groups[0].bounds.bottom, 0.01f)
    }

    @Test fun emptyInputHasNoGroups() {
        assertTrue(HandwritingSegmenter().segment(emptyList(), 800f).isEmpty())
    }

    // The default pause is short enough to auto-finish promptly but still joins a quick second stroke of one character.
    @Test fun defaultPauseJoinsQuickStrokeAndSplitsAfterFinishPause() {
        val quick = HandwritingSegmenter().segment(listOf(
            stroke(100f, 100f, 0L, 80L), stroke(104f, 106f, 380L, 440L)), canvasMin = 800f)
        assertEquals(1, quick.size)
        assertEquals(2, quick.single().strokes.size)

        val paused = HandwritingSegmenter().segment(listOf(
            stroke(100f, 100f, 0L, 80L),
            stroke(104f, 106f, 380L + HandwritingSegmenter.DEFAULT_PAUSE_MS, 440L + HandwritingSegmenter.DEFAULT_PAUSE_MS)),
            canvasMin = 800f)
        assertEquals(2, paused.size)
    }
}
