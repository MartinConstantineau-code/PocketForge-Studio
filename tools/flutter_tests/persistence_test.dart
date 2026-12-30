// Executable verification of the generated sqflite persistence layer.
// Copied into the generated fixture project by CI; uses sqflite_common_ffi so the
// exact generated LocalSqliteStore code runs against real SQLite on the test host.
import 'package:flutter_test/flutter_test.dart';
import 'package:sqflite_common_ffi/sqflite_ffi.dart';
import 'package:forge_fixture/data/local_sqlite_store.dart';

void main() {
  sqfliteFfiInit();
  databaseFactory = databaseFactoryFfi;

  test('database initializes and creates declared tables', () async {
    final store = LocalSqliteStore();
    for (final table in LocalSqliteStore.tables) {
      final rows = await store.queryRecords(table);
      expect(rows, isA<List<Map<String, Object?>>>());
    }
    await store.close();
  });

  test('insert and retrieve round-trips a record', () async {
    final store = LocalSqliteStore();
    final table = LocalSqliteStore.tables.first;
    final id = await store.insertRecord(table, title: 'Buy milk', priority: 'Gentle');
    expect(id, greaterThan(0));
    final rows = await store.queryRecords(table);
    final row = rows.firstWhere((r) => r['id'] == id);
    expect(row['title'], 'Buy milk');
    expect(row['status'], 'Open');
    await store.close();
  });

  test('status update round-trips', () async {
    final store = LocalSqliteStore();
    final table = LocalSqliteStore.tables.first;
    final id = await store.insertRecord(table, title: 'Toggle me', priority: 'Gentle');
    final changed = await store.updateRecordStatus(table, id, 'Done');
    expect(changed, 1);
    final rows = await store.queryRecords(table);
    expect(rows.firstWhere((r) => r['id'] == id)['status'], 'Done');
    await store.close();
  });

  test('delete removes exactly the intended record', () async {
    final store = LocalSqliteStore();
    final table = LocalSqliteStore.tables.first;
    final keep = await store.insertRecord(table, title: 'Keep', priority: 'Gentle');
    final drop = await store.insertRecord(table, title: 'Drop', priority: 'Gentle');
    await store.deleteRecord(table, drop);
    final rows = await store.queryRecords(table);
    expect(rows.any((r) => r['id'] == keep), isTrue);
    expect(rows.any((r) => r['id'] == drop), isFalse);
    await store.close();
  });

  test('clearCompleted removes only Done rows', () async {
    final store = LocalSqliteStore();
    final table = LocalSqliteStore.tables.first;
    final open = await store.insertRecord(table, title: 'Still open', priority: 'Gentle');
    final done = await store.insertRecord(table, title: 'Finished', priority: 'Gentle');
    await store.updateRecordStatus(table, done, 'Done');
    await store.clearCompleted(table);
    final rows = await store.queryRecords(table);
    expect(rows.any((r) => r['id'] == open), isTrue);
    expect(rows.any((r) => r['id'] == done), isFalse);
    await store.close();
  });

  test('records persist across store restart', () async {
    final table = LocalSqliteStore.tables.first;
    final first = LocalSqliteStore();
    final id = await first.insertRecord(table, title: 'Survives restart', priority: 'Gentle');
    await first.close();
    final second = LocalSqliteStore();
    final rows = await second.queryRecords(table);
    expect(rows.any((r) => r['id'] == id && r['title'] == 'Survives restart'), isTrue);
    await second.close();
  });

  test('multi-table bindings are isolated', () async {
    final store = LocalSqliteStore();
    if (LocalSqliteStore.tables.length < 2) return; // single-table fixture: vacuous pass
    final a = LocalSqliteStore.tables[0];
    final b = LocalSqliteStore.tables[1];
    final id = await store.insertRecord(a, title: 'In table A', priority: 'Gentle');
    final rowsB = await store.queryRecords(b);
    expect(rowsB.any((r) => r['id'] == id && r['title'] == 'In table A'), isFalse);
    await store.close();
  });

  test('errors surface loudly instead of silent empty results', () async {
    final store = LocalSqliteStore();
    // Querying a table that was never created must throw, not return fake success.
    expect(() => store.queryRecords('table_that_does_not_exist'), throwsA(anything));
    await store.close();
  });
}
