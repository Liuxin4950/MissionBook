package chat.liuxin.mission_book

import android.content.Context
import android.system.Os
import io.flutter.embedding.engine.FlutterEngine
import io.flutter.plugin.common.MethodChannel
import io.flutter.plugin.common.StandardMethodCodec
import java.io.File
import java.security.DigestInputStream
import java.security.MessageDigest

/** 将完整安装包中的模型流式复制到识别引擎使用的私有文件目录。 */
internal object BundledSpeechModel {
    private const val DIRECTORY = "speech/sensevoice"
    private val names = listOf("model.int8.onnx", "tokens.txt")

    fun attach(engine: FlutterEngine, context: Context) {
        val messenger = engine.dartExecutor.binaryMessenger
        MethodChannel(
            messenger, "mission_book/bundled_speech", StandardMethodCodec.INSTANCE,
            messenger.makeBackgroundTaskQueue(),
        ).setMethodCallHandler { call, result ->
            if (call.method != "install") {
                result.notImplemented()
                return@setMethodCallHandler
            }
            try {
                result.success(install(context, call.arguments as Map<*, *>))
            } catch (error: Exception) {
                result.error("bundled_speech_failed", error.message, null)
            }
        }
    }

    @Synchronized
    private fun install(context: Context, digests: Map<*, *>): Boolean {
        val assets = context.assets.list(DIRECTORY).orEmpty()
        if (assets.isEmpty()) return false
        check(names.all { it in assets }) { "安装包内的离线语音模型不完整" }
        val directory = File(context.filesDir, DIRECTORY)
        check(directory.isDirectory || directory.mkdirs()) { "无法创建离线语音目录" }
        val staged = names.associateWith { File(directory, "$it.bundled.part") }
        try {
            for ((name, file) in staged) {
                val digest = MessageDigest.getInstance("SHA-256")
                context.assets.open("$DIRECTORY/$name").use { input ->
                    file.outputStream().use { output ->
                        DigestInputStream(input, digest).copyTo(output, 128 * 1024)
                        output.fd.sync()
                    }
                }
                val hash = digest.digest().joinToString("") { "%02x".format(it) }
                check(hash == digests[name]) { "安装包内的离线语音模型校验失败：$name" }
            }
            for ((name, file) in staged) {
                Os.rename(file.path, File(directory, name).path)
            }
            return true
        } finally {
            staged.values.forEach { it.delete() }
        }
    }
}
