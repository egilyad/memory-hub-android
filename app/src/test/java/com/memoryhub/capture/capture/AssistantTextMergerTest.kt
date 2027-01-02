package com.memoryhub.capture.capture

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AssistantTextMergerTest {
    @Test
    fun appendsNewVisiblePartWhenSnapshotsOverlap() {
        val shared = "This is the shared passage between snapshots and it is long enough."
        val first = "The beginning of a long assistant answer. $shared"
        val second = "$shared Here is the continuation."

        assertEquals(
            "The beginning of a long assistant answer. $shared Here is the continuation.",
            AssistantTextMerger.merge(first, second)
        )
    }

    @Test
    fun keepsLongerSnapshotWhenIncomingIsALongContainedViewport() {
        val complete = "A complete answer with an opening, middle, and ending that is sufficiently long."
        val fragment = "opening, middle, and ending that is sufficiently long"
        assertEquals(complete, AssistantTextMerger.merge(complete, fragment))
    }

    @Test
    fun acceptsIncomingSnapshotThatContainsLongExistingText() {
        val old = "The answer starts here and this opening passage is long enough to be reliable."
        val updated = "$old It now has the complete ending."
        assertEquals(updated, AssistantTextMerger.merge(old, updated))
    }

    @Test
    fun mergesInReverseOrderWhenUserScrollsBackUp() {
        val shared = "This is the shared passage that connects both viewport snapshots and is long enough."
        val first = "$shared Here is the later continuation."
        val second = "Here is the earlier introduction. $shared"

        assertEquals(
            "$second${first.removePrefix(shared)}",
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
        val shared = "This exact passage is repeated between visible snapshots and is long enough."
        val first = "Start of response. $shared"
        val second = "$shared End of response."
        assertEquals(true, AssistantTextMerger.similarity(first, second) > 0.0)
    }

    @Test
    fun shortCommonPrefixDoesNotIdentifyDifferentMessages() {
        val first = "Hello there, this is answer A."
        val second = "Hello there, this is answer B."
        assertEquals(0.0, AssistantTextMerger.similarity(first, second), 0.0)
        assertNull(AssistantTextMerger.merge(first, second))
    }

    @Test
    fun shortPrefixDoesNotIdentifyGrowingMessage() {
        assertEquals(
            0.0,
            AssistantTextMerger.similarity(
                "Hello",
                "Hello, this is a different complete answer."
            ),
            0.0
        )
        assertNull(
            AssistantTextMerger.merge(
                "Hello",
                "Hello, this is a different complete answer."
            )
        )
    }

    @Test
    fun exactShortSnapshotRemainsStable() {
        assertEquals(1.0, AssistantTextMerger.similarity("Ок", "Ок"), 0.0)
        assertEquals("Ок", AssistantTextMerger.merge("Ок", "Ок"))
    }

    @Test
    fun shortContainedFragmentIsNotIdentityEvidence() {
        val complete = "A long response that contains a tiny word somewhere in its text."
        assertEquals(0.0, AssistantTextMerger.similarity(complete, "tiny"), 0.0)
        assertNull(AssistantTextMerger.merge(complete, "tiny"))
    }

    @Test
    fun unrelatedShortRepliesDoNotJoin() {
        assertEquals(0.0, AssistantTextMerger.similarity("Да", "Нет"), 0.0)
        assertNull(AssistantTextMerger.merge("Да", "Нет"))
    }

    @Test
    fun normalizesLineEndingsBeforeComparing() {
        val value = "First paragraph with enough content to exceed the required threshold.\r\nSecond paragraph."
        assertEquals(value.replace("\r\n", "\n"), AssistantTextMerger.merge(value, value.replace("\r\n", "\n")))
    }
}
