package io.github.manihq.expenseagent.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface ExpenseDao {
    @Query("SELECT * FROM expenses ORDER BY epochDay DESC, id DESC")
    fun observeAll(): Flow<List<ExpenseEntity>>

    /** Returns -1 when an expense with the same sourceId already exists. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(entity: ExpenseEntity): Long

    @Query("SELECT * FROM expenses WHERE sourceId = :sourceId LIMIT 1")
    suspend fun findBySource(sourceId: String): ExpenseEntity?

    @Query("SELECT * FROM expenses WHERE id = :id")
    suspend fun findById(id: Long): ExpenseEntity?

    @Query("SELECT * FROM expenses ORDER BY id DESC LIMIT 1")
    suspend fun latest(): ExpenseEntity?

    @Query("DELETE FROM expenses WHERE id = :id")
    suspend fun delete(id: Long)

    /** Edits the user-visible fields only; `sourceId` and `createdAt` stay as they were. Returns rows changed. */
    @Query(
        "UPDATE expenses SET amountMinor = :amountMinor, currency = :currency, category = :category, " +
            "note = :note, epochDay = :epochDay WHERE id = :id",
    )
    suspend fun update(id: Long, amountMinor: Long, currency: String, category: String, note: String, epochDay: Long): Int

    @Query(
        "SELECT COALESCE(SUM(amountMinor), 0) FROM expenses " +
            "WHERE category = :category AND currency = :currency AND epochDay BETWEEN :fromDay AND :toDay",
    )
    suspend fun sum(category: String, currency: String, fromDay: Long, toDay: Long): Long

    @Query("SELECT * FROM expenses WHERE epochDay BETWEEN :fromDay AND :toDay ORDER BY epochDay, id")
    suspend fun between(fromDay: Long, toDay: Long): List<ExpenseEntity>
}

@Dao
interface BudgetDao {
    @Query("SELECT * FROM budgets ORDER BY category")
    fun observeAll(): Flow<List<BudgetEntity>>

    @Query("SELECT * FROM budgets WHERE category = :category")
    suspend fun find(category: String): BudgetEntity?

    @Upsert
    suspend fun upsert(entity: BudgetEntity)
}

@Dao
interface MessageDao {
    @Query("SELECT * FROM messages ORDER BY createdAt, id")
    fun observeAll(): Flow<List<MessageEntity>>

    @Upsert
    suspend fun upsert(entity: MessageEntity)

    @Query("DELETE FROM messages")
    suspend fun clear()
}
