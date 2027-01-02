
package com.memoryhub.capture.capture

import android.accessibilityservice.AccessibilityService
import android.graphics.Rect
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.os.Handler
import android.os.Looper
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.UUID

class MemoryHubAccessibilityService : AccessibilityService() {

    companion object {
        const val PREFS_NAME = "memory_hub_prefs"
        const val KEY_COUNT = "capture_count"
        const val KEY_LAST_TEXT = "last_captured_text"
        const val CAPTURE_FILE = "captured_messages.jsonl"
        const val KEY_TREE_DIAGNOSTIC_REPORT = "tree_diagnostic_report"
        const val KEY_TREE_DIAGNOSTIC_SIGNATURE = "tree_diagnostic_signature"

        private const val TAG = "MemoryHubService"
        private const val TARGET_PACKAGE = "com.openai.chatgpt"

        private const val DEBOUNCE_MS = 2200L
        private const val CONFIRM_DELAY_MS = 900L
        private const val REQUIRED_STABLE_PASSES = 2
        private const val MAX_CONFIRMATION_ATTEMPTS = 4

        private const val TRACKS_PREF = "active_message_tracks"
        private const val TRACK_MAX_AGE_MS = 15 * 60 * 1000L
        private const val MAX_TRACKS = 150
        private const val MIN_TRACK_MATCH_CHARS = 40
        private const val SHORT_TRACK_POSITION_TOLERANCE_PX = 48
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

    private data class MessageTrack(
        val messageKey: String,
        val role: String,
        var text: String,
        var top: Int,
        var bottom: Int,
        val capturedAt: Long,
        var updatedAt: Long,
        var revision: Int,
        var lastSeenAt: Long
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

    private val activeTracks = mutableListOf<MessageTrack>()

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
        loadTracks()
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

            if (isDebuggableBuild()) {
                saveTreeDiagnostic(root)
            }

            val candidates = findMessageCandidates(root)

            if (candidates.isEmpty()) {
                resetStability()
                return
            }

            val signature = candidates.joinToString("\n---\n") {
                "${it.role}\n${it.top}\n${it.bottom}\n${it.text}"
            }

            if (signature == lastSnapshotSignature) {
                stablePasses++
            } else {
                lastSnapshotSignature = signature
                stablePasses = 1
            }

            confirmationAttempts++

            if (
                stablePasses < REQUIRED_STABLE_PASSES &&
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

            if (
                lastScheduledPackage != TARGET_PACKAGE ||
                !isTargetPackage(root) ||
                !isTargetAppActive()
            ) {
                return
            }

            val generating = containsGenerationStopControl(root)

            val readyMessages = candidates.filter { candidate ->
                candidate.text.length >= 2 &&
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

    private fun isDebuggableBuild(): Boolean {
        return (applicationInfo.flags and
            android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0
    }

    private fun saveTreeDiagnostic(root: AccessibilityNodeInfo) {
        val diagnostic = ChatGptResponseExtractor.inspect(root)
        val previousSignature = prefs.getString(
            KEY_TREE_DIAGNOSTIC_SIGNATURE,
            null
        )

        if (diagnostic.signature == previousSignature) return

        prefs.edit()
            .putString(KEY_TREE_DIAGNOSTIC_SIGNATURE, diagnostic.signature)
            .putString(KEY_TREE_DIAGNOSTIC_REPORT, diagnostic.report)
            .apply()

        Log.i(TAG, "Accessibility structure changed; diagnostic snapshot updated")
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

        val text = current.text?.toString().orEmpty()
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
            } else if (
                isUnknownBlock &&
                !isLikelyUiLabel(text)
            ) {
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
        val maxSegmentGapPx = (24f * resources.displayMetrics.density).toInt()

        for (index in sorted.indices) {
            val segment = sorted[index]

            if (index > 0) {
                val gap = segment.top - currentBottom

                if (gap > maxSegmentGapPx) {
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
            "обработка заняла",
            "good response",
            "bad response",
            "copy",
            "share",
            "read aloud"
        )

        return labels.any { value == it }
    }

    private fun containsGenerationStopControl(
        node: AccessibilityNodeInfo?
    ): Boolean {
        if (node == null) return false

        val text = node.text?.toString().orEmpty().trim().lowercase()
        val description =
            node.contentDescription?.toString().orEmpty().trim().lowercase()

        val stopLabels = setOf(
            "остановить",
            "stop generating",
            "stop"
        )

        if (
            text in stopLabels ||
            description in stopLabels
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
            .replace("\r\n", "\n")
            .replace('\r', '\n')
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

    private fun commonPrefixRatio(
        first: String,
        second: String
    ): Double {
        if (first == second) return 1.0
        if (first.isEmpty() || second.isEmpty()) return 0.0

        val limit = minOf(first.length, second.length)
        var index = 0

        while (
            index < limit &&
            first[index] == second[index]
        ) {
            index++
        }

        return index.toDouble() /
            maxOf(first.length, second.length).toDouble()
    }

    private fun trackScore(
        candidate: MessageCandidate,
        track: MessageTrack
    ): Double {
        if (candidate.role != track.role) return -1.0

        val topDifference = kotlin.math.abs(
            candidate.top - track.top
        )

        val overlap = maxOf(
            0,
            minOf(candidate.bottom, track.bottom) -
                maxOf(candidate.top, track.top)
        )

        val candidateHeight = maxOf(
            1,
            candidate.bottom - candidate.top
        )

        val trackHeight = maxOf(
            1,
            track.bottom - track.top
        )

        val overlapRatio = overlap.toDouble() /
            minOf(candidateHeight, trackHeight).toDouble()

        val textSimilarity = AssistantTextMerger.similarity(
            candidate.text,
            track.text
        )

        // A scroll can move a response far outside its previous screen
        // coordinates. Only textual containment or a real overlap is safe
        // evidence that two snapshots belong to the same assistant message.
        if (textSimilarity <= 0.0) {
            return -1.0
        }

        val shortestTextLength = minOf(
            candidate.text.trim().length,
            track.text.trim().length
        )
        val sameShortSnapshotAtSamePosition =
            candidate.text.trim() == track.text.trim() &&
                topDifference <= SHORT_TRACK_POSITION_TOLERANCE_PX

        if (
            shortestTextLength < MIN_TRACK_MATCH_CHARS &&
            !sameShortSnapshotAtSamePosition
        ) {
            return -1.0
        }

        if (candidate.role != "assistant" && topDifference > 260 && overlapRatio < 0.25) {
            return -1.0
        }

        return textSimilarity * 1000.0 +
            overlapRatio * 100.0 -
            (if (candidate.role == "assistant") 0.0 else topDifference.toDouble())
    }

    private fun loadTracks() {
        activeTracks.clear()

        try {
            val raw = prefs.getString(TRACKS_PREF, null)
                ?: return

            val array = JSONArray(raw)
            val now = System.currentTimeMillis()

            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue

                val track = MessageTrack(
                    messageKey = item.optString("messageKey"),
                    role = item.optString("role", "unknown"),
                    text = item.optString("text"),
                    top = item.optInt("top"),
                    bottom = item.optInt("bottom"),
                    capturedAt = item.optLong("capturedAt"),
                    updatedAt = item.optLong("updatedAt"),
                    revision = item.optInt("revision", 0),
                    lastSeenAt = item.optLong("lastSeenAt")
                )

                if (
                    track.messageKey.isNotBlank() &&
                    track.text.isNotBlank() &&
                    now - track.lastSeenAt <= TRACK_MAX_AGE_MS
                ) {
                    activeTracks.add(track)
                }
            }

            trimTracks()
        } catch (e: Exception) {
            Log.w(TAG, "Could not load active message tracks", e)
            activeTracks.clear()
        }
    }

    private fun persistTracks() {
        try {
            trimTracks()

            val array = JSONArray()

            activeTracks.forEach { track ->
                array.put(
                    JSONObject().apply {
                        put("messageKey", track.messageKey)
                        put("role", track.role)
                        put("text", track.text)
                        put("top", track.top)
                        put("bottom", track.bottom)
                        put("capturedAt", track.capturedAt)
                        put("updatedAt", track.updatedAt)
                        put("revision", track.revision)
                        put("lastSeenAt", track.lastSeenAt)
                    }
                )
            }

            prefs.edit()
                .putString(TRACKS_PREF, array.toString())
                .apply()

        } catch (e: Exception) {
            Log.e(TAG, "Could not persist message tracks", e)
        }
    }

    private fun trimTracks() {
        val now = System.currentTimeMillis()

        activeTracks.removeAll {
            now - it.lastSeenAt > TRACK_MAX_AGE_MS
        }

        while (activeTracks.size > MAX_TRACKS) {
            activeTracks.removeAt(0)
        }
    }

    @Synchronized
    private fun saveMessages(
        messages: List<MessageCandidate>
    ) {
        if (messages.isEmpty()) return

        if (
            lastScheduledPackage != TARGET_PACKAGE ||
            !isTargetAppActive()
        ) {
            return
        }

        val now = System.currentTimeMillis()
        val matchedKeys = mutableSetOf<String>()
        var lastSavedText: String? = null
        var savedCount = 0

        try {
            for (message in messages.sortedBy { it.top }) {
                val text = normalizeText(message.text)

                if (text.length < 2) continue

                val bestTrack = activeTracks
                    .asSequence()
                    .filter { it.messageKey !in matchedKeys }
                    .map { track ->
                        track to trackScore(message, track)
                    }
                    .filter { it.second >= 0.0 }
                    .maxByOrNull { it.second }
                    ?.first

                if (bestTrack != null) {
                    matchedKeys.add(bestTrack.messageKey)

                    bestTrack.top = message.top
                    bestTrack.bottom = message.bottom
                    bestTrack.lastSeenAt = now

                    val mergedText = if (message.role == "assistant") {
                        AssistantTextMerger.merge(bestTrack.text, text)
                    } else {
                        text
                    }

                    if (mergedText == null) {
                        // Never replace a longer assistant snapshot with an
                        // unrelated shorter viewport fragment.
                        continue
                    }

                    if (bestTrack.text == mergedText) {
                        continue
                    }

                    val nextRevision = bestTrack.revision + 1
                    val contentHash = hashText(mergedText)
                    val legacyHash = hashText(
                        "${message.role}\n$mergedText"
                    )

                    val json = createRecord(
                        messageKey = bestTrack.messageKey,
                        revision = nextRevision,
                        role = message.role,
                        text = mergedText,
                        capturedAt = bestTrack.capturedAt,
                        updatedAt = now,
                        legacyHash = legacyHash,
                        contentHash = contentHash
                    )

                    if (!appendRecord(json)) {
                        continue
                    }

                    bestTrack.text = mergedText
                    bestTrack.revision = nextRevision
                    bestTrack.updatedAt = now

                    savedCount++
                    lastSavedText = mergedText

                } else {
                    val messageKey = UUID.randomUUID().toString()
                    val contentHash = hashText(text)
                    val legacyHash = hashText(
                        "${message.role}\n$text"
                    )

                    val json = createRecord(
                        messageKey = messageKey,
                        revision = 1,
                        role = message.role,
                        text = text,
                        capturedAt = now,
                        updatedAt = now,
                        legacyHash = legacyHash,
                        contentHash = contentHash
                    )

                    if (!appendRecord(json)) {
                        continue
                    }

                    val newTrack = MessageTrack(
                        messageKey = messageKey,
                        role = message.role,
                        text = text,
                        top = message.top,
                        bottom = message.bottom,
                        capturedAt = now,
                        updatedAt = now,
                        revision = 1,
                        lastSeenAt = now
                    )

                    activeTracks.add(newTrack)
                    matchedKeys.add(messageKey)

                    savedCount++
                    lastSavedText = text
                }
            }

            persistTracks()

            if (savedCount > 0) {
                prefs.edit()
                    .putInt(KEY_COUNT, countLines(captureFile))
                    .putString(
                        KEY_LAST_TEXT,
                        lastSavedText?.take(500)
                    )
                    .apply()

                backupCaptureFile()

                Log.i(
                    TAG,
                    "Saved $savedCount message revision(s)"
                )
            }

        } catch (e: Exception) {
            Log.e(TAG, "Could not save messages", e)
        }
    }

    private fun createRecord(
        messageKey: String,
        revision: Int,
        role: String,
        text: String,
        capturedAt: Long,
        updatedAt: Long,
        legacyHash: String,
        contentHash: String
    ): JSONObject {
        return JSONObject().apply {
            put("id", UUID.randomUUID().toString())
            put("messageKey", messageKey)
            put("revision", revision)
            put("role", role)
            put("text", text)
            put("capturedAt", capturedAt)
            put("updatedAt", updatedAt)
            put("hash", legacyHash)
            put("contentHash", contentHash)
            put("textLength", text.length)
            put(
                "captureStatus",
                if (role == "assistant") "accessibility-visible" else "stable"
            )
            put("captureScope", "visible-accessibility-tree")
            put("schemaVersion", 3)
            put("source", "accessibility-message")
        }
    }

    private fun appendRecord(json: JSONObject): Boolean {
        return try {
            captureFile.parentFile?.mkdirs()

            FileOutputStream(captureFile, true).use { stream ->
                stream.write(
                    (json.toString() + "\n")
                        .toByteArray(Charsets.UTF_8)
                )
                stream.flush()
                stream.fd.sync()
            }

            true
        } catch (e: Exception) {
            Log.e(TAG, "JSONL append failed", e)
            false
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

            if (
                previousBackupFile.exists() &&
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

        
