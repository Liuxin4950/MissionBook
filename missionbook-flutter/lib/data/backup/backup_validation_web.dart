import 'package:drift/wasm.dart';
import 'package:sqlite3/wasm.dart';

import '../local/app_database.dart';

/// Web 导出仍在内存拼包，总上限保持 768 MiB；展开后受浏览器内存约束。
const maxBackupArchiveBytes = 768 * 1024 * 1024;
const maxExpandedBackupArchiveBytes = 1024 * 1024 * 1024;

Future<AppDatabase> openBackupValidationDatabase() async {
  final sqlite = await WasmSqlite3.loadFromUrl(
    Uri.base.resolve('sqlite3.wasm'),
  );
  sqlite.registerVirtualFileSystem(InMemoryFileSystem(), makeDefault: true);
  return AppDatabase(executor: WasmDatabase.inMemory(sqlite));
}