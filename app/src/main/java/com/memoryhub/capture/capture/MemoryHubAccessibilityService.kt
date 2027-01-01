
package com.memoryhub.capture.capture

import android.accessibilityservice.AccessibilityService
import android.graphics.Rect
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.os.Handler
import android.os.Looper
import android.util.Log
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.UUID

class MemoryHubAccessibilityService : AccessibilityService() {

    companion object {
        const val PREFS_NAME = "memory_hub_prefs"
        const val KEY_COUNT = "capture_count"
        const val KEY_LAST_TEXT = "last_captured_text"
        const val CAPTURE_FILE = "captured_messages.jsonl"

        private const val TAG = "MemoryHubService"
        private const val TARGET_PACKAGE = "com.openai.chatgpt"
        private const val MAX_HASHES = 3000
        private const val MAX_TEXT_LENGTH = 20000
        private const val DEBOUNCE_MS = 2200L
        private const val CONFIRM_DELAY_MS = 900L
        private const val REQUIRED_STABLE_PASSES = 2
        private const val MAX_CONFIRMATION_ATTEMPTS = 4
    }

    private data class MessageCandidate(
        val role: String,
        val text: String,
        val top: Int,
        val bottom: Int
    )

    private data class AssistantSegment(
        val text: String,
        val top: Int,
        val bottom: Int
    )

    private val handler = Handler(Looper.getMainLooper())

    private val prefs by lazy {
        getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
    }

    private val captureFile by lazy {
        File(filesDir, CAPTURE_FILE)
    }

    private val backupFile by lazy {
        File(filesDir, "$CAPTURE_FILE.backup")
    }

    private val previousBackupFile by lazy {
        File(filesDir, "$CAPTURE_FILE.backup.previous")
    }

    private val seenHashes = LinkedHashSet<String>()

    private var lastScheduledPackage: String? = null
    private var lastSnapshotSignature = ""
    private var stablePasses = 0
    private var confirmationAttempts = 0

    private val captureRunnable = Runnable {
        captureVisibleContent()
    }

    override fun onServiceConnected() {
        super.onServiceConnected()

        restoreCaptureFile()
        rebuildIndex()
        updateStatistics()

        Log.i(TAG, "Memory Hub service connected")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) {
            cancelPendingCapture()
            return
        }

        val packageName = event.packageName?.toString()

        if (packageName != TARGET_PACKAGE) {
            cancelPendingCapture()
            return
        }

        when (event.eventType) {
            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED,
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED,
            AccessibilityEvent.TYPE_VIEW_SCROLLED,
            AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED -> {

                lastScheduledPackage = TARGET_PACKAGE
                resetStability()

                handler.removeCallbacks(captureRunnable)
                handler.postDelayed(captureRunnable, DEBOUNCE_MS)
            }
        }
    }

    private fun resetStability() {
        lastSnapshotSignature = ""
        stablePasses = 0
        confirmationAttempts = 0
    }

    private fun cancelPendingCapture() {
        handler.removeCallbacks(captureRunnable)
        lastScheduledPackage = null
        resetStability()
    }

    override fun onInterrupt() {
        cancelPendingCapture()
    }

    override fun onDestroy() {
        cancelPendingCapture()
        super.onDestroy()
    }

    private fun isTargetPackage(
        node: AccessibilityNodeInfo?
    ): Boolean {
        return node?.packageName?.toString() == TARGET_PACKAGE
    }

    private fun isTargetAppActive(): Boolean {
        val activeRoot = rootInActiveWindow ?: return false

        return try {
            isTargetPackage(activeRoot)
        } finally {
            activeRoot.recycle()
        }
    }

    private fun captureVisibleContent() {
        if (lastScheduledPackage != TARGET_PACKAGE) return

        val root = rootInActiveWindow ?: return

        try {
            if (!isTargetPackage(root) || !isTargetAppActive()) {
                return
            }

            val candidates = findMessageCandidates(root)

            if (candidates.isEmpty()) {
                resetStability()
                return
            }

            val signature = candidates.joinToString("\n---\n") {
                "${it.role}\n${it.text}"
            }

            if (signature == lastSnapshotSignature) {
                stablePasses++
            } else {
                lastSnapshotSignature = signature
                stablePasses = 1
            }

            confirmationAttempts++

            if (stablePasses < REQUIRED_STABLE_PASSES &&
                confirmationAttempts < MAX_CONFIRMATION_ATTEMPTS
            ) {
                handler.removeCallbacks(captureRunnable)
                handler.postDelayed(
                    captureRunnable,
                    CONFIRM_DELAY_MS
                )
                return
            }

            if (stablePasses < REQUIRED_STABLE_PASSES) {
                return
            }

            if (lastScheduledPackage != TARGET_PACKAGE ||
                !isTargetPackage(root) ||
                !isTargetAppActive()
            ) {
                return
--- More lines available. Use offset=201 to continue reading. Total lines: 725 ---
            }

            val generating = containsGenerationStopControl(root)

            val readyMessages = candidates.filter { candidate ->
                candidate.text.length in 2..MAX_TEXT_LENGTH &&
                    (!generating || candidate.role != "assistant")
            }

            saveMessages(readyMessages)

            resetStability()

        } catch (e: Exception) {
            Log.e(TAG, "Capture failed", e)
        } finally {
            root.recycle()
        }
    }

    private fun findMessageCandidates(
        root: AccessibilityNodeInfo
    ): List<MessageCandidate> {

        val rootBounds = Rect()
        root.getBoundsInScreen(rootBounds)

        val screenWidth = rootBounds.width()
        if (screenWidth <= 0) return emptyList()

        val userMessages = mutableListOf<MessageCandidate>()
        val assistantSegments = mutableListOf<AssistantSegment>()
        val unknownMessages = mutableListOf<MessageCandidate>()

        inspectTree(
            root = root,
            current = root,
            screenWidth = screenWidth,
            userMessages = userMessages,
            assistantSegments = assistantSegments,
            unknownMessages = unknownMessages,
            isRoot = true
        )

        val assistantMessages = mergeAssistantSegments(
            assistantSegments
        )

        return (
            userMessages +
            assistantMessages +
            unknownMessages
        ).sortedBy { it.top }
    }

    private fun inspectTree(
        root: AccessibilityNodeInfo,
        current: AccessibilityNodeInfo,
        screenWidth: Int,
        userMessages: MutableList<MessageCandidate>,
        assistantSegments: MutableList<AssistantSegment>,
        unknownMessages: MutableList<MessageCandidate>,
        isRoot: Boolean
    ) {
        if (current.isEditable || current.isPassword) return

        val bounds = Rect()
        current.getBoundsInScreen(bounds)

        val className = current.className?.toString().orEmpty()

        val isUserContainer =
            !isRoot &&
            className.endsWith("View") &&
            !className.endsWith("TextView") &&
            bounds.left >= screenWidth * 0.45f &&
            bounds.right >= screenWidth * 0.85f &&
            bounds.width() <= screenWidth * 0.72f

        if (isUserContainer) {
            val text = normalizeText(
                collectPlainText(current)
            )

            if (text.length >= 2) {
                userMessages.add(
                    MessageCandidate(
                        role = "user",
                        text = text,
                        top = bounds.top,
                        bottom = bounds.bottom
                    )
                )
            }

            return
        }

        val text = current.text?.toString()?.trim().orEmpty()

        val isTextView = className.endsWith("TextView")

        if (isTextView && text.isNotBlank()) {
            val isAssistantBlock =
                bounds.left <= screenWidth * 0.35f &&
                bounds.width() >= screenWidth * 0.45f

            val isUnknownBlock =
                !isAssistantBlock &&
                bounds.width() >= screenWidth * 0.35f &&
                text.length >= 30

            if (isAssistantBlock && !isLikelyUiLabel(text)) {
                assistantSegments.add(
                    AssistantSegment(
                        text = text,
                        top = bounds.top,
                        bottom = bounds.bottom
                    )
                )
            } else if (isUnknownBlock && !isLikelyUiLabel(text)) {
                unknownMessages.add(
                    MessageCandidate(
                        role = "unknown",
                        text = text,
                        top = bounds.top,
                        bottom = bounds.bottom
                    )
                )
            }
        }

        for (i in 0 until current.childCount) {
            val child = current.getChild(i) ?: continue

            try {
                inspectTree(
                    root = root,
                    current = child,
                    screenWidth = screenWidth,
                    userMessages = userMessages,
                    assistantSegments = assistantSegments,
                    unknownMessages = unknownMessages,
                    isRoot = false
                )
            } finally {
                child.recycle()
            }
        }
    }

    private fun collectPlainText(
        node: AccessibilityNodeInfo?
    ): String {
        if (node == null || node.isEditable || node.isPassword) {
            return ""
        }

        val output = StringBuilder()

        val ownText = node.text?.toString()
        val description = node.contentDescription?.toString()

        if (!ownText.isNullOrBlank()) {
            output.append(ownText).append('\n')
        } else if (!description.isNullOrBlank()) {
            output.append(description).append('\n')
        }

        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue

            try {
                output.append(collectPlainText(child))
            } finally {
                child.recycle()
            }
        }

        return output.toString()
    }

    private fun mergeAssistantSegments(
        segments: List<AssistantSegment>
    ): List<MessageCandidate> {

        if (segments.isEmpty()) return emptyList()

        val sorted = segments.sortedBy { it.top }
        val result = mutableListOf<MessageCandidate>()

        val currentText = StringBuilder()
        var currentTop = sorted.first().top
        var currentBottom = sorted.first().bottom

        for (index in sorted.indices) {
            val segment = sorted[index]

            if (index > 0) {
                val gap = segment.top - currentBottom
--- More lines available. Use offset=401 to continue reading. Total lines: 725 ---

                if (gap > 120) {
                    val mergedText = normalizeText(
                        currentText.toString()
                    )

                    if (mergedText.isNotBlank()) {
                        result.add(
                            MessageCandidate(
                                role = "assistant",
                                text = mergedText,
                                top = currentTop,
                                bottom = currentBottom
                            )
                        )
                    }

                    currentText.clear()
                    currentTop = segment.top
                }
            }

            if (currentText.isNotEmpty()) {
                currentText.append('\n')
            }

            currentText.append(segment.text)
            currentBottom = maxOf(currentBottom, segment.bottom)
        }

        val finalText = normalizeText(currentText.toString())

        if (finalText.isNotBlank()) {
            result.add(
                MessageCandidate(
                    role = "assistant",
                    text = finalText,
                    top = currentTop,
                    bottom = currentBottom
                )
            )
        }

        return result
    }

    private fun isLikelyUiLabel(text: String): Boolean {
        val value = text.trim().lowercase()

        val labels = listOf(
            "chatgpt",
            "новый чат",
            "ответить chatgpt",
            "хороший ответ",
            "плохой ответ",
            "скопировать",
            "копировать",
            "поделиться",
            "прочитать вслух",
            "остановить",
            "сообщение",
            "обработка заняла"
        )

        return labels.any { value.startsWith(it) }
    }

    private fun containsGenerationStopControl(
        node: AccessibilityNodeInfo?
    ): Boolean {
        if (node == null) return false

        val text = node.text?.toString().orEmpty().lowercase()
        val description =
            node.contentDescription?.toString().orEmpty().lowercase()

        if (
            text == "остановить" ||
            text == "stop generating" ||
            description == "остановить" ||
            description == "stop generating"
        ) {
            return true
        }

        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue

            try {
                if (containsGenerationStopControl(child)) {
                    return true
                }
            } finally {
                child.recycle()
            }
        }

        return false
    }

    private fun normalizeText(value: String): String {
        return value
            .replace('\u00A0', ' ')
            .lines()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .joinToString("\n")
            .trim()
    }

    private fun hashText(text: String): String {
        val bytes = MessageDigest
            .getInstance("SHA-256")
            .digest(text.toByteArray(Charsets.UTF_8))

        return bytes.joinToString("") {
            "%02x".format(it)
        }
    }

    @Synchronized
    private fun saveMessages(
        messages: List<MessageCandidate>
    ) {
        if (messages.isEmpty()) return

        try {
            val now = System.currentTimeMillis()
            val newLines = mutableListOf<String>()
            var lastSavedText: String? = null

            for (message in messages) {
                val text = message.text.trim()

                if (text.length !in 2..MAX_TEXT_LENGTH) continue

                val hash = hashText(
                    "${message.role}\n$text"
                )

                if (seenHashes.contains(hash)) continue

                val json = JSONObject().apply {
                    put("id", UUID.randomUUID().toString())
                    put("role", message.role)
                    put("text", text)
                    put("capturedAt", now)
                    put("hash", hash)
                    put("schemaVersion", 2)
                    put("source", "accessibility-message")
                }

                newLines.add(json.toString())
                seenHashes.add(hash)
                lastSavedText = text
            }

            if (newLines.isEmpty()) return

            if (lastScheduledPackage != TARGET_PACKAGE ||
                !isTargetAppActive()
            ) {
                return
            }

            captureFile.parentFile?.mkdirs()

            captureFile.appendText(
                newLines.joinToString("\n") + "\n",
                Charsets.UTF_8
            )

            while (seenHashes.size > MAX_HASHES) {
                val first = seenHashes.firstOrNull() ?: break
                seenHashes.remove(first)
            }

            prefs.edit()
                .putInt(KEY_COUNT, countLines(captureFile))
                .putString(
                    KEY_LAST_TEXT,
                    lastSavedText?.take(500)
                )
                .putStringSet("capture_hashes", seenHashes)
                .apply()

            backupCaptureFile()

            Log.i(
                TAG,
                "Saved ${newLines.size} message(s)"
            )

        } catch (e: Exception) {
            Log.e(TAG, "Could not save messages", e)
        }
    }

    @Synchronized
    private fun rebuildIndex() {
--- More lines available. Use offset=601 to continue reading. Total lines: 725 ---
        seenHashes.clear()

        if (!captureFile.exists()) return

        try {
            captureFile.forEachLine(Charsets.UTF_8) { line ->
                try {
                    val json = JSONObject(line)
                    val storedHash = json.optString("hash")
                    val text = json.optString("text")
                    val role = json.optString("role", "unknown")

                    if (storedHash.isNotBlank()) {
                        seenHashes.add(storedHash)
                    }

                    if (text.isNotBlank()) {
                        seenHashes.add(
                            hashText("$role\n$text")
                        )
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "Skipping invalid JSONL line")
                }
            }

            while (seenHashes.size > MAX_HASHES) {
                val first = seenHashes.firstOrNull() ?: break
                seenHashes.remove(first)
            }

            prefs.edit()
                .putStringSet("capture_hashes", seenHashes)
                .apply()

        } catch (e: Exception) {
            Log.e(TAG, "Index rebuild failed", e)
        }
    }

    private fun restoreCaptureFile() {
        try {
            if (captureFile.exists() && captureFile.length() > 0L) {
                return
            }

            if (backupFile.exists() && backupFile.length() > 0L) {
                backupFile.copyTo(captureFile, overwrite = true)
                Log.i(TAG, "Restored capture file from backup")
                return
            }

            if (previousBackupFile.exists() &&
                previousBackupFile.length() > 0L
            ) {
                previousBackupFile.copyTo(
                    captureFile,
                    overwrite = true
                )
                Log.i(TAG, "Restored capture file from previous backup")
            }

        } catch (e: Exception) {
            Log.e(TAG, "Backup restoration failed", e)
        }
    }

    @Synchronized
    private fun backupCaptureFile() {
        try {
            if (!captureFile.exists() || captureFile.length() == 0L) {
                return
            }

            if (backupFile.exists()) {
                backupFile.copyTo(
                    previousBackupFile,
                    overwrite = true
                )
            }

            captureFile.copyTo(
                backupFile,
                overwrite = true
            )

        } catch (e: Exception) {
            Log.e(TAG, "Backup creation failed", e)
        }
    }

    private fun countLines(file: File): Int {
        if (!file.exists()) return 0

        return try {
            file.useLines { lines ->
                lines.count()
            }
        } catch (e: Exception) {
            0
        }
    }

    private fun updateStatistics() {
        val count = countLines(captureFile)
        var lastText: String? = null

        try {
            if (captureFile.exists()) {
                captureFile.useLines { lines ->
                    lastText = lines.lastOrNull()?.let {
                        JSONObject(it).optString("text")
                    }
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Statistics update failed", e)
        }

        prefs.edit()
            .putInt(KEY_COUNT, count)
            .putString(KEY_LAST_TEXT, lastText?.take(500))
            .apply()
    }
}
