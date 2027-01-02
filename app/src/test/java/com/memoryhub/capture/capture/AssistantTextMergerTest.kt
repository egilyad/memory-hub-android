package com.memoryhub.capture.capture

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AssistantTextMergerTest {
    @Test
    fun appendsNewVisiblePartWhenSnapshotsOverlap() {
        val first = "The beginning of a long assistant answer. " +
            "This is the shared passage between snapshots."
        val second = "This is the shared passage between snapshots. " +
            "Here is the continuation."

        assertEquals(
            first + " Here is the continuation.",
            AssistantTextMerger.merge(first, second)
        )
    }

    @Test
    fun keepsLongerSnapshotWhenIncomingIsOnlyItsVisibleSubset() {
        val complete = "A complete answer with an opening, middle, and ending."
        assertEquals(complete, AssistantTextMerger.merge(
            complete,
            "opening, middle"
        ))
    }

    @Test
    fun acceptsIncomingSnapshotThatContainsExistingText() {
        val old = "The answer starts here."
        val updated = "The answer starts here. It now has the complete ending."
        assertEquals(updated, AssistantTextMerger.merge(old, updated))
    }

    @Test
    fun mergesInReverseOrderWhenUserScrollsBackUp() {
        val lower = "Continuation of the response after the shared passage."
        val upper = "The earlier part of the response, including the shared passage."
        val first = "The shared passage. " + lower
        val second = upper + " The shared passage."

        assertEquals(
            second + lower.removePrefix("Continuation"),
            AssistantTextMerger.merge(first, second)
        )
    }

    @Test
    fun refusesToGuessWhenThereIsNoOverlap() {
        assertNull(
            AssistantTextMerger.merge(
                "A first unrelated visible section of the response.",
                "A completely different visible section with no shared boundary."
            )
        )
    }

    @Test
    fun overlapProducesPositiveSimilarity() {
        val first = "Start of response. " +
            "This exact passage is repeated between visible snapshots."
        val second = "This exact passage is repeated between visible snapshots. " +
            "End of response."

        assertEquals(true, AssistantTextMerger.similarity(first, second) > 0.0)
    }
}
