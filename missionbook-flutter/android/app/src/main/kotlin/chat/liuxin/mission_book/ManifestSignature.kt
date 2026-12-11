package chat.liuxin.mission_book

import java.security.KeyFactory
import java.security.MessageDigest
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import java.util.Base64

/**
 * 运行环境清单的发布者签名校验。
 *
 * 签名对象是固定格式的 UTF-8 文本，而不是重排后的 JSON：JSON canonicalization
 * 在不同工具间差异很大，固定字段顺序的文本才能让脚本与运行时得到相同字节。
 */
internal object ManifestSignature {
    const val PAYLOAD_PREFIX = "dsh-runtime-v1"

    /** 校验通过、未配置公钥因而跳过、以及校验失败三种结果。 */
    internal data class Result(val status: Status, val message: String) {
        enum class Status(val wire: String) {
            VERIFIED("verified"),
            UNVERIFIED("unverified"),
            INVALID("invalid"),
        }

        val verified: Boolean get() = status == Status.VERIFIED
        val unverified: Boolean get() = status == Status.UNVERIFIED
    }

    /** `dsh-runtime-v1\n<abi>\n<version>\n<archiveSha256>\n<archiveBytes>`，UTF-8。 */
    fun payload(abi: String, version: String, archiveSha256: String, archiveBytes: Long): ByteArray =
        "$PAYLOAD_PREFIX\n$abi\n$version\n$archiveSha256\n$archiveBytes"
            .toByteArray(Charsets.UTF_8)

    /**
     * 用 X.509 SubjectPublicKeyInfo PEM 公钥验证 base64 DER ECDSA 签名。
     * 签名或公钥不是合法 base64/DER 时抛 IllegalArgumentException，不静默返回 false。
     */
    fun verify(payload: ByteArray, signatureBase64: String, publicKeyPem: String): Boolean {
        val key = parsePublicKey(publicKeyPem)
        val signatureBytes = decodeBase64(signatureBase64, "signature")
        val verifier = Signature.getInstance("SHA256withECDSA")
        verifier.initVerify(key)
        verifier.update(payload)
        return runCatching { verifier.verify(signatureBytes) }.getOrDefault(false)
    }

    /** 公钥 SPKI DER 的 SHA-256 前 16 位十六进制，即脚本写入清单的 keyId。 */
    fun publicKeyId(publicKeyPem: String): String = sha256Hex(parsePublicKey(publicKeyPem).encoded).take(16)

    fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    /**
     * 宽松校验：公钥缺失时返回 UNVERIFIED 并给出告警，其余不匹配返回 INVALID；
     * 永不抛异常，供状态查询展示使用。
     */
    fun evaluate(
        payload: ByteArray,
        signatureBase64: String?,
        keyId: String?,
        archiveSha256: String,
        publicKeyPem: String?,
    ): Result {
        if (publicKeyPem.isNullOrBlank()) {
            return Result(
                Result.Status.UNVERIFIED,
                "未配置发布者公钥 assets/development_runtime/manifest-public.pem，" +
                    "运行环境清单签名未校验",
            )
        }
        val expectedKeyId = runCatching { publicKeyId(publicKeyPem) }.getOrElse {
            return Result(
                Result.Status.INVALID,
                "发布者公钥无效：assets/development_runtime/manifest-public.pem " +
                    "不是 X.509 SubjectPublicKeyInfo PEM",
            )
        }
        val actualKeyId = keyId?.trim().orEmpty()
        val payloadPrefix = sha256Hex(payload).take(16)
        val archivePrefix = archiveSha256.take(16)
        val prefixText = "清单 archive sha256 前缀=$archivePrefix，签名载荷 sha256 前缀=$payloadPrefix"

        if (signatureBase64.isNullOrBlank()) {
            return Result(
                Result.Status.INVALID,
                "运行环境清单缺少 signature 字段（清单未签名）。" +
                    "期望 keyId=$expectedKeyId，实际 keyId=缺失；$prefixText",
            )
        }
        if (actualKeyId != expectedKeyId) {
            return Result(
                Result.Status.INVALID,
                "运行环境清单发布者不匹配。期望 keyId=$expectedKeyId，" +
                    "实际 keyId=${actualKeyId.ifEmpty { "缺失" }}；$prefixText",
            )
        }
        val valid = runCatching { verify(payload, signatureBase64, publicKeyPem) }.getOrElse {
            return Result(
                Result.Status.INVALID,
                "运行环境清单签名格式无效（signature 不是合法的 base64 DER ECDSA 签名）。" +
                    "期望 keyId=$expectedKeyId，实际 keyId=$actualKeyId；$prefixText",
            )
        }
        return if (valid) {
            Result(Result.Status.VERIFIED, "运行环境清单签名有效（keyId=$expectedKeyId）")
        } else {
            Result(
                Result.Status.INVALID,
                "运行环境清单签名无效，清单可能已被篡改。" +
                    "期望 keyId=$expectedKeyId，实际 keyId=$actualKeyId；$prefixText",
            )
        }
    }

    /** 严格校验：公钥已配置时，签名缺失、keyId 不匹配或签名无效都抛可读异常。 */
    fun requireValid(
        payload: ByteArray,
        signatureBase64: String?,
        keyId: String?,
        archiveSha256: String,
        publicKeyPem: String?,
    ): Result {
        val result = evaluate(payload, signatureBase64, keyId, archiveSha256, publicKeyPem)
        check(result.status != Result.Status.INVALID) { result.message }
        return result
    }

    private fun parsePublicKey(publicKeyPem: String): java.security.PublicKey {
        val body = publicKeyPem.lineSequence()
            .filterNot { it.startsWith("-----") }
            .joinToString("")
            .filterNot { it.isWhitespace() }
        require(body.isNotEmpty()) { "发布者公钥为空" }
        val der = decodeBase64(body, "publicKey")
        return KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(der))
    }

    private fun decodeBase64(value: String, name: String): ByteArray =
        runCatching { Base64.getDecoder().decode(value.trim()) }.getOrElse {
            throw IllegalArgumentException("$name 不是合法的 base64")
        }
}