import 'dart:io';

import 'package:dsh_client/dsh_client.dart';
import 'package:flutter/foundation.dart' show debugPrint;
import 'package:flutter_test/flutter_test.dart';
import 'package:integration_test/integration_test.dart';
import 'package:mission_book/application/assistant/development_runtime.dart';
import 'package:path_provider/path_provider.dart';

/// 在真机/模拟器上跑一遍本地运行环境的真实生命周期：
/// PRoot 安装 → 启动 → DSH 连接 → 停止。只读真实结果并打印，不伪造数据。
///
/// 运行：flutter test --no-pub -d `<device>` integration_test/development_runtime_e2e_test.dart
void main() {
  IntegrationTestWidgetsFlutterBinding.ensureInitialized();

  test('PRoot 安装→启动→DSH 联通→停止（内置 x86_64 归档）', () async {
    final runtime = LocalDevelopmentRuntime();

    // ---- a. 安装前状态 ----
    var status = await runtime.status();
    debugPrint(
      'E2E: status.before installed=${status.installed} running=${status.running} '
      'abi=${status.abi} bundledAvailable=${status.bundledAvailable} '
      'corrupt=${status.corrupt} signature=${status.signature} '
      'runtimeVersion=${status.runtimeVersion} dshVersion=${status.dshVersion} '
      'signatureWarning=${status.signatureWarning}',
    );

    // 清单与已安装版本比较（installedVersion 只在 Update 结果里，不在 Status）。
    try {
      final update = await runtime.checkUpdate();
      debugPrint(
        'E2E: checkUpdate.before installedVersion=${update.installedVersion} '
        'remoteVersion=${update.remoteVersion} updateAvailable=${update.updateAvailable} '
        'bytes=${update.bytes}',
      );
    } catch (error) {
      debugPrint('E2E: checkUpdate.before.error ${error.runtimeType}: $error');
    }

    // ---- b. 未安装则安装并轮询至 installed == true（上限 300s，每 2s）----
    if (!status.installed) {
      debugPrint('E2E: install.start');
      await runtime.install();
      debugPrint('E2E: install.returned');

      var waited = 0;
      while (!status.installed && waited < 300) {
        await Future<void>.delayed(const Duration(seconds: 2));
        waited += 2;
        status = await runtime.status();
        if (waited % 20 == 0 || status.installed || status.corrupt) {
          debugPrint(
            'E2E: install.poll t=${waited}s installed=${status.installed} '
            'corrupt=${status.corrupt} runtimeVersion=${status.runtimeVersion}',
          );
        }
        if (status.corrupt) {
          debugPrint('E2E: install.poll corrupt=true，停止轮询等待人工处理');
          break;
        }
      }
      expect(status.installed, isTrue,
          reason: '安装轮询超过 300s 仍未 installed（见上方 install.poll 日志）');
    } else {
      debugPrint('E2E: install.skipped 已安装');
    }
    await dumpRuntimeDir('after-install');

    // 安装后核对真实版本号（来自 rootfs.version）。
    final installedUpdate = await runtime.checkUpdate();
    debugPrint(
      'E2E: checkUpdate.after installedVersion=${installedUpdate.installedVersion} '
      'remoteVersion=${installedUpdate.remoteVersion}',
    );
    expect(installedUpdate.installedVersion, isNotNull,
        reason: '安装后仍然读不到 installedVersion');
    expect(installedUpdate.installedVersion, contains('r15-dsh0.2.2-rc.1'),
        reason: 'installedVersion 与清单 runtimeVersion 不一致');

    // ---- c. 启动并轮询至 running == true 且有 launchUrl（上限 180s）----
    debugPrint('E2E: start.start');
    final startedUrl = await runtime.start();
    debugPrint('E2E: start.returned launchUrl=$startedUrl');

    var waitedStart = 0;
    status = await runtime.status();
    while ((!status.running || status.launchUrl == null) && waitedStart < 180) {
      await Future<void>.delayed(const Duration(seconds: 2));
      waitedStart += 2;
      status = await runtime.status();
      if (waitedStart % 10 == 0 || status.running) {
        debugPrint(
          'E2E: start.poll t=${waitedStart}s running=${status.running} '
          'launchUrl=${status.launchUrl}',
        );
      }
    }
    expect(status.running, isTrue,
        reason: '启动轮询超过 180s 仍未 running（见上方 start.poll 日志）');
    expect(status.launchUrl, isNotNull, reason: '运行中但没有 launchUrl');
    debugPrint('E2E: start.running running=${status.running} launchUrl=${status.launchUrl}');
    expect(status.launchUrl!.startsWith('http://127.0.0.1:'), isTrue,
        reason: 'launchUrl 不是回环地址：${status.launchUrl}');

    // ---- d. 用 DSH SDK 连一次，读 hostVersion / session-list ----
    final launchUrl = status.launchUrl!;
    try {
      final client = await DshClient.connect(
        launchUrl: launchUrl,
        readyTimeout: const Duration(seconds: 20),
      );
      debugPrint('E2E: dsh.connect => CONNECTED hostVersion=${client.carrier.hostVersion}');
      try {
        final sessions = await client.listSessions();
        debugPrint('E2E: dsh.session/list => ${sessions.length} sessions');
        if (sessions.isNotEmpty) {
          debugPrint('E2E: dsh.session/list.first => id=${sessions.first.sessionId}');
        }
      } catch (error) {
        debugPrint('E2E: dsh.session/list.error ${error.runtimeType}: $error');
      }
      await client.close();
      debugPrint('E2E: dsh.connect.closed');
    } catch (error) {
      // 区分“端口没起”和“协议/握手不匹配”：原样打印类型与文本。
      debugPrint('E2E: dsh.connect.FAILED type=${error.runtimeType} text=$error');
    }

    // ---- e. 停止并轮询至 running == false（上限 60s）----
    debugPrint('E2E: stop.start');
    await runtime.stop();
    var waitedStop = 0;
    status = await runtime.status();
    while (status.running && waitedStop < 60) {
      await Future<void>.delayed(const Duration(seconds: 2));
      waitedStop += 2;
      status = await runtime.status();
      debugPrint('E2E: stop.poll t=${waitedStop}s running=${status.running}');
    }
    expect(status.running, isFalse,
        reason: '停止轮询超过 60s 仍 running（见上方 stop.poll 日志）');
    debugPrint('E2E: stop.done running=${status.running} launchUrl=${status.launchUrl}');
    await dumpRuntimeDir('after-stop');
  });
}

/// 打印应用自身 files/development-runtime 目录的真实条目（不接触外部存储）。
Future<void> dumpRuntimeDir(String label) async {
  try {
    final support = await getApplicationSupportDirectory();
    final root = Directory('${support.path}/development-runtime');
    if (!root.existsSync()) {
      debugPrint('E2E: dir[$label] MISSING ${root.path}');
      return;
    }
    final entries = root
        .listSync(followLinks: false)
        .map((entity) {
          final name = entity.path.substring(entity.path.lastIndexOf('/') + 1);
          var kind = 'file';
          var size = '-';
          if (entity is Directory) {
            kind = 'dir';
          } else if (entity is Link) {
            kind = 'link';
          } else if (entity is File) {
            try {
              size = entity.lengthSync().toString();
            } catch (_) {}
          }
          return '$name:$kind:$size';
        })
        .toList()
      ..sort();
    debugPrint('E2E: dir[$label] path=${root.path} entries=${entries.join(', ')}');
  } catch (error) {
    debugPrint('E2E: dir[$label].error ${error.runtimeType}: $error');
  }
}