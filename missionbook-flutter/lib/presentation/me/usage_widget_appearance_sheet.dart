import 'dart:async';

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';

import '../../application/platform/today_widget_appearance.dart'
    show TodayWidgetSizeClass, TodayWidgetTheme, TodayWidgetWidgetsState;
import '../../application/platform/usage_widget_appearance.dart';
import '../../core/layout/app_layout.dart';
import '../../core/theme/app_metrics.dart';
import '../../core/theme/app_motion.dart';
import '../../core/theme/colors.dart';
import '../widgets/app_confirm_dialog.dart';
import '../widgets/app_section_card.dart';
import '../widgets/app_section_header.dart';
import '../widgets/app_segmented_control.dart';
import '../widgets/app_settings_row.dart';
import '../widgets/app_top_bar.dart';
import '../widgets/detail_pane.dart';

import 'usage_widget_preview.dart';

/// 「设置 → 界面 → 使用统计小组件」的详情页编辑器。
///
/// 由设置页经 `openDetailPane` 打开，沿用项目顶栏、限宽正文与卡片分区。
/// 与今日任务外观完全分开：主题、Top 应用数量、应用前台/屏幕关闭、小时分布与刷新频率
/// 只作用于使用统计组件；保存后原生用同一份快照重绘，并重排周期刷新。
class UsageWidgetAppearanceEditor extends StatefulWidget {
  const UsageWidgetAppearanceEditor({super.key, required this.onClose});

  final VoidCallback onClose;

  @override
  State<UsageWidgetAppearanceEditor> createState() =>
      UsageWidgetAppearanceEditorState();
}

