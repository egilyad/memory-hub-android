package com.memoryhub.capture.capture

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo

/**
 * Debug-only structural inspection of ChatGPT's Accessibility tree.
 *
 * Conversation text is never written to the diagnostic report. Only node
 * structure, resource IDs, bounds, and text lengths are recorded.
 */
internal object ChatGptResponseExtractor {
    data class DiagnosticSnapshot(
        val signature: String,
        val report: String
    )

    private const val MAX_VISITED_NODES = 600
    private const val MAX_REPORTED_NODES = 90
    private const val MAX_DEPTH = 18

    fun isReadAloudLabel(value: String): Boolean {
        val normalized = value
            .trim()
            .lowercase()
            .replace(Regex("\\s+"), " ")

        return normalized.contains("read aloud") ||
            normalized.contains("прочитать вслух")
    }

    fun inspect(root: AccessibilityNodeInfo): DiagnosticSnapshot {
        val anchorPaths = mutableListOf<String>()
        val nodeLines = mutableListOf<String>()
        var visitedNodes = 0

        fun describe(node: AccessibilityNodeInfo, depth: Int): String {
            val bounds = Rect()
            node.getBoundsInScreen(bounds)

            val className = node.className?.toString()
                ?.substringAfterLast('.')
                .orEmpty()
                .ifBlank { "unknown" }
            val viewId = node.viewIdResourceName.orEmpty()
                .ifBlank { "-" }
            val textLength = node.text?.length ?: 0
            val description = node.contentDescription?.toString().orEmpty()
            val action = when {
                isReadAloudLabel(description) || isReadAloudLabel(node.text?.toString().orEmpty()) ->
                    "read-aloud"
                description.equals("copy", ignoreCase = true) ||
                    description.equals("скопировать", ignoreCase = true) -> "copy"
                description.equals("share", ignoreCase = true) ||
                    description.equals("поделиться", ignoreCase = true) -> "share"
                description.equals("stop", ignoreCase = true) ||
                    description.equals("stop generating", ignoreCase = true) ||
                    description.equals("остановить", ignoreCase = true) -> "stop"
                else -> "-"
            }

            return "depth=$depth class=$className id=$viewId action=$action " +
                "clickable=${node.isClickable} children=${node.childCount} " +
                "textLength=$textLength bounds=[${bounds.left},${bounds.top}," +
                "${bounds.right},${bounds.bottom}]"
        }

        fun visit(
            node: AccessibilityNodeInfo,
            depth: Int,
            ancestors: List<String>
        ) {
            if (visitedNodes >= MAX_VISITED_NODES || depth > MAX_DEPTH) return
            visitedNodes++

            val line = describe(node, depth)
            val path = ancestors + line
            val label = listOf(
                node.text?.toString().orEmpty(),
                node.contentDescription?.toString().orEmpty()
            ).joinToString(" ")

            if (isReadAloudLabel(label)) {
                anchorPaths.add(path.takeLast(7).joinToString("\n  "))
            }

            val className = node.className?.toString().orEmpty()
            if (
                node.isClickable ||
                node.isFocusable ||
                !node.viewIdResourceName.isNullOrBlank() ||
                className.endsWith("TextView") ||
                className.contains("Button")
            ) {
                if (nodeLines.size < MAX_REPORTED_NODES) {
                    nodeLines.add(line)
                }
            }

            for (index in 0 until node.childCount) {
                if (visitedNodes >= MAX_VISITED_NODES) break
                val child = node.getChild(index) ?: continue
                try {
                    visit(child, depth + 1, path)
                } finally {
                    child.recycle()
                }
            }
        }

        visit(root, 0, emptyList())

        val report = buildString {
            appendLine("# ChatGPT Accessibility tree diagnostic")
            appendLine()
            appendLine("Read aloud anchor: ${if (anchorPaths.isEmpty()) "NOT FOUND" else "FOUND (${anchorPaths.size})"}")
            appendLine("Visited nodes: $visitedNodes")
            appendLine("Private conversation text: NOT INCLUDED")
            appendLine()

            if (anchorPaths.isNotEmpty()) {
                appendLine("## Read aloud ancestor paths")
                anchorPaths.forEachIndexed { index, path ->
                    appendLine()
                    appendLine("### Anchor ${index + 1}")
                    appendLine("  $path")
                }
            }

            appendLine()
            appendLine("## Interactive and text node structure")
            nodeLines.forEach { appendLine("- $it") }

            if (visitedNodes >= MAX_VISITED_NODES) {
                appendLine()
                appendLine("_Traversal capped at $MAX_VISITED_NODES nodes._")
            }
            if (nodeLines.size >= MAX_REPORTED_NODES) {
                appendLine()
                appendLine("_Node listing capped at $MAX_REPORTED_NODES entries._")
            }
        }.trim()

        return DiagnosticSnapshot(
            signature = report.hashCode().toString(),
            report = report
        )
    }
}
