package app.grocerylist.data

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

data class ListOverview(val id: String, val name: String, val toBuy: Int, val state: LocalState)

/** Row access only. Rules live in [ListStore]. */
@Dao
interface ListDao {
    @Query("SELECT * FROM lists WHERE listId = :listId")
    fun list(listId: String): ListRow?

    @Query("SELECT * FROM categories WHERE listId = :listId")
    fun categories(listId: String): List<CategoryRow>

    @Query("SELECT * FROM items WHERE listId = :listId")
    fun items(listId: String): List<ItemRow>

    @Query("SELECT * FROM tallies WHERE listId = :listId")
    fun tallies(listId: String): List<TallyRow>

    @Query("SELECT * FROM counts WHERE listId = :listId")
    fun counts(listId: String): List<CountRow>

    @Query("SELECT * FROM deleted_items WHERE listId = :listId")
    fun deleted(listId: String): List<DeletedRow>

    @Query("SELECT * FROM adds WHERE listId = :listId")
    fun adds(listId: String): List<AddRow>

    @Query("SELECT * FROM invitations WHERE listId = :listId")
    fun invitations(listId: String): List<InvitationRow>

    @Query("SELECT * FROM relays WHERE listId = :listId")
    fun relays(listId: String): List<RelayRow>

    @Query("SELECT listId FROM lists ORDER BY listId")
    fun allIds(): List<String>

    @Query("SELECT * FROM local_lists WHERE listId = :listId")
    fun local(listId: String): LocalList?

    @Query("SELECT * FROM local_lists")
    fun allLocal(): List<LocalList>

    @Query(
        """
        SELECT l.listId AS id, l.name AS name, lc.state AS state,
            (SELECT COUNT(*) FROM items i WHERE i.listId = l.listId AND i.toBuy = 1) AS toBuy
        FROM lists l INNER JOIN local_lists lc ON lc.listId = l.listId
        """,
    )
    fun overview(): Flow<List<ListOverview>>

    @Query("DELETE FROM lists WHERE listId = :listId")
    fun deleteList(listId: String)

    @Upsert
    fun upsertList(row: ListRow)

    @Upsert
    fun upsertLocal(row: LocalList)

    @Upsert
    fun upsertCategories(rows: List<CategoryRow>)

    @Upsert
    fun upsertItems(rows: List<ItemRow>)

    @Upsert
    fun upsertTallies(rows: List<TallyRow>)

    @Upsert
    fun upsertCounts(rows: List<CountRow>)

    @Upsert
    fun upsertDeleted(rows: List<DeletedRow>)

    @Upsert
    fun upsertAdds(rows: List<AddRow>)

    @Upsert
    fun upsertInvitations(rows: List<InvitationRow>)

    @Upsert
    fun upsertRelays(rows: List<RelayRow>)

    @Delete
    fun deleteCategories(rows: List<CategoryRow>)

    @Delete
    fun deleteItems(rows: List<ItemRow>)

    @Delete
    fun deleteTallies(rows: List<TallyRow>)

    @Delete
    fun deleteCounts(rows: List<CountRow>)

    @Delete
    fun deleteDeleted(rows: List<DeletedRow>)

    @Delete
    fun deleteAdds(rows: List<AddRow>)

    @Delete
    fun deleteInvitations(rows: List<InvitationRow>)

    @Delete
    fun deleteRelays(rows: List<RelayRow>)
}
