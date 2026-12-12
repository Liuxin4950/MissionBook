import '../../application/assistant/development_runtime.dart';

/// Web 构建不托管本地开发模式进程，返回默认只读端口实现。
LocalDevelopmentRuntime createDevelopmentRuntime() => LocalDevelopmentRuntime();
