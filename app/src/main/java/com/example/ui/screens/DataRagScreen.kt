package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FileUpload
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Spa
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.local.SqlDialect
import com.example.data.local.VectorDocumentEntity
import com.example.ui.components.CalmHelperStrip
import com.example.ui.components.SectionHeader
import com.example.ui.components.StatusPill
import com.example.ui.components.StudioCard
import com.example.ui.theme.CodeTextStyle
import com.example.ui.viewmodel.ExperienceMode
import com.example.ui.viewmodel.ForgeViewModel
import com.example.ui.viewmodel.WorkspaceRuntimeState

@Composable
fun DataRagScreen(
    vectorDocuments: List<VectorDocumentEntity>,
    vectorChunkCount: Int,
    runtime: WorkspaceRuntimeState,
    experienceMode: ExperienceMode,
    viewModel: ForgeViewModel,
    onImportDocumentSaf: () -> Unit
) {
    if (experienceMode == ExperienceMode.GUIDED) {
        GuidedDataAndNotesView(
            vectorDocuments = vectorDocuments,
            runtime = runtime,
            viewModel = viewModel,
            onImportDocumentSaf = onImportDocumentSaf
        )
        return
    }

    var selectedTab by remember { mutableIntStateOf(0) }
    val tabs = listOf("PostgreSQL & SQLite", "Vector RAG DB")

    Column(modifier = Modifier.fillMaxSize()) {
        PrimaryTabRow(
            selectedTabIndex = selectedTab,
            containerColor = MaterialTheme.colorScheme.background
        ) {
            tabs.forEachIndexed { idx, label ->
                Tab(
                    selected = selectedTab == idx,
                    onClick = { selectedTab = idx },
                    text = { Text(label, style = MaterialTheme.typography.labelLarge) },
                    modifier = Modifier.testTag("data_tab_$idx")
                )
            }
        }

        when (selectedTab) {
            0 -> SqlDialectWorkbenchTab(runtime = runtime, viewModel = viewModel)
            1 -> VectorRagTab(
                documents = vectorDocuments,
                chunkCount = vectorChunkCount,
                runtime = runtime,
                viewModel = viewModel,
                onImportDocumentSaf = onImportDocumentSaf
            )
        }
    }
}

/**
 * Calm Guided view for beginners: manage saved records and search private notes
 * without needing to write SQL or think about vector dimensions.
 */
