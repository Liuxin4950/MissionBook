import 'dart:convert';
import 'dart:io';
import 'dart:typed_data';

import 'package:flutter_secure_storage/flutter_secure_storage.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:mission_book/application/assistant/assistant_provider_catalog.dart';
import 'package:mission_book/application/backup/backup_service.dart';
import 'package:mission_book/data/backup/local_resources_base.dart';
import 'package:mission_book/data/backup/local_resources_io.dart';
import 'package:mission_book/data/backup/local_resources_web.dart';

/// 备份只携带助手设置，凭据始终留在设备安全存储；旧备份里的凭据字段也必须忽略。
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  late Directory support;

  setUp(() async {
    support = await Directory.systemTemp.createTemp('missionbook_backup_');
    FlutterSecureStorage.setMockInitialValues({});
  });

  tearDown(() async {
    FlutterSecureStorage.setMockInitialValues({});
    if (await support.exists()) await support.delete(recursive: true);
  });

  final factories = <String, LocalResourceStore Function()>{
    'io': () => IoLocalResourceStore(
      directory: () async => support,
      storage: const FlutterSecureStorage(),
    ),
    'web': () => WebLocalResourceStore(storage: const FlutterSecureStorage()),
  };

  for (final entry in factories.entries) {
    group('${entry.key} 本机资源', () {
      test('collect 排除所有凭据键，保留非敏感助手设置', () async {
        FlutterSecureStorage.setMockInitialValues({
          'assistant_credential_DEEPSEEK_API_KEY': 'sk-deepseek',
          'assistant_credential_MISSIONBOOK_TAVILY_API_KEY': 'tvly-secret',
          'assistant_provider_catalog': '{"providers":[]}',
          'assistant_persona': '{"tone":"plain"}',
        });

        final files = await entry.value().collect({
          BackupResource.assistantSettings,
        });
        final sections =
            jsonDecode(utf8.decode(files[localResourcesEntry]!)) as Map;
        final settings = (sections['assistantSettings'] as Map)
            .cast<String, String>();

        expect(settings.keys.where(isAssistantCredentialStorageKey), isEmpty);
        expect(settings['assistant_provider_catalog'], '{"providers":[]}');
        expect(settings['assistant_persona'], '{"tone":"plain"}');
      });

      test('旧备份中的凭据被忽略，本机凭据不被覆盖或删除', () async {
        FlutterSecureStorage.setMockInitialValues({
          'assistant_credential_DEEPSEEK_API_KEY': '本机-key',
          'assistant_stale': '本机残留',
        });
        final legacy = Uint8List.fromList(
          utf8.encode(
            jsonEncode({
              'assistantSettings': {
                'assistant_credential_DEEPSEEK_API_KEY': '旧备份-key',
                'assistant_credential_MISSIONBOOK_TAVILY_API_KEY': '旧备份新增-key',
                'assistant_permission_mode': 'relaxed',
              },
            }),
          ),
        );

        await entry.value().apply({localResourcesEntry: legacy});

        const storage = FlutterSecureStorage();
        expect(
          await storage.read(key: 'assistant_credential_DEEPSEEK_API_KEY'),
          '本机-key',
        );
        expect(
          await storage.read(
            key: 'assistant_credential_MISSIONBOOK_TAVILY_API_KEY',
          ),
          isNull,
        );
        expect(
          await storage.read(key: 'assistant_permission_mode'),
          'relaxed',
        );
        expect(await storage.read(key: 'assistant_stale'), isNull);
      });

      test('非敏感助手设置随备份导出并恢复，恢复后凭据仍需重新填写', () async {
        FlutterSecureStorage.setMockInitialValues({
          'assistant_credential_DEEPSEEK_API_KEY': '导出设备-key',
          'assistant_provider_catalog': '{"providers":[{"id":"p"}]}',
          'assistant_persona': '{"tone":"warm"}',
          'assistant_permission_mode': 'standard',
        });

        final exported = await entry.value().collect({
          BackupResource.assistantSettings,
        });
        FlutterSecureStorage.setMockInitialValues({
          'assistant_credential_DEEPSEEK_API_KEY': '目标设备-key',
          'assistant_permission_mode': 'full',
        });

        await entry.value().apply(exported);

        const storage = FlutterSecureStorage();
        expect(
          await storage.read(key: 'assistant_provider_catalog'),
          '{"providers":[{"id":"p"}]}',
        );
        expect(await storage.read(key: 'assistant_persona'), '{"tone":"warm"}');
        expect(
          await storage.read(key: 'assistant_permission_mode'),
          'standard',
        );
        // 凭据既不来自备份，也不被备份清空。
        expect(
          await storage.read(key: 'assistant_credential_DEEPSEEK_API_KEY'),
          '目标设备-key',
        );
      });
    });
  }
}