class UsageWidgetAppearanceEditorState
    extends State<UsageWidgetAppearanceEditor>
    with AutomaticKeepAliveClientMixin {
  static const _previewDebounceDelay = Duration(milliseconds: 120);
  static const _twoColumnBaseMinWidth = 700.0;

  UsageWidgetAppearance? _saved;
  UsageWidgetAppearance? _draft;
  UsageWidgetAppearance? _defaults;
  bool _loading = true;
  String? _loadError;
  bool _saving = false;
  bool _closing = false;
  String? _saveError;
  String? _saveNote;
  bool _widgetsWarning = false;
  bool _redrawing = false;
  UsageWidgetPreview? _preview;
  bool _previewLoading = false;
  String? _previewError;
  TodayWidgetSizeClass _previewSize = TodayWidgetSizeClass.medium;
  bool _previewCollapsed = false;
  Timer? _previewDebounce;
  int _previewGeneration = 0;

  @override
  bool get wantKeepAlive => true;

  @override
  void initState() {
    super.initState();
    unawaited(_load(initial: true));
  }

  @override
  void didChangeDependencies() {
    super.didChangeDependencies();
    // 详情栏换页/收起也先询问未保存草稿，与顶栏和系统返回保持一致。
    DetailPaneScope.maybeOf(
      context,
    )?.registerTopGuard(confirmLeave, route: ModalRoute.of(context));
  }

  @override
  void dispose() {
    _previewDebounce?.cancel();
    super.dispose();
  }

  bool get _dirty => _saved != null && _draft != _saved;

  bool get _canEdit => !_saving && !_loading && _draft != null;

  String get _statusText {
    if (_saving) return '保存中…';
    if (_dirty) return '有未保存的修改';
    return _saveNote ?? '已是最新';
  }

  Future<void> _load({bool initial = false}) async {
    if (!initial) {
      setState(() {
        _loading = true;
        _loadError = null;
      });
    }
    try {
      final result = await UsageWidgetAppearance.load();
      if (!mounted) return;
      setState(() {
        _defaults = result.defaults;
        _saved = result.appearance;
        _draft = result.appearance;
        _loading = false;
        _loadError = null;
        _saveError = null;
        _saveNote = null;
        _widgetsWarning = false;
        _preview = null;
        _previewError = null;
      });
      _schedulePreview(immediate: true);
    } catch (_) {
      if (!mounted) return;
      setState(() {
        _loading = false;
        _loadError = '暂时无法读取使用统计外观，请重试。';
      });
    }
  }

  void _apply(
    UsageWidgetAppearance Function(UsageWidgetAppearance current) change,
  ) {
    final current = _draft;
    if (!_canEdit || current == null) return;
    setState(() {
      _draft = change(current);
      _saveError = null;
      _saveNote = null;
    });
    _schedulePreview();
  }

  void _resetToDefaults() {
    if (!_canEdit) return;
    setState(() {
      _draft = _defaults ?? UsageWidgetAppearance.defaults;
      _saveError = null;
      _saveNote = null;
    });
    _schedulePreview(immediate: true);
  }

  Future<void> _save() async {
    final draft = _draft;
    if (_saving || _loading || draft == null || !_dirty) return;
    setState(() {
      _saving = true;
      _saveError = null;
      _saveNote = null;
    });
    try {
      final result = await draft.save();
      if (!mounted) return;
      setState(() {
        _saved = result.appearance;
        _draft = result.appearance;
        _saving = false;
        _saveNote = switch (result.widgets) {
          TodayWidgetWidgetsState.noInstances => '已保存，尚未添加使用统计组件',
          _ => '已保存',
        };
        _widgetsWarning = switch (result.widgets) {
          TodayWidgetWidgetsState.partialFailure ||
          TodayWidgetWidgetsState.failed => true,
          _ => false,
        };
      });
      _schedulePreview(immediate: true);
    } catch (error) {
      if (!mounted) return;
      setState(() {
        _saving = false;
        _saveError = _describeSaveError(error);
      });
    }
  }

  Future<void> _redraw() async {
    if (_redrawing || _saving) return;
    setState(() {
      _redrawing = true;
      _saveError = null;
    });
    try {
      final state = await UsageWidgetAppearance.redrawWidgets();
      if (!mounted) return;
      setState(() {
        _redrawing = false;
        _widgetsWarning = switch (state) {
          TodayWidgetWidgetsState.partialFailure ||
          TodayWidgetWidgetsState.failed => true,
          _ => false,
        };
        _saveNote = switch (state) {
          TodayWidgetWidgetsState.noInstances => '尚未添加使用统计组件',
          TodayWidgetWidgetsState.requested => '已请求桌面更新',
          _ => _saveNote,
        };
      });
    } catch (_) {
      if (!mounted) return;
      setState(() {
        _redrawing = false;
        _saveError = '重新绘制失败，请稍后重试。';
      });
    }
  }

  String _describeSaveError(Object error) {
    if (error is PlatformException) {
      final message = error.message?.trim();
      if (message != null && message.isNotEmpty) {
        return '保存失败：$message 草稿已保留。';
      }
    }
    return '保存失败，草稿已保留，请重试。';
  }

  void _schedulePreview({bool immediate = false}) {
    if (_draft == null) return;
    _previewDebounce?.cancel();
    final generation = ++_previewGeneration;
    if (immediate) {
      unawaited(_fetchPreview(generation));
      return;
    }
    _previewDebounce = Timer(
      _previewDebounceDelay,
      () => unawaited(_fetchPreview(generation)),
    );
  }

  Future<void> _fetchPreview(int generation) async {
    if (!mounted) return;
    final draft = _draft;
    if (draft == null) return;
    final sizeClass = _previewSize;
    setState(() {
      _previewLoading = _preview == null;
      _previewError = null;
    });
    try {
      final preview = await UsageWidgetAppearance.preview(
        appearance: draft,
        sizeClass: sizeClass,
        theme: draft.theme,
      );
      if (!mounted || generation != _previewGeneration) return;
      setState(() {
        _preview = preview;
        _previewLoading = false;
        _previewError = null;
      });
    } catch (_) {
      if (!mounted || generation != _previewGeneration) return;
      setState(() {
        _previewLoading = false;
        _previewError = '暂时无法生成预览，请重试。';
      });
    }
  }

  void _changePreviewSize(TodayWidgetSizeClass value) {
    if (_previewSize == value) return;
    setState(() => _previewSize = value);
    _schedulePreview(immediate: true);
  }

  Future<bool> _confirmDiscard() async {
    if (_closing) return false;
    _closing = true;
    try {
      return await AppConfirmDialog.show(
        context: context,
        title: '放弃使用统计外观修改？',
        message: '尚未保存的主题、Top 应用数量、图表与刷新设置将被丢弃。',
        cancelText: '继续编辑',
        confirmText: '放弃修改',
      );
    } finally {
      _closing = false;
    }
  }

  Future<bool> confirmLeave() async {
    if (_saving || _closing) return false;
    if (!_dirty) return true;
    return _confirmDiscard();
  }

  Future<void> requestClose() async {
    if (!await confirmLeave()) return;
    if (mounted) widget.onClose();
  }

  Future<void> _handlePageBack() async {
    if (_saving || _closing) return;
    if (!_dirty) {
      if (mounted) Navigator.of(context).pop();
      return;
    }
    if (await _confirmDiscard() && mounted) {
      Navigator.of(context).pop();
    }
  }

  @override
  Widget build(BuildContext context) {
    super.build(context);
    final draft = _draft;
    return PopScope<void>(
      canPop: !_dirty && !_saving,
      onPopInvokedWithResult: (didPop, _) {
        if (!didPop) unawaited(_handlePageBack());
      },
      child: Scaffold(
        appBar: AppTopBar(
          title: '使用统计小组件',
          maxContentWidth: AppLayout.settingsMaxWidth,
          useDashboardWidthWhenFullScreen: false,
          onBack: () => unawaited(_handlePageBack()),
          canGoBack: !_saving,
          backButtonKey: const Key('usage-widget-close'),
          actions: [
            IconButton(
              key: const Key('usage-widget-reset-top'),
              tooltip: '恢复默认外观',
              onPressed: _canEdit ? _resetToDefaults : null,
              icon: const Icon(Icons.restart_alt_rounded),
            ),
            IconButton(
              key: const Key('usage-widget-save-top'),
              tooltip: '保存外观',
              onPressed: _canEdit && _dirty ? _save : null,
              icon: const Icon(Icons.check_rounded),
            ),
          ],
        ),
        body: SafeArea(
          top: false,
          child: Center(
            child: ConstrainedBox(
              constraints: BoxConstraints(
                maxWidth: double.infinity,
              ),
              child: Padding(
                padding: AppLayout.pagePadding(context),
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.stretch,
                  children: [
                    AppSectionCard(
                      child: Column(
                        crossAxisAlignment: CrossAxisAlignment.stretch,
                        children: [
                          Text(
                            '宽屏左预览固定、右表单独立滚动；窄屏预览置顶可折叠。'
                            '设置只影响这台安卓设备的桌面。',
                            style: Theme.of(context).textTheme.bodyMedium
                                ?.copyWith(
                                  color: context.appColors.textSecondary,
                                ),
                          ),
                          if (draft != null) ...[
                            const SizedBox(height: AppMetrics.spaceSm),
                            _fixedStatus(context),
                          ],
                        ],
                      ),
                    ),
                    const SizedBox(height: AppMetrics.spaceLg),
                    if (_loadError case final error?)
                      Expanded(
                        child: SingleChildScrollView(
                          child: AppSectionCard(child: _loadErrorView(error)),
                        ),
                      )
                    else if (draft == null)
                      const Expanded(
                        child: Center(
                          child: LinearProgressIndicator(
                            key: Key('usage-widget-loading'),
                            semanticsLabel: '正在读取使用统计外观',
                          ),
                        ),
                      )
                    else
                      Expanded(child: _editorBody(context, draft)),
                  ],
                ),
              ),
            ),
          ),
        ),
      ),
    );
  }

  Widget _fixedStatus(BuildContext context) {
    final theme = Theme.of(context);
    return Row(
      children: [
        Expanded(
          child: Semantics(
            liveRegion: true,
            child: Text(
              _statusText,
              key: const Key('usage-widget-status-top'),
              maxLines: 1,
              overflow: TextOverflow.ellipsis,
              style: theme.textTheme.bodySmall?.copyWith(
                color: _saveError != null
                    ? context.appColors.error
                    : context.appColors.textSecondary,
              ),
            ),
          ),
        ),
        if (_widgetsWarning)
          TextButton(
            key: const Key('usage-widget-redraw-top'),
            onPressed: _redrawing || _saving ? null : _redraw,
            child: Text(_redrawing ? '正在重绘…' : '重新绘制'),
          ),
      ],
    );
  }

  Widget _loadErrorView(String error) {
    final theme = Theme.of(context);
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        Semantics(
          liveRegion: true,
          child: Text(
            error,
            key: const Key('usage-widget-load-error'),
            style: theme.textTheme.bodyMedium?.copyWith(
              color: context.appColors.error,
            ),
          ),
        ),
        Align(
          alignment: AlignmentDirectional.centerStart,
          child: TextButton(
            key: const Key('usage-widget-retry'),
            onPressed: _load,
            child: const Text('重试'),
          ),
        ),
      ],
    );
  }

  Widget _editorBody(BuildContext context, UsageWidgetAppearance draft) {
    return LayoutBuilder(
      builder: (context, constraints) {
        final textScale = (MediaQuery.textScalerOf(context).scale(100) / 100)
            .clamp(1.0, 1.3);
        // 详情栏全屏时正文最宽 792dp；700–720dp 即可容纳左预览右表单。
        final minWidth = _twoColumnBaseMinWidth + (textScale - 1) * 60;
        final twoColumn = constraints.maxWidth >= minWidth;
        final preview = _previewSection(context, draft);
        final form = _settingsForm(context, draft);
        if (!twoColumn) {
          return Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: [
              Row(
                children: [
                  const Expanded(child: AppSectionHeader('预览', subtle: true)),
                  IconButton(
                    key: const Key('usage-widget-preview-toggle'),
                    tooltip: _previewCollapsed ? '展开预览' : '收起预览',
                    onPressed: () =>
                        setState(() => _previewCollapsed = !_previewCollapsed),
                    icon: Icon(
                      _previewCollapsed
                          ? Icons.expand_more_rounded
                          : Icons.expand_less_rounded,
                    ),
                  ),
                ],
              ),
              if (!_previewCollapsed) ...[
                ConstrainedBox(
                  constraints: BoxConstraints(
                    maxHeight: (constraints.maxHeight * .48)
                        .clamp(120.0, 360.0)
                        .toDouble(),
                  ),
                  child: SingleChildScrollView(
                    primary: false,
                    padding: const EdgeInsets.only(bottom: AppMetrics.spaceSm),
                    child: preview,
                  ),
                ),
              ],
              Expanded(
                child: SingleChildScrollView(
                  padding: const EdgeInsets.only(bottom: AppMetrics.spaceXl),
                  child: form,
                ),
              ),
            ],
          );
        }
        return Row(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Expanded(
              flex: 5,
              child: SingleChildScrollView(
                padding: const EdgeInsets.only(bottom: AppMetrics.spaceLg),
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.stretch,
                  children: [
                    const AppSectionHeader('预览', subtle: true),
                    const SizedBox(height: AppMetrics.spaceSm),
                    preview,
                  ],
                ),
              ),
            ),
            const SizedBox(width: AppMetrics.spaceLg),
            Expanded(
              flex: 6,
              child: SingleChildScrollView(
                padding: const EdgeInsets.only(bottom: AppMetrics.spaceXl),
                child: form,
              ),
            ),
          ],
        );
      },
    );
  }

  Widget _previewSection(BuildContext context, UsageWidgetAppearance draft) =>
      AppSectionCard(
        padding: const EdgeInsets.all(AppMetrics.spaceLg),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: [_previewPane(), _previewQuickControls(context, draft)],
        ),
      );

  Widget _previewQuickControls(
    BuildContext context,
    UsageWidgetAppearance draft,
  ) {
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        const SizedBox(height: AppMetrics.spaceSm),
        AppSegmentedControl<TodayWidgetTheme>(
          options: const {
            TodayWidgetTheme.system: '跟随系统',
            TodayWidgetTheme.light: '浅色',
            TodayWidgetTheme.dark: '深色',
          },
          selected: draft.theme,
          onSelected: (value) =>
              _apply((current) => current.copyWith(theme: value)),
          optionKey: (value) =>
              ValueKey('usage-widget-quick-theme-${value.name}'),
        ),
        const SizedBox(height: AppMetrics.spaceXs),
        Text(
          '全屏分布图与 Top 应用会自动按尺寸组合；预览切换尺寸即可核对。',
          style: Theme.of(context).textTheme.bodySmall?.copyWith(
            color: context.appColors.textSecondary,
          ),
        ),
      ],
    );
  }

  Widget _previewPane() => UsageWidgetPreviewPane(
    preview: _preview,
    sizeClass: _previewSize,
    loading: _previewLoading && _preview == null,
    error: _previewError,
    onSizeClassChanged: _changePreviewSize,
    onRetry: () => _schedulePreview(immediate: true),
  );

  Widget _settingsForm(BuildContext context, UsageWidgetAppearance draft) {
    return IgnorePointer(
      ignoring: _saving,
      child: AnimatedOpacity(
        duration: AppMotion.resolve(context, AppMotion.quick),
        curve: AppMotion.curve,
        opacity: _saving ? .6 : 1,
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: [
            _formSection(
              context,
              title: '外观',
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.stretch,
                children: [
                  _fieldLabel('色彩'),
                  AppSegmentedControl<TodayWidgetTheme>(
                    options: const {
                      TodayWidgetTheme.system: '跟随系统',
                      TodayWidgetTheme.light: '浅色',
                      TodayWidgetTheme.dark: '深色',
                    },
                    selected: draft.theme,
                    onSelected: (value) =>
                        _apply((current) => current.copyWith(theme: value)),
                    optionKey: (value) =>
                        ValueKey('usage-widget-theme-${value.name}'),
                  ),
                  const SizedBox(height: AppMetrics.spaceMd),
                  _fieldLabel('外框圆角'),
                  AppSegmentedControl<int>(
                    options: {
                      for (final value
                          in UsageWidgetAppearanceLimits.radiusOptions)
                        value: '$value dp',
                    },
                    selected: draft.radiusDp,
                    onSelected: (value) =>
                        _apply((current) => current.copyWith(radiusDp: value)),
                    optionKey: (value) =>
                        ValueKey('usage-widget-radius-$value'),
                  ),
                ],
              ),
            ),
            _formSection(
              context,
              title: '显示内容',
              flush: true,
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.stretch,
                children: [
                  _flushField(
                    child: Column(
                      crossAxisAlignment: CrossAxisAlignment.stretch,
                      children: [
                        _fieldLabel('中、大号 Top 应用数量'),
                        AppSegmentedControl<int>(
                          options: {
                            for (
                              var value =
                                  UsageWidgetAppearanceLimits.topCountMin;
                              value <= UsageWidgetAppearanceLimits.topCountMax;
                              value++
                            )
                              value: '$value 个',
                          },
                          selected: draft.topCount,
                          onSelected: (value) => _apply(
                            (current) => current.copyWith(topCount: value),
                          ),
                          optionKey: (value) =>
                              ValueKey('usage-widget-top-$value'),
                        ),
                      ],
                    ),
                  ),
                  _rowDivider,
                  _settingsSwitch(
                    switchKey: const Key('usage-widget-showScreenOn'),
                    icon: Icons.timelapse_outlined,
                    title: '显示应用前台与屏幕关闭',
                    subtitle: '亮屏主指标始终显示；关闭后只保留亮屏与 Top 应用。',
                    value: draft.showScreenOn,
                    onChanged: (value) => _apply(
                      (current) => current.copyWith(showScreenOn: value),
                    ),
                  ),
                  _rowDivider,
                  _settingsSwitch(
                    switchKey: const Key('usage-widget-showChart'),
                    icon: Icons.bar_chart_outlined,
                    title: '显示 24 小时分布',
                    subtitle: '小号不显示；高度不足时按同一规则自动隐藏，不会裁切。',
                    value: draft.showChart,
                    onChanged: (value) =>
                        _apply((current) => current.copyWith(showChart: value)),
                  ),
                ],
              ),
            ),
            _formSection(
              context,
              title: '刷新频率',
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.stretch,
                children: [
                  Text(
                    '系统最短 15 分钟；频率越高越及时，也越耗电。',
                    style: Theme.of(context).textTheme.bodySmall?.copyWith(
                      color: context.appColors.textSecondary,
                    ),
                  ),
                  const SizedBox(height: AppMetrics.spaceXs),
                  AppSegmentedControl<int>(
                    options: const {15: '15 分钟', 30: '30 分钟', 60: '60 分钟'},
                    selected: draft.refreshMinutes,
                    onSelected: (value) => _apply(
                      (current) => current.copyWith(refreshMinutes: value),
                    ),
                    optionKey: (value) =>
                        ValueKey('usage-widget-refresh-$value'),
                  ),
                ],
              ),
            ),
            AppSectionCard(child: _saveFooter(context)),
            const SizedBox(height: AppMetrics.spaceXl),
          ],
        ),
      ),
    );
  }

  Widget _formSection(
    BuildContext context, {
    required String title,
    required Widget child,
    bool flush = false,
  }) => Padding(
    padding: const EdgeInsets.only(bottom: AppMetrics.spaceXl),
    child: Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        AppSectionHeader(title, subtle: true),
        const SizedBox(height: AppMetrics.spaceSm),
        AppSectionCard(
          padding: flush
              ? EdgeInsets.zero
              : const EdgeInsets.symmetric(
                  horizontal: AppMetrics.spaceXl,
                  vertical: AppMetrics.spaceMd,
                ),
          child: child,
        ),
      ],
    ),
  );

  Widget _flushField({required Widget child}) => Padding(
    padding: const EdgeInsets.symmetric(
      horizontal: AppMetrics.spaceLg,
      vertical: AppMetrics.spaceSm,
    ),
    child: child,
  );

  static const _rowDivider = Divider(
    height: 1,
    indent: AppMetrics.spaceLg,
    endIndent: AppMetrics.spaceLg,
  );

  Widget _fieldLabel(String text) => Padding(
    padding: const EdgeInsets.only(
      top: AppMetrics.spaceXs,
      bottom: AppMetrics.spaceXs,
    ),
    child: Text(
      text,
      style: Theme.of(
        context,
      ).textTheme.bodyMedium?.copyWith(color: context.appColors.textSecondary),
    ),
  );

  Widget _settingsSwitch({
    required Key switchKey,
    required IconData icon,
    required String title,
    required bool value,
    required ValueChanged<bool> onChanged,
    String? subtitle,
  }) => AppSettingsRow(
    icon: icon,
    title: title,
    subtitle: subtitle,
    enabled: _canEdit,
    onTap: _canEdit ? () => onChanged(!value) : null,
    trailing: Switch(
      key: switchKey,
      value: value,
      onChanged: _canEdit ? onChanged : null,
    ),
  );

  Widget _saveFooter(BuildContext context) {
    final theme = Theme.of(context);
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        if (_saveError case final error?) ...[
          Semantics(
            liveRegion: true,
            child: Text(
              error,
              key: const Key('usage-widget-save-error'),
              style: theme.textTheme.bodyMedium?.copyWith(
                color: context.appColors.error,
              ),
            ),
          ),
          const SizedBox(height: AppMetrics.spaceSm),
        ],
        if (_widgetsWarning) ...[
          Row(
            children: [
              Expanded(
                child: Text(
                  '已保存，桌面暂未更新',
                  key: const Key('usage-widget-widgets-warning'),
                  style: theme.textTheme.bodyMedium?.copyWith(
                    color: context.appColors.warning,
                  ),
                ),
              ),
              TextButton(
                key: const Key('usage-widget-redraw'),
                onPressed: _redrawing || _saving ? null : _redraw,
                child: Text(_redrawing ? '正在重绘…' : '重新绘制'),
              ),
            ],
          ),
          const SizedBox(height: AppMetrics.spaceSm),
        ],
        Row(
          children: [
            Expanded(
              child: OutlinedButton(
                key: const Key('usage-widget-reset'),
                onPressed: _canEdit ? _resetToDefaults : null,
                child: const Text('恢复默认'),
              ),
            ),
            const SizedBox(width: AppMetrics.spaceMd),
            Expanded(
              child: FilledButton(
                key: const Key('usage-widget-save'),
                onPressed: _canEdit && _dirty ? _save : null,
                child: Text(_saving ? '保存中…' : '保存'),
              ),
            ),
          ],
        ),
        const SizedBox(height: AppMetrics.spaceSm),
        Semantics(
          liveRegion: true,
          child: Text(
            _statusText,
            key: const Key('usage-widget-status'),
            textAlign: TextAlign.center,
            style: theme.textTheme.bodySmall?.copyWith(
              color: _saveError != null
                  ? context.appColors.error
                  : context.appColors.textSecondary,
            ),
          ),
        ),
      ],
    );
  }
}

/// 设置页推入的独立编辑页；关闭时走同一份未保存确认。
class UsageWidgetSettingsPage extends StatelessWidget {
  const UsageWidgetSettingsPage({super.key});

  @override
  Widget build(BuildContext context) =>
      UsageWidgetAppearanceEditor(onClose: () => Navigator.of(context).pop());
}
