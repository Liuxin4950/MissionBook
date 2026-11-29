/// 离线语音模型存储的统一平台出口。
///
/// 页面只依赖本文件；磁盘、下载和平台支持判断仍在 data 层，
/// presentation 不再直接引用 data。
library;

export '../../data/speech/speech_model_store.dart';
