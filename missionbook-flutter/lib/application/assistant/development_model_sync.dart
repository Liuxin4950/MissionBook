import 'dart:convert';

import 'package:agent_core/agent_core.dart';
import 'package:dsh_client/dsh_client.dart';

import 'assistant_provider_catalog.dart'
    show ProviderCatalog, ProviderConfig, ProviderModel;

/// 开发模式可用的共享模型配置快照。
///
/// 只携带 MissionBook 目录中的服务、模型和当前选择；Key 仍由应用层按
/// 凭据引用临时解析，不进入这个快照、日志或 DSH 设置文本。
class DevelopmentModelConfig {
  DevelopmentModelConfig({
    required List<ProviderConfig> providers,
    required List<ProviderModel> models,
    this.selectedProfileId,
  }) : providers = List.unmodifiable(providers),
       models = List.unmodifiable(models),
       _providersById = {
         for (final provider in providers) provider.providerId: provider,
       };

  final List<ProviderConfig> providers;
  final List<ProviderModel> models;
  final String? selectedProfileId;

  factory DevelopmentModelConfig.fromCatalog(ProviderCatalog catalog) {
    final models = catalog.selectableModels;
    final defaultId = catalog.selection.defaultProfileId;
    return DevelopmentModelConfig(
      providers: catalog.providers.where((p) => !p.archived).toList(),
      models: models,
      selectedProfileId: catalog.isSelectable(defaultId)
          ? defaultId
          : models.firstOrNull?.profileId,
    );
  }

  final Map<String, ProviderConfig> _providersById;

  bool get isEmpty => models.isEmpty;

  ProviderConfig? providerOf(ProviderModel? model) =>
      model == null ? null : _providersById[model.providerId];

  ProviderModel? modelOfProfile(String? profileId) {
    if (profileId == null) return null;
    for (final model in models) {
      if (model.profileId == profileId) return model;
    }
    return null;
  }

  /// 用于判断配置是否变化；不包含凭据值。
  String get fingerprint => jsonEncode({
    'selected': selectedProfileId,
    'providers': [for (final provider in providers) provider.toJson()],
    'models': [for (final model in models) model.toJson()],
  });
}

/// DSH 服务路由：小写字母、数字和单连字符，固定加 `mb-` 前缀避免与内置路由冲突。
String developmentProviderRoute(String providerId) {
  final normalized = providerId
      .trim()
      .toLowerCase()
      .replaceAll(RegExp(r'[^a-z0-9]+'), '-')
      .replaceAll(RegExp(r'^-+|-+$'), '');
  final safe = normalized.isEmpty ? 'provider' : normalized;
  return 'mb-$safe';
}

String developmentCredentialRef(ProviderConfig provider) =>
    deriveProviderKeyRef(developmentProviderRoute(provider.providerId));

ProviderApi developmentProviderApi(ModelProtocol protocol) =>
    switch (protocol) {
      ModelProtocol.chatCompletions => ProviderApi.openaiCompletions,
      ModelProtocol.messages => ProviderApi.anthropicMessages,
    };

ProviderProfile buildDevelopmentProviderProfile(
  ProviderConfig provider,
  List<ProviderModel> models,
) => ProviderProfile(
  route: developmentProviderRoute(provider.providerId),
  displayName: provider.displayName,
  api: developmentProviderApi(provider.protocol).wire,
  baseUrl: provider.baseAddress,
  apiKeyEnv: provider.requiresCredential
      ? developmentCredentialRef(provider)
      : null,
  models: [
    for (final model in models)
      ProviderModelSpec(
        id: model.modelId,
        name: model.displayName?.trim().isNotEmpty == true
            ? model.displayName!.trim()
            : null,
        contextWindow: model.contextWindowTokens,
        maxTokens: model.maxOutputTokens,
        input: model.supportsImages ? const ['text', 'image'] : const ['text'],
        extra: _reasoningEfforts(model),
      ),
  ],
);

Map<String, Object?> _reasoningEfforts(ProviderModel model) {
  final levels = model.offeredEfforts;
  if (levels.isEmpty) return const {'reasoningEfforts': false};
  return {
    'reasoningEfforts': {
      for (final level in levels)
        level.name: model.reasoningEfforts == null && level.name != 'off'
            ? level.name
            : model.reasoningEfforts?[level],
    },
  };
}

/// 在 DSH 当前模型目录中定位同一个模型。
ModelInfo? findDevelopmentModel(ModelCatalog catalog, ProviderModel model) {
  final route = developmentProviderRoute(model.providerId);
  for (final group in catalog.groups) {
    if (group.id != route) continue;
    for (final info in group.models) {
      if (info.id == model.modelId) return info;
    }
  }
  return null;
}

/// 把 DSH 会话已选的模型反查回 MissionBook 的模型编号。
ProviderModel? missionBookModelForSelection(
  DevelopmentModelConfig config,
  ModelSelection? selection,
) {
  if (selection == null) return null;
  for (final model in config.models) {
    final provider = config.providerOf(model);
    if (provider == null) continue;
    if (developmentProviderRoute(provider.providerId) == selection.provider &&
        model.modelId == selection.model) {
      return model;
    }
  }
  return null;
}

/// 只有 DSH 模型确实声明该档位时才传递，避免把未声明参数发给供应商。
String? developmentReasoningEffort(ModelInfo model, String? preferred) {
  final effort = preferred?.trim();
  if (effort == null || effort.isEmpty) return null;
  for (final offered in model.efforts) {
    if (offered.id == effort) return effort;
  }
  return null;
}
