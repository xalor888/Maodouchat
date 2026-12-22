package com.maodouchat.server.plugins

import java.math.BigInteger
import java.security.KeyFactory
import java.security.KeyPair
import java.security.MessageDigest
import java.security.spec.EdECPoint
import java.security.spec.EdECPrivateKeySpec
import java.security.spec.EdECPublicKeySpec
import java.security.spec.NamedParameterSpec
import java.util.Base64
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * ActivityPub actor Ed25519 密钥派生工具（仅用于发现层暴露公钥）。
 *
 * 密钥派生方式：使用 `ServerConfig.jwtSecret` 经
 * `HKDF-SHA256(salt="maodou-federation", info="actor-ed25519-seed")` 派生 32 字节种子，
 * 再由 JDK 21 标准 `KeyFactory.getInstance("Ed25519")` 与 [EdECPrivateKeySpec] / [EdECPublicKeySpec]
 * 构造 Ed25519 密钥对，并导出 X.509 SPKI PEM（64 列 Base64）。
 *
 * **重要说明**：actor 密钥是**派生而非独立轮换**的——轮换 `JWT_SECRET` 会直接改变所有
 * 公开频道 actor 的公钥（`publicKeyPem`），后续实现真正 S2S 投递时应迁移为独立持久化密钥。
 */
internal object FederationActorKey {
    private const val HMAC_ALGORITHM = "HmacSHA256"
    private const val HKDF_SALT = "maodou-federation"
    private const val HKDF_INFO = "actor-ed25519-seed"
    private const val ED25519_SEED_BYTES = 32
    private const val PEM_LINE_LENGTH = 64

    // RFC 8032 §5.1 Ed25519 curve constants: -x^2 + y^2 = 1 + d*x^2*y^2 (mod p)
    private val P: BigInteger = BigInteger.ONE.shiftLeft(255).subtract(BigInteger.valueOf(19))
    private val TWO: BigInteger = BigInteger.valueOf(2)
    private val D: BigInteger = BigInteger.valueOf(-121665)
        .multiply(BigInteger.valueOf(121666).modInverse(P))
        .mod(P)
    private val TWO_D: BigInteger = TWO.multiply(D).mod(P)
    private val BASE_POINT: ExtendedPoint by lazy { computeBasePoint() }

    private data class ExtendedPoint(
        val x: BigInteger,
        val y: BigInteger,
        val z: BigInteger,
        val t: BigInteger,
    )

    private val IDENTITY = ExtendedPoint(BigInteger.ZERO, BigInteger.ONE, BigInteger.ONE, BigInteger.ZERO)

    /** 使用 RFC 5869 HKDF-SHA256（单块 32 字节 Expand）从主密钥派生 Ed25519 种子。 */
    internal fun deriveSeed(secret: String): ByteArray {
        check(secret.isNotBlank()) { "JWT_SECRET must not be blank for federation actor key derivation." }
        val prk = hmacSha256(
            key = HKDF_SALT.toByteArray(Charsets.UTF_8),
            data = secret.toByteArray(Charsets.UTF_8),
        )
        val infoBytes = HKDF_INFO.toByteArray(Charsets.UTF_8)
        val expandInput = ByteArray(infoBytes.size + 1)
        System.arraycopy(infoBytes, 0, expandInput, 0, infoBytes.size)
        expandInput[infoBytes.size] = 0x01
        return hmacSha256(key = prk, data = expandInput).copyOf(ED25519_SEED_BYTES)
    }

