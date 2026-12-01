// 编译期选择诊断日志写入端：原生写应用支持目录，Web 降级为 console。
export 'diagnostic_log_io.dart'
    if (dart.library.js_interop) 'diagnostic_log_web.dart';
