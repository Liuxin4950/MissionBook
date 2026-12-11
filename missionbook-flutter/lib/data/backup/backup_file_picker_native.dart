import 'dart:typed_data';
import 'package:file_selector_platform_interface/file_selector_platform_interface.dart';
import 'backup_archive.dart';

/// 导入时按文件流读取的来源；长度先校验，读取过程仍可逐块检查。
typedef BackupFileSource = ({
  String name,
  int length,
  Stream<List<int>> Function() openRead,
});

Future<XFile?> _openBackupFile() async {
  final file = await FileSelectorPlatform.instance.openFile(
    acceptedTypeGroups: const [
      XTypeGroup(
        label: 'MissionBook 完整备份',
        extensions: ['zip'],
        mimeTypes: ['application/zip'],
      ),
    ],
    confirmButtonText: '校验备份',
  );
  if (file == null) return null;
  if (!file.name.toLowerCase().endsWith('.zip') ||
      await file.length() > maxBackupBytes) {
    throw const FormatException('请选择不超过 256 MiB 的 ZIP 备份');
  }
  return file;
}

Future<Uint8List?> pickBackupFile() async {
  final file = await _openBackupFile();
  if (file == null) return null;
  final builder = BytesBuilder(copy: false);
  await for (final chunk in file.openRead()) {
    if (builder.length + chunk.length > maxBackupBytes) {
      throw const FormatException('备份超过 256 MiB');
    }
    builder.add(chunk);
  }
  return builder.takeBytes();
}

/// 文件流入口：不先整包读入内存，由调用方按需消费。
Future<BackupFileSource?> pickBackupFileSource() async {
  final file = await _openBackupFile();
  if (file == null) return null;
  return (
    name: file.name,
    length: await file.length(),
    openRead: () => file.openRead().cast<List<int>>(),
  );
}