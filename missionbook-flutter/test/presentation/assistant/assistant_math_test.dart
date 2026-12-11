import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:mission_book/presentation/assistant/shared/assistant_markdown.dart';
import 'package:mission_book/presentation/assistant/shared/assistant_math.dart';

void main() {
  const style = TextStyle(fontSize: 14);

  InlineSpan? parse(String source, {bool display = false}) =>
      buildAssistantMathSpan(
        source,
        style: style,
        textScaler: TextScaler.noScaling,
        display: display,
      );

  test('常用结构可以解析，未知命令保留原样', () {
    for (final source in [
      r'x^2 + y_1',
      r'\frac{a}{b}',
      r'\sqrt{x+1}',
      r'\sqrt[3]{x+1}',
      r'\sum_{i=1}^{n} i',
      r'\int_0^1 x\,dx',
      r'\left( \frac{1}{2} \right)',
      r'\text{每天 30 分钟}',
      r'\alpha \leq \beta \neq \gamma',
      r'\begin{pmatrix} a & b \\ c & d \end{pmatrix}',
      r'\begin{cases} x, & x>0 \\ -x, & x<0 \end{cases}',
      r'\unknowncommand',
    ]) {
      expect(parse(source), isNotNull, reason: source);
    }
  });

  test('结构不完整或超长时回退', () {
    for (final source in [
      '',
      '   ',
      r'{x',
      r'\frac{a}',
      r'\begin{pmatrix} a & b',
      'x' * (assistantMathMaxLength + 1),
    ]) {
      expect(parse(source), isNull, reason: source);
    }
  });

  testWidgets('聊天 Markdown 渲染行内与块级公式', (tester) async {
    tester.view.physicalSize = const Size(360, 640);
    tester.view.devicePixelRatio = 1;
    addTearDown(tester.view.resetPhysicalSize);
    addTearDown(tester.view.resetDevicePixelRatio);

    final fence = String.fromCharCode(36) * 2;
    final text = [
      r'勾股定理 $a^2+b^2=c^2$，其中 $a$ 为直角边。',
      '',
      fence,
      r'\frac{1}{2} + \sqrt{x}',
      fence,
    ].join('\n');

    await tester.pumpWidget(
      MaterialApp(
        home: Scaffold(body: AssistantMarkdown(text: text)),
      ),
    );

    // 行内分式与块级分式都会产生分子分母布局。
    expect(find.byType(IntrinsicWidth), findsWidgets);
    expect(tester.takeException(), isNull);
  });

  testWidgets('金额等普通文本不会被识别为公式', (tester) async {
    await tester.pumpWidget(
      const MaterialApp(
        home: Scaffold(body: AssistantMarkdown(text: '一共 \$5 和 \$10。')),
      ),
    );

    expect(
      find.byWidgetPredicate(
        (widget) =>
            widget is Text &&
            widget.textSpan?.toPlainText().contains(r'$5 和 $10') == true,
      ),
      findsOneWidget,
    );
    expect(tester.takeException(), isNull);
  });

  testWidgets('无法解析的块级公式保留原文', (tester) async {
    final fence = String.fromCharCode(36) * 2;
    final text = [fence, r'\frac{a}', fence].join('\n');
    await tester.pumpWidget(
      MaterialApp(
        home: Scaffold(body: AssistantMarkdown(text: text)),
      ),
    );

    expect(
      find.byWidgetPredicate(
        (widget) =>
            widget is SelectableText &&
            widget.data?.contains(r'\frac{a}') == true,
      ),
      findsOneWidget,
    );
    expect(tester.takeException(), isNull);
  });
}
