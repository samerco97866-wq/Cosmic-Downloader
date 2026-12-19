package com.example.data.local

import android.content.Context
import android.net.Uri
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import java.io.File

@Entity(tableName = "download_history")
data class DownloadHistoryEntity(
  @PrimaryKey(autoGenerate = true) val id: Long = 0L,
  val title: String,
  val sourceUrl: String,
  val platformKey: String,
  val platformName: String,
  val thumbnailUrl: String?,
  val fileUri: String,
  val displayPath: String,
  val mimeType: String,
  val isAudio: Boolean,
  val formatLabel: String,
  val segmentLabel: String?,
  val fileSizeBytes: Long,
  val verifiedMediaInfo: String? = null,
  val requestedQualityLabel: String? = null,
  val actualQualityLabel: String? = null,
  val groupId: String? = null,
  val groupTitle: String? = null,
  val createdAtMillis: Long = System.currentTimeMillis(),
)

@Entity(tableName = "download_tasks")
data class DownloadTaskEntity(
  @PrimaryKey val id: String,
  val sourceUrl: String,
  val title: String,
  val platformKey: String,
  val platformName: String,
  val thumbnailUrl: String?,
  val isAudio: Boolean,
  val formatLabel: String,
  val videoHeight: Int,
  val formatSelector: String?,
  val audioFormatName: String?,
  val preferredContainer: String = "mp4",
  val isDirectHttp: Boolean = false,
  val infoJsonPath: String? = null,
  val segmentEnabled: Boolean,
  val segmentStartSec: Double,
  val segmentEndSec: Double,
  val segmentAccurateCuts: Boolean,
  val segmentLabel: String?,
  val progressPercent: Float,
  val speedText: String,
  val etaSeconds: Long,
  val statusName: String,
  val queueOrder: Long = 0L,
  val enqueuedAtMillis: Long = System.currentTimeMillis(),
  val tapToFirstProgressMs: Long? = null,
  val savedUri: String?,
  val displayPath: String?,
  val mimeType: String?,
  val verifiedMediaInfo: String? = null,
  val errorKind: String?,
  val errorDetail: String?,
  val rawErrorDetails: String?,
  val workDirPath: String,
  val requestedQualityLabel: String? = null,
  val actualQualityLabel: String? = null,
  val groupId: String? = null,
  val groupTitle: String? = null,
  val createdAtMillis: Long = System.currentTimeMillis(),
  val updatedAtMillis: Long = System.currentTimeMillis(),
)

@Entity(tableName = "trash_items")
data class TrashEntity(
  @PrimaryKey(autoGenerate = true) val id: Long = 0L,
  val title: String,
  val description: String,
  val sourceUrl: String,
  val platformKey: String,
  val platformName: String,
  val thumbnailUrl: String?,
  val previousFileUri: String?,
  val previousDisplayPath: String?,
  val previousMimeType: String?,
  val previousFileSizeBytes: Long,
  val isAudio: Boolean,
  val formatLabel: String,
  val videoHeight: Int,
  val formatSelector: String?,
  val audioFormatName: String?,
  val preferredContainer: String = "mp4",
  val isDirectHttp: Boolean = false,
  val segmentEnabled: Boolean,
  val segmentStartSec: Double,
  val segmentEndSec: Double,
  val segmentAccurateCuts: Boolean,
  val segmentLabel: String?,
  val deletedPhoneFile: Boolean,
  val deletedAtMillis: Long = System.currentTimeMillis(),
)

@Dao
interface DownloadHistoryDao {
  @Query("SELECT * FROM download_history ORDER BY createdAtMillis DESC")
  fun observeAll(): Flow<List<DownloadHistoryEntity>>

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun insert(item: DownloadHistoryEntity): Long

  @Query("DELETE FROM download_history WHERE id = :id")
  suspend fun deleteById(id: Long)

  @Query("DELETE FROM download_history")
  suspend fun clearAll()
}

@Dao
interface DownloadTaskDao {
  @Query("SELECT * FROM download_tasks ORDER BY queueOrder ASC, createdAtMillis ASC")
  fun observeAll(): Flow<List<DownloadTaskEntity>>

