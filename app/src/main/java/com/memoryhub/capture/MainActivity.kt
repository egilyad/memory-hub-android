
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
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

private data class CapturedFragment(
    val id: String,
    val role: String,
    val text: String,
    val capturedAt: Long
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

    val count = prefs.getInt(
        MemoryHubAccessibilityService.KEY_COUNT,
        0
    )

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

    val fragments = remember(refreshKey) {
        runCatching {
            File(
                context.filesDir,
                MemoryHubAccessibilityService.CAPTURE_FILE
            )
                .takeIf { it.exists() }
                ?.readLines()
                .orEmpty()
                .mapNotNull { line ->
                    runCatching {
                        val json = JSONObject(line)

                        CapturedFragment(
                            id = json.optString("id"),
                            role = json.optString("role", "unknown"),
                            text = json.optString("text"),
                            capturedAt = json.optLong("capturedAt")
                        )
                    }.getOrNull()
                }
                .asReversed()
        }.getOrDefault(emptyList())
    }

    val filteredFragments = fragments.filter {
        it.text.contains(searchQuery, ignoreCase = true) ||
            it.role.contains(searchQuery, ignoreCase = true)
    }

    val dateFormat = remember {
        SimpleDateFormat(
            "dd.MM.yyyy HH:mm:ss",
            Locale.getDefault()
        )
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
                        "Всего фрагментов: $count",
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
                            val markdown = buildString {
                                appendLine("# Memory Hub")
                                appendLine()
                                appendLine("Экспорт локальной истории")
                                appendLine()

                                fragments.asReversed().forEach { fragment ->
                                    appendLine("## ${fragment.role}")
                                    appendLine()

                                    if (fragment.capturedAt > 0L) {
                                        appendLine(
                                            dateFormat.format(
                                                Date(fragment.capturedAt)
                                            )
                                        )
                                        appendLine()
                                    }

                                    appendLine(fragment.text)
                                    appendLine()
                                    appendLine("---")
                                    appendLine()
                                }
                            }

                            exportMarkdown(
                                "memory-hub-history.md",
                                markdown
                            )
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Экспортировать всю историю MD")
                    }
                }
            }

            Text(
                "Библиотека",
                style = MaterialTheme.typography.titleLarge
            )

            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Поиск по сохранённым фрагментам") },
                singleLine = true
            )

            Text(
                "Найдено записей: ${filteredFragments.size}"
            )

            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(
                    items = filteredFragments,
                    key = { it.id }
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
                            Text(
                                fragment.role,
                                style = MaterialTheme.typography.titleSmall
                            )

                            if (fragment.capturedAt > 0L) {
                                Text(
                                    dateFormat.format(
                                        Date(fragment.capturedAt)
                                    ),
                                    style = MaterialTheme.typography.labelSmall
                                )
                            }

                            Text(
                                fragment.text,
                                maxLines = 4,
                                style = MaterialTheme.typography.bodyMedium
                            )

                            Text(
                                "Открыть →",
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
                Text("Фрагмент разговора")
            },
            text = {
                Column(
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("Роль: ${fragment.role}")

                    if (fragment.capturedAt > 0L) {
                        Text(
                            dateFormat.format(
                                Date(fragment.capturedAt)
                            )
                        )
                    }

                    Text(fragment.text)
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val markdown = buildString {
                            appendLine("# Memory Hub")
                            appendLine()
                            appendLine("Роль: ${fragment.role}")
                            appendLine()

                            if (fragment.capturedAt > 0L) {
                                appendLine(
                                    dateFormat.format(
                                        Date(fragment.capturedAt)
                                    )
                                )
                                appendLine()
                            }

                            appendLine(fragment.text)
                        }

                        exportMarkdown(
                            "memory-fragment.md",
                            markdown
                        )

                        selectedFragment = null
                    }
                ) {
                    Text("Сохранить MD")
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