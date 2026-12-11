import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:mission_book/presentation/assistant/shared/assistant_flow_chart.dart';
import 'package:mission_book/presentation/assistant/shared/assistant_markdown.dart';

void main() {
  const valid =
      '{"title":"复盘流程","nodes":[{"id":"a","label":"读取记录","shape":"round"},'
      '{"id":"b","label":"分析","shape":"diamond"},{"id":"c","label":"重新安排"}],'
      '"edges":[{"from":"a","to":"b"},{"from":"b","to":"c","label":"需要"}]}';

  test('流程数据限制节点、连线与标识', () {
    final data = AssistantFlowData.tryParse(valid);
    expect(data?.nodes, hasLength(3));
    expect(data?.edges, hasLength(2));
    expect(data?.title, '复盘流程');
    expect(data?.nodes.first.shape, AssistantFlowShape.round);

    final tooManyNodes = List.generate(
      assistantFlowMaxNodes + 1,
      (index) => '{"id":"n$index","label":"步骤$index"}',
    ).join(',');
    final invalidCases = [
      '{"nodes":[]}',
      '{"nodes":[{"id":"a","label":""}]}',
      '{"nodes":[{"id":"a b","label":"非法标识"}]}',
      '{"nodes":[{"id":"a","label":"自环"}],"edges":[{"from":"a","to":"a"}]}',
      '{"nodes":[{"id":"a","label":"悬空"}],"edges":[{"from":"a","to":"b"}]}',
      '{"nodes":[{"id":"a","label":"环"},{"id":"b","label":"环"}],'
          '"edges":[{"from":"a","to":"b"},{"from":"b","to":"a"}]}',
      '{"nodes":[$tooManyNodes]}',
      '{"nodes":[{"id":"a","label":"形状","shape":"circle"}]}',
    ];
    for (final value in invalidCases) {
      expect(AssistantFlowData.tryParse(value), isNull, reason: value);
    }
  });

  test('分层按最长路径并拒绝环', () {
    final data = AssistantFlowData.tryParse(valid)!;
    final layers = assistantFlowLayers(data)!;
    expect(layers.map((layer) => layer.single.id), ['a', 'b', 'c']);

    const cyclic = AssistantFlowData(
      nodes: [
        AssistantFlowNode(id: 'a', label: '甲', shape: AssistantFlowShape.rect),
        AssistantFlowNode(id: 'b', label: '乙', shape: AssistantFlowShape.rect),
      ],
      edges: [
        AssistantFlowEdge(from: 'a', to: 'b'),
        AssistantFlowEdge(from: 'b', to: 'a'),
      ],
    );
    expect(assistantFlowLayers(cyclic), isNull);
  });

  testWidgets('聊天 Markdown 将流程图渲染为原生节点', (tester) async {
    tester.view.physicalSize = const Size(360, 720);
    tester.view.devicePixelRatio = 1;
    addTearDown(tester.view.resetPhysicalSize);
    addTearDown(tester.view.resetDevicePixelRatio);

    final fence = String.fromCharCode(96) * 3;
    final text = [
      '先看流程：',
      '',
      '${fence}missionbook-flow',
      valid,
      fence,
    ].join('\n');

    await tester.pumpWidget(
      MaterialApp(
        home: Scaffold(body: AssistantMarkdown(text: text)),
      ),
    );

    expect(find.text('复盘流程'), findsOneWidget);
    expect(find.text('读取记录'), findsOneWidget);
    expect(find.text('分析'), findsOneWidget);
    expect(find.text('重新安排'), findsOneWidget);
    expect(find.text('需要'), findsOneWidget);
    expect(tester.takeException(), isNull);
  });

  testWidgets('非法流程数据保留可选择的原始内容', (tester) async {
    final fence = String.fromCharCode(96) * 3;
    const raw =
        '{"nodes":[{"id":"a","label":"环"},{"id":"b","label":"环"}],'
        '"edges":[{"from":"a","to":"b"},{"from":"b","to":"a"}]}';
    final text = ['${fence}missionbook-flow', raw, fence].join('\n');
    await tester.pumpWidget(
      MaterialApp(
        home: Scaffold(body: AssistantMarkdown(text: text)),
      ),
    );

    expect(find.text('流程图数据无法显示'), findsOneWidget);
    expect(
      find.byWidgetPredicate(
        (widget) =>
            widget is SelectableText &&
            widget.data?.contains('"from":"a"') == true,
      ),
      findsOneWidget,
    );
    expect(tester.takeException(), isNull);
  });
}
