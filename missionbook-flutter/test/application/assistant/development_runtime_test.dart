import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:mission_book/application/assistant/development_runtime.dart';

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  const channel = MethodChannel('mission_book/development_runtime');
  final messenger =
      TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;

  late List<String> calls;

  void mockRuntime({
    required bool bundledAvailable,
    String abi = 'x86_64',
  }) {
    messenger.setMockMethodCallHandler(channel, (call) async {
      calls.add(call.method);
      switch (call.method) {
        case 'status':
          return <String, Object?>{
            'abi': abi,
            'backend': 'proot',
            'bundledAvailable': bundledAvailable,
            'signature': 'unverified',
          };
        case 'install':
        case 'checkUpdate':
          return <String, Object?>{
            'abi': abi,
            'installed': true,
            'bundledAvailable': bundledAvailable,
          };
        default:
          return null;
      }
    });
  }

  setUp(() => calls = <String>[]);

  tearDown(() => messenger.setMockMethodCallHandler(channel, null));

  test('内置缺失且远端地址不可用时不发起远端请求', () async {
    mockRuntime(bundledAvailable: false);
    // 无 scheme 的地址不可用，用于覆盖"拒绝远端"分支（默认地址发布后已可用）。
    final runtime = LocalDevelopmentRuntime(
      baseUrl: 'github.com/Liuxin4950/MissionBook',
    );

    await expectLater(
      runtime.install(),
      throwsA(
        isA<PlatformException>()
            .having((e) => e.code, 'code', 'runtime_bundled_missing')
            .having(
              (e) => e.message,
              'message',
              allOf(
                contains('assets/development_runtime/manifest-x86_64.json'),
                contains('构建脚本'),
              ),
            ),
      ),
    );
    expect(calls, contains('status'));
    expect(calls, isNot(contains('install')));
  });

  test('内置缺失且远端地址不可用时 checkUpdate 同样不发起远端请求', () async {
    mockRuntime(bundledAvailable: false);
    final runtime = LocalDevelopmentRuntime(
      baseUrl: 'github.com/Liuxin4950/MissionBook',
    );

    await expectLater(runtime.checkUpdate(), throwsA(isA<PlatformException>()));
    expect(calls, isNot(contains('checkUpdate')));
  });

  test('内置缺失但配置了可用地址时保留远端下载', () async {
    mockRuntime(bundledAvailable: false);
    final runtime = LocalDevelopmentRuntime(baseUrl: 'http://127.0.0.1:8765');

    final status = await runtime.install();

    expect(status.installed, isTrue);
    expect(calls, contains('status'));
    expect(calls, contains('install'));
  });

  test('内置缺失且默认地址已发布时走远端下载', () async {
    mockRuntime(bundledAvailable: false);
    final runtime = LocalDevelopmentRuntime();

    final status = await runtime.install();

    expect(status.installed, isTrue);
    expect(calls, contains('status'));
    expect(calls, contains('install'));
  });

  test('内置资产存在时直接安装，不需要远端', () async {
    mockRuntime(bundledAvailable: true);
    final runtime = LocalDevelopmentRuntime();

    final status = await runtime.install();

    expect(status.installed, isTrue);
    expect(calls, contains('install'));
  });

  test('发布地址可用性：默认地址已发布可用，非法地址被拒绝', () {
    // `unpublishedReleaseTags` 现为空 const 集合，无法在不改动 API 的前提下注入
    // 一个"未发布 tag"来验证拒绝分支，因此这里只覆盖默认地址放行与结构性非法地址的拒绝。
    expect(
      LocalDevelopmentRuntime.remoteBaseUsable(
        LocalDevelopmentRuntime.downloadBaseUrl,
      ),
      isTrue,
    );
    expect(
      LocalDevelopmentRuntime.remoteBaseUsable(
        'https://github.com/Liuxin4950/MissionBook/releases/download/other-tag',
      ),
      isTrue,
    );
    expect(
      LocalDevelopmentRuntime.remoteBaseUsable('https://example.com/runtime'),
      isTrue,
    );
    expect(
      LocalDevelopmentRuntime.remoteBaseUsable('http://127.0.0.1:8765'),
      isTrue,
    );
    expect(LocalDevelopmentRuntime.remoteBaseUsable(''), isFalse);
    expect(
      LocalDevelopmentRuntime.remoteBaseUsable('github.com/MissionBook/releases'),
      isFalse,
    );
  });
}