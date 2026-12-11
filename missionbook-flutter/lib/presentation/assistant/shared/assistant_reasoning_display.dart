import 'package:agent_core/agent_core.dart';

/// 档位的中文名；协议词不直接给人看。
String assistantReasoningLabel(ReasoningEffort effort) => switch (effort) {
  ReasoningEffort.off => '不思考',
  ReasoningEffort.minimal => '最少',
  ReasoningEffort.low => '低',
  ReasoningEffort.medium => '中',
  ReasoningEffort.high => '高',
  ReasoningEffort.xhigh => '极高',
  ReasoningEffort.max => '最高',
};

/// 档位说明；实际是否生效仍由供应商决定。
String assistantReasoningDescription(ReasoningEffort effort) =>
    switch (effort) {
      ReasoningEffort.off => '不思考，直接回答。',
      ReasoningEffort.minimal => '几乎不思考，响应最快。',
      ReasoningEffort.low => '少量思考，响应更快。',
      ReasoningEffort.medium => '适度思考，兼顾速度与深度。',
      ReasoningEffort.high => '较深入思考，耗时更长。',
      ReasoningEffort.xhigh => '非常深入地思考，耗时明显更长。',
      ReasoningEffort.max => '尽可能多思考，仅部分服务支持。',
    };

/// 模型编辑页里可以选择提供的档位；「不思考」由单独的开关控制。
const assistantSelectableEfforts = [
  ReasoningEffort.minimal,
  ReasoningEffort.low,
  ReasoningEffort.medium,
  ReasoningEffort.high,
  ReasoningEffort.xhigh,
  ReasoningEffort.max,
];
