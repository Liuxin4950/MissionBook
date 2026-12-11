import 'dart:convert';
import 'dart:typed_data';

import 'package:flutter_secure_storage/flutter_secure_storage.dart';

import '../../application/assistant/assistant_provider_catalog.dart';
import '../../application/backup/backup_scope.dart';
import '../../application/backup/backup_service.dart';
import 'backup_manifest.dart';
import 'development_backup.dart';
import 'local_resources_base.dart';

LocalResourceStore createLocalResourceStore() => WebLocalResourceStore();

/// 浏览器没有应用支持目录，只有助手设置与开发偏好可以带走；资料、动效、提醒与模型不适用。
class WebLocalResourceStore implements LocalResourceStore {
  WebLocalResourceStore({FlutterSecureStorage? storage})
    : _storage = storage ?? const FlutterSecureStorage();

  final FlutterSecureStorage _storage;

  @override
  Future<Map<String, Uint8List>> collect(
    Set<BackupResource> resources, {
    DevelopmentScope? development,
  }) async {
    final sections = <String, Object?>{};
    if (resources.contains(BackupResource.assistantSettings)) {
      // 凭据只留在浏览器安全存储，备份仅携带非敏感助手设置。
      final settings = {
        for (final entry in (await _storage.readAll()).entries)
          if (!isAssistantCredentialStorageKey(entry.key))
            entry.key: entry.value,
      };
      if (settings.isNotEmpty) sections['assistantSettings'] = settings;
    }
    if (development?.includeSettings ?? false) {
      final settings = await readDevelopmentSettings(_storage);
      // 三项全空时不写段，避免恢复时把目标设备的开发偏好清空。
      if (settings.isNotEmpty) sections['developmentSettings'] = settings;
    }
    if (sections.isEmpty) return {};
    return {
      localResourcesEntry: Uint8List.fromList(utf8.encode(jsonEncode(sections))),
    };
  }

  @override
  Future<void> apply(
    Map<String, Uint8List> files, [
    Set<BackupSection>? sections,
  ]) async {
    final raw = files[localResourcesEntry];
    if (raw == null) return;
    final decoded = jsonDecode(utf8.decode(raw));
    if (decoded is! Map) throw const FormatException('本机资源清单无效');
    final settings = decoded['assistantSettings'];
    if (settings != null) {
      if (settings is! Map) throw const FormatException('助手设置内容无效');
      final entries = <String, String>{};
      for (final entry in settings.entries) {
        final value = entry.value;
        if (entry.key is! String || value is! String) {
          throw const FormatException('助手设置内容无效');
        }
        entries[entry.key as String] = value;
      }
      for (final key in (await _storage.readAll()).keys.toList()) {
        if (!isAssistantCredentialStorageKey(key) &&
            !entries.containsKey(key)) {
          await _storage.delete(key: key);
        }
      }
      for (final entry in entries.entries) {
        // 旧备份里的凭据字段忽略，也不覆盖或清除本机凭据。
        if (isAssistantCredentialStorageKey(entry.key)) continue;
        await _storage.write(key: entry.key, value: entry.value);
      }
    }
    final development = decoded['developmentSettings'];
    if (development != null &&
        (sections == null ||
            sections.contains(BackupSection.developmentSettings))) {
      if (development is! Map) throw const FormatException('开发偏好内容无效');
      final entries = <String, String>{};
      for (final entry in development.entries) {
        final value = entry.value;
        if (!developmentSettingsKeys.contains(entry.key)) continue;
        if (value is! String) throw const FormatException('开发偏好内容无效');
        entries[entry.key as String] = value;
      }
      // 只替换三个白名单键：其余开发键与本机凭据保持原值。
      for (final key in developmentSettingsKeys) {
        final value = entries[key];
        if (value == null) {
          await _storage.delete(key: key);
        } else {
          await _storage.write(key: key, value: value);
        }
      }
    }
  }

  @override
  Future<int> installedSpeechBytes() async => 0;
}