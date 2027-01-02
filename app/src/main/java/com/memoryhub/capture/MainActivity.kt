
package com.memoryhub.capture

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.memoryhub.capture.capture.MemoryHubAccessibilityService
import com.memoryhub.capture.export.ObsidianVaultExporter
import com.memoryhub.capture.export.VaultMessage
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : ComponentActivity() {

    private var refreshKey by mutableStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        setContent {
            val colors = lightColorScheme(
                primary = Color(0xFFC96442),
                secondary = Color(0xFFE6A58D),
                background = Color(0xFFFAF9F5),
                surface = Color(0xFFFFFEFA),
                onBackground = Color(0xFF26231F),
                onSurface = Color(0xFF26231F)
            )

            MaterialTheme(colorScheme = colors) {
                MemoryHubHome(
                    refreshKey = refreshKey,
                    openSettings = {
                        startActivity(
                            Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                        )
                    },
                    refreshData = { refreshKey++ }
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        refreshKey++
    }
}

private data class CapturedRevision(
    val id: String,
    val role: String,
    val text: String,
    val capturedAt: Long,
    val updatedAt: Long,
    val revision: Int,
    val captureStatus: String
)

private data class RawCapturedRecord(
    val groupKey: String,
    val record: CapturedRevision
)

private data class CapturedFragment(
    val id: String,
    val messageKey: String,
    val role: String,
    val text: String,
    val capturedAt: Long,
    val updatedAt: Long,
    val revisions: List<CapturedRevision>
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MemoryHubHome(
    refreshKey: Int,
    openSettings: () -> Unit,
    refreshData: () -> Unit
) {
    val context = LocalContext.current

    var searchQuery by remember {
        mutableStateOf("")
    }

    var selectedFragment by remember {
        mutableStateOf<CapturedFragment?>(null)
    }

    var pendingExport by remember {
        mutableStateOf("")
    }

    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/markdown")
    ) { uri: Uri? ->
        if (uri != null) {
            runCatching {
                context.contentResolver.openOutputStream(uri)?.use {
                    it.write(pendingExport.toByteArray(Charsets.UTF_8))
                }
            }
        }

        pendingExport = ""
    }

    fun exportMarkdown(name: String, content: String) {
        pendingExport = content
        exportLauncher.launch(name)
    }

    val prefs = remember(refreshKey) {
        context.getSharedPreferences(
            MemoryHubAccessibilityService.PREFS_NAME,
            Context.MODE_PRIVATE
        )
    }

    val lastText = prefs.getString(
        MemoryHubAccessibilityService.KEY_LAST_TEXT,
        null
    )

    val lastTextPreview = lastText
        ?.replace(Regex("\\s+"), " ")
        ?.trim()
        ?.let { text ->
            if (text.length > 180) {
                text.take(180) + "…"
            } else {
                text
            }
        }

    val enabled = remember(refreshKey) {
        val expected = ComponentName(
            context,
            MemoryHubAccessibilityService::class.java
        ).flattenToString()

        Settings.Secure.getString(
            context.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ).orEmpty()
            .split(':')
            .any { it.equals(expected, ignoreCase = true) }
    }

    /*
     * Read JSONL records.
     *
     * New records are grouped by messageKey.
     * Old records without messageKey remain separate.
     * No existing JSONL data is modified.
     */
    val fragments = remember(refreshKey) {
        runCatching {
            val captureFile = File(
                context.filesDir,
                MemoryHubAccessibilityService.CAPTURE_FILE
            )

            val rawRecords = captureFile
                .takeIf { it.exists() }
                ?.readLines()
                .orEmpty()
                .mapIndexedNotNull { index, line ->
                    runCatching {
                        val json = JSONObject(line)

                        val id = json.optString("id")
                            .takeIf { it.isNotBlank() }
                            ?: "legacy-record-$index"

                        val role = json.optString(
                            "role",
                            "unknown"
                        )

                        val text = json.optString("text")

                        val capturedAt = json.optLong(
                            "capturedAt",
                            0L
                        )

                        val updatedAt = json.optLong(
                            "updatedAt",
                            capturedAt
                        )

                        val revision = json.optInt(
                            "revision",
                            1
                        ).coerceAtLeast(1)

                        val messageKey = json.optString(
                            "messageKey"
                        ).takeIf {
                            it.isNotBlank() && it != "null"
                        }

                        val groupKey = messageKey
                            ?: "legacy:$id"

                        RawCapturedRecord(
                            groupKey = groupKey,
                            record = CapturedRevision(
                                id = id,
                                role = role,
                                text = text,
                                capturedAt = capturedAt,
                                updatedAt = updatedAt,
                                revision = revision,
                                captureStatus = json.optString(
                                    "captureStatus",
                                    "legacy"
                                )
                            )
                        )
                    }.getOrNull()
                }

            rawRecords
                .groupBy { it.groupKey }
                .map { (groupKey, entries) ->

                    val orderedRevisions = entries
                        .map { it.record }
                        .sortedWith(
                            compareBy<CapturedRevision> {
                                it.revision
                            }.thenBy {
                                it.updatedAt
                            }.thenBy {
                                it.capturedAt
                            }
                        )

                    val latest = orderedRevisions.last()

                    CapturedFragment(
                        id = latest.id,
                        messageKey = groupKey,
                        role = latest.role,
                        text = latest.text,
                        capturedAt = latest.capturedAt,
                        updatedAt = latest.updatedAt,
                        revisions = orderedRevisions
                    )
                }
                .sortedByDescending {
                    it.updatedAt
                }
        }.getOrDefault(emptyList())
    }

    var vaultStatus by remember { mutableStateOf<String?>(null) }
    var pendingVault by remember { mutableStateOf<List<VaultMessage>>(emptyList()) }
    val vaultLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/zip")
    ) { uri: Uri? ->
        if (uri != null) {
            vaultStatus = runCatching {
                val stream = context.contentResolver.openOutputStream(uri)
                    ?: error("Не удалось открыть файл")
                stream.use { ObsidianVaultExporter.writeVault(pendingVault, it) }
                "Архив Obsidian сохранён"
            }.getOrElse { "Ошибка экспорта: ${it.message ?: "неизвестная ошибка"}" }
        }
        pendingVault = emptyList()
    }

    val filteredFragments = fragments.filter {
        it.text.contains(
            searchQuery,
            ignoreCase = true
        ) ||
            it.role.contains(
                searchQuery,
                ignoreCase = true
            )
    }

    val dateFormat = remember {
        SimpleDateFormat(
            "dd.MM.yyyy HH:mm:ss",
            Locale.getDefault()
        )
    }

    fun formatDate(timestamp: Long): String {
        return if (timestamp > 0L) {
            dateFormat.format(Date(timestamp))
        } else {
            "Дата неизвестна"
        }
    }

    fun buildLatestHistoryMarkdown(): String {
        return buildString {
            appendLine("# Memory Hub")
            appendLine()
            appendLine("Экспорт локальной истории")
            appendLine()
            appendLine("Логических сообщений: ${fragments.size}")
            appendLine()

            fragments
                .asReversed()
                .forEach { fragment ->

                    appendLine("## ${fragment.role}")
                    appendLine()
                    appendLine(formatDate(fragment.updatedAt))
                    appendLine()

                    appendLine(fragment.text)
                    appendLine()
                    appendLine("---")
                    appendLine()
                }
        }
    }

    fun buildRevisionMarkdown(
        fragment: CapturedFragment
    ): String {
        return buildString {
            appendLine("# Memory Hub")
            appendLine()
            appendLine("Роль: ${fragment.role}")
            appendLine()
            appendLine("История версий сообщения")
            appendLine()
            appendLine("Message key: ${fragment.messageKey}")
            appendLine()

            fragment.revisions.forEach { revision ->

                appendLine("## Ревизия ${revision.revision}")
                appendLine()

                appendLine(
                    "Дата: ${formatDate(revision.updatedAt)}"
                )
                appendLine()

                appendLine(
                    "Статус: ${revision.captureStatus}"
                )
                appendLine()

                appendLine(revision.text)
                appendLine()
                appendLine("---")
                appendLine()
            }
        }
    }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                "Memory Hub",
                style = MaterialTheme.typography.headlineMedium
            )

            Text(
                "Твоя локальная библиотека AI-разговоров"
            )

            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = Color(0xFFFFF0E8)
                ),
                shape = RoundedCornerShape(18.dp)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        "Служба захвата",
                        style = MaterialTheme.typography.titleMedium
                    )

                    Text(
                        if (enabled) "Служба включена"
                        else "Служба не включена"
                    )

                    Button(
                        onClick = openSettings,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Настройки Accessibility")
                    }
                }
            }

            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(18.dp)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        "Локальное хранилище",
                        style = MaterialTheme.typography.titleMedium
                    )

                    Text(
                        "Всего сообщений: ${fragments.size}",
                        style = MaterialTheme.typography.headlineSmall
                    )

                    Text(
                        lastTextPreview
                            ?: "Пока нет сохранённых записей.",
                        maxLines = 3,
                        style = MaterialTheme.typography.bodyMedium
                    )

                    Button(
                        onClick = refreshData,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Обновить библиотеку")
                    }

                    Button(
                        onClick = {
                            exportMarkdown(
                                "memory-hub-history.md",
                                buildLatestHistoryMarkdown()
                            )
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Экспортировать всю историю MD")
                    }

                    Button(
                        onClick = {
                            pendingVault = fragments.map {
                                VaultMessage(it.messageKey, it.role, it.text, it.updatedAt)
                            }
                            vaultStatus = null
                            vaultLauncher.launch("memory-hub-obsidian.zip")
                        },
                        enabled = fragments.isNotEmpty(),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Экспорт в Obsidian (ZIP)")
                    }
                    vaultStatus?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                }
            }

            Text(
                "Библиотека",
                style = MaterialTheme.typography.titleLarge
            )

            OutlinedTextField(
                value = searchQuery,
                onValueChange = {
                    searchQuery = it
                },
                modifier = Modifier.fillMaxWidth(),
                label = {
                    Text("Поиск по сохранённым сообщениям")
                },
                singleLine = true
            )

            Text(
                "Найдено сообщений: ${filteredFragments.size}"
            )

            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(
                    items = filteredFragments,
                    key = { it.messageKey }
                ) { fragment ->

                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                selectedFragment = fragment
                            },
                        shape = RoundedCornerShape(14.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = Color(0xFFFFFEFA)
                        )
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    fragment.role,
                                    style = MaterialTheme.typography.titleSmall
                                )

                                Text(
                                    "Версий: ${fragment.revisions.size}",
                                    style = MaterialTheme.typography.labelSmall
                                )
                            }

                            Text(
                                formatDate(fragment.updatedAt),
                                style = MaterialTheme.typography.labelSmall
                            )

                            Text(
                                fragment.text,
                                maxLines = 4,
                                style = MaterialTheme.typography.bodyMedium
                            )

                            Text(
                                "Открыть историю →",
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }
            }
        }
    }

    selectedFragment?.let { fragment ->

        AlertDialog(
            onDismissRequest = {
                selectedFragment = null
            },
            title = {
                Text("История сообщения")
            },
            text = {
                Column(
                    modifier = Modifier
                        .heightIn(max = 420.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        "Роль: ${fragment.role}",
                        style = MaterialTheme.typography.titleSmall
                    )

                    Text(
                        "Всего версий: ${fragment.revisions.size}"
                    )

                    fragment.revisions.forEach { revision ->

                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp),
                            colors = CardDefaults.cardColors(
                                containerColor = Color(0xFFFFF4ED)
                            )
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    "Ревизия ${revision.revision}",
                                    style = MaterialTheme.typography.titleSmall
                                )

                                Text(
                                    formatDate(revision.updatedAt),
                                    style = MaterialTheme.typography.labelSmall
                                )

                                Text(
                                    "Статус: ${revision.captureStatus}",
                                    style = MaterialTheme.typography.labelSmall
                                )

                                Text(revision.text)
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        exportMarkdown(
                            "memory-message-revisions.md",
                            buildRevisionMarkdown(fragment)
                        )
                    }
                ) {
                    Text("Экспорт версий")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        selectedFragment = null
                    }
                ) {
                    Text("Закрыть")
                }
            }
        )
    }
}
