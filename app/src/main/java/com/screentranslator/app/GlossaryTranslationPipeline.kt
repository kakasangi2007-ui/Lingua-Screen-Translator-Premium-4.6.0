package com.screentranslator.app

import android.content.Context
import com.google.mlkit.nl.translate.Translator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Translates non-glossary segments while keeping configured terms fully on-device. */
object GlossaryTranslationPipeline {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun translate(
        context: Context,
        text: String,
        source: String,
        target: String,
        mode: TranslationRoutingPolicy.Mode,
        endpoint: String,
        apiKey: String,
        offlineTranslator: Translator?,
        providerId: String,
        allowOnline: Boolean,
        appPackage: String = "*",
        requestGroup: String? = null,
        callback: (TranslationRouter.Result?, Throwable?) -> Unit
    ) {
        scope.launch {
            val roomEntries = runCatching {
                GlossaryRepository(LinguaDatabase.get(context).glossaryDao())
                    .matching(source, target, appPackage)
                    .map { it.sourceText to it.targetText }
            }.getOrDefault(emptyList())
            val preferenceEntries = GlossaryStore.matching(context, source, target, appPackage).map { it.source to it.target }
            val entries = (roomEntries + preferenceEntries).distinctBy { it.first.lowercase() to it.second }
            val segments = GlossaryMatcher.split(text, entries)
            withContext(Dispatchers.Main) {
                if (segments.size == 1 && segments.first().glossaryTarget == null) {
                    TranslationRouter.translate(context, text, source, target, mode, endpoint, apiKey,
                        offlineTranslator, providerId, allowOnline, requestGroup, callback)
                    return@withContext
                }
                val output = StringBuilder()
                var index = 0
                fun next() {
                    while (index < segments.size) {
                        val segment = segments[index++]
                        if (segment.glossaryTarget != null) output.append(segment.glossaryTarget)
                        else if (segment.text.isBlank()) output.append(segment.text)
                        else {
                            TranslationRouter.translate(context, segment.text, source, target, mode, endpoint, apiKey,
                                offlineTranslator, providerId, allowOnline, requestGroup) { result, error ->
                                if (result == null) callback(null, error)
                                else { output.append(result.text); next() }
                            }
                            return
                        }
                    }
                    callback(TranslationRouter.Result(output.toString(), "Glossary + translated segments"), null)
                }
                next()
            }
        }
    }
}
