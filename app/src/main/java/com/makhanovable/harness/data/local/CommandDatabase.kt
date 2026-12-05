package com.makhanovable.harness.data.local

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "commands")
data class CommandEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val text: String,
    val status: String,
    val result: String?,
    @ColumnInfo(name = "created_at") val createdAt: Long,
)

@Dao
interface CommandDao {
    @Query("SELECT * FROM commands ORDER BY created_at DESC LIMIT :limit")
    fun observeRecent(limit: Int): Flow<List<CommandEntity>>

    @Insert
    suspend fun insert(entity: CommandEntity): Long

    @Query("UPDATE commands SET status = :status, result = :result WHERE id = :id")
    suspend fun finish(id: Long, status: String, result: String)

    /** Commands left RUNNING by a killed process can never finish. */
    @Query("UPDATE commands SET status = 'FAILED', result = 'Прервано' WHERE status = 'RUNNING'")
    suspend fun failStale()

    @Query("DELETE FROM commands")
    suspend fun clear()
}

@Database(entities = [CommandEntity::class], version = 1, exportSchema = false)
abstract class AppDatabase : RoomDatabase() {
    abstract fun commandDao(): CommandDao
}
