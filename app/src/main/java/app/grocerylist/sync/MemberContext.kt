package app.grocerylist.sync

import app.grocerylist.crypto.Base64Text
import app.grocerylist.crypto.Hex
import app.grocerylist.crypto.KeyPair
import app.grocerylist.crypto.Schnorr
import app.grocerylist.crypto.SecretKey
import app.grocerylist.data.ListStore
import app.grocerylist.data.LocalList
import app.grocerylist.data.LocalState
import app.grocerylist.messages.KeyFile
import app.grocerylist.messages.ListKeys
import app.grocerylist.shared.ListState

/** Everything a sharing step needs about a list this phone is a member of (or the creator of, before it is shared). */
internal class MemberContext(
    val local: LocalList,
    val state: ListState,
    val keys: ListKeys,
    val listId16: ByteArray,
    val me: KeyPair,
    val myHex: String,
) {
    val isCreator: Boolean get() = local.creatorPub == myHex
}

/** Result of [loadMember]: the context or the reason why nothing may be done. */
internal sealed interface MemberLoad {
    class Ok(val ctx: MemberContext) : MemberLoad
    class No(val why: SharingRefusal) : MemberLoad
}

/** Reads the list, its record and its keys. Needs a writable list whose member key is in the key file. */
internal suspend fun loadMember(store: ListStore, keyFile: KeyFile, listId: String): MemberLoad {
    val local = store.local(listId) ?: return MemberLoad.No(SharingRefusal.NoList)
    val state = store.read(listId) ?: return MemberLoad.No(SharingRefusal.NoList)
    if (local.state != LocalState.NORMAL) return MemberLoad.No(SharingRefusal.NotWritable)
    val lk = (keyFile.load() as? KeyFile.Load.Ok)?.data?.lists?.get(listId) ?: return MemberLoad.No(SharingRefusal.NoKeys)
    val listId16 = Base64Text.decodeUrl(listId)?.takeIf { it.size == 16 } ?: return MemberLoad.No(SharingRefusal.NoList)
    val sk = SecretKey.fromBytes(lk.member) ?: return MemberLoad.No(SharingRefusal.NoKeys)
    val me = KeyPair(sk, Schnorr.publicKey(sk))
    val myHex = Hex.encode(me.publicKey)
    if (myHex != local.ownMemberPub) return MemberLoad.No(SharingRefusal.NoKeys)
    return MemberLoad.Ok(MemberContext(local, state, lk, listId16, me, myHex))
}
