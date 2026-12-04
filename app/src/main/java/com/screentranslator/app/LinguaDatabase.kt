package com.screentranslator.app

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

@Entity(
    tableName = "translation_history",
    indices = [Index(value = ["sourceText", "translatedText", "sourceLanguage", "targetLanguage"], unique = true)]
)
data class TranslationHistoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val sourceText: String,
    val translatedText: String,
    val sourceLanguage: String,
    val targetLanguage: String,
    val createdAt: Long,
    val origin: String = "screen",
    val isFavorite: Boolean = false
)

@Entity(
    tableName = "glossary_entries",
    indices = [Index(value = ["sourceText", "sourceLanguage", "targetLanguage"], unique = true)]
)
data class GlossaryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val sourceText: String,
    val targetText: String,
    val sourceLanguage: String = "*",
    val targetLanguage: String = "*",
    val appPackage: String = "*",
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "app_profiles", indices = [Index(value = ["packageName"], unique = true)])
data class AppProfileEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val packageName: String,
    val sourceLanguage: String,
    val targetLanguage: String,
    val translationMode: String = "smart",
    val overlayEnabled: Boolean = true,
    val engineMode: String = "auto",
    val onlineProvider: String = "libretranslate",
    val onlineEndpoint: String = "",
    val allowOnline: Boolean = false,
    val autoDetectSource: Boolean = false,
    val overlayTextScale: Float = 1f,
    val overlayOpacity: Float = 0.92f,
    val bubbleSizeDp: Float = 58f,
    val intervalMs: Long = 1500L,
    val updatedAt: Long = System.currentTimeMillis()
)

@Dao
interface TranslationHistoryDao {
    @Query("SELECT * FROM translation_history ORDER BY createdAt DESC LIMIT 500")
    fun observeAll(): Flow<List<TranslationHistoryEntity>>

    @Query("SELECT * FROM translation_history WHERE sourceText = :source AND translatedText = :translated AND sourceLanguage = :sourceLanguage AND targetLanguage = :targetLanguage LIMIT 1")
    suspend fun find(source: String, translated: String, sourceLanguage: String, targetLanguage: String): TranslationHistoryEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entry: TranslationHistoryEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAll(entries: List<TranslationHistoryEntity>)

    @Query("DELETE FROM translation_history WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("DELETE FROM translation_history WHERE sourceText = :source AND translatedText = :translated")
    suspend fun deleteMatching(source: String, translated: String)

    @Query("UPDATE translation_history SET isFavorite = :favorite WHERE sourceText = :source AND translatedText = :translated")
    suspend fun setFavorite(source: String, translated: String, favorite: Boolean)

    @Query("DELETE FROM translation_history")
    suspend fun clear()

    @Query("DELETE FROM translation_history WHERE id NOT IN (SELECT id FROM translation_history ORDER BY createdAt DESC, id DESC LIMIT :keep)")
    suspend fun trim(keep: Int = 500)
}

@Dao
interface GlossaryDao {
    @Query("SELECT * FROM glossary_entries ORDER BY updatedAt DESC")
    fun observeAll(): Flow<List<GlossaryEntity>>

    @Query("SELECT * FROM glossary_entries WHERE (sourceLanguage = :sourceLanguage OR sourceLanguage = '*') AND (targetLanguage = :targetLanguage OR targetLanguage = '*') AND (appPackage = :appPackage OR appPackage = '*') ORDER BY (sourceLanguage = :sourceLanguage) DESC, (targetLanguage = :targetLanguage) DESC, LENGTH(sourceText) DESC")
    suspend fun matching(sourceLanguage: String, targetLanguage: String, appPackage: String): List<GlossaryEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entry: GlossaryEntity)

    @Query("DELETE FROM glossary_entries WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("DELETE FROM glossary_entries WHERE sourceText = :sourceText")
    suspend fun deleteBySource(sourceText: String)
}

@Dao
interface AppProfileDao {
    @Query("SELECT * FROM app_profiles ORDER BY packageName")
    fun observeAll(): Flow<List<AppProfileEntity>>

