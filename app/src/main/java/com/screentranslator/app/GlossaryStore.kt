package com.screentranslator.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** Local glossary. Entries can be scoped to a language pair and app package. */
object GlossaryStore {
    data class Entry(
        val source: String,
        val target: String,
        val sourceLanguage: String = "*",
        val targetLanguage: String = "*",
        val appPackage: String = "*"
    )

    private const val PREFS = "lingua_glossary"
    private const val KEY = "entries_v2"

    fun all(context: Context): List<Entry> = runCatching {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY, null)
            ?: prefs.getString("entries_v1", "[]")
            ?: "[]"
        val array = JSONArray(raw)
        buildList {
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                val source = item.optString("source").trim()
                val target = item.optString("target").trim()
                if (source.isNotEmpty() && target.isNotEmpty()) add(
                    Entry(
                        source,
                        target,
                        item.optString("sourceLanguage", "*"),
                        item.optString("targetLanguage", "*"),
                        item.optString("appPackage", "*")
                    )
                )
            }
        }
    }.getOrDefault(emptyList())

    fun put(context: Context, source: String, target: String): Boolean =
        put(context, source, target, "*", "*", "*")

    fun put(
        context: Context,
        source: String,
        target: String,
        sourceLanguage: String,
        targetLanguage: String,
        appPackage: String = "*"
    ): Boolean {
        val cleanSource = source.trim().take(200)
        val cleanTarget = target.trim().take(200)
        if (cleanSource.isEmpty() || cleanTarget.isEmpty()) return false
        val entries = all(context).filterNot {
            it.source.equals(cleanSource, true) && it.sourceLanguage == sourceLanguage &&
                it.targetLanguage == targetLanguage && it.appPackage == appPackage
        }.toMutableList()
        entries.add(0, Entry(cleanSource, cleanTarget, sourceLanguage, targetLanguage, appPackage))
        save(context, entries.take(500))
        return true
    }

    fun remove(context: Context, source: String) = save(context, all(context).filterNot { it.source == source })

    fun matching(context: Context, sourceLanguage: String, targetLanguage: String, appPackage: String = "*"): List<Entry> =
        all(context).filter {
            (it.sourceLanguage == "*" || it.sourceLanguage.equals(sourceLanguage, true)) &&
                (it.targetLanguage == "*" || it.targetLanguage.equals(targetLanguage, true)) &&
                (it.appPackage == "*" || it.appPackage == appPackage)
        }.sortedWith(
            compareByDescending<Entry> { (if (it.sourceLanguage == sourceLanguage) 1 else 0) + (if (it.targetLanguage == targetLanguage) 1 else 0) }
                .thenByDescending { it.source.length }
        )

    fun exactOverride(context: Context, text: String): String? =
        GlossaryMatcher.exactMatch(all(context).map { it.source to it.target }, text)

    fun migrateLegacy(context: Context) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.contains(KEY)) return
        val old = prefs.getString("entries_v1", "[]") ?: "[]"
        val array = runCatching { JSONArray(old) }.getOrNull() ?: JSONArray()
        val migrated = JSONArray()
        for (i in 0 until array.length()) {
            val item = array.optJSONObject(i) ?: continue
            migrated.put(JSONObject().put("source", item.optString("source"))
                .put("target", item.optString("target"))
                .put("sourceLanguage", "*").put("targetLanguage", "*").put("appPackage", "*"))
        }
        prefs.edit().putString(KEY, migrated.toString()).apply()
    }

    private fun save(context: Context, entries: List<Entry>) {
        val array = JSONArray()
        entries.forEach { entry ->
            array.put(JSONObject().put("source", entry.source).put("target", entry.target)
                .put("sourceLanguage", entry.sourceLanguage).put("targetLanguage", entry.targetLanguage)
                .put("appPackage", entry.appPackage))
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, array.toString()).apply()
    }
}
