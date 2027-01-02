package com.memoryhub.capture.capture

/**
 * Merges overlapping visible snapshots of one assistant response.
 *
 * Accessibility only exposes the currently visible portion of a long response.
 * This helper joins adjacent snapshots when their text overlaps, and refuses
 * to guess when two snapshots have no reliable textual boundary.
 */
internal object AssistantTextMerger {
    private const val MIN_OVERLAP_CHARS = 32

    fun similarity(first: String, second: String): Double {
        val a = first.trim()
        val b = second.trim()
        if (a.isEmpty() || b.isEmpty()) return 0.0
        if (a.contains(b) || b.contains(a)) return 1.0

        val overlap = maxOf(
            longestSuffixPrefix(a, b),
            longestSuffixPrefix(b, a)
        )
        if (overlap < MIN_OVERLAP_CHARS) return 0.0

        return overlap.toDouble() / minOf(a.length, b.length).toDouble()
    }

    /**
     * Returns the combined text when containment or a sufficiently long
     * suffix/prefix overlap proves continuity. Returns null otherwise.
     */
    fun merge(existing: String, incoming: String): String? {
        val first = existing.trim()
        val second = incoming.trim()
        if (first.isEmpty()) return second
        if (second.isEmpty()) return first
        if (first.contains(second)) return first
        if (second.contains(first)) return second

        val forward = longestSuffixPrefix(first, second)
        if (forward >= MIN_OVERLAP_CHARS) {
            return first + second.substring(forward)
        }

        val reverse = longestSuffixPrefix(second, first)
        if (reverse >= MIN_OVERLAP_CHARS) {
            return second + first.substring(reverse)
        }

        return null
    }

    private fun longestSuffixPrefix(first: String, second: String): Int {
        val limit = minOf(first.length, second.length)
        for (length in limit downTo MIN_OVERLAP_CHARS) {
            if (first.regionMatches(
                    firstOffset = first.length - length,
                    other = second,
                    otherOffset = 0,
                    length = length,
                    ignoreCase = false
                )
            ) {
                return length
            }
        }
        return 0
    }
}
