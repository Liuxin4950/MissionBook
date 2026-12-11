package chat.liuxin.mission_book

import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.Signature
import java.util.Base64
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class ManifestSignatureTest {
    private val abi = "arm64-v8a"
    private val version = "r15-dsh0.2.2-rc.1-node24.22.1"
    private val archiveSha256 = "2ac8b1d2f655ceab5fc58d35106587a61c2b2699d5dd0a351ec8ebd051dc30a9"
    private val archiveBytes = 236025811L

    private val keyPair: KeyPair = KeyPairGenerator.getInstance("EC").apply {
        initialize(256)
    }.generateKeyPair()

    private val publicKeyPem: String = pem(keyPair.public.encoded)
    private val keyId = ManifestSignature.publicKeyId(publicKeyPem)

    @Test
    fun validSignatureIsAccepted() {
        val payload = payload()
        val signature = sign(payload)

        assertTrue(ManifestSignature.verify(payload, signature, publicKeyPem))

        val result = ManifestSignature.requireValid(
            payload, signature, keyId, archiveSha256, publicKeyPem,
        )
        assertSame(ManifestSignature.Result.Status.VERIFIED, result.status)
    }

    @Test
    fun changedPayloadFieldFailsVerification() {
        val signature = sign(payload())
        val changed = listOf(
            payload(abi = "x86_64"),
            payload(version = "r15-other"),
            payload(archiveSha256 = "0".repeat(64)),
            payload(archiveBytes = archiveBytes + 1),
        )
        for (candidate in changed) {
            assertFalse(ManifestSignature.verify(candidate, signature, publicKeyPem))
            val result = ManifestSignature.evaluate(
                candidate, signature, keyId, archiveSha256, publicKeyPem,
            )
            assertSame(ManifestSignature.Result.Status.INVALID, result.status)
            assertTrue(result.message.contains("签名无效"))
        }
    }

    @Test
    fun missingPublicKeySkipsVerificationAndReportsUnverified() {
        val payload = payload()
        val result = ManifestSignature.requireValid(
            payload, null, null, archiveSha256, publicKeyPem = null,
        )
        assertSame(ManifestSignature.Result.Status.UNVERIFIED, result.status)
        assertTrue(result.message.contains("签名未校验"))
    }

    @Test
    fun configuredPublicKeyRejectsMissingSignature() {
        val result = ManifestSignature.evaluate(
            payload(), null, null, archiveSha256, publicKeyPem,
        )
        assertSame(ManifestSignature.Result.Status.INVALID, result.status)
        assertTrue(result.message.contains("缺少 signature"))
        assertTrue(result.message.contains(keyId))
    }

    @Test
    fun configuredPublicKeyRejectsMismatchedKeyId() {
        val result = ManifestSignature.evaluate(
            payload(), sign(payload()), "0000000000000000", archiveSha256, publicKeyPem,
        )
        assertSame(ManifestSignature.Result.Status.INVALID, result.status)
        assertTrue(result.message.contains("keyId=$keyId"))
        assertTrue(result.message.contains("0000000000000000"))
    }

    @Test
    fun malformedBase64SignatureIsRejected() {
        try {
            ManifestSignature.verify(payload(), "not base64!!", publicKeyPem)
            fail("非法 base64 签名必须被拒绝")
        } catch (expected: IllegalArgumentException) {
            assertTrue(expected.message!!.contains("base64"))
        }

        val result = ManifestSignature.evaluate(
            payload(), "not base64!!", keyId, archiveSha256, publicKeyPem,
        )
        assertSame(ManifestSignature.Result.Status.INVALID, result.status)
        assertTrue(result.message.contains("签名格式无效"))
    }

    @Test
    fun errorMessageCarriesExpectedAndActualPrefixes() {
        val result = ManifestSignature.evaluate(
            payload(), sign(payload()), keyId, archiveSha256, publicKeyPem,
        )
        // 有效签名也带可读上下文，便于日志确认。
        assertTrue(result.message.contains(keyId))

        val invalid = ManifestSignature.evaluate(
            payload(archiveSha256 = "f".repeat(64)),
            sign(payload()),
            keyId,
            "f".repeat(64),
            publicKeyPem,
        )
        assertEquals(ManifestSignature.Result.Status.INVALID, invalid.status)
        assertTrue(invalid.message.contains("archive sha256 前缀=ffffffffffffffff"))
        assertTrue(invalid.message.contains("签名载荷 sha256 前缀="))
    }

    private fun payload(
        abi: String = this.abi,
        version: String = this.version,
        archiveSha256: String = this.archiveSha256,
        archiveBytes: Long = this.archiveBytes,
    ): ByteArray = ManifestSignature.payload(abi, version, archiveSha256, archiveBytes)

    private fun sign(payload: ByteArray): String {
        val signer = Signature.getInstance("SHA256withECDSA")
        signer.initSign(keyPair.private)
        signer.update(payload)
        return Base64.getEncoder().encodeToString(signer.sign())
    }

    private fun pem(der: ByteArray): String =
        "-----BEGIN PUBLIC KEY-----\n" +
            Base64.getMimeEncoder(64, "\n".toByteArray()).encodeToString(der) +
            "\n-----END PUBLIC KEY-----\n"
}