/// 助手附件选择的统一平台出口。
///
/// 页面只依赖本文件；原生、Web 的具体实现仍在 data 层按条件导入选择，
/// presentation 不再直接引用 data。
library;

export '../../data/assistant/assistant_attachment_picker.dart';