  @Query("SELECT * FROM download_tasks ORDER BY queueOrder ASC, createdAtMillis ASC")
  suspend fun getAllOnce(): List<DownloadTaskEntity>

  @Query("SELECT * FROM download_tasks WHERE id = :id")
  suspend fun getById(id: String): DownloadTaskEntity?

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsert(task: DownloadTaskEntity)

  @Query("DELETE FROM download_tasks WHERE id = :id")
  suspend fun deleteById(id: String)
}

@Dao
interface TrashDao {
  @Query("SELECT * FROM trash_items ORDER BY deletedAtMillis DESC")
  fun observeAll(): Flow<List<TrashEntity>>

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun insert(item: TrashEntity): Long

  @Query("DELETE FROM trash_items WHERE id = :id")
  suspend fun deleteById(id: Long)

  @Query("DELETE FROM trash_items")
  suspend fun clearAll()
}

@Database(
  entities = [DownloadHistoryEntity::class, DownloadTaskEntity::class, TrashEntity::class],
  version = 5,
  exportSchema = false,
)
abstract class MiqassDatabase : RoomDatabase() {
  abstract fun downloadHistoryDao(): DownloadHistoryDao
  abstract fun downloadTaskDao(): DownloadTaskDao
  abstract fun trashDao(): TrashDao

  companion object {
    @Volatile private var instance: MiqassDatabase? = null

    private val MIGRATION_1_2 =
      object : Migration(1, 2) {
        override fun migrate(db: SupportSQLiteDatabase) {
          db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `download_tasks` (
              `id` TEXT NOT NULL,
              `sourceUrl` TEXT NOT NULL,
              `title` TEXT NOT NULL,
              `platformKey` TEXT NOT NULL,
              `platformName` TEXT NOT NULL,
              `thumbnailUrl` TEXT,
              `isAudio` INTEGER NOT NULL,
              `formatLabel` TEXT NOT NULL,
              `videoHeight` INTEGER NOT NULL,
              `formatSelector` TEXT,
              `audioFormatName` TEXT,
              `segmentEnabled` INTEGER NOT NULL,
              `segmentStartSec` REAL NOT NULL,
              `segmentEndSec` REAL NOT NULL,
              `segmentAccurateCuts` INTEGER NOT NULL,
              `segmentLabel` TEXT,
              `progressPercent` REAL NOT NULL,
              `speedText` TEXT NOT NULL,
              `etaSeconds` INTEGER NOT NULL,
              `statusName` TEXT NOT NULL,
              `savedUri` TEXT,
              `displayPath` TEXT,
              `mimeType` TEXT,
              `errorKind` TEXT,
              `errorDetail` TEXT,
              `rawErrorDetails` TEXT,
              `workDirPath` TEXT NOT NULL,
              `createdAtMillis` INTEGER NOT NULL,
              `updatedAtMillis` INTEGER NOT NULL,
              PRIMARY KEY(`id`)
            )
            """.trimIndent()
          )
          db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `trash_items` (
              `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
              `title` TEXT NOT NULL,
              `description` TEXT NOT NULL,
              `sourceUrl` TEXT NOT NULL,
              `platformKey` TEXT NOT NULL,
              `platformName` TEXT NOT NULL,
              `thumbnailUrl` TEXT,
              `previousFileUri` TEXT,
              `previousDisplayPath` TEXT,
              `previousMimeType` TEXT,
              `previousFileSizeBytes` INTEGER NOT NULL,
              `isAudio` INTEGER NOT NULL,
              `formatLabel` TEXT NOT NULL,
              `videoHeight` INTEGER NOT NULL,
              `formatSelector` TEXT,
              `audioFormatName` TEXT,
              `segmentEnabled` INTEGER NOT NULL,
              `segmentStartSec` REAL NOT NULL,
              `segmentEndSec` REAL NOT NULL,
              `segmentAccurateCuts` INTEGER NOT NULL,
              `segmentLabel` TEXT,
              `deletedPhoneFile` INTEGER NOT NULL,
              `deletedAtMillis` INTEGER NOT NULL
            )
            """.trimIndent()
          )
        }
      }

