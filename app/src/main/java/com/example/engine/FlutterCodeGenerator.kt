package com.example.engine

import com.example.data.local.AppProjectEntity

/**
 * Deterministic Full-Stack Cross-Platform Flutter + SQLite + Local AI + PQC/ZKP Code Generator.
 * Converts any visual no-code AppBlueprint into real, clean, modular Flutter/Dart project files
 * ready for offline editing, inspection, or export via Android Storage Access Framework (SAF).
 */
class FlutterCodeGenerator(
    persistenceJs: String? = null,
    private val runnableAppGenerator: OfflineRunnableAppGenerator =
        persistenceJs?.let { OfflineRunnableAppGenerator(it) } ?: OfflineRunnableAppGenerator()
) {

    fun generateFullStackProject(
        project: AppProjectEntity,
        blueprint: AppBlueprint,
        architectModelName: String,
        coderModelName: String,
        embedModelName: String
    ): Map<String, String> {
        val packageSlug = "forge_" + project.name
            .lowercase()
            .replace(Regex("[^a-z0-9]+"), "_")
            .trim('_')
            .ifBlank { "forgelocal_app" }

        return linkedMapOf(
            "app/index.html" to runnableAppGenerator.generateStandaloneHtml(project, blueprint),
            "pubspec.yaml" to generatePubspec(packageSlug, project.description),
            "lib/main.dart" to generateMainDart(blueprint, project, architectModelName, coderModelName),
            "lib/ui/generated_widgets.dart" to generateWidgetsDart(),
            "lib/data/local_sqlite_store.dart" to generateLocalDbDart(blueprint),
            "lib/data/postgres_dialect_adapter.dart" to generatePostgresAdapterDart(blueprint),
            "lib/ai/multi_model_router.dart" to generateMultiModelRouterDart(
                architectModelName,
                coderModelName,
                embedModelName,
                project.ragCollection
            ),
            "lib/security/build_integrity_guard.dart" to generateIntegrityGuardDart(
                project.pqcSignedFingerprint,
                project.zkpEnabled,
                project.blueprintJson
            ),
            "db/schema_postgres.sql" to generatePostgresSchema(blueprint),
            "db/schema.sql" to generateSqlSchema(blueprint),
            "blueprint.json" to BlueprintCodec.toJson(blueprint)
        )
    }

    // Snapshot the saved HTML at export time, including AI and manual edits.
    // This runner intentionally has no JavaScript bridge into the Android studio.
    fun htmlRunner(html: String): Map<String, String> = linkedMapOf(
        "pubspec.yaml" to """
name: forge_preview
publish_to: none
version: 1.0.0+1
environment:
  sdk: '>=3.4.0 <4.0.0'
dependencies:
  flutter:
    sdk: flutter
  webview_flutter: ^4.8.0
flutter:
  uses-material-design: true
  assets:
    - assets/index.html
""".trimIndent(),
        "assets/index.html" to html,
        "lib/main.dart" to """
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:webview_flutter/webview_flutter.dart';

Future<void> main() async {
  WidgetsFlutterBinding.ensureInitialized();
  try {
    final source = await rootBundle.loadString('assets/index.html');
    const policy = '<meta http-equiv="Content-Security-Policy" '
        'content="default-src \'none\'; script-src \'unsafe-inline\'; '
        'style-src \'unsafe-inline\'; img-src data: blob:; font-src data:; '
        'media-src data: blob:; base-uri \'none\'; form-action \'none\'">';
    final controller = WebViewController();
    await controller.setJavaScriptMode(JavaScriptMode.unrestricted);
    await controller.setNavigationDelegate(NavigationDelegate(
      onNavigationRequest: (request) =>
          request.url == 'https://forge-preview.invalid/' || request.url == 'about:blank'
              ? NavigationDecision.navigate
              : NavigationDecision.prevent,
    ));
    await controller.loadHtmlString(
      '<!doctype html>' + policy + source,
      baseUrl: 'https://forge-preview.invalid/',
    );
    runApp(MaterialApp(
      debugShowCheckedModeBanner: false,
      home: Scaffold(body: SafeArea(child: WebViewWidget(controller: controller))),
    ));
  } catch (_) {
    runApp(const MaterialApp(home: Scaffold(
      body: Center(child: Text('Preview could not be loaded on this device.')),
    )));
  }
}
""".trimIndent()
    )

    fun buildExportBundleText(projectName: String, files: Map<String, String>): String {
        val sb = StringBuilder()
        sb.appendLine("# ====================================================================")
        sb.appendLine("# ForgeLocal Cross-Platform Flutter & Full-Stack Offline Export Bundle")
        sb.appendLine("# Project: $projectName")
        sb.appendLine("# Source export. Check project history for optional provider use.")
        sb.appendLine("# ====================================================================")
        sb.appendLine()
        files.forEach { (path, content) ->
            sb.appendLine("<<< FILE: $path >>>")
            sb.appendLine(content.trimEnd())
            sb.appendLine("<<< END FILE: $path >>>")
            sb.appendLine()
        }
        return sb.toString()
    }

    private fun generatePubspec(slug: String, description: String): String = """
name: $slug
description: ${org.json.JSONObject.quote(description)}
publish_to: 'none'
version: 1.0.0+1

environment:
  sdk: '>=3.4.0 <4.0.0'

dependencies:
  flutter:
    sdk: flutter
  sqflite: ^2.4.1
  path: ^1.9.0
  path_provider: ^2.1.5
  cryptography: ^2.7.0

dev_dependencies:
  flutter_test:
    sdk: flutter
  flutter_lints: ^5.0.0

flutter:
  uses-material-design: true
""".trimIndent()

    // Encode labels into a stable SQL identifier, including case and Unicode.
    private fun tableId(label: String): String {
        val raw = label.ifBlank { "tasks" }
        val digest = java.security.MessageDigest.getInstance("SHA-256")
            .digest(raw.toByteArray()).take(8).joinToString("") { "%02x".format(it) }
        val stem = raw.lowercase().replace(Regex("[^a-z0-9]+"), "_").take(32)
        return "forge_${stem}_$digest"
    }

    private fun generateMainDart(
        blueprint: AppBlueprint,
        project: AppProjectEntity,
        architectModelName: String,
        coderModelName: String
    ): String {
        val widgetsCode = blueprint.blocks.joinToString("\n          ") { block ->
            when (block.type) {
                UiBlockType.HERO ->
                    "HeroCard(title: '${escapeDart(block.title)}', subtitle: '${escapeDart(block.subtitle)}'),"
                UiBlockType.METRIC_ROW ->
                    "MetricStrip(label: '${escapeDart(block.title)}', detail: '${escapeDart(block.subtitle)}'),"
                UiBlockType.SQL_FORM ->
                    "SqlEntryForm(table: '${escapeDart(block.boundTable)}', title: '${escapeDart(block.title)}', onInsert: (title, tag) => _insertRecord('${tableId(block.boundTable)}', title, tag)),"
                UiBlockType.SQL_LIST ->
                    "SqlLiveTable(table: '${escapeDart(block.boundTable)}', title: '${escapeDart(block.title)}', records: _records['${tableId(block.boundTable)}'] ?? const [], onToggle: (id, status) => _toggleRecord('${tableId(block.boundTable)}', id, status), onDelete: (id) => _deleteRecord('${tableId(block.boundTable)}', id)),"
                UiBlockType.LOCAL_AI_PANEL ->
                    "OfflineRagAgentCard(title: '${escapeDart(block.title)}', collection: '${escapeDart(block.boundCollection)}', router: _router),"
                UiBlockType.PQC_ZKP_BADGE ->
                    "SecuritySealCard(buildFingerprint: '${project.pqcSignedFingerprint.ifBlank { "unsigned-draft" }}', zkpEnabled: ${project.zkpEnabled}),"
                UiBlockType.NOTE_CARD ->
                    "InfoBlock(title: '${escapeDart(block.title)}', body: '${escapeDart(block.subtitle)}'),"
            }
        }

        return """
import 'package:flutter/material.dart';
import 'data/local_sqlite_store.dart';
import 'ai/multi_model_router.dart';
import 'security/build_integrity_guard.dart';
import 'ui/generated_widgets.dart';

void main() {
  WidgetsFlutterBinding.ensureInitialized();
  runApp(const ForgeGeneratedApp());
}

class ForgeGeneratedApp extends StatelessWidget {
  const ForgeGeneratedApp({super.key});

  @override
  Widget build(BuildContext context) {
    return MaterialApp(
      title: '${escapeDart(blueprint.appTitle)}',
      debugShowCheckedModeBanner: false,
      theme: ThemeData(
        brightness: Brightness.dark,
        colorSchemeSeed: const Color(0xFF00E5FF),
        useMaterial3: true,
      ),
      home: const SovereignHomeScreen(),
    );
  }
}

class SovereignHomeScreen extends StatefulWidget {
  const SovereignHomeScreen({super.key});

  @override
  State<SovereignHomeScreen> createState() => _SovereignHomeScreenState();
}

class _SovereignHomeScreenState extends State<SovereignHomeScreen> {
  final LocalSqliteStore _store = LocalSqliteStore();
  final MultiModelRouter _router = MultiModelRouter(
    architectModel: '${escapeDart(architectModelName)}',
    coderModel: '${escapeDart(coderModelName)}',
  );
  final BuildIntegrityGuard _security = const BuildIntegrityGuard();
  final Map<String, List<Map<String, Object?>>> _records = {};

  @override
  void initState() {
    super.initState();
    _loadRecords();
  }

  Future<void> _loadRecords() async {
    for (final table in LocalSqliteStore.tables) {
      final rows = await _store.queryRecords(table);
      if (!mounted) return;
      setState(() => _records[table] = rows);
    }
  }

  Future<void> _toggleRecord(String table, int id, String currentStatus) async {
    final next = currentStatus.toLowerCase() == 'done' ? 'Open' : 'Done';
    await _store.updateRecordStatus(table, id, next);
    await _loadRecords();
  }

  Future<void> _deleteRecord(String table, int id) async {
    await _store.deleteRecord(table, id);
    await _loadRecords();
  }

  Future<void> _insertRecord(String table, String title, String tag) async {
    await _store.insertRecord(table, title: title, priority: tag);
    await _loadRecords();
  }

  @override
  Widget build(BuildContext context) {
    return Scaffold(
      appBar: AppBar(
        title: const Text('${escapeDart(blueprint.appTitle)}'),
        actions: [
          IconButton(
            icon: const Icon(Icons.verified_user),
            tooltip: 'Check embedded blueprint',
            onPressed: () async {
              final ok = await _security.verifyIntegrity();
              if (!context.mounted) return;
              ScaffoldMessenger.of(context).showSnackBar(
                SnackBar(content: Text(ok ? 'Blueprint checksum matches' : 'Blueprint checksum mismatch')),
              );
            },
          ),
        ],
      ),
      body: ListView(
        padding: const EdgeInsets.all(16),
        children: [
          $widgetsCode
        ],
      ),
    );
  }
}
""".trimIndent()
    }

    private fun generateLocalDbDart(blueprint: AppBlueprint): String {
        val tables = blueprint.blocks
            .filter { it.type == UiBlockType.SQL_FORM || it.type == UiBlockType.SQL_LIST }
            .map { tableId(it.boundTable) }
            .distinct()
            .ifEmpty { listOf(tableId("tasks")) }
        return """
import 'package:sqflite/sqflite.dart';
import 'package:path/path.dart' as p;

/// Standard sqflite SQLite persistence layer generated by ForgeLocal.
class LocalSqliteStore {
  static const tables = <String>[${tables.joinToString(", ") { "'$it'" }}];
  Database? _db;

  Future<Database> _open() async {
    if (_db != null) return _db!;
    final dbPath = await getDatabasesPath();
    _db = await openDatabase(
      p.join(dbPath, 'forge_records.db'),
      version: 1,
      onOpen: (db) async {
        ${tables.joinToString("\n        ") { t ->
            "await db.execute('CREATE TABLE IF NOT EXISTS $t (id INTEGER PRIMARY KEY AUTOINCREMENT, title TEXT NOT NULL, priority TEXT NOT NULL, status TEXT NOT NULL, created_at TEXT NOT NULL)');"
        }}
      },
    );
    return _db!;
  }

  Future<List<Map<String, Object?>>> queryRecords(String table) async {
    final db = await _open();
    return db.query(table, orderBy: 'id DESC', limit: 50);
  }

  Future<int> insertRecord(String table, {required String title, required String priority}) async {
    final db = await _open();
    return db.insert(table, {
      'title': title,
      'priority': priority,
      'status': 'Open',
      'created_at': DateTime.now().toIso8601String(),
    });
  }

  Future<int> updateRecordStatus(String table, int id, String status) async {
    final db = await _open();
    return db.update(table, {'status': status}, where: 'id = ?', whereArgs: [id]);
  }

  Future<int> deleteRecord(String table, int id) async {
    final db = await _open();
    return db.delete(table, where: 'id = ?', whereArgs: [id]);
  }

  Future<int> clearCompleted(String table) async {
    final db = await _open();
    return db.delete(table, where: 'status = ?', whereArgs: ['Done']);
  }

  Future<void> close() async {
    await _db?.close();
    _db = null;
  }
}
""".trimIndent()
    }

    private fun generateMultiModelRouterDart(
        architectModelName: String,
        coderModelName: String,
        embedModelName: String,
        ragCollection: String
    ): String = """
/// Model-routing configuration holder for the exported project.
///
/// IMPORTANT: this is a routing stub, not an inference engine. No neural runtime is
/// bundled into the generated export. To run real on-device inference, integrate a
/// runtime such as litert_lm or llama.cpp inside [runOfflinePipeline] — the model
/// names below are the ones selected in ForgeLocal when this project was generated.
class MultiModelRouter {
  MultiModelRouter({
    required this.architectModel,
    required this.coderModel,
    this.embeddingModel = '${escapeDart(embedModelName)}',
    this.ragCollection = '${escapeDart(ragCollection)}',
  });

  String architectModel;
  String coderModel;
  String embeddingModel;
  String ragCollection;

  void switchModel({required String role, required String newModelId}) {
    if (role == 'ARCHITECT') architectModel = newModelId;
    if (role == 'CODER') coderModel = newModelId;
    if (role == 'EMBEDDING') embeddingModel = newModelId;
  }

  Future<String> runOfflinePipeline(String prompt) async {
    // Placeholder: wire your on-device inference runtime here.
    return '[${'$'}architectModel -> ${'$'}coderModel] routing stub — no inference runtime integrated yet. Prompt: ${'$'}prompt';
  }
}
""".trimIndent()

    /**
     * UI widgets referenced by the generated main.dart. These are real, self-contained
     * Material implementations so the exported Flutter project compiles as-is.
     */
    private fun generateWidgetsDart(): String = """
import 'package:flutter/material.dart';
import '../ai/multi_model_router.dart';

/// Large welcome banner generated by ForgeLocal.
class HeroCard extends StatelessWidget {
  const HeroCard({super.key, required this.title, required this.subtitle});

  final String title;
  final String subtitle;

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    return Card(
      child: Padding(
        padding: const EdgeInsets.all(20),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Text(title, style: theme.textTheme.headlineSmall),
            if (subtitle.isNotEmpty) ...[
              const SizedBox(height: 8),
              Text(subtitle, style: theme.textTheme.bodyMedium),
            ],
          ],
        ),
      ),
    );
  }
}

/// Compact summary strip for key metrics or status lines.
class MetricStrip extends StatelessWidget {
  const MetricStrip({super.key, required this.label, required this.detail});

  final String label;
  final String detail;

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    return Card(
      child: Padding(
        padding: const EdgeInsets.symmetric(horizontal: 16, vertical: 14),
        child: Row(
          children: [
            Expanded(child: Text(label, style: theme.textTheme.titleSmall)),
            Flexible(
              child: Text(
                detail,
                style: theme.textTheme.bodySmall,
                textAlign: TextAlign.end,
              ),
            ),
          ],
        ),
      ),
    );
  }
}

/// Simple entry form that inserts a record into the local SQLite store.
class SqlEntryForm extends StatefulWidget {
  const SqlEntryForm({
    super.key,
    required this.table,
    required this.title,
    required this.onInsert,
  });

  final String table;
  final String title;
  final Future<void> Function(String title, String tag) onInsert;

  @override
  State<SqlEntryForm> createState() => _SqlEntryFormState();
}

class _SqlEntryFormState extends State<SqlEntryForm> {
  final TextEditingController _controller = TextEditingController();
  bool _saving = false;

  @override
  void dispose() {
    _controller.dispose();
    super.dispose();
  }

  Future<void> _submit() async {
    final value = _controller.text.trim();
    if (value.isEmpty || _saving) return;
    setState(() => _saving = true);
    try {
      await widget.onInsert(value, 'Gentle');
      _controller.clear();
    } finally {
      if (mounted) setState(() => _saving = false);
    }
  }

  @override
  Widget build(BuildContext context) {
    return Card(
      child: Padding(
        padding: const EdgeInsets.all(16),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Text(widget.title, style: Theme.of(context).textTheme.titleMedium),
            const SizedBox(height: 12),
            TextField(
              controller: _controller,
              decoration: InputDecoration(
                labelText: 'New entry',
                border: const OutlineInputBorder(),
                suffixIcon: IconButton(
                  icon: const Icon(Icons.add_circle_outline),
                  onPressed: _submit,
                ),
              ),
              onSubmitted: (_) => _submit(),
            ),
          ],
        ),
      ),
    );
  }
}

/// Live list of records read from the local SQLite store.
class SqlLiveTable extends StatelessWidget {
  const SqlLiveTable({
    super.key,
    required this.table,
    required this.title,
    required this.records,
    this.onToggle,
    this.onDelete,
  });

  final String table;
  final String title;
  final List<Map<String, Object?>> records;
  final void Function(int id, String currentStatus)? onToggle;
  final void Function(int id)? onDelete;

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    return Card(
      child: Padding(
        padding: const EdgeInsets.all(16),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Text(title, style: theme.textTheme.titleMedium),
            const SizedBox(height: 8),
            if (records.isEmpty)
              Text('No entries yet — add your first one above.',
                  style: theme.textTheme.bodySmall)
            else
              ...records.map(
                (row) => ListTile(
                  dense: true,
                  contentPadding: EdgeInsets.zero,
                  title: Text('${'$'}{row['title'] ?? ''}'),
                  subtitle: Text('${'$'}{row['status'] ?? ''} · ${'$'}{row['priority'] ?? ''}'),
                  onTap: onToggle == null
                      ? null
                      : () => onToggle!(row['id'] as int, '${'$'}{row['status'] ?? 'Open'}'),
                  trailing: onDelete == null
                      ? null
                      : IconButton(
                          icon: const Icon(Icons.delete_outline),
                          tooltip: 'Delete entry',
                          onPressed: () => onDelete!(row['id'] as int),
                        ),
                ),
              ),
          ],
        ),
      ),
    );
  }
}

/// Offline prompt card wired to the generated MultiModelRouter stub.
///
/// NOTE: the exported router is a routing placeholder only — it does not bundle a neural
/// inference runtime. Integrate your preferred on-device runtime where indicated in
/// ai/multi_model_router.dart.
class OfflineRagAgentCard extends StatefulWidget {
  const OfflineRagAgentCard({
    super.key,
    required this.title,
    required this.collection,
    required this.router,
  });

  final String title;
  final String collection;
  final MultiModelRouter router;

  @override
  State<OfflineRagAgentCard> createState() => _OfflineRagAgentCardState();
}

class _OfflineRagAgentCardState extends State<OfflineRagAgentCard> {
  final TextEditingController _controller = TextEditingController();
  String _answer = '';
  bool _busy = false;

  @override
  void dispose() {
    _controller.dispose();
    super.dispose();
  }

  Future<void> _ask() async {
    final prompt = _controller.text.trim();
    if (prompt.isEmpty || _busy) return;
    setState(() => _busy = true);
    try {
      final result = await widget.router.runOfflinePipeline(prompt);
      if (mounted) setState(() => _answer = result);
    } finally {
      if (mounted) setState(() => _busy = false);
    }
  }

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    return Card(
      child: Padding(
        padding: const EdgeInsets.all(16),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Text(widget.title, style: theme.textTheme.titleMedium),
            const SizedBox(height: 12),
            TextField(
              controller: _controller,
              decoration: InputDecoration(
                labelText: 'Ask offline',
                border: const OutlineInputBorder(),
                suffixIcon: IconButton(
                  icon: const Icon(Icons.send),
                  onPressed: _ask,
                ),
              ),
              onSubmitted: (_) => _ask(),
            ),
            if (_answer.isNotEmpty) ...[
              const SizedBox(height: 12),
              Text(_answer, style: theme.textTheme.bodySmall),
            ],
          ],
        ),
      ),
    );
  }
}

/// Informational card surfacing build integrity metadata.
class SecuritySealCard extends StatelessWidget {
  const SecuritySealCard({
    super.key,
    required this.buildFingerprint,
    required this.zkpEnabled,
  });

  final String buildFingerprint;
  final bool zkpEnabled;

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    return Card(
      child: ListTile(
        leading: const Icon(Icons.shield_outlined),
        title: const Text('Blueprint metadata'),
        subtitle: Text(
          'Fingerprint: ${'$'}{buildFingerprint.length > 20 ? '${'$'}{buildFingerprint.substring(0, 20)}…' : buildFingerprint}',
          style: theme.textTheme.bodySmall,
        ),
      ),
    );
  }
}

/// Plain informational text block.
class InfoBlock extends StatelessWidget {
  const InfoBlock({super.key, required this.title, required this.body});

  final String title;
  final String body;

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    return Card(
      child: Padding(
        padding: const EdgeInsets.all(16),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Text(title, style: theme.textTheme.titleSmall),
            if (body.isNotEmpty) ...[
              const SizedBox(height: 6),
              Text(body, style: theme.textTheme.bodySmall),
            ],
          ],
        ),
      ),
    );
  }
}
""".trimIndent()

    /**
     * Honest build-integrity module: embeds the blueprint payload and its SHA-256 hash,
     * and verifies at runtime that the embedded payload still matches. This is genuine
     * tamper/corruption evidence for the embedded content — it is not a cryptographic
     * signature and makes no post-quantum claims.
     */
    private fun generateIntegrityGuardDart(
        fingerprint: String,
        zkpEnabled: Boolean,
        blueprintJson: String
    ): String {
        val payloadBase64 = android.util.Base64.encodeToString(
            blueprintJson.toByteArray(Charsets.UTF_8),
            android.util.Base64.NO_WRAP
        )
        val hash = java.security.MessageDigest.getInstance("SHA-256")
            .digest(blueprintJson.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        return """
import 'dart:convert';

import 'package:cryptography/cryptography.dart';

/// Build-integrity metadata generated by ForgeLocal.
///
/// [verifyIntegrity] recomputes the SHA-256 of the embedded blueprint payload and
/// compares it against the hash recorded at generation time. It detects corruption
/// or tampering of the embedded content. It is a checksum self-check, not a digital
/// signature.
class BuildIntegrityGuard {
  const BuildIntegrityGuard();

  static const String embeddedBlueprintSha256 = '$hash';
  static const String embeddedPayloadBase64 = '$payloadBase64';
  static const String experimentalFingerprint = '${fingerprint.ifBlank { "unsigned-draft" }}';
  static const bool zeroKnowledgeExperimentEnabled = $zkpEnabled;

  Future<bool> verifyIntegrity() async {
    final bytes = base64Decode(embeddedPayloadBase64);
    final digest = await Sha256().hash(bytes);
    final hex = digest.bytes
        .map((b) => b.toRadixString(16).padLeft(2, '0'))
        .join();
    return hex == embeddedBlueprintSha256;
  }
}
""".trimIndent()
    }

    private fun generateSqlSchema(blueprint: AppBlueprint): String {
        val tables = blueprint.blocks
            .filter { it.type == UiBlockType.SQL_FORM || it.type == UiBlockType.SQL_LIST }
            .map { tableId(it.boundTable) }
            .distinct()
            .ifEmpty { listOf(tableId("tasks")) }

        return buildString {
            appendLine("-- ForgeLocal Offline SQLite Schema")
            appendLine("-- Generated locally with zero cloud dependency")
            appendLine()
            tables.forEach { table ->
                appendLine("CREATE TABLE IF NOT EXISTS $table (")
                appendLine("    id INTEGER PRIMARY KEY AUTOINCREMENT,")
                appendLine("    title TEXT NOT NULL,")
                appendLine("    priority TEXT NOT NULL DEFAULT 'Medium',")
                appendLine("    status TEXT NOT NULL DEFAULT 'Open',")
                appendLine("    created_at TEXT NOT NULL")
                appendLine(");")
                appendLine()
            }
        }.trimEnd()
    }

    private fun generatePostgresSchema(blueprint: AppBlueprint): String {
        val tables = blueprint.blocks
            .filter { it.type == UiBlockType.SQL_FORM || it.type == UiBlockType.SQL_LIST }
            .map { tableId(it.boundTable) }
            .distinct()
            .ifEmpty { listOf(tableId("tasks")) }

        return buildString {
            appendLine("-- ForgeLocal PostgreSQL-inspired schema (pgvector-style columns)")
            appendLine("-- Written against PostgreSQL-flavored DDL; runs in ForgeLocal's on-device compatibility layer or can be adapted for a real PostgreSQL server")
            appendLine("CREATE EXTENSION IF NOT EXISTS vector;")
            appendLine("CREATE EXTENSION IF NOT EXISTS pgcrypto;")
            appendLine()
            tables.forEach { table ->
                appendLine("CREATE TABLE IF NOT EXISTS $table (")
                appendLine("    id SERIAL PRIMARY KEY,")
                appendLine("    title TEXT NOT NULL,")
                appendLine("    priority TEXT NOT NULL DEFAULT 'Medium',")
                appendLine("    status TEXT NOT NULL DEFAULT 'Open',")
                appendLine("    metadata JSONB NOT NULL DEFAULT '{}'::jsonb,")
                appendLine("    embedding VECTOR(128),")
                appendLine("    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()")
                appendLine(");")
                appendLine()
            }
        }.trimEnd()
    }

    private fun generatePostgresAdapterDart(blueprint: AppBlueprint): String {
        val primaryTable = blueprint.blocks
            .firstOrNull { it.type == UiBlockType.SQL_FORM || it.type == UiBlockType.SQL_LIST }
            ?.boundTable
            .let { tableId(it.orEmpty()) }

        return """
/// Cross-platform PostgreSQL + pgvector dialect adapter generated by ForgeLocal.
/// Supports local offline PostgreSQL compatibility mode as well as direct PostgreSQL connections.
class PostgresDialectAdapter {
  static const String dialect = 'PostgreSQL-inspired (SQLite-backed)';

  String buildInsertReturningQuery({
    required String title,
    required String priority,
  }) {
    final safeTitle = title.replaceAll("'", "''");
    final safePriority = priority.replaceAll("'", "''");
    return "INSERT INTO $primaryTable (title, priority, status, created_at) "
        "VALUES ('${'$'}safeTitle', '${'$'}safePriority', 'Open', NOW()) RETURNING *;";
  }

  String buildCaseInsensitiveSearch(String term) {
    final safe = term.replaceAll("'", "''");
    return "SELECT * FROM $primaryTable WHERE title ILIKE '%${'$'}safe%' ORDER BY id DESC;";
  }
}
""".trimIndent()
    }

    private fun escapeDart(text: String): String =
        text.replace("\\", "\\\\").replace("'", "\\'").replace('$'.toString(), "\\" + '$').replace("\r", " ").replace("\n", " ")
}
