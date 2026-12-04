package com.screentranslator.app

import kotlinx.coroutines.flow.Flow

class GlossaryRepository(private val dao: GlossaryDao) {
    fun observe(): Flow<List<GlossaryEntity>> = dao.observeAll()

    suspend fun put(entry: GlossaryEntity) = dao.upsert(entry.copy(updatedAt = System.currentTimeMillis()))

    suspend fun matching(sourceLanguage: String, targetLanguage: String, appPackage: String = "*"): List<GlossaryEntity> =
        dao.matching(sourceLanguage, targetLanguage, appPackage)

    suspend fun remove(sourceText: String) = dao.deleteBySource(sourceText)

    suspend fun migrateLegacy(entries: List<GlossaryStore.Entry>) {
        entries.forEach { entry ->
            dao.upsert(
                GlossaryEntity(
                    sourceText = entry.source,
                    targetText = entry.target,
                    sourceLanguage = entry.sourceLanguage,
                    targetLanguage = entry.targetLanguage,
                    appPackage = entry.appPackage
                )
            )
        }
    }
}
