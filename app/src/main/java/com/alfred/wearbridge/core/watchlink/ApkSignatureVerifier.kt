package com.alfred.wearbridge.core.watchlink

import android.content.Context
import android.content.pm.PackageManager
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.spec.MGF1ParameterSpec
import java.security.spec.PSSParameterSpec
import java.security.spec.X509EncodedKeySpec

/**
 * Verifies that the running APK on disk is authentically signed by [expectedCertSha256] and has
 * not been modified since signing.
 *
 * Performs two independent checks:
 * 1. Android [PackageManager] signing certificate check (single signer, exact SHA-256 match).
 * 2. Direct cryptographic verification of the APK Signature Scheme v2/v3 block on disk:
 *    verifies the RSA/ECDSA/DSA signature over `signedData`, confirms the X.509 certificate's
 *    public key and SHA-256 match [expectedCertSha256], and re-hashes every 1 MB chunk of the
 *    entire APK file to defeat CorePatch / signature-spoofing / post-install tampering.
 */
object ApkSignatureVerifier {

    private const val EXPECTED_PACKAGE = "cn.com.nameidi.wearbridge"
    private const val EOCD_SIG = 0x06054b50
    private const val EOCD_MIN_SIZE = 22
    private const val MAX_COMMENT_SIZE = 65_535
    private val APK_SIG_BLOCK_MAGIC = "APK Sig Block 42".toByteArray(Charsets.US_ASCII)
    private const val V2_BLOCK_ID = 0x7109871a
    private const val V3_BLOCK_ID = 0xf05368c0.toInt()
    private const val CHUNK_SIZE = 1024 * 1024

    sealed interface VerificationResult {
        data class Verified(val certSha256: String) : VerificationResult
        data class Failed(val reason: String) : VerificationResult

        val ok: Boolean get() = this is Verified
    }

    private data class SigAlgSpec(
        val id: Int,
        val keyAlg: String,
        val jcaSigAlg: String,
        val digestAlg: String,
        val pssSaltLen: Int? = null,
    )

    private val SUPPORTED_ALGS: Map<Int, SigAlgSpec> = listOf(
        SigAlgSpec(0x0101, "RSA", "SHA256withRSA/PSS", "SHA-256", pssSaltLen = 32),
        SigAlgSpec(0x0102, "RSA", "SHA512withRSA/PSS", "SHA-512", pssSaltLen = 64),
        SigAlgSpec(0x0103, "RSA", "SHA256withRSA", "SHA-256"),
        SigAlgSpec(0x0104, "RSA", "SHA512withRSA", "SHA-512"),
        SigAlgSpec(0x0201, "EC", "SHA256withECDSA", "SHA-256"),
        SigAlgSpec(0x0202, "EC", "SHA512withECDSA", "SHA-512"),
        SigAlgSpec(0x0301, "DSA", "SHA256withDSA", "SHA-256"),
    ).associateBy { it.id }

    fun verifySelf(context: Context, expectedCertSha256: String): VerificationResult {
        val expected = expectedCertSha256.trim().lowercase()
        if (expected.length != 64) {
            return VerificationResult.Failed("未嵌入签名指纹（请使用同一签名密钥重新编译）")
        }
        if (context.packageName != EXPECTED_PACKAGE) {
            return VerificationResult.Failed("包名异常：${context.packageName}")
        }

        val pmResult = verifyPackageManagerCert(context, expected)
        if (pmResult is VerificationResult.Failed) return pmResult

        val apkPath = context.applicationInfo?.sourceDir
            ?: return VerificationResult.Failed("无法定位已安装 APK 文件")
        return verifyApkFile(File(apkPath), expected)
    }