    /** 由 32 字节 RFC 8032 种子构造标准 JDK Ed25519 [KeyPair]。 */
    internal fun deriveKeyPairFromSeed(seed: ByteArray): KeyPair {
        require(seed.size == ED25519_SEED_BYTES) {
            "Ed25519 seed must be $ED25519_SEED_BYTES bytes, got ${seed.size}."
        }
        val keyFactory = KeyFactory.getInstance("Ed25519")
        val privateKey = keyFactory.generatePrivate(EdECPrivateKeySpec(NamedParameterSpec.ED25519, seed))

        val hash = MessageDigest.getInstance("SHA-512").digest(seed)
        val clamped = hash.copyOfRange(0, ED25519_SEED_BYTES)
        clamped[0] = (clamped[0].toInt() and 0xF8).toByte()
        clamped[31] = (clamped[31].toInt() and 0x7F).toByte()
        clamped[31] = (clamped[31].toInt() or 0x40).toByte()
        val scalar = BigInteger(1, clamped.reversedArray())

        val point = scalarMultiply(scalar)
        val zInv = point.z.modInverse(P)
        val affineX = point.x.multiply(zInv).mod(P)
        val affineY = point.y.multiply(zInv).mod(P)
        val publicKey = keyFactory.generatePublic(
            EdECPublicKeySpec(NamedParameterSpec.ED25519, EdECPoint(affineX.testBit(0), affineY)),
        )
        return KeyPair(publicKey, privateKey)
    }

    /** 由主密钥派生 X.509 SPKI PEM 格式的 Ed25519 公钥（同一 secret 稳定复现）。 */
    internal fun derivePublicKeyPem(secret: String): String {
        val seed = deriveSeed(secret)
        val keyPair = deriveKeyPairFromSeed(seed)
        return encodePublicKeyPem(keyPair.public.encoded)
    }

    private fun encodePublicKeyPem(spkiDer: ByteArray): String {
        val body = Base64.getMimeEncoder(PEM_LINE_LENGTH, "\n".toByteArray(Charsets.US_ASCII))
            .encodeToString(spkiDer)
        return "-----BEGIN PUBLIC KEY-----\n$body\n-----END PUBLIC KEY-----"
    }

    private fun hmacSha256(key: ByteArray, data: ByteArray): ByteArray {
        val mac = Mac.getInstance(HMAC_ALGORITHM)
        mac.init(SecretKeySpec(key, HMAC_ALGORITHM))
        return mac.doFinal(data)
    }

    private fun computeBasePoint(): ExtendedPoint {
        val by = BigInteger.valueOf(4).multiply(BigInteger.valueOf(5).modInverse(P)).mod(P)
        val by2 = by.multiply(by).mod(P)
        val u = by2.subtract(BigInteger.ONE).mod(P)
        val v = D.multiply(by2).add(BigInteger.ONE).mod(P)
        val x2 = u.multiply(v.modInverse(P)).mod(P)
        var bx = x2.modPow(P.add(BigInteger.valueOf(3)).divide(BigInteger.valueOf(8)), P)
        if (bx.multiply(bx).mod(P) != x2) {
            val sqrtMinusOne = TWO.modPow(P.subtract(BigInteger.ONE).divide(BigInteger.valueOf(4)), P)
            bx = bx.multiply(sqrtMinusOne).mod(P)
        }
        if (bx.testBit(0)) {
            bx = P.subtract(bx)
        }
        return ExtendedPoint(bx, by, BigInteger.ONE, bx.multiply(by).mod(P))
    }

    private fun scalarMultiply(scalar: BigInteger): ExtendedPoint {
        var acc = IDENTITY
        for (bit in 254 downTo 0) {
            acc = add(acc, acc)
            if (scalar.testBit(bit)) {
                acc = add(acc, BASE_POINT)
            }
        }
        return acc
    }

    /** Complete unified addition formula for twisted Edwards curve with a = -1 (RFC 8032 §5.1.4). */
    private fun add(p1: ExtendedPoint, p2: ExtendedPoint): ExtendedPoint {
        val a = p1.y.subtract(p1.x).multiply(p2.y.subtract(p2.x)).mod(P)
        val b = p1.y.add(p1.x).multiply(p2.y.add(p2.x)).mod(P)
        val c = TWO_D.multiply(p1.t).mod(P).multiply(p2.t).mod(P)
        val d = TWO.multiply(p1.z).mod(P).multiply(p2.z).mod(P)
        val e = b.subtract(a).mod(P)
        val f = d.subtract(c).mod(P)
        val g = d.add(c).mod(P)
        val h = b.add(a).mod(P)
        return ExtendedPoint(
            x = e.multiply(f).mod(P),
            y = g.multiply(h).mod(P),
            z = f.multiply(g).mod(P),
            t = e.multiply(h).mod(P),
        )
    }
}
