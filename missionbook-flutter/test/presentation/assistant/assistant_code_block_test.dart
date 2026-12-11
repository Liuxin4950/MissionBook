import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:mission_book/presentation/assistant/shared/assistant_code_block.dart';
import 'package:mission_book/presentation/assistant/shared/assistant_markdown.dart';

void main() {
  test('代码切分区分关键字、字符串、注释、数字与标点', () {
    final tokens = tokenizeAssistantCode(
      'final total = 3; // 备注\nprint("hi");',
    );
    String textOf(AssistantCodeTokenKind kind) => tokens
        .where((token) => token.kind == kind)
        .map((token) => token.text)
        .join();

    expect(textOf(AssistantCodeTokenKind.keyword), 'final');
    expect(textOf(AssistantCodeTokenKind.number), '3');
    expect(textOf(AssistantCodeTokenKind.comment), '// 备注');
    expect(textOf(AssistantCodeTokenKind.string), '"hi"');
    expect(textOf(AssistantCodeTokenKind.punctuation), contains(';'));
    expect(
      tokens.map((token) => token.text).join(),
      'final total = 3; // 备注\nprint("hi");',
    );
  });

  test('超长代码不做着色', () {
    final source = 'a' * (assistantCodeHighlightLimit + 1);
    final tokens = tokenizeAssistantCode(source);
    expect(tokens, hasLength(1));
    expect(tokens.single.kind, AssistantCodeTokenKind.plain);
  });

  testWidgets('代码块显示语言并提供复制入口', (tester) async {
    tester.view.physicalSize = const Size(360, 640);
    tester.view.devicePixelRatio = 1;
    addTearDown(tester.view.resetPhysicalSize);
    addTearDown(tester.view.resetDevicePixelRatio);

    final fence = String.fromCharCode(96) * 3;
    final text = [
      '示例：',
      '',
      '${fence}dart',
      'void main() {',
      "  print('hi');",
      '}',
      fence,
    ].join('\n');

    await tester.pumpWidget(
      MaterialApp(
        home: Scaffold(body: AssistantMarkdown(text: text)),
      ),
    );

    expect(find.text('dart'), findsOneWidget);
    expect(find.byKey(const Key('assistant-code-copy')), findsOneWidget);
    expect(tester.takeException(), isNull);
  });
}
