package com.verbatim.recorder.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Upsert

/**
 * One row per recording. Metadata is stored as JSON in the row so the schema never needs
 * migrating when fields are added, while each change still writes only that one row
 * (the old single-file index rewrote everything on every edit).
 */
@Entity(tableName = "recordings")
data class RecordingRow(
    @PrimaryKey val id: String,
    val json: String,
    val createdAt: Long,
)

@Dao
interface RecordingDao {
    @Query("SELECT json FROM recordings ORDER BY createdAt")
    fun allJson(): List<String>

    @Query("SELECT COUNT(*) FROM recordings")
    fun count(): Int

    @Upsert
    fun upsert(rows: List<RecordingRow>)

    @Query("DELETE FROM recordings WHERE id = :id")
    fun delete(id: String)
}

@Database(entities = [RecordingRow::class], version = 1, exportSchema = false)
abstract class VerbatimDb : RoomDatabase() {
    abstract fun recordings(): RecordingDao

    companion object {
        fun open(context: Context): VerbatimDb =
            Room.databaseBuilder(context, VerbatimDb::class.java, "verbatim.db")
                // Only the one-time load at startup reads on the main thread; all writes are queued off it
                .allowMainThreadQueries()
                .build()
    }
}
