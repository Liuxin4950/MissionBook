import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:mission_book/presentation/assistant/shared/assistant_session_list.dart';

void main() {
  testWidgets('会话列表按可视窗口懒构建，百条会话首帧不全量展开', (tester) async {
    final groups = [
      AssistantSessionGroup(
        id: 'g1',
        label: '未分组会话',
        entries: [
          for (var i = 0; i < 100; i++)
            AssistantSessionEntry(
              id: 's$i',
              title: '会话 $i',
              timeLabel: '刚刚',
            ),
        ],
      ),
    ];

    await tester.pumpWidget(
      MaterialApp(
        home: Scaffold(
          body: SizedBox(
            height: 400,
            child: AssistantSessionList(groups: groups, emptyLabel: '还没有会话'),
          ),
        ),
      ),
    );
    await tester.pump();

    // 只统计会话行（key 前缀 assistant-session-s），不含分组头。
    int builtEntries() => tester
        .widgetList(find.byWidgetPredicate((widget) {
          final key = widget.key;
          return key is ValueKey<String> &&
              key.value.startsWith('assistant-session-s');
        }))
        .length;

    final visible = builtEntries();
    expect(visible, greaterThan(0));
    // ListView.builder 只构建可视窗口内的行：100 条不会一次性全部构建。
    expect(visible, lessThan(100));

    // 滚动到底部后可构建出末尾会话，证明懒加载列表数据完整。
    await tester.drag(find.byType(ListView), const Offset(0, -20000));
    await tester.pumpAndSettle();
    expect(find.text('会话 99'), findsOneWidget);
  });
}