    private val MIGRATION_2_3 =
      object : Migration(2, 3) {
        override fun migrate(db: SupportSQLiteDatabase) {
          db.execSQL("ALTER TABLE `download_history` ADD COLUMN `verifiedMediaInfo` TEXT")
          db.execSQL("ALTER TABLE `download_tasks` ADD COLUMN `preferredContainer` TEXT NOT NULL DEFAULT 'mp4'")
          db.execSQL("ALTER TABLE `download_tasks` ADD COLUMN `isDirectHttp` INTEGER NOT NULL DEFAULT 0")
          db.execSQL("ALTER TABLE `download_tasks` ADD COLUMN `infoJsonPath` TEXT")
          db.execSQL("ALTER TABLE `download_tasks` ADD COLUMN `enqueuedAtMillis` INTEGER NOT NULL DEFAULT 0")
          db.execSQL("ALTER TABLE `download_tasks` ADD COLUMN `tapToFirstProgressMs` INTEGER")
          db.execSQL("ALTER TABLE `download_tasks` ADD COLUMN `verifiedMediaInfo` TEXT")
          db.execSQL("ALTER TABLE `trash_items` ADD COLUMN `preferredContainer` TEXT NOT NULL DEFAULT 'mp4'")
          db.execSQL("ALTER TABLE `trash_items` ADD COLUMN `isDirectHttp` INTEGER NOT NULL DEFAULT 0")
        }
      }

    val MIGRATION_3_4 =
      object : Migration(3, 4) {
        override fun migrate(db: SupportSQLiteDatabase) {
          db.execSQL("ALTER TABLE `download_tasks` ADD COLUMN `queueOrder` INTEGER NOT NULL DEFAULT 0")
        }
      }

    val MIGRATION_4_5 =
      object : Migration(4, 5) {
        override fun migrate(db: SupportSQLiteDatabase) {
          db.execSQL("ALTER TABLE `download_history` ADD COLUMN `requestedQualityLabel` TEXT")
          db.execSQL("ALTER TABLE `download_history` ADD COLUMN `actualQualityLabel` TEXT")
          db.execSQL("ALTER TABLE `download_history` ADD COLUMN `groupId` TEXT")
          db.execSQL("ALTER TABLE `download_history` ADD COLUMN `groupTitle` TEXT")
          db.execSQL("ALTER TABLE `download_tasks` ADD COLUMN `requestedQualityLabel` TEXT")
          db.execSQL("ALTER TABLE `download_tasks` ADD COLUMN `actualQualityLabel` TEXT")
          db.execSQL("ALTER TABLE `download_tasks` ADD COLUMN `groupId` TEXT")
          db.execSQL("ALTER TABLE `download_tasks` ADD COLUMN `groupTitle` TEXT")
        }
      }

    fun getInstance(context: Context): MiqassDatabase {
      return instance
        ?: synchronized(this) {
          instance
            ?: Room.databaseBuilder(
                context.applicationContext,
                MiqassDatabase::class.java,
                "miqass_history.db",
              )
              .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5)
              .build()
              .also { instance = it }
        }
    }
  }
}

class DownloadHistoryRepository(
  private val context: Context,
  private val dao: DownloadHistoryDao,
  private val trashDao: TrashDao,
) {
  val history: Flow<List<DownloadHistoryEntity>> = dao.observeAll()
  val trash: Flow<List<TrashEntity>> = trashDao.observeAll()

  suspend fun recordDownload(item: DownloadHistoryEntity) {
    dao.insert(item)
  }

  suspend fun moveHistoryItemToTrash(item: DownloadHistoryEntity, deletePhoneFile: Boolean) {
    if (deletePhoneFile) {
      deleteUriFromPhone(item.fileUri)
    }
    val desc =
      listOfNotNull(item.platformName, item.formatLabel, item.segmentLabel).joinToString(" • ")
    trashDao.insert(
      TrashEntity(
        title = item.title,
        description = desc,
        sourceUrl = item.sourceUrl,
        platformKey = item.platformKey,
        platformName = item.platformName,
        thumbnailUrl = item.thumbnailUrl,
        previousFileUri = if (deletePhoneFile) null else item.fileUri,
        previousDisplayPath = if (deletePhoneFile) null else item.displayPath,
        previousMimeType = item.mimeType,
        previousFileSizeBytes = item.fileSizeBytes,
        isAudio = item.isAudio,
        formatLabel = item.formatLabel,
        videoHeight = parseHeightFromLabel(item.formatLabel),
        formatSelector = null,
        audioFormatName = null,
        preferredContainer = "mp4",
        isDirectHttp = false,
        segmentEnabled = !item.segmentLabel.isNullOrBlank(),
        segmentStartSec = 0.0,
        segmentEndSec = 0.0,
        segmentAccurateCuts = false,
        segmentLabel = item.segmentLabel,
        deletedPhoneFile = deletePhoneFile,
      )
    )
    dao.deleteById(item.id)
  }

  suspend fun moveTaskToTrash(task: DownloadTaskEntity, deletePhoneFile: Boolean) {
    if (deletePhoneFile && !task.savedUri.isNullOrBlank()) {
      deleteUriFromPhone(task.savedUri)
    }
    val desc =
      listOfNotNull(task.platformName, task.formatLabel, task.segmentLabel).joinToString(" • ")
    trashDao.insert(
      TrashEntity(
        title = task.title,
        description = desc,
        sourceUrl = task.sourceUrl,
        platformKey = task.platformKey,
        platformName = task.platformName,
        thumbnailUrl = task.thumbnailUrl,
        previousFileUri = if (deletePhoneFile) null else task.savedUri,
        previousDisplayPath = if (deletePhoneFile) null else task.displayPath,
        previousMimeType = task.mimeType,
        previousFileSizeBytes = 0L,
        isAudio = task.isAudio,
        formatLabel = task.formatLabel,
        videoHeight = task.videoHeight,
        formatSelector = task.formatSelector,
        audioFormatName = task.audioFormatName,
        preferredContainer = task.preferredContainer,
        isDirectHttp = task.isDirectHttp,
        segmentEnabled = task.segmentEnabled,
        segmentStartSec = task.segmentStartSec,
        segmentEndSec = task.segmentEndSec,
        segmentAccurateCuts = task.segmentAccurateCuts,
        segmentLabel = task.segmentLabel,
        deletedPhoneFile = deletePhoneFile,
      )
    )
  }

  suspend fun restoreFromTrash(item: TrashEntity) {
    if (!item.previousFileUri.isNullOrBlank()) {
      dao.insert(
        DownloadHistoryEntity(
          title = item.title,
          sourceUrl = item.sourceUrl,
          platformKey = item.platformKey,
          platformName = item.platformName,
          thumbnailUrl = item.thumbnailUrl,
          fileUri = item.previousFileUri,
          displayPath = item.previousDisplayPath ?: "",
          mimeType = item.previousMimeType ?: if (item.isAudio) "audio/*" else "video/mp4",
          isAudio = item.isAudio,
          formatLabel = item.formatLabel,
          segmentLabel = item.segmentLabel,
          fileSizeBytes = item.previousFileSizeBytes,
          verifiedMediaInfo = null,
          createdAtMillis = System.currentTimeMillis(),
        )
      )
    }
    trashDao.deleteById(item.id)
  }

  suspend fun deleteTrashPermanently(id: Long) {
    trashDao.deleteById(id)
  }

  suspend fun emptyTrash() {
    trashDao.clearAll()
  }

  suspend fun clearHistory() {
    dao.clearAll()
  }

  private suspend fun deleteUriFromPhone(uriString: String) =
    withContext(Dispatchers.IO) {
      try {
        val uri = Uri.parse(uriString)
        if (uri.scheme == "file" && uri.path != null) {
          File(uri.path!!).delete()
        } else {
          context.contentResolver.delete(uri, null, null)
        }
      } catch (_: Exception) {}
    }

  private fun parseHeightFromLabel(label: String): Int {
    val digits = label.filter { it.isDigit() }
    return digits.toIntOrNull() ?: 720
  }
}
