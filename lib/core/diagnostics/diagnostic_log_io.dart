import 'dart:convert';
import 'dart:io';

import 'package:path_provider/path_provider.dart';

import 'diagnostic_log.dart';

/// 原生平台写入应用支持目录下的单个轮转文件：512 KiB 上限 + 1 份 `.1` 备份。
DiagnosticLogWriter createDiagnosticLogWriter() =>
    FileDiagnosticLogWriter(directory: getApplicationSupportDirectory);

class FileDiagnosticLogWriter implements DiagnosticLogWriter {
  FileDiagnosticLogWriter({
    required this.directory,
    this.maxBytes = diagnosticLogMaxBytes,
  });

  final Future<Directory> Function() directory;
  final int maxBytes;

  Future<File> _file() async {
    final base = await directory();
    final file = File('${base.path}/diagnostics/$diagnosticLogFileName');
    await file.parent.create(recursive: true);
    return file;
  }

  @override
  Future<void> write(String record) async {
    final file = await _file();
    final length = await file.exists() ? await file.length() : 0;
    final size = utf8.encode(record).length;
    // 单条记录由格式化阶段限制在数 KB，轮转后写入不会明显超过上限。
    if (length > 0 && length + size > maxBytes) {
      await _rotate(file);
    }
    await file.writeAsString(record, mode: FileMode.append, flush: true);
  }

  Future<void> _rotate(File file) async {
    final backup = File('${file.path}.1');
    if (await backup.exists()) await backup.delete();
    await file.rename(backup.path);
  }

  @override
  Future<void> close() async {}
}
