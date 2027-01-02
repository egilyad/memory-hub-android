package com.memoryhub.capture.capture

/**
 * Merges visible snapshots only when their text provides strong evidence
 * that they belong to the same logical assistant response.
 *
 * Short shared prefixes and short contained fragments are not identity
 * evidence. Exact short snapshots remain stable, but callers should also
 * check screen position before treating them as the same logical message.
 */
internal object AssistantTextMerger {
    private const val MIN_OVERLAP_CHARS = 40

    fun similarity(first: String, second: String): Double {
        val a = normalize(first)
        val b = normalize(second)
        if (a.isEmpty() || b.isEmpty()) return 0.0
        if (a == b) return 1.0

        val shorterLength = minOf(a.length, b.length)
        if (a.contains(b) || b.contains(a)) {
            return if (shorterLength >= MIN_OVERLAP_CHARS) 1.0 else 0.0
        }

        val overlap = maxOf(
            longestSuffixPrefix(a, b),
            longestSuffixPrefix(b, a)
        )
        if (overlap < MIN_OVERLAP_CHARS) return 0.0

        return overlap.toDouble() / shorterLength.toDouble()
    }

    /**
     * Returns the combined text only when containment or a suffix/prefix
     * overlap of at least MIN_OVERLAP_CHARS proves continuity.
     */
    fun merge(existing: String, incoming: String): String? {
        val first = normalize(existing)
        val second = normalize(incoming)
        if (first.isEmpty()) return second
        if (second.isEmpty()) return first
        if (first == second) return first

        val shorterLength = minOf(first.length, second.length)
        if (first.contains(second) || second.contains(first)) {
            if (shorterLength < MIN_OVERLAP_CHARS) return null
            return if (first.length >= second.length) first else second
        }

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

    private fun normalize(value: String): String = value
        .replace("\r\n", "\n")
        .replace('\r', '\n')
        .trim()

    private fun longestSuffixPrefix(first: String, second: String): Int {
        val limit = minOf(first.length, second.length)
        for (length in limit downTo MIN_OVERLAP_CHARS) {
            if (first.regionMatches(
                    thisOffset = first.length - length,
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
