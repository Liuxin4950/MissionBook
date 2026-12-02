part of 'today_page.dart';

// 页面顶部。TodayPage 提供已准备好的日期文字和回调；这里只负责排版。
class _TodayHeader extends StatelessWidget {
  const _TodayHeader({
    required this.dateLabel,
    required this.compactDateLabel,
    required this.showTodayShortcut,
    required this.onPickDate,
    required this.onCreate,
    required this.onOpenAllMissions,
    required this.onReturnToday,
  });

  final String dateLabel;
  final String compactDateLabel;
  final bool showTodayShortcut;
  final VoidCallback onPickDate;
  final VoidCallback onCreate;
  final VoidCallback onOpenAllMissions;
  final VoidCallback onReturnToday;

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    final scale = MediaQuery.textScalerOf(context).scale(14) / 14;
    return LayoutBuilder(
      builder: (context, box) {
        // 页头按实际可用宽度取舍，不绑设备名称：窄屏省去星期与放不下的快捷入口，
        // 星期仍由下方周日期栏完整显示。
        final compactDate = box.maxWidth < 402 * scale;
        final showReturnToday =
            showTodayShortcut && box.maxWidth >= 330 * scale;
        return AppPageHeader(
          title: '今天',
          showTitle: false,
          subtitle: Wrap(
            spacing: AppMetrics.spaceXs,
            crossAxisAlignment: WrapCrossAlignment.center,
            children: [
              TextButton.icon(
                key: const Key('today-date-picker'),
                onPressed: onPickDate,
                style: TextButton.styleFrom(
                  padding: const EdgeInsets.symmetric(
                    horizontal: AppMetrics.spaceSm,
                  ),
                  minimumSize: const Size(0, AppMetrics.touchTargetMin),
                  backgroundColor: context.appColors.surfaceMuted,
                  foregroundColor: theme.colorScheme.onSurfaceVariant,
                  alignment: Alignment.centerLeft,
                  textStyle: theme.textTheme.bodyMedium,
                  shape: RoundedRectangleBorder(
                    borderRadius: BorderRadius.circular(AppMetrics.radiusMd),
                  ),
                ),
                label: Text(compactDate ? compactDateLabel : dateLabel),
                icon: const Icon(Icons.expand_more, size: AppMetrics.iconSm),
                iconAlignment: IconAlignment.end,
              ),
              if (showReturnToday)
                IconButton(
                  key: const Key('today-return-current-week'),
                  tooltip: '回到今天',
                  onPressed: onReturnToday,
                  style: IconButton.styleFrom(
                    fixedSize: const Size(
                      AppMetrics.touchTargetMin,
                      AppMetrics.touchTargetMin,
                    ),
                    shape: const CircleBorder(),
                  ),
                  icon: const Icon(
                    Icons.today_outlined,
                    size: AppMetrics.iconMd,
                  ),
                ),
            ],
          ),
          action: Row(
            mainAxisSize: MainAxisSize.min,
            children: [
              if (RecordScope.maybeOf(context) != null)
                IconButton(
                  key: const Key('today-camera-record'),
                  tooltip: '拍照记录',
                  onPressed: () => openDetailPane<void>(
                    context,
                    label: '新建记录',
                    builder: (_) => const RecordEditor(capture: true),
                  ),
                  icon: const Icon(Icons.photo_camera_outlined),
                ),
              IconButton(
                key: const Key('today-all-missions-entry'),
                tooltip: '全部任务',
                onPressed: onOpenAllMissions,
                icon: const Icon(Icons.view_list_outlined),
              ),
              IconButton.filled(
                onPressed: onCreate,
                icon: Icon(Icons.add_rounded, color: context.appColors.onPrimary),
                tooltip: '创建任务',
                style: IconButton.styleFrom(
                  fixedSize: const Size(48, 48),
                  shape: const CircleBorder(),
                ),
              ),
            ],
          ),
        );
      },
    );
  }
}

