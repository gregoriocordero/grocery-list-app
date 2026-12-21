package app.grocerylist.crypto

import org.bouncycastle.crypto.ec.CustomNamedCurves
import org.bouncycastle.math.ec.ECAlgorithms
import org.bouncycastle.math.ec.ECPoint
import java.math.BigInteger
import java.security.SecureRandom

/** secp256k1 from Bouncy Castle: curve, order, and the x-only lift of BIP-340. */
internal object Secp256k1 {
    private val params = CustomNamedCurves.getByName("secp256k1")
    val G: ECPoint = params.g
    val N: BigInteger = params.n
    val P: BigInteger = params.curve.field.characteristic

    /** The point with this x and an even y, or null if x is not a field element or not on the curve. */
    fun liftX(x: ByteArray): ECPoint? {
        if (x.size != 32 || BigInteger(1, x) >= P) return null
        return try {
            params.curve.decodePoint(byteArrayOf(2) + x).normalize()
        } catch (e: RuntimeException) {
            null
        }
    }

    /** Big-endian, exactly 32 bytes; [v] must be below 2^256. */
    fun fixed32(v: BigInteger): ByteArray {
        val raw = v.toByteArray()
        val out = ByteArray(32)
        val n = minOf(raw.size, 32)
        raw.copyInto(out, 32 - n, raw.size - n, raw.size)
        return out
    }

    fun taggedHash(tag: String, vararg parts: ByteArray): ByteArray {
        val t = Hashing.sha256(tag.toByteArray(Charsets.US_ASCII))
        return Hashing.sha256(t, t, *parts)
    }

    fun isOddY(p: ECPoint): Boolean = p.affineYCoord.toBigInteger().testBit(0)
}

/** A secp256k1 secret scalar in [1, n-1]. Not printed. Equality is constant time. */
class SecretKey private constructor(private val d: ByteArray) {
    /** A copy of the 32 bytes. The caller clears it when done. */
    fun bytes(): ByteArray = d.copyOf()

    /** Clears the key. Other copies made by [bytes] are the caller's. */
    fun wipe() = d.fill(0)

    override fun equals(other: Any?): Boolean = other is SecretKey && Hashing.constantTimeEquals(d, other.d)

    /** Constant, so that no hash of the secret is ever computed or stored. */
    override fun hashCode(): Int = 0

    override fun toString(): String = "SecretKey(redacted)"

    companion object {
        /** Null unless [bytes] is 32 bytes and a valid scalar. */
        fun fromBytes(bytes: ByteArray): SecretKey? {
            if (bytes.size != 32) return null
            val v = BigInteger(1, bytes)
            return if (v.signum() == 0 || v >= Secp256k1.N) null else SecretKey(bytes.copyOf())
        }

        fun random(random: SecureRandom = SecureRandom()): SecretKey {
            while (true) {
                val b = ByteArray(32).also { random.nextBytes(it) }
                val key = fromBytes(b)
                b.fill(0)
                if (key != null) return key
            }
        }
    }
}

/** A member key pair. [publicKey] is the 32-byte x-only key. Not printed with its secret. */
class KeyPair(val secret: SecretKey, val publicKey: ByteArray) {
    override fun toString(): String = "KeyPair(redacted)"
}

/**
 * BIP-340 Schnorr signatures. The secret scalar is multiplied with [ECAlgorithms.multiplySecret]
 * (fixed-window, table lookups by masked scan). Bouncy Castle's BIP340Signer uses a fixed-point
 * comb whose table is indexed by the secret bits, so it is not used for signing.
 */
object Schnorr {
    fun generate(random: SecureRandom = SecureRandom()): KeyPair {
        val secret = SecretKey.random(random)
        return KeyPair(secret, publicKey(secret))
    }

    fun publicKey(secret: SecretKey): ByteArray {
        val d = BigInteger(1, secret.bytes())
        return Secp256k1.fixed32(ECAlgorithms.multiplySecret(Secp256k1.G, d).normalize().affineXCoord.toBigInteger())
    }

    /** 64-byte BIP-340 signature of [message] (any length), with 32 fresh random bytes as aux_rand. */
    fun sign(message: ByteArray, secret: SecretKey, random: SecureRandom = SecureRandom()): ByteArray {
        val aux = ByteArray(32).also { random.nextBytes(it) }
        return signWithAux(message, secret, aux)
    }

    internal fun signWithAux(message: ByteArray, secret: SecretKey, aux: ByteArray): ByteArray {
        require(aux.size == 32)
        val n = Secp256k1.N
        val d0 = BigInteger(1, secret.bytes())
        val pub = ECAlgorithms.multiplySecret(Secp256k1.G, d0).normalize()
        val d = if (Secp256k1.isOddY(pub)) n - d0 else d0
        val px = Secp256k1.fixed32(pub.affineXCoord.toBigInteger())
        val dBytes = Secp256k1.fixed32(d)
        val mask = Secp256k1.taggedHash("BIP0340/aux", aux)
        val t = ByteArray(32) { (dBytes[it].toInt() xor mask[it].toInt()).toByte() }
        val k0 = BigInteger(1, Secp256k1.taggedHash("BIP0340/nonce", t, px, message)).mod(n)
        check(k0.signum() != 0) { "BIP-340 nonce is zero" }
        val r = ECAlgorithms.multiplySecret(Secp256k1.G, k0).normalize()
        val k = if (Secp256k1.isOddY(r)) n - k0 else k0
        val rx = Secp256k1.fixed32(r.affineXCoord.toBigInteger())
        val e = BigInteger(1, Secp256k1.taggedHash("BIP0340/challenge", rx, px, message)).mod(n)
        val sig = rx + Secp256k1.fixed32((k + e * d).mod(n))
        // BIP-340 recommends checking the signature before it leaves; a failure is an error, never a wrong signature
        check(verify(message, px, sig)) { "own BIP-340 signature does not verify" }
        return sig
    }

    /** True only for a valid signature by [publicKey]. Never throws. */
    fun verify(message: ByteArray, publicKey: ByteArray, signature: ByteArray): Boolean = try {
        val p = Secp256k1.liftX(publicKey) ?: return false
        if (signature.size != 64) return false
        val n = Secp256k1.N
        val r = BigInteger(1, signature.copyOfRange(0, 32))
        val s = BigInteger(1, signature.copyOfRange(32, 64))
        if (r >= Secp256k1.P || s >= n) return false
        val e = BigInteger(1, Secp256k1.taggedHash("BIP0340/challenge", signature.copyOfRange(0, 32), publicKey, message)).mod(n)
        val sum = Secp256k1.G.multiply(s).add(p.multiply(n - e)).normalize()
        !sum.isInfinity && !Secp256k1.isOddY(sum) && sum.affineXCoord.toBigInteger() == r
    } catch (e: Exception) {
        false
    }
}

/** ECDH for NIP-44: the x coordinate of secret * peer point, not hashed. */
object Ecdh {
    /** Null when [peerX] is not a valid x-only key. */
    fun sharedX(secret: SecretKey, peerX: ByteArray): ByteArray? {
        val peer = Secp256k1.liftX(peerX) ?: return null
        val shared = ECAlgorithms.multiplySecret(peer, BigInteger(1, secret.bytes())).normalize()
        return Secp256k1.fixed32(shared.affineXCoord.toBigInteger())
    }
}
