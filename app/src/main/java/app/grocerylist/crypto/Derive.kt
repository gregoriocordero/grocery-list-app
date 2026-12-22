package app.grocerylist.crypto

import java.math.BigInteger
import java.security.SecureRandom

/** One list of a move: its id and this phone's member key for it. */
class MoveList(val listId16: ByteArray, val memberPub: ByteArray)

/** Names, check values, d tags and the add signature. Each function takes bytes and returns bytes or text. */
object Derive {
    /** Epoch as 8 bytes, big-endian. */
    fun epochBytes(epoch: Long): ByteArray {
        require(epoch >= 0)
        return ByteArray(8) { (epoch ushr (56 - 8 * it)).toByte() }
    }

    /** listId16 = first 16 bytes of SHA-256("grocery/v1" || creatorPub || nonce16). */
    fun listId(creatorPub: ByteArray, nonce16: ByteArray): ByteArray {
        require(creatorPub.size == 32 && nonce16.size == 16)
        return Hashing.sha256(ascii("grocery/v1"), creatorPub, nonce16).copyOf(16)
    }

    /** The listId in JSON: 22 base64url characters. */
    fun listIdToken(listId16: ByteArray): String {
        require(listId16.size == 16)
        return Base64Text.encodeUrl(listId16)
    }

    /** Check code: first 80 bits of SHA-256("grocery/code/v1" || listId16 || B), shown as "XXXX-XXXX-XXXX-XXXX". */
    fun checkCode(listId16: ByteArray, joinerPub: ByteArray): String {
        require(listId16.size == 16 && joinerPub.size == 32)
        return Crockford.group(Crockford.encode80(Hashing.sha256(ascii("grocery/code/v1"), listId16, joinerPub).copyOf(10)))
    }

    /** Move code. Lists are sorted by listId16 here, as an unsigned number. */
    fun moveCode(moveKey: ByteArray, lists: List<MoveList>): String {
        require(moveKey.size == 32) { "move key E is 32 bytes" }
        val parts = mutableListOf(ascii("grocery/move/v1"), moveKey)
        for (l in lists.sortedBy { BigInteger(1, it.listId16) }) {
            require(l.listId16.size == 16 && l.memberPub.size == 32)
            parts += l.listId16
            parts += l.memberPub
        }
        return Crockford.group(Crockford.encode80(Hashing.sha256(*parts.toTypedArray()).copyOf(10)))
    }

    /** d tag of the member state: HMAC(K_e, "inbox"), lowercase hex. */
    fun dState(keKey: ByteArray): String = Hex.encode(Hashing.hmac(keKey, ascii("inbox")))

    /** d tag of an epoch bundle: SHA-256("epoch" || listId16), lowercase hex. */
    fun dBundle(listId16: ByteArray): String = Hex.encode(Hashing.sha256(ascii("epoch"), listId16))

    /** d tag of a join request: HMAC(J, "inv"), lowercase hex. */
    fun dJoinRequest(joinKey: ByteArray): String = Hex.encode(Hashing.hmac(joinKey, ascii("inv")))

    /** d tag of a Welcome: HMAC(J, "welcome" || B), lowercase hex. */
    fun dWelcome(joinKey: ByteArray, joinerPub: ByteArray): String =
        Hex.encode(Hashing.hmac(joinKey, ascii("welcome"), joinerPub))

    /** D tag of a closed notice: HMAC(J, "closed"), lowercase hex. */
    fun dClosed(joinKey: ByteArray): String = Hex.encode(Hashing.hmac(joinKey, ascii("closed")))

    /** Key of a closed notice: HMAC(J, "closed-key"). */
    fun closedKey(joinKey: ByteArray): ByteArray = Hashing.hmac(joinKey, ascii("closed-key"))

    /** d tag of a move payload: HMAC(E, "move"), lowercase hex. */
    fun dMove(moveKey: ByteArray): String = Hex.encode(Hashing.hmac(moveKey, ascii("move")))

    /** The 32 bytes the approver signs: SHA-256("grocery/add/v1" || listId16 || epoch || member || invitation id || name in UTF-8). */
    fun addDigest(listId16: ByteArray, epoch: Long, member: ByteArray, invitationId: String, name: String): ByteArray {
        require(listId16.size == 16 && member.size == 32)
        require(invitationId.length == 8 && invitationId.all { it.code < 128 }) { "invitation id" }
        val nameBytes = name.toByteArray(Charsets.UTF_8)
        require(String(nameBytes, Charsets.UTF_8) == name) { "lone surrogate" }
        return Hashing.sha256(ascii("grocery/add/v1"), listId16, epochBytes(epoch), member, ascii(invitationId), nameBytes)
    }

    /** BIP-340 signature (64 bytes) of [addDigest] by the approver. */
    fun addSignature(
        approver: SecretKey,
        listId16: ByteArray,
        epoch: Long,
        member: ByteArray,
        invitationId: String,
        name: String,
        random: SecureRandom = SecureRandom(),
    ): ByteArray = Schnorr.sign(addDigest(listId16, epoch, member, invitationId, name), approver, random)

    fun verifyAddSignature(
        approverPub: ByteArray,
        signature: ByteArray,
        listId16: ByteArray,
        epoch: Long,
        member: ByteArray,
        invitationId: String,
        name: String,
    ): Boolean = Schnorr.verify(addDigest(listId16, epoch, member, invitationId, name), approverPub, signature)

    private fun ascii(s: String): ByteArray = s.toByteArray(Charsets.US_ASCII)
}