/// 七天快捷选择与日历选择共用同一个查询入口，日期来自真正的日历运算。
class _WeekStrip extends StatelessWidget {
  const _WeekStrip({
    required this.selectedDate,
    required this.today,
    required this.onSelect,
  });
  final DateTime selectedDate;
  final DateTime today;
  final ValueChanged<DateTime> onSelect;

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    final monday = DateTime(
      selectedDate.year,
      selectedDate.month,
      selectedDate.day - selectedDate.weekday + 1,
    );
    const weekdays = ['一', '二', '三', '四', '五', '六', '日'];
    Widget label(String value, TextStyle? style) => AnimatedDefaultTextStyle(
      duration: AppMotion.resolve(context, AppMotion.standard),
      curve: AppMotion.curve,
      style: style ?? const TextStyle(),
      child: Text(value),
    );
    return Stack(
      children: [
        Positioned.fill(
          child: AnimatedAlign(
            alignment: Alignment(-1 + (selectedDate.weekday - 1) / 3, 0),
            duration: AppMotion.resolve(context, AppMotion.standard),
            curve: AppMotion.curve,
            child: FractionallySizedBox(
              widthFactor: 1 / 7,
              child: Padding(
                padding: const EdgeInsets.symmetric(horizontal: 2),
                child: DecoratedBox(
                  key: const Key('today-week-selection'),
                  decoration: BoxDecoration(
                    color: theme.colorScheme.primary,
                    borderRadius: BorderRadius.circular(AppMetrics.radiusMd),
                  ),
                  child: const SizedBox.expand(),
                ),
              ),
            ),
          ),
        ),
        Row(
          children: [
            for (var index = 0; index < 7; index++)
              Expanded(
                child: Builder(
                  builder: (context) {
                    final date = DateTime(
                      monday.year,
                      monday.month,
                      monday.day + index,
                    );
                    final selected = DateUtils.isSameDay(date, selectedDate);
                    final isToday = DateUtils.isSameDay(date, today);
                    final foreground = selected
                        ? context.appColors.onPrimary
                        : context.appColors.textPrimary;
                    return Padding(
                      padding: const EdgeInsets.symmetric(horizontal: 2),
                      child: Semantics(
                        selected: selected,
                        label:
                            '${display.scheduleDateLabel(date)}${isToday ? '，今天' : ''}',
                        button: true,
                        onTap: () => onSelect(date),
                        excludeSemantics: true,
                        child: Material(
                          key: ValueKey(
                            'today-week-day-${display.scheduleDateKey(date)}',
                          ),
                          color: Colors.transparent,
                          borderRadius: BorderRadius.circular(
                            AppMetrics.radiusMd,
                          ),
                          child: InkWell(
                            onTap: () => onSelect(date),
                            borderRadius: BorderRadius.circular(
                              AppMetrics.radiusMd,
                            ),
                            child: Container(
                              decoration: BoxDecoration(
                                borderRadius: BorderRadius.circular(
                                  AppMetrics.radiusMd,
                                ),
                                border: isToday
                                    ? Border.all(
                                        color: selected
                                            ? context.appColors.onPrimary.withValues(
                                                alpha: .3,
                                              )
                                            : context.appColors.primary.withValues(
                                                alpha: .4,
                                              ),
                                      )
                                    : null,
                              ),
                              padding: const EdgeInsets.symmetric(
                                vertical: AppMetrics.spaceMd,
                              ),
                              child: Column(
                                children: [
                                  FittedBox(
                                    child: label(
                                      isToday ? '今天' : weekdays[index],
                                      theme.textTheme.bodySmall?.copyWith(
                                        color: isToday
                                            ? foreground
                                            : selected
                                            ? context.appColors.onPrimary
                                            : context.appColors.textSecondary,
                                        fontWeight: isToday
                                            ? FontWeight.w600
                                            : null,
                                      ),
                                    ),
                                  ),
                                  const SizedBox(height: AppMetrics.spaceXs),
                                  FittedBox(
                                    child: label(
                                      '${date.day}',
                                      theme.textTheme.bodyMedium?.copyWith(
                                        color: foreground,
                                        fontWeight: selected || isToday
                                            ? FontWeight.w600
                                            : null,
                                      ),
                                    ),
                                  ),
                                ],
                              ),
                            ),
                          ),
                        ),
                      ),
                    );
                  },
                ),
              ),
          ],
        ),
      ],
    );
  }
}

// 任务卡片语义标签
String _missionSemanticsLabel(display.TodayMissionItem item) {
  final parts = [
    item.isFixed ? item.startTime : '自选时间',
    item.title,
    item.durationLabel,
    if (item.location case final location?) '地点：$location',
    if (item.timeZoneLabel != null) item.timeZoneLabel!,
    if (!item.isCancelled && item.phase == MissionPhase.notStarted)
      phaseLabel(item.phase),
  ];
  return parts.join('，');
}

/// 自选任务列表；展开状态留在本区域，查询和打开页面交给回调。