@Composable
private fun GuidedDataAndNotesView(
    vectorDocuments: List<VectorDocumentEntity>,
    runtime: WorkspaceRuntimeState,
    viewModel: ForgeViewModel,
    onImportDocumentSaf: () -> Unit
) {
    var searchQuery by remember { mutableStateOf("") }
    var showAddNoteDialog by remember { mutableStateOf(false) }
    var expandedTable by remember { mutableStateOf<String?>(null) }
    var quickItemText by remember { mutableStateOf("") }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp)
    ) {
        item {
            SectionHeader(
                title = "Your Saved Data & Notes",
                subtitle = "Stored safely on this phone — searchable offline",
                icon = Icons.Filled.Spa
            )
        }

        item {
            CalmHelperStrip(
                title = "Built-in PostgreSQL & SQLite run quietly for you",
                message = "Tap any collection below to view or add items without writing SQL. Everything stays encrypted locally."
            )
        }

        item {
            StudioCard(accentColor = MaterialTheme.colorScheme.secondary) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("Find Anything in Your Notes", style = MaterialTheme.typography.titleMedium)
                    Text(
                        text = "${vectorDocuments.size} private notes indexed offline",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    label = { Text("Type a topic or question") },
                    placeholder = { Text("e.g., offline architecture or encryption") },
                    shape = RoundedCornerShape(14.dp),
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("guided_notes_search_input")
                )
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(
                        onClick = { viewModel.runVectorSearch(searchQuery, "All") },
                        enabled = searchQuery.isNotBlank(),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                    ) {
                        Icon(Icons.Filled.Search, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Search")
                    }
                    FilledTonalButton(
                        onClick = { showAddNoteDialog = true },
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                    ) {
                        Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Add Note")
                    }
                }
            }
        }

        if (runtime.ragSearchHits.isNotEmpty()) {
            item {
                Text("Best Matches", style = MaterialTheme.typography.titleMedium)
            }
            items(runtime.ragSearchHits.take(3), key = { it.chunkId }) { hit ->
                StudioCard(accentColor = MaterialTheme.colorScheme.primary) {
                    Text(hit.documentTitle, style = MaterialTheme.typography.titleSmall)
                    Text(
                        text = hit.text,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("App Data Collections (${runtime.sqlTables.size})", style = MaterialTheme.typography.titleMedium)
                TextButton(onClick = onImportDocumentSaf) {
                    Icon(Icons.Filled.FileUpload, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Import File")
                }
            }
        }

        items(runtime.sqlTables, key = { it.name }) { table ->
            val isExpanded = expandedTable == table.name
            val displayName = friendlyCollectionName(table.name)
            val tableResult = runtime.livePreviewTables[table.name]
            val previewCols = tableResult?.columns.orEmpty()
            val previewRows = tableResult?.rows.orEmpty()
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(
                    1.dp,
                    if (isExpanded) MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
                    else MaterialTheme.colorScheme.outlineVariant
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable {
                        if (isExpanded) {
                            expandedTable = null
                        } else {
                            expandedTable = table.name
                            quickItemText = ""
                            viewModel.refreshLivePreviewSql(table.name)
                        }
                    }
                    .testTag("guided_table_card_${table.name}")
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Text(displayName, style = MaterialTheme.typography.titleSmall)
                            Text(
                                "${table.columns.size} fields • Tap to ${if (isExpanded) "hide" else "view & add"}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        StatusPill(
                            text = if (table.rowCount == 1) "1 item" else "${table.rowCount} items",
                            color = MaterialTheme.colorScheme.primary
                        )
                    }

                    AnimatedVisibility(visible = isExpanded) {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                OutlinedTextField(
                                    value = quickItemText,
                                    onValueChange = { quickItemText = it },
                                    label = { Text("Add to $displayName") },
                                    shape = RoundedCornerShape(14.dp),
                                    singleLine = true,
                                    modifier = Modifier.weight(1f)
                                )
                                Button(
                                    onClick = {
                                        viewModel.submitLivePreviewForm(table.name, quickItemText, "Gentle")
                                        quickItemText = ""
                                    },
                                    enabled = quickItemText.isNotBlank(),
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier.heightIn(min = 48.dp)
                                ) {
                                    Text("Add")
                                }
                            }
                            if (previewRows.isEmpty()) {
                                Text(
                                    "No items saved yet — add your first one above.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            } else {
                                previewRows.take(5).forEach { row ->
                                    val paired = row.mapIndexed { idx, value ->
                                        val col = previewCols.getOrNull(idx)?.lowercase().orEmpty()
                                        col to value.trim()
                                    }.filter { (col, value) -> value.isNotBlank() && col != "id" }

                                    val headline = paired.firstOrNull { (col, _) ->
                                        col == "title" || col == "name" || col == "item" || col == "summary"
                                    }?.second ?: paired.firstOrNull()?.second ?: row.firstOrNull().orEmpty()

                                    val details = paired
                                        .filter { (_, value) -> value != headline }
                                        .joinToString(" • ") { (_, value) -> value }

                                    Surface(
                                        shape = RoundedCornerShape(14.dp),
                                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                                        border = BorderStroke(0.75.dp, MaterialTheme.colorScheme.outlineVariant),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Column(
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                            verticalArrangement = Arrangement.spacedBy(3.dp)
                                        ) {
                                            Text(
                                                text = headline,
                                                style = MaterialTheme.typography.titleSmall,
                                                color = MaterialTheme.colorScheme.onSurface
                                            )
                                            if (details.isNotBlank()) {
                                                Text(
                                                    text = details,
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        item {
            OutlinedButton(
                onClick = { viewModel.toggleExperienceMode() },
                shape = RoundedCornerShape(16.dp),
                contentPadding = PaddingValues(horizontal = 18.dp, vertical = 14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
            ) {
                Icon(Icons.Filled.Code, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(8.dp))
                Text("Open Technical Mode", style = MaterialTheme.typography.labelLarge)
            }
        }
    }

    if (showAddNoteDialog) {
        IngestDocumentDialog(
            onDismiss = { showAddNoteDialog = false },
            onIngest = { title, collection, content ->
                viewModel.ingestRagDocument(title, collection, content)
                showAddNoteDialog = false
            }
        )
    }
}

private fun friendlyCollectionName(rawTable: String): String {
    return when (rawTable.lowercase()) {
        "pg_notes" -> "Saved Notes"
        "inventory_items" -> "Inventory Items"
        "tasks" -> "Tasks"
        else -> rawTable
            .removePrefix("pg_")
            .split('_')
            .filter { it.isNotBlank() }
            .joinToString(" ") { part ->
                if (part.length <= 2) part.uppercase()
                else part.replaceFirstChar { it.uppercase() }
            }
            .ifBlank { rawTable }
    }
}

@Composable
private fun SqlDialectWorkbenchTab(
    runtime: WorkspaceRuntimeState,
    viewModel: ForgeViewModel
) {
    val activeDialect = runtime.selectedSqlDialect
    var sqlInput by remember(activeDialect) {
        mutableStateOf(
            when (activeDialect) {
                SqlDialect.POSTGRESQL ->
                    "SELECT id, title, metadata, created_at FROM pg_notes WHERE title ILIKE '%postgres%' ORDER BY id DESC;"
                SqlDialect.PGVECTOR ->
                    "CREATE EXTENSION IF NOT EXISTS vector;"
                SqlDialect.SQLITE ->
                    "SELECT id, title, priority, status FROM tasks ORDER BY id DESC;"
            }
        )
    }

    val presets = when (activeDialect) {
        SqlDialect.POSTGRESQL, SqlDialect.PGVECTOR -> listOf(
            "\\dt (Tables)" to "\\dt",
            "\\dx (Extensions)" to "\\dx",
            "PG Table (SERIAL + JSONB)" to "CREATE TABLE IF NOT EXISTS journal_entries (id SERIAL PRIMARY KEY, title TEXT NOT NULL, tags JSONB DEFAULT '{}'::jsonb, created_at TIMESTAMPTZ DEFAULT NOW());",
            "INSERT RETURNING *" to "INSERT INTO pg_notes (title, metadata, created_at) VALUES ('Offline PG Entry', '{\"calm\":true}'::jsonb, NOW()) RETURNING *;",
            "ILIKE Query" to "SELECT id, title, metadata FROM pg_notes WHERE title ILIKE '%calm%';",
            "Enable pgvector" to "CREATE EXTENSION IF NOT EXISTS vector;"
        )
        SqlDialect.SQLITE -> listOf(
            "Tasks" to "SELECT id, title, priority, status FROM tasks ORDER BY id DESC;",
            "Inventory" to "SELECT * FROM inventory_items;",
            "Create Table" to "CREATE TABLE IF NOT EXISTS notes (id INTEGER PRIMARY KEY AUTOINCREMENT, title TEXT, body TEXT);",
            "Insert Row" to "INSERT INTO tasks (title, priority, status, created_at) VALUES ('Offline Flutter Build', 'High', 'Ready', '2026-12-29');"
        )
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(18.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            SectionHeader(
                title = "Built-In PostgreSQL & SQLite",
                subtitle = "Switch dialects freely • encrypted on-device persistence",
                icon = Icons.Filled.Storage
            )
        }

        item {
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                SqlDialect.entries.forEach { dialect ->
                    FilterChip(
                        selected = activeDialect == dialect,
                        onClick = { viewModel.selectSqlDialect(dialect) },
                        label = { Text(dialect.displayName) },
                        modifier = Modifier.testTag("dialect_chip_${dialect.name}")
                    )
                }
            }
        }

        item {
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                presets.forEach { (label, query) ->
                    FilterChip(
                        selected = sqlInput == query,
                        onClick = { sqlInput = query },
                        label = { Text(label) }
                    )
                }
            }
        }

        item {
            StudioCard(accentColor = MaterialTheme.colorScheme.primary) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("${activeDialect.displayName} Console", style = MaterialTheme.typography.titleSmall)
                    StatusPill(text = activeDialect.badge, color = MaterialTheme.colorScheme.secondary)
                }
                OutlinedTextField(
                    value = sqlInput,
                    onValueChange = { sqlInput = it },
                    label = { Text("SQL / psql Statement") },
                    textStyle = CodeTextStyle,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(132.dp)
                        .testTag("sql_query_input")
                )
                Button(
                    onClick = { viewModel.runSqlQuery(sqlInput) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("run_sql_button")
                ) {
                    Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Execute (${activeDialect.badge})")
                }
            }
        }

        runtime.lastSqlResult?.let { result ->
            item {
                StudioCard(
                    accentColor = if (result.isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
                ) {
                    StatusPill(
                        text = result.affectedMessage,
                        color = if (result.isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
                    )
                    if (result.transpiledNote.isNotBlank()) {
                        Text(
                            text = "Engine: ${result.dialectUsed.displayName} • ${result.transpiledNote}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    if (result.columns.isNotEmpty() && result.rows.isNotEmpty()) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState())
                        ) {
                            Row(
                                modifier = Modifier
                                    .background(MaterialTheme.colorScheme.surfaceVariant)
                                    .padding(vertical = 8.dp, horizontal = 6.dp)
                            ) {
                                result.columns.forEach { col ->
                                    Text(
                                        text = col,
                                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                                        color = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.width(130.dp).padding(horizontal = 4.dp)
                                    )
                                }
                            }
                            result.rows.forEach { row ->
                                Row(
                                    modifier = Modifier.padding(vertical = 6.dp, horizontal = 6.dp)
                                ) {
                                    row.forEach { cell ->
                                        Text(
                                            text = cell,
                                            style = MaterialTheme.typography.bodySmall,
                                            modifier = Modifier.width(130.dp).padding(horizontal = 4.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        item {
            Text(
                text = "Local Relations (${runtime.sqlTables.size})",
                style = MaterialTheme.typography.titleMedium
            )
        }

        items(runtime.sqlTables, key = { it.name }) { table ->
            Surface(
                shape = MaterialTheme.shapes.small,
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable {
                        val q = "SELECT * FROM ${table.name} ORDER BY id DESC LIMIT 50;"
                        sqlInput = q
                        viewModel.runSqlQuery(q)
                    }
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("public.${table.name}", style = MaterialTheme.typography.titleSmall)
                        StatusPill(
                            text = "${table.rowCount} rows • Tap to query",
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    Text(
                        text = table.columns.joinToString(" • "),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
private fun VectorRagTab(
    documents: List<VectorDocumentEntity>,
    chunkCount: Int,
    runtime: WorkspaceRuntimeState,
    viewModel: ForgeViewModel,
    onImportDocumentSaf: () -> Unit
) {
    var searchQuery by remember { mutableStateOf("post quantum encryption offline sqlite") }
    var pendingDeleteDoc by remember { mutableStateOf<com.example.data.local.VectorDocumentEntity?>(null) }
    var showIngestDialog by remember { mutableStateOf(false) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(18.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            SectionHeader(
                title = "Local Vector DB & pgvector RAG",
                subtitle = "$chunkCount embedded 128-dim chunks • AES-256 encrypted at rest",
                icon = Icons.Filled.Hub
            )
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Button(
                    onClick = { showIngestDialog = true },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("add_rag_doc_button")
                ) {
                    Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Index Note")
                }
                FilledTonalButton(
                    onClick = onImportDocumentSaf,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("import_rag_file_button")
                ) {
                    Icon(
                        Icons.Filled.FileUpload,
                        contentDescription = stringResource(R.string.cd_import_document),
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text("Import File")
                }
            }
        }

        item {
            StudioCard(accentColor = MaterialTheme.colorScheme.secondary) {
                Text("Semantic Cosine Similarity Search", style = MaterialTheme.typography.titleSmall)
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    label = { Text("Query local vector embeddings") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("rag_search_input")
                )
                Button(
                    onClick = { viewModel.runVectorSearch(searchQuery, "All") },
                    enabled = searchQuery.isNotBlank(),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("run_rag_search_button")
                ) {
                    Icon(Icons.Filled.Search, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Search Local Vectors")
                }
            }
        }

        if (runtime.ragSearchHits.isNotEmpty()) {
            item {
                Text("Top Semantic Matches", style = MaterialTheme.typography.titleMedium)
            }
            items(runtime.ragSearchHits, key = { it.chunkId }) { hit ->
                StudioCard(accentColor = MaterialTheme.colorScheme.primary) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(hit.documentTitle, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                        StatusPill(
                            text = "${(hit.score * 100).toInt()}% match",
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    LinearProgressIndicator(
                        progress = { hit.score.coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text(
                        text = hit.text,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        item {
            Text(
                text = "Indexed Encrypted Documents (${documents.size})",
                style = MaterialTheme.typography.titleMedium
            )
        }

        items(documents, key = { it.id }) { doc ->
            StudioCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.Top
                ) {
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(doc.title, style = MaterialTheme.typography.titleSmall)
                        StatusPill(
                            text = "${doc.collection} • ${doc.chunkCount} chunks",
                            color = MaterialTheme.colorScheme.secondary
                        )
                        Text(
                            text = doc.plainPreview,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    IconButton(onClick = { pendingDeleteDoc = doc }) {
                        Icon(Icons.Filled.Delete, contentDescription = "Delete document ${doc.title}", modifier = Modifier.size(18.dp))
                    }
                }
            }
        }
    }

    pendingDeleteDoc?.let { doc ->
        com.example.ui.components.ConfirmDeleteDialog(
            title = "Delete this note?",
            message = "'${doc.title}' and its search index entries will be permanently removed.",
            onConfirm = { viewModel.deleteRagDocument(doc.id) },
            onDismiss = { pendingDeleteDoc = null }
        )
    }

    if (showIngestDialog) {
        IngestDocumentDialog(
            onDismiss = { showIngestDialog = false },
            onIngest = { title, collection, content ->
                viewModel.ingestRagDocument(title, collection, content)
                showIngestDialog = false
            }
        )
    }
}

@Composable
private fun IngestDocumentDialog(
    onDismiss: () -> Unit,
    onIngest: (String, String, String) -> Unit
) {
    var title by remember { mutableStateOf("") }
    var collection by remember { mutableStateOf("architecture") }
    var content by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(24.dp),
        title = { Text("Add Searchable Private Note") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("Title") },
                    shape = RoundedCornerShape(14.dp),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = collection,
                    onValueChange = { collection = it },
                    label = { Text("Folder / Collection") },
                    shape = RoundedCornerShape(14.dp),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = content,
                    onValueChange = { content = it },
                    label = { Text("Content (encrypted & indexed offline)") },
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(140.dp)
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onIngest(title, collection, content) },
                enabled = title.isNotBlank() && content.isNotBlank(),
                shape = RoundedCornerShape(14.dp)
            ) { Text("Save & Index") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}
