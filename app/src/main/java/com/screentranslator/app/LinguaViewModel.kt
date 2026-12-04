package com.screentranslator.app

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.launch

/** Activity-scoped orchestration layer; persistence details stay in repositories/DAOs. */
class LinguaViewModel(application: Application) : AndroidViewModel(application) {
    val database: LinguaDatabase = LinguaDatabase.get(application)
    val historyRepository = HistoryRepository(database.historyDao())
    val glossaryRepository = GlossaryRepository(database.glossaryDao())

    fun addHistory(source: String, translated: String, sourceLanguage: String, targetLanguage: String, origin: String) {
        viewModelScope.launch { historyRepository.add(source, translated, sourceLanguage, targetLanguage, origin) }
    }

    fun deleteHistory(source: String, translated: String) {
        viewModelScope.launch { historyRepository.delete(source, translated) }
    }

    fun setFavorite(source: String, translated: String, favorite: Boolean) {
        viewModelScope.launch { historyRepository.setFavorite(source, translated, favorite) }
    }

    fun clearHistory() {
        viewModelScope.launch { historyRepository.clear() }
    }

    fun saveGlossary(entry: GlossaryEntity) {
        viewModelScope.launch { glossaryRepository.put(entry) }
    }

    fun removeGlossary(source: String) {
        viewModelScope.launch { glossaryRepository.remove(source) }
    }

    fun saveProfile(profile: AppProfileEntity) {
        viewModelScope.launch { database.appProfileDao().upsert(profile) }
    }

    fun removeProfile(packageName: String) {
        viewModelScope.launch { database.appProfileDao().delete(packageName) }
    }
}
