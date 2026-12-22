package app.grocerylist.data

import app.grocerylist.shared.AddRecord
import app.grocerylist.shared.CategoryRecord
import app.grocerylist.shared.CountRecord
import app.grocerylist.shared.Field
import app.grocerylist.shared.Invitation
import app.grocerylist.shared.ItemRecord
import app.grocerylist.shared.ListState
import app.grocerylist.shared.Tally

/** The rows of one list, one entry per row. The only place where rows and [ListState] meet. */
data class ListRows(
    val list: ListRow,
    val categories: List<CategoryRow>,
    val items: List<ItemRow>,
    val tallies: List<TallyRow>,
    val counts: List<CountRow>,
    val deleted: List<DeletedRow>,
    val adds: List<AddRow>,
    val invitations: List<InvitationRow>,
    val relays: List<RelayRow>,
)

fun ListState.toRows(): ListRows {
    val listId = id
    return ListRows(
        list = ListRow(
            listId = listId, hi = hi,
            name = name.value, nameStamp = StampColumns.of(name.stamp),
            creatorName = creatorName.value, creatorNameStamp = StampColumns.of(creatorName.stamp),
        ),
        categories = categories.map { (cid, c) ->
            CategoryRow(
                listId = listId, id = cid,
                name = c.name.value, nameStamp = StampColumns.of(c.name.stamp),
                position = c.position.value, positionStamp = StampColumns.of(c.position.stamp),
                deleted = c.deleted.value, deletedStamp = StampColumns.of(c.deleted.stamp),
            )
        },
        items = items.map { (iid, i) ->
            ItemRow(
                listId = listId, id = iid,
                name = i.name.value, nameStamp = StampColumns.of(i.name.stamp),
                unit = i.unit.value, unitStamp = StampColumns.of(i.unit.stamp),
                toBuy = i.toBuy.value, toBuyStamp = StampColumns.of(i.toBuy.stamp),
                buyQty = i.buyQty.value, buyQtyStamp = StampColumns.of(i.buyQty.stamp),
                categoryId = i.categoryId.value, categoryIdStamp = StampColumns.of(i.categoryId.stamp),
                position = i.position.value, positionStamp = StampColumns.of(i.position.stamp),
            )
        },
        tallies = items.flatMap { (iid, i) ->
            i.tallies.map { (m, t) -> TallyRow(listId, iid, seen = false, memberKey = m, added = t.added, used = t.used) } +
                i.count?.seen.orEmpty().map { (m, t) -> TallyRow(listId, iid, seen = true, memberKey = m, added = t.added, used = t.used) }
        },
        counts = items.mapNotNull { (iid, i) ->
            i.count?.let { CountRow(listId, iid, value = it.value, stamp = StampColumns.of(it.stamp)) }
        },
        deleted = deletedItems.map { DeletedRow(listId, it) },
        adds = adds.map { AddRow(listId, it.member, it.name, it.approver, it.invitation, it.signature) },
        invitations = invitations.map { (k, v) -> InvitationRow(listId, k, v.secret, v.created, v.closed, v.single) },
        relays = relays.map { RelayRow(listId, it) },
    )
}

fun ListRows.toState(): ListState {
    val tallyByItem = tallies.groupBy { it.itemId }
    val countByItem = counts.associateBy { it.itemId }
    return ListState(
        id = list.listId,
        hi = list.hi,
        name = Field(list.nameStamp.toStamp(), list.name),
        creatorName = Field(list.creatorNameStamp.toStamp(), list.creatorName),
        categories = categories.associate { c ->
            c.id to CategoryRecord(
                name = Field(c.nameStamp.toStamp(), c.name),
                position = Field(c.positionStamp.toStamp(), c.position),
                deleted = Field(c.deletedStamp.toStamp(), c.deleted),
            )
        },
        items = items.associate { i ->
            val own = tallyByItem[i.id].orEmpty()
            val count = countByItem[i.id]
            i.id to ItemRecord(
                name = Field(i.nameStamp.toStamp(), i.name),
                unit = Field(i.unitStamp.toStamp(), i.unit),
                toBuy = Field(i.toBuyStamp.toStamp(), i.toBuy),
                buyQty = Field(i.buyQtyStamp.toStamp(), i.buyQty),
                categoryId = Field(i.categoryIdStamp.toStamp(), i.categoryId),
                position = Field(i.positionStamp.toStamp(), i.position),
                tallies = own.filter { !it.seen }.associate { it.memberKey to Tally(it.added, it.used) },
                count = count?.let {
                    CountRecord(
                        stamp = it.stamp.toStamp(),
                        value = it.value,
                        seen = own.filter { t -> t.seen }.associate { t -> t.memberKey to Tally(t.added, t.used) },
                    )
                },
            )
        },
        deletedItems = deleted.map { it.itemId }.toSet(),
        adds = adds.map { AddRecord(it.memberKey, it.name, it.approverKey, it.signature, it.invitationId) }.toSet(),
        invitations = invitations.associate { it.id to Invitation(it.id, it.secret, it.created, it.closed, it.single) },
        relays = relays.map { it.host }.toSet(),
    )
}