    @Query("SELECT * FROM app_profiles WHERE packageName = :packageName LIMIT 1")
    suspend fun find(packageName: String): AppProfileEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(profile: AppProfileEntity)

    @Query("DELETE FROM app_profiles WHERE packageName = :packageName")
    suspend fun delete(packageName: String)
}

@Database(
    entities = [TranslationHistoryEntity::class, GlossaryEntity::class, AppProfileEntity::class],
    version = 2,
    exportSchema = false
)
abstract class LinguaDatabase : RoomDatabase() {
    abstract fun historyDao(): TranslationHistoryDao
    abstract fun glossaryDao(): GlossaryDao
    abstract fun appProfileDao(): AppProfileDao

    companion object {
        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE app_profiles ADD COLUMN engineMode TEXT NOT NULL DEFAULT 'auto'")
                db.execSQL("ALTER TABLE app_profiles ADD COLUMN onlineProvider TEXT NOT NULL DEFAULT 'libretranslate'")
                db.execSQL("ALTER TABLE app_profiles ADD COLUMN onlineEndpoint TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE app_profiles ADD COLUMN allowOnline INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE app_profiles ADD COLUMN autoDetectSource INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE app_profiles ADD COLUMN overlayTextScale REAL NOT NULL DEFAULT 1.0")
                db.execSQL("ALTER TABLE app_profiles ADD COLUMN overlayOpacity REAL NOT NULL DEFAULT 0.92")
                db.execSQL("ALTER TABLE app_profiles ADD COLUMN bubbleSizeDp REAL NOT NULL DEFAULT 58.0")
                db.execSQL("ALTER TABLE app_profiles ADD COLUMN intervalMs INTEGER NOT NULL DEFAULT 1500")
            }
        }
        @Volatile private var instance: LinguaDatabase? = null
        fun get(context: Context): LinguaDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(
                context.applicationContext,
                LinguaDatabase::class.java,
                "lingua-premium.db"
            ).addMigrations(MIGRATION_1_2).build().also { instance = it }
        }
    }
}

class HistoryRepository(private val dao: TranslationHistoryDao) {
    fun observe() = dao.observeAll()

    suspend fun add(
        source: String,
        translated: String,
        sourceLanguage: String,
        targetLanguage: String,
        origin: String = "screen",
        createdAt: Long = System.currentTimeMillis()
    ) {
        if (source.isBlank() || translated.isBlank()) return
        val cleanSource = source.take(20_000)
        val cleanTranslation = translated.take(20_000)
        val previous = dao.find(cleanSource, cleanTranslation, sourceLanguage, targetLanguage)
        dao.upsert(
            TranslationHistoryEntity(
                sourceText = cleanSource,
                translatedText = cleanTranslation,
                sourceLanguage = sourceLanguage,
                targetLanguage = targetLanguage,
                createdAt = createdAt,
                origin = origin,
                isFavorite = previous?.isFavorite ?: false
            )
        )
        dao.trim(500)
    }

    suspend fun delete(source: String, translated: String) = dao.deleteMatching(source, translated)
    suspend fun setFavorite(source: String, translated: String, favorite: Boolean) = dao.setFavorite(source, translated, favorite)
    suspend fun clear() = dao.clear()

    suspend fun migrateLegacy(records: List<String>, favorites: Set<String> = emptySet()) {
        val migrated = records.mapNotNull { record ->
            val fields = record.split('\u001f')
            if (fields.size < 3) return@mapNotNull null
            TranslationHistoryEntity(
                sourceText = fields[0],
                translatedText = fields[1],
                createdAt = fields[2].toLongOrNull() ?: System.currentTimeMillis(),
                sourceLanguage = fields.getOrNull(3) ?: "en",
                targetLanguage = fields.getOrNull(4) ?: "fa",
                origin = "legacy",
                isFavorite = record in favorites
            )
        }
        if (migrated.isNotEmpty()) dao.insertAll(migrated)
        favorites.forEach { record ->
            val fields = record.split('\u001f')
            if (fields.size >= 2) dao.setFavorite(fields[0], fields[1], true)
        }
        dao.trim(500)
    }
}
