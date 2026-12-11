import 'package:web/web.dart' as web;

import '../../application/settings/onboarding_store.dart';

OnboardingStore createOnboardingStore() => _WebOnboardingStore();

class _WebOnboardingStore implements OnboardingStore {
  static const _key = 'mission_book.onboarding_v1';
  static const _permissionPendingKey = 'mission_book.onboarding_permissions_v1';

  @override
  Future<bool> readCompleted() async =>
      web.window.localStorage.getItem(_key) == 'completed';

  @override
  Future<bool> readPermissionSetupPending() async =>
      web.window.localStorage.getItem(_permissionPendingKey) == 'pending';

  @override
  Future<void> markPermissionSetupPending() async {
    web.window.localStorage.setItem(_permissionPendingKey, 'pending');
  }

  @override
  Future<void> clearPermissionSetupPending() async {
    web.window.localStorage.removeItem(_permissionPendingKey);
  }

  @override
  Future<void> markCompleted() async {
    web.window.localStorage.setItem(_key, 'completed');
    try {
      await clearPermissionSetupPending();
    } catch (_) {
      // The completion marker is authoritative, so stale pending progress is ignored.
    }
  }
}
