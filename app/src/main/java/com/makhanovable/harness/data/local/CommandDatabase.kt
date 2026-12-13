package com.makhanovable.harness.data.local

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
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

/** A successful route; [key] is the normalised command, so repeating a command updates its row. */
@Entity(tableName = "routes")
data class RouteEntity(
    @PrimaryKey val key: String,
    val command: String,
    /** One step per line. */
    val steps: String,
    @ColumnInfo(name = "success_count") val successCount: Int,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
)

@Dao
interface RouteDao {
    @Query("SELECT * FROM routes ORDER BY updated_at DESC LIMIT :limit")
    suspend fun recent(limit: Int): List<RouteEntity>

    @Query("SELECT * FROM routes WHERE `key` = :key")
    suspend fun find(key: String): RouteEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: RouteEntity)

    @Query("DELETE FROM routes")
    suspend fun clear()
}

@Database(entities = [CommandEntity::class, RouteEntity::class], version = 2, exportSchema = false)
abstract class AppDatabase : RoomDatabase() {
    abstract fun commandDao(): CommandDao
    abstract fun routeDao(): RouteDao

    companion object {
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `routes` (`key` TEXT NOT NULL, `command` TEXT NOT NULL, " +
                        "`steps` TEXT NOT NULL, `success_count` INTEGER NOT NULL, `updated_at` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`key`))"
                )
            }
        }
    }
}