    private fun verifyPackageManagerCert(context: Context, expectedCertSha256: String): VerificationResult {
        val pkgInfo = runCatching {
            context.packageManager.getPackageInfo(
                context.packageName,
                PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong()),
            )
        }.getOrElse { error ->
            return VerificationResult.Failed("读取应用签名失败：${error.message}")
        }
        val signingInfo = pkgInfo.signingInfo
            ?: return VerificationResult.Failed("应用签名信息缺失")
        if (signingInfo.hasMultipleSigners()) {
            return VerificationResult.Failed("检测到多签名证书，拒绝连接")
        }
        val signers = signingInfo.apkContentsSigners
        if (signers == null || signers.size != 1) {
            return VerificationResult.Failed("签名证书数量异常")
        }
        val actual = sha256Hex(signers[0].toByteArray())
        if (!WatchLinkAuth.constantTimeEquals(actual, expectedCertSha256)) {
            return VerificationResult.Failed("应用签名指纹不匹配（可能被重新签名）")
        }
        return VerificationResult.Verified(actual)
    }

    /**
     * Pure-JVM cryptographic verifier for an APK file's v2/v3 signing block and full-file
     * chunked content digest.
     */
    fun verifyApkFile(apkFile: File, expectedCertSha256: String): VerificationResult {
        val expected = expectedCertSha256.trim().lowercase()
        if (expected.length != 64) {
            return VerificationResult.Failed("预期签名指纹无效")
        }
        if (!apkFile.isFile || !apkFile.canRead()) {
            return VerificationResult.Failed("无法读取 APK 文件")
        }

        return runCatching {
            RandomAccessFile(apkFile, "r").use { raf ->
                val layout = locateApkSigBlock(raf)
                val pairs = parseSigBlockPairs(raf, layout.apkSigBlockOffset, layout.cdOffset)
                val v2 = pairs[V2_BLOCK_ID]
                val v3 = pairs[V3_BLOCK_ID]
                if (v2 == null && v3 == null) {
                    return@use VerificationResult.Failed("APK 缺少 v2/v3 签名块")
                }

                // Verify every present v2 / v3 block so no block can harbor an alternate signer.
                if (v2 != null) {
                    val res = verifySchemeBlock(raf, layout, v2, isV3 = false, expected)
                    if (res is VerificationResult.Failed) return@use res
                }
                if (v3 != null) {
                    val res = verifySchemeBlock(raf, layout, v3, isV3 = true, expected)
                    if (res is VerificationResult.Failed) return@use res
                }
                VerificationResult.Verified(expected)
            }
        }.getOrElse { error ->
            VerificationResult.Failed("APK 完整性校验异常：${error.message ?: error.javaClass.simpleName}")
        }
    }

    private data class ApkLayout(
        val fileSize: Long,
        val apkSigBlockOffset: Long,
        val cdOffset: Long,
        val eocdOffset: Long,
    )

    private fun locateApkSigBlock(raf: RandomAccessFile): ApkLayout {
        val fileSize = raf.length()
        require(fileSize >= EOCD_MIN_SIZE) { "APK 文件过小" }

        val tailLen = minOf(fileSize, (EOCD_MIN_SIZE + MAX_COMMENT_SIZE).toLong()).toInt()
        val tailOffset = fileSize - tailLen
        val tail = ByteArray(tailLen)
        raf.seek(tailOffset)
        raf.readFully(tail)

        val buf = ByteBuffer.wrap(tail).order(ByteOrder.LITTLE_ENDIAN)
        var eocdPosInTail = -1
        for (i in (tailLen - EOCD_MIN_SIZE) downTo 0) {
            if (buf.getInt(i) == EOCD_SIG) {
                val commentLen = buf.getShort(i + 20).toInt() and 0xFFFF
                if (commentLen == tailLen - EOCD_MIN_SIZE - i) {
                    eocdPosInTail = i
                    break
                }
            }
        }
        require(eocdPosInTail >= 0) { "未找到 ZIP EOCD" }

        val eocdOffset = tailOffset + eocdPosInTail
        val cdSize = buf.getInt(eocdPosInTail + 12).toLong() and 0xFFFFFFFFL
        val cdOffset = buf.getInt(eocdPosInTail + 16).toLong() and 0xFFFFFFFFL
        require(cdOffset + cdSize == eocdOffset && cdOffset >= 32L) { "ZIP 中央目录偏移异常" }

        val footer = ByteArray(24)
        raf.seek(cdOffset - 24L)
        raf.readFully(footer)
        require(footer.copyOfRange(8, 24).contentEquals(APK_SIG_BLOCK_MAGIC)) { "缺少 APK Sig Block 42 魔数" }

        val blockSizeFooter = ByteBuffer.wrap(footer, 0, 8).order(ByteOrder.LITTLE_ENDIAN).long
        require(blockSizeFooter >= 24L && blockSizeFooter <= cdOffset - 8L) { "签名块大小无效" }
        val totalSize = blockSizeFooter + 8L
        val apkSigBlockOffset = cdOffset - totalSize

        val headerSizeBytes = ByteArray(8)
        raf.seek(apkSigBlockOffset)
        raf.readFully(headerSizeBytes)
        val blockSizeHeader = ByteBuffer.wrap(headerSizeBytes).order(ByteOrder.LITTLE_ENDIAN).long
        require(blockSizeHeader == blockSizeFooter) { "签名块头尾长度不一致" }

        return ApkLayout(
            fileSize = fileSize,
            apkSigBlockOffset = apkSigBlockOffset,
            cdOffset = cdOffset,
            eocdOffset = eocdOffset,
        )
    }

    private fun parseSigBlockPairs(
        raf: RandomAccessFile,
        apkSigBlockOffset: Long,
        cdOffset: Long,
    ): Map<Int, ByteArray> {
        val pairsLen = (cdOffset - 24L - (apkSigBlockOffset + 8L)).toInt()
        require(pairsLen > 0) { "签名块为空" }
        val raw = ByteArray(pairsLen)
        raf.seek(apkSigBlockOffset + 8L)
        raf.readFully(raw)

        val buf = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN)
        val result = LinkedHashMap<Int, ByteArray>()
        while (buf.hasRemaining()) {
            require(buf.remaining() >= 12) { "签名块条目截断" }
            val entryLen = buf.long
            require(entryLen >= 4L && entryLen <= buf.remaining().toLong()) { "签名块条目长度越界" }
            val id = buf.int
            val value = ByteArray((entryLen - 4L).toInt())
            buf.get(value)
            result[id] = value
        }
        return result
    }

    private fun verifySchemeBlock(
        raf: RandomAccessFile,
        layout: ApkLayout,
        blockBytes: ByteArray,
        isV3: Boolean,
        expectedCertSha256: String,
    ): VerificationResult {
        val root = ByteBuffer.wrap(blockBytes).order(ByteOrder.LITTLE_ENDIAN)
        val signersBuf = readLengthPrefixedSlice(root)
        val signers = ArrayList<ByteBuffer>()
        while (signersBuf.hasRemaining()) {
            signers.add(readLengthPrefixedSlice(signersBuf))
        }
        if (signers.size != 1) {
            return VerificationResult.Failed("APK 签名者数量异常（${signers.size}）")
        }

        val signer = signers[0]
        val signedDataBytes = readLengthPrefixedBytes(signer)
        if (isV3) {
            // Skip v3 signer minSdk / maxSdk
            require(signer.remaining() >= 8) { "v3 signer 截断" }
            signer.int
            signer.int
        }
        val signaturesBuf = readLengthPrefixedSlice(signer)
        val publicKeyBytes = readLengthPrefixedBytes(signer)

        val signatures = ArrayList<Pair<Int, ByteArray>>()
        while (signaturesBuf.hasRemaining()) {
            val sigEntry = readLengthPrefixedSlice(signaturesBuf)
            val algId = sigEntry.int
            val sigBytes = readLengthPrefixedBytes(sigEntry)
            signatures.add(algId to sigBytes)
        }

        val supportedSigs = signatures.mapNotNull { (algId, sigBytes) ->
            SUPPORTED_ALGS[algId]?.let { spec -> spec to sigBytes }
        }
        if (supportedSigs.isEmpty()) {
            return VerificationResult.Failed("未找到受支持的 APK 签名算法")
        }

        // Verify every supported signature over signedData.
        for ((spec, sigBytes) in supportedSigs) {
            val pubKey = KeyFactory.getInstance(spec.keyAlg)
                .generatePublic(X509EncodedKeySpec(publicKeyBytes))
            val verifier = Signature.getInstance(spec.jcaSigAlg)
            if (spec.pssSaltLen != null) {
                verifier.setParameter(
                    PSSParameterSpec(
                        spec.digestAlg,
                        "MGF1",
                        MGF1ParameterSpec(spec.digestAlg),
                        spec.pssSaltLen,
                        1,
                    ),
                )
            }
            verifier.initVerify(pubKey)
            verifier.update(signedDataBytes)
            if (!verifier.verify(sigBytes)) {
                return VerificationResult.Failed("APK 数字签名校验失败（文件可能已被篡改）")
            }
        }

        // Parse signedData -> digests + certificates.
        val sd = ByteBuffer.wrap(signedDataBytes).order(ByteOrder.LITTLE_ENDIAN)
        val digestsBuf = readLengthPrefixedSlice(sd)
        val digestsByAlg = LinkedHashMap<Int, ByteArray>()
        while (digestsBuf.hasRemaining()) {
            val digestEntry = readLengthPrefixedSlice(digestsBuf)
            val algId = digestEntry.int
            val digestBytes = readLengthPrefixedBytes(digestEntry)
            digestsByAlg[algId] = digestBytes
        }

        val certsBuf = readLengthPrefixedSlice(sd)
        if (!certsBuf.hasRemaining()) {
            return VerificationResult.Failed("APK 签名块中缺少证书")
        }
        val leafCertBytes = readLengthPrefixedBytes(certsBuf)
        val x509 = CertificateFactory.getInstance("X.509")
            .generateCertificate(ByteArrayInputStream(leafCertBytes))
        if (!MessageDigest.isEqual(x509.publicKey.encoded, publicKeyBytes)) {
            return VerificationResult.Failed("APK 证书公钥与签名公钥不匹配")
        }

        val actualCertSha256 = sha256Hex(leafCertBytes)
        if (!WatchLinkAuth.constantTimeEquals(actualCertSha256, expectedCertSha256)) {
            return VerificationResult.Failed("APK 磁盘签名证书与预期指纹不一致")
        }

        // Re-hash every byte of the APK file on disk and verify against the signed content digest.
        val digestCache = HashMap<String, ByteArray>()
        var verifiedDigestCount = 0
        for ((spec, _) in supportedSigs) {
            val expectedDigest = digestsByAlg[spec.id]
                ?: return VerificationResult.Failed("APK 签名缺少算法 0x${spec.id.toString(16)} 的内容摘要")
            val actualDigest = digestCache.getOrPut(spec.digestAlg) {
                computeChunkedApkDigest(raf, layout, spec.digestAlg)
            }
            if (!MessageDigest.isEqual(actualDigest, expectedDigest)) {
                return VerificationResult.Failed("APK 文件内容摘要校验失败（文件已被修改）")
            }
            verifiedDigestCount += 1
        }
        if (verifiedDigestCount == 0) {
            return VerificationResult.Failed("未能校验 APK 内容摘要")
        }

        return VerificationResult.Verified(actualCertSha256)
    }

    private fun computeChunkedApkDigest(
        raf: RandomAccessFile,
        layout: ApkLayout,
        digestAlg: String,
    ): ByteArray {
        val md = MessageDigest.getInstance(digestAlg)
        val chunkDigests = ByteArrayOutputStream()
        val ioBuf = ByteArray(64 * 1024)
        var totalChunks = 0

        fun hashRange(start: Long, length: Long, patchedBytes: ByteArray? = null) {
            var remaining = length
            var offset = start
            var patchedPos = 0
            while (remaining > 0L) {
                val chunkLen = minOf(remaining, CHUNK_SIZE.toLong()).toInt()
                md.reset()
                md.update(0xa5.toByte())
                md.update(intToLe(chunkLen))

                if (patchedBytes != null) {
                    md.update(patchedBytes, patchedPos, chunkLen)
                    patchedPos += chunkLen
                } else {
                    var left = chunkLen
                    raf.seek(offset)
                    while (left > 0) {
                        val read = raf.read(ioBuf, 0, minOf(left, ioBuf.size))
                        require(read > 0) { "读取 APK 数据意外结束" }
                        md.update(ioBuf, 0, read)
                        left -= read
                    }
                }
                chunkDigests.write(md.digest())
                totalChunks += 1
                offset += chunkLen
                remaining -= chunkLen
            }
        }

        // Section 1: ZIP entries before APK Signing Block
        hashRange(0L, layout.apkSigBlockOffset)

        // Section 2: ZIP Central Directory
        hashRange(layout.cdOffset, layout.eocdOffset - layout.cdOffset)

        // Section 3: ZIP EOCD with Central Directory offset patched back to apkSigBlockOffset
        val eocdLen = (layout.fileSize - layout.eocdOffset).toInt()
        val eocd = ByteArray(eocdLen)
        raf.seek(layout.eocdOffset)
        raf.readFully(eocd)
        ByteBuffer.wrap(eocd).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(16, layout.apkSigBlockOffset.toInt())
        hashRange(layout.eocdOffset, eocdLen.toLong(), patchedBytes = eocd)

        md.reset()
        md.update(0x5a.toByte())
        md.update(intToLe(totalChunks))
        md.update(chunkDigests.toByteArray())
        return md.digest()
    }

    private fun readLengthPrefixedSlice(buf: ByteBuffer): ByteBuffer {
        require(buf.remaining() >= 4) { "长度前缀截断" }
        val len = buf.int
        require(len >= 0 && len <= buf.remaining()) { "长度前缀越界: $len" }
        val limit = buf.limit()
        val pos = buf.position()
        val slice = buf.duplicate().order(ByteOrder.LITTLE_ENDIAN)
        slice.position(pos)
        slice.limit(pos + len)
        buf.position(pos + len)
        buf.limit(limit)
        return slice.slice().order(ByteOrder.LITTLE_ENDIAN)
    }

    private fun readLengthPrefixedBytes(buf: ByteBuffer): ByteArray {
        val slice = readLengthPrefixedSlice(buf)
        val out = ByteArray(slice.remaining())
        slice.get(out)
        return out
    }

    private fun intToLe(value: Int): ByteArray = byteArrayOf(
        (value and 0xFF).toByte(),
        ((value ushr 8) and 0xFF).toByte(),
        ((value ushr 16) and 0xFF).toByte(),
        ((value ushr 24) and 0xFF).toByte(),
    )

    internal fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256")
            .digest(bytes)
            .joinToString("") { "%02x".format(it) }
}
