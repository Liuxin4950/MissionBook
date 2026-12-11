import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:mission_book/app.dart';

void main() {
  testWidgets('恢复提示展示后清空，工作区重建不重放', (tester) async {
    final messengerKey = GlobalKey<ScaffoldMessengerState>();
    Future<void> buildWorkspace() => tester.pumpWidget(
      MaterialApp(
        scaffoldMessengerKey: messengerKey,
        home: const Scaffold(body: SizedBox.shrink()),
      ),
    );

    await buildWorkspace();
    final notice = LaunchNotice()..publish('备份已恢复：1 项任务');

    expect(notice.show(messengerKey.currentState), isTrue);
    expect(notice.hasPending, isFalse);
    await tester.pump();
    expect(find.text('备份已恢复：1 项任务'), findsOneWidget);

    // 提示消费后清空：工作区重建（读取同一个 holder）不会再展示旧状态。
    messengerKey.currentState!.hideCurrentSnackBar();
    await tester.pumpAndSettle();
    expect(find.text('备份已恢复：1 项任务'), findsNothing);

    await buildWorkspace();
    expect(notice.show(messengerKey.currentState), isFalse);
    await tester.pump();
    expect(find.text('备份已恢复：1 项任务'), findsNothing);
  });
}