
package com.memoryhub.capture.capture

import android.accessibilityservice.AccessibilityService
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
        private const val DEBOUNCE_MS = 1200L
    }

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
    private var lastCaptureTime = 0L

    private val captureRunnable = Runnable {
        captureVisibleContent()
    }

    override fun onServiceConnected() {
        super.onServiceConnected()

        restoreCaptureFile()
        rebuildIndex()
        updateStatistics()

        Log.i(TAG, "Memory Hub accessibility service connected")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) {
            cancelPendingCapture()
            return
        }

        val packageName = event.packageName?.toString()

        // Fail closed: any event from another or unknown package
        // cancels the pending capture.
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

                handler.removeCallbacks(captureRunnable)
                handler.postDelayed(captureRunnable, DEBOUNCE_MS)
            }
        }
    }

    private fun cancelPendingCapture() {
        handler.removeCallbacks(captureRunnable)
        lastScheduledPackage = null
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
            // Verify the actual window, not just the event package.
            if (!isTargetPackage(root)) {
                Log.w(TAG, "Capture cancelled: active window is not ChatGPT")
                return
            }

            val collected = StringBuilder()
            collectText(root, collected)

            val text = normalizeText(collected.toString())

            if (text.length < 30) return

            if (text.length > MAX_TEXT_LENGTH) {
                Log.w(TAG, "Captured text exceeds limit")
                return
            }

            // Recheck immediately before saving.
            if (lastScheduledPackage != TARGET_PACKAGE ||
                !isTargetPackage(root) ||
                !isTargetAppActive()
            ) {
                Log.w(TAG, "Capture cancelled: ChatGPT is no longer active")
                return
            }

            saveFragment(text)

        } catch (e: Exception) {
            Log.e(TAG, "Capture failed", e)
        } finally {
            root.recycle()
        }
    }

    private fun collectText(
        node: AccessibilityNodeInfo?,
        output: StringBuilder
    ) {
        if (node == null) return

        // Never collect unsent text from editable or password fields.
        if (node.isEditable || node.isPassword) return

        val text = node.text?.toString()
        val description = node.contentDescription?.toString()

        if (!text.isNullOrBlank()) {
            output.append(text).append('\n')
        } else if (!description.isNullOrBlank()) {
            output.append(description).append('\n')
        }

        for (i in 0 until node.childCount) {
            val child = node.getChild(i)
            if (child != null) {
                collectText(child, output)
                child.recycle()
            }
        }
    }

    private fun normalizeText(value: String): String {
        return value
            .replace('\u00A0', ' ')
            .lines()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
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
    private fun saveFragment(text: String) {
        try {
            val hash = hashText(text)

            if (seenHashes.contains(hash)) return

            val now = System.currentTimeMillis()

            if (now - lastCaptureTime < 500L) return

            val json = JSONObject().apply {
                put("id", UUID.randomUUID().toString())
                put("role", "assistant")
                put("text", text)
                put("capturedAt", now)
                put("hash", hash)
            }

            captureFile.parentFile?.mkdirs()

            // Final privacy check immediately before file write.
            if (lastScheduledPackage != TARGET_PACKAGE ||
                !isTargetAppActive()
            ) {
                Log.w(TAG, "Save cancelled: ChatGPT is no longer active")
                return
            }

            captureFile.appendText(
                json.toString() + "\n",
                Charsets.UTF_8
            )

            seenHashes.add(hash)
            lastCaptureTime = now

            while (seenHashes.size > MAX_HASHES) {
                val first = seenHashes.firstOrNull() ?: break
                seenHashes.remove(first)
            }

            prefs.edit()
                .putInt(KEY_COUNT, countLines(captureFile))
                .putString(KEY_LAST_TEXT, text.take(500))
                .putStringSet("capture_hashes", seenHashes)
                .apply()

            backupCaptureFile()

            Log.i(TAG, "Fragment captured")

        } catch (e: Exception) {
            Log.e(TAG, "Could not save fragment", e)
        }
    }

    @Synchronized
    private fun rebuildIndex() {
        seenHashes.clear()

        if (!captureFile.exists()) return

        try {
            captureFile.forEachLine(Charsets.UTF_8) { line ->
                try {
                    val json = JSONObject(line)
                    val storedHash = json.optString("hash")

                    if (storedHash.isNotBlank()) {
                        seenHashes.add(storedHash)
                    } else {
                        val text = json.optString("text")
                        if (text.isNotBlank()) {
                            seenHashes.add(hashText(text))
                        }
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
