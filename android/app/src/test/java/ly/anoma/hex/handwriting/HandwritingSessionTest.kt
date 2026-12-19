package ly.anoma.hex.handwriting

import ly.anoma.hex.handwriting.HandwritingRecognizer.Candidate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HandwritingSessionTest {
    private val canvas = 800f

    private fun stroke(x: Float, y: Float, start: Long, end: Long = start + 60L) = InkStroke(listOf(
        InkPoint(x, y, start), InkPoint(x + 40f, y + 4f, (start + end) / 2), InkPoint(x + 80f, y, end)))

    // 叠写: once the previous character has a result, writing the next one over it commits the best at once.
    @Test fun nextStackedStrokeCommitsSettledBestEvenWhenUnsure() {
        val session = HandwritingSession()
        val first = session.addStroke(stroke(100f, 100f, 0L), canvas)
        val update = session.applyResult(first.group.id, first.group.version, listOf(Candidate("你", 0.2f), Candidate("好", 0.1f)))
        assertEquals(emptyList<String>(), update?.committed)

        val next = session.addStroke(stroke(104f, 106f, 800L), canvas)
        assertFalse(next.joined)
        assertEquals(listOf("你"), next.committed)
        assertEquals(1, session.groups.size)
        assertTrue(session.groups.single() === next.group)
    }

    // 叠写 while the previous character is still being recognized: the new stroke is its own character,
    // and the previous best is typed the moment its result arrives, never merged into the new ink.
    @Test fun strokeWhileRecognizingStartsNewCharacterAndCommitsWhenResultArrives() {
        val session = HandwritingSession()
        val first = session.addStroke(stroke(100f, 100f, 0L), canvas)
        val next = session.addStroke(stroke(104f, 106f, 800L), canvas)
        assertFalse(next.joined)
        assertTrue(next.committed.isEmpty())
        assertEquals(2, session.groups.size)
        assertTrue(first.group.closed)
        assertTrue(session.active === next.group)

        val late = session.applyResult(first.group.id, first.group.version, listOf(Candidate("好", 0.95f)))
        assertEquals(listOf("好"), late?.committed)
        assertEquals(1, session.groups.size)
        assertTrue(session.active === next.group)
    }

    // 叠写: a confident settled character lets the next overlaid stroke start a new character before the long pause.
    @Test fun confidentOverlaidStrokeStartsNextCharacterEarly() {
        val session = HandwritingSession()
        val first = session.addStroke(stroke(100f, 100f, 0L, 80L), canvas)
        session.applyResult(first.group.id, first.group.version, listOf(Candidate("你", 0.95f), Candidate("好", 0.01f)))
        val next = session.addStroke(stroke(104f, 106f, 320L, 380L), canvas)
        assertFalse(next.joined)
        assertEquals(listOf("你"), next.committed)
        assertEquals(1, session.groups.size)
        assertTrue(session.active === next.group)
    }

    // A character written in several quick strokes stays one group and drops its old candidates.
    @Test fun quickStrokeJoinsCharacterAndResetsCandidates() {
        val session = HandwritingSession()
        val first = session.addStroke(stroke(100f, 100f, 0L), canvas)
        val version = first.group.version
        session.applyResult(first.group.id, version, listOf(Candidate("一", 0.9f)))

        val second = session.addStroke(stroke(108f, 130f, 120L), canvas)
        assertTrue(second.joined)
        assertTrue(second.committed.isEmpty())
        assertEquals(2, second.group.strokes.size)
        assertTrue(second.group.version > version)
        assertNull(second.group.candidates)
        assertTrue(session.activeCandidates.isEmpty())
    }

    // Characters written beside each other split by position, even with no pause, and never commit out of order.
    @Test fun closedCharactersCommitInWritingOrderWhenResultsArriveOutOfOrder() {
        val session = HandwritingSession()
        val a = session.addStroke(stroke(100f, 100f, 0L), canvas).group
        val b = session.addStroke(stroke(400f, 100f, 90L), canvas).group
        val c = session.addStroke(stroke(700f, 100f, 180L), canvas).group
        assertEquals(3, session.groups.size)

        val forB = session.applyResult(b.id, b.version, listOf(Candidate("好", 0.9f)))
        assertEquals(emptyList<String>(), forB?.committed)
        assertEquals(3, session.groups.size)

        val forA = session.applyResult(a.id, a.version, listOf(Candidate("你", 0.9f)))
        assertEquals(listOf("你", "好"), forA?.committed)
        assertEquals(1, session.groups.size)
        assertTrue(session.active === c)
    }

    @Test fun closedCharacterWithNoCandidateIsDroppedWithoutTyping() {
        val session = HandwritingSession()
        val a = session.addStroke(stroke(100f, 100f, 0L), canvas).group
        session.addStroke(stroke(400f, 100f, 90L), canvas)
        val update = session.applyResult(a.id, a.version, emptyList())
        assertEquals(emptyList<String>(), update?.committed)
        assertEquals(1, session.groups.size)
    }

    @Test fun staleResultIsIgnored() {
        val session = HandwritingSession()
        val first = session.addStroke(stroke(100f, 100f, 0L), canvas)
        val oldVersion = first.group.version
        session.addStroke(stroke(108f, 130f, 120L), canvas)
        assertNull(session.applyResult(first.group.id, oldVersion, listOf(Candidate("你", 0.9f))))
    }

    @Test fun backspaceRemovesInkStrokesBeforeLeavingNoInk() {
        val session = HandwritingSession()
        session.addStroke(stroke(100f, 100f, 0L), canvas)
        session.addStroke(stroke(108f, 130f, 120L), canvas)
        assertTrue(session.removeLastStroke())
        assertEquals(1, session.groups.single().strokes.size)
        assertTrue(session.removeLastStroke())
        assertTrue(session.isEmpty)
        assertFalse(session.removeLastStroke())
    }

    // The open character is finished by a pause: its best is typed, its ink leaves the pad, and its
    // candidates stay available for a one-tap correction.
    @Test fun finishingActiveCommitsBestAndClearsInk() {
        val session = HandwritingSession()
        val first = session.addStroke(stroke(100f, 100f, 0L), canvas)
        val candidates = listOf(Candidate("你", 0.8f), Candidate("好", 0.1f))
        session.applyResult(first.group.id, first.group.version, candidates)
        assertEquals(1, session.visibleStrokes.size)

        assertEquals(listOf("你"), session.finishActive())
        assertTrue(session.isEmpty)
        assertTrue(session.visibleStrokes.isEmpty())
        assertEquals(candidates, session.lastCommittedCandidates)
    }

    // A character finished before recognition returns clears its ink at once and commits when the result arrives.
    @Test fun finishingBeforeResultClearsInkAndCommitsLater() {
        val session = HandwritingSession()
        val first = session.addStroke(stroke(100f, 100f, 0L), canvas)
        assertTrue(session.finishActive().isEmpty())
        assertNull(session.active)
        assertTrue(session.visibleStrokes.isEmpty())
        assertTrue(first.group.closed)

        val late = session.applyResult(first.group.id, first.group.version, listOf(Candidate("好", 0.9f)))
        assertEquals(listOf("好"), late?.committed)
        assertTrue(session.isEmpty)
        assertEquals("好", session.lastCommittedCandidates.single().text)
    }

    // 叠写 after the pause: the next stroke on the same spot is a fresh character, never merged into the finished one.
    @Test fun strokeAfterFinishStartsFreshCharacterEvenOnSameSpot() {
        val session = HandwritingSession()
        val first = session.addStroke(stroke(100f, 100f, 0L), canvas)
        session.applyResult(first.group.id, first.group.version, listOf(Candidate("你", 0.9f)))
        assertEquals(listOf("你"), session.finishActive())

        val next = session.addStroke(stroke(104f, 106f, 400L), canvas)
        assertFalse(next.joined)
        assertTrue(next.committed.isEmpty())
        assertEquals(1, session.groups.size)
        assertTrue(session.groups.single() === next.group)
    }

    // Finished ink is hidden while earlier characters are still waiting for results; all commit in writing order.
    @Test fun finishedCharactersStayHiddenAndCommitInOrder() {
        val session = HandwritingSession()
        val a = session.addStroke(stroke(100f, 100f, 0L), canvas).group
        val b = session.addStroke(stroke(104f, 106f, 800L), canvas).group
        val c = session.addStroke(stroke(108f, 108f, 1600L), canvas).group
        session.applyResult(b.id, b.version, listOf(Candidate("好", 0.9f)))
        session.applyResult(c.id, c.version, listOf(Candidate("三", 0.9f)))
        assertTrue(session.finishActive().isEmpty())
        assertTrue(session.visibleStrokes.isEmpty())
        assertEquals(3, session.groups.size)

        val late = session.applyResult(a.id, a.version, listOf(Candidate("你", 0.9f), Candidate("他", 0.2f)))
        assertEquals(listOf("你", "好", "三"), late?.committed)
        assertEquals(Candidate("三", 0.9f), session.lastCommittedCandidates.single())
        assertTrue(session.isEmpty)
    }

    // A closed character without its own ink visible does not keep the next open character's ink hidden.
    @Test fun visibleInkBelongsToOpenCharacterOnly() {
        val session = HandwritingSession()
        session.addStroke(stroke(100f, 100f, 0L), canvas)
        val next = session.addStroke(stroke(400f, 100f, 90L), canvas)
        assertEquals(1, session.visibleStrokes.size)
        assertEquals(next.group.strokes, session.visibleStrokes)
    }

    @Test fun takeActiveBestReturnsTopCandidateAndRemovesTheCharacter() {
        val session = HandwritingSession()
        val first = session.addStroke(stroke(100f, 100f, 0L), canvas)
        session.applyResult(first.group.id, first.group.version, listOf(Candidate("你", 0.8f), Candidate("好", 0.1f)))
        assertEquals("你", session.takeActiveBest())
        assertTrue(session.isEmpty)
        assertNull(session.takeActiveBest())
    }
}
