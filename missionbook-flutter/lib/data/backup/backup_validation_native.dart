import 'package:drift/native.dart';
import '../local/app_database.dart';

/// 原生平台内存与临时文件均可支撑更大的流式备份，总上限放宽到 4 GiB。
const maxBackupArchiveBytes = 4 * 1024 * 1024 * 1024;
const maxExpandedBackupArchiveBytes = 4 * 1024 * 1024 * 1024;

Future<AppDatabase> openBackupValidationDatabase() async =>
    AppDatabase(executor: NativeDatabase.memory());