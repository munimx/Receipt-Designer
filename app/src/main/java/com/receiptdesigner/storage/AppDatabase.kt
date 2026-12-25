package com.receiptdesigner.storage

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

// JSON is kept as UTF-8 blobs and read in pieces: Android cannot return a row above 2 MB, and a
// template with a few images is larger than that.
internal const val HISTORY_LIMIT = 50
internal const val CHUNK_BYTES = 1_000_000

@Entity(tableName = "templates")
class TemplateRow(@PrimaryKey val id: String, val name: String, val updatedAt: Long, val json: ByteArray)

@Entity(tableName = "drafts")
class DraftRow(@PrimaryKey val templateId: String, val json: ByteArray)

@Entity(tableName = "history")
class HistoryRow(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val templateName: String,
    val receiptNo: String,
    val sentAt: Long,
    val template: ByteArray,
    val data: ByteArray,
)

/** Always a single row; missing until something is first written. */
@Entity(tableName = "settings")
data class SettingsRow(
    @PrimaryKey val id: Int = 0,
    @Embedded(prefix = "printer_") val printer: PrinterSettings = PrinterSettings(),
    val nextReceiptNo: Long = 1,
    /** The [STARTERS_VERSION] this phone has; 0 before the first start. */
    val startersSeeded: Int = 0,
)

@Dao
interface AppDao {
    @Query("SELECT id, name, updatedAt FROM templates ORDER BY updatedAt DESC, name")
    fun templates(): Flow<List<TemplateSummary>>

    @Query("SELECT substr(json, :start, $CHUNK_BYTES) FROM templates WHERE id = :id")
    suspend fun templateChunk(id: String, start: Int): ByteArray?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putTemplate(row: TemplateRow)

    @Query("DELETE FROM templates WHERE id = :id")
    suspend fun deleteTemplate(id: String)

    @Query("SELECT substr(json, :start, $CHUNK_BYTES) FROM drafts WHERE templateId = :id")
    suspend fun draftChunk(id: String, start: Int): ByteArray?

    /** Does nothing for a missing template, so a late autosave cannot leave a draft behind. */
    @Query("INSERT OR REPLACE INTO drafts (templateId, json) SELECT id, :json FROM templates WHERE id = :id")
    suspend fun putDraft(id: String, json: ByteArray)

    @Query("DELETE FROM drafts WHERE templateId = :id")
    suspend fun deleteDraft(id: String)

    // By id, not sentAt: the phone's clock may be set back.
    @Query("SELECT id, templateName, receiptNo, sentAt FROM history ORDER BY id DESC LIMIT $HISTORY_LIMIT")
    fun history(): Flow<List<HistoryEntry>>

    @Query("SELECT substr(template, :start, $CHUNK_BYTES) FROM history WHERE id = :id")
    suspend fun historyTemplateChunk(id: Long, start: Int): ByteArray?

    @Query("SELECT substr(data, :start, $CHUNK_BYTES) FROM history WHERE id = :id")
    suspend fun historyDataChunk(id: Long, start: Int): ByteArray?

    @Insert
    suspend fun addHistory(row: HistoryRow)

    @Query("DELETE FROM history WHERE id NOT IN (SELECT id FROM history ORDER BY id DESC LIMIT $HISTORY_LIMIT)")
    suspend fun pruneHistory()

    @Query("SELECT * FROM settings")
    fun settings(): Flow<SettingsRow?>

    @Query("SELECT * FROM settings")
    suspend fun currentSettings(): SettingsRow?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putSettings(row: SettingsRow)
}

/**
 * endFeed held the dots fed after a receipt and now holds [PrinterSettings.tearGapMm]. A length somebody chose
 * stays as it was; the old default of 96 was too short to tear at, so it becomes the new default.
 */
private val GAP_IN_MM = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) = db.execSQL(
        "UPDATE settings SET printer_endFeed = MIN(50, CASE WHEN printer_autoCut THEN printer_endFeed / 8 " +
            "WHEN printer_endFeed = 96 THEN 15 ELSE (printer_endFeed + 8) / 16 END)",
    )
}

@Database(
    entities = [TemplateRow::class, DraftRow::class, HistoryRow::class, SettingsRow::class],
    version = 2,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun dao(): AppDao

    companion object {
        /** Open once per process. */
        fun open(context: Context): AppDatabase =
            Room.databaseBuilder(context.applicationContext, AppDatabase::class.java, "receipts.db")
                .addMigrations(GAP_IN_MM).build()
    }
}
