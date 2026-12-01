import 'mission_detail.dart';

/// 历史或取消记录的一页；[total] 是同一筛选下的总数，用于页脚与“加载更多”边界。
class MissionPageData {
  const MissionPageData({
    required this.items,
    required this.total,
    required this.offset,
  });

  final List<MissionDetail> items;
  final int total;
  final int offset;

  bool get hasMore => offset + items.length < total;

  int? get nextOffset => hasMore ? offset + items.length : null;
}
