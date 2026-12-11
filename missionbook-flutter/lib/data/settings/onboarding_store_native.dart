import 'dart:io';

import 'package:path_provider/path_provider.dart';

import '../../application/settings/onboarding_store.dart';

OnboardingStore createOnboardingStore() => _NativeOnboardingStore();

class _NativeOnboardingStore implements OnboardingStore {
  Future<File> _file(String name) async =>
      File('${(await getApplicationSupportDirectory()).path}/$name');

  @override
  Future<bool> readCompleted() async {
    final file = await _file('onboarding_v1.txt');
    if (!await file.exists()) return false;
    return (await file.readAsString()).trim() == 'completed';
  }

  @override
  Future<bool> readPermissionSetupPending() async {
    final file = await _file('onboarding_permissions_v1.txt');
    if (!await file.exists()) return false;
    return (await file.readAsString()).trim() == 'pending';
  }

  @override
  Future<void> markPermissionSetupPending() async {
    final file = await _file('onboarding_permissions_v1.txt');
    await file.parent.create(recursive: true);
    final temporary = File('${file.path}.tmp');
    await temporary.writeAsString('pending\n', flush: true);
    await temporary.rename(file.path);
  }

  @override
  Future<void> clearPermissionSetupPending() async {
    final file = await _file('onboarding_permissions_v1.txt');
    if (await file.exists()) await file.delete();
  }

  @override
  Future<void> markCompleted() async {
    final file = await _file('onboarding_v1.txt');
    await file.parent.create(recursive: true);
    final temporary = File('${file.path}.tmp');
    await temporary.writeAsString('completed\n', flush: true);
    await temporary.rename(file.path);
    try {
      await clearPermissionSetupPending();
    } catch (_) {
      // The completion marker is authoritative, so stale pending progress is ignored.
    }
  }
}
