package com.memoryhub.capture.export

import java.io.OutputStream
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** A latest logical message, supplied by the caller's existing grouping logic. */
data class VaultMessage(
    val messageKey: String,
    val role: String,
    val text: String,
    val updatedAt: Long
)

/**
 * Writes an offline vault to a caller-owned stream. Does not read or modify
 * capture storage. The caller is responsible for choosing the destination.
 */
object ObsidianVaultExporter {
    fun noteName(messageKey: String): String {
        val hash = MessageDigest.getInstance("SHA-256")
            .digest(messageKey.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        return "message-$hash"
    }

    private fun yamlString(value: String): String = buildString {
        append('"')
        for (c in value) {
            when (c) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> if (c.code < 32) append("\\u%04x".format(c.code)) else append(c)
            }
        }
        append('"')
    }

    fun noteMarkdown(message: VaultMessage): String = buildString {
        appendLine("---")
        appendLine("message_key: ${yamlString(message.messageKey)}")
        appendLine("role: ${yamlString(message.role)}")
        appendLine("updated_at_ms: ${message.updatedAt}")
        appendLine("---")
        appendLine()
        appendLine(message.text)
    }

    /** Finishes the ZIP but leaves the caller's stream open. */
    fun writeVault(messages: List<VaultMessage>, output: OutputStream) {
        val unique = messages.distinctBy { it.messageKey }
        val zip = ZipOutputStream(object : java.io.FilterOutputStream(output) {
            override fun close() { flush() }
        })
        zip.use {
            fun entry(name: String, content: String) {
                it.putNextEntry(ZipEntry(name))
                it.write(content.toByteArray(Charsets.UTF_8))
                it.closeEntry()
            }
            val index = buildString {
                appendLine("# Memory Hub")
                appendLine()
                appendLine("Latest captured messages: ${unique.size}")
                appendLine()
                unique.forEach { message ->
                    val name = noteName(message.messageKey)
                    appendLine("- [[$name]]")
                }
            }
            entry("Memory Hub.md", index)
            unique.forEach { message ->
                entry("${noteName(message.messageKey)}.md", noteMarkdown(message))
            }
        }
    }
}
