package com.zalom3ui.app.ui

import com.google.android.gms.tasks.Task
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.common.model.RemoteModelManager
import com.google.mlkit.nl.languageid.LanguageIdentification
import com.google.mlkit.nl.languageid.LanguageIdentificationOptions
import com.google.mlkit.nl.translate.TranslateRemoteModel
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine

/**
 * What the translation feature needs from a translator. Everything runs on the phone; the only network use is
 * fetching language models. Calls throw when the engine cannot work (for example the libraries fail on a phone
 * without Google Play services), and callers treat that as "translation is unavailable".
 */
interface TranslationEngine {
    /** The language tag of [text] as identified on the phone, or null when it cannot tell. */
    suspend fun detect(text: String): String?

    /** Language tags of the models on the phone. */
    suspend fun downloadedModels(): Set<String>

    /** Downloads one language model; with [wifiOnly] the download waits for Wi-Fi. */
    suspend fun download(tag: String, wifiOnly: Boolean)

    /** Downloads every model a translation from [from] to [to] needs (includes English when it is the go-between). */
    suspend fun downloadFor(from: String, to: String, wifiOnly: Boolean)

    suspend fun delete(tag: String)

    suspend fun translate(text: String, from: String, to: String): String
}

/** Google ML Kit on-device translation and language identification. */
class MlKitEngine : TranslationEngine {
    private val identifier by lazy {
        LanguageIdentification.getClient(
            // A higher bar than the default 0.5: a wrong guess would translate text that was already readable.
            LanguageIdentificationOptions.Builder().setConfidenceThreshold(0.6f).build(),
        )
    }
    private val models get() = RemoteModelManager.getInstance()

    // A translator holds its models in memory, so keep the last few pairs and close the rest.
    private val translators = LinkedHashMap<String, Translator>(4, 0.75f, true)

    private fun conditions(wifiOnly: Boolean) =
        DownloadConditions.Builder().apply { if (wifiOnly) requireWifi() }.build()

    @Synchronized
    private fun translator(from: String, to: String): Translator {
        val key = "$from>$to"
        translators[key]?.let { return it }
        val t = Translation.getClient(
            TranslatorOptions.Builder().setSourceLanguage(from).setTargetLanguage(to).build(),
        )
        translators[key] = t
        if (translators.size > 3) {
            val eldest = translators.entries.iterator().next()
            eldest.value.close()
            translators.remove(eldest.key)
        }
        return t
    }

    override suspend fun detect(text: String): String? =
        identifier.identifyLanguage(text).await().takeIf { it != "und" }

    override suspend fun downloadedModels(): Set<String> =
        models.getDownloadedModels(TranslateRemoteModel::class.java).await().map { it.language }.toSet()

    override suspend fun download(tag: String, wifiOnly: Boolean) {
        models.download(TranslateRemoteModel.Builder(tag).build(), conditions(wifiOnly)).await()
    }

    override suspend fun downloadFor(from: String, to: String, wifiOnly: Boolean) {
        translator(from, to).downloadModelIfNeeded(conditions(wifiOnly)).await()
    }

    override suspend fun delete(tag: String) {
        models.deleteDownloadedModel(TranslateRemoteModel.Builder(tag).build()).await()
        // Open translators may still hold the model; drop them so a later translate re-checks.
        synchronized(this) {
            translators.values.forEach { it.close() }
            translators.clear()
        }
    }

    override suspend fun translate(text: String, from: String, to: String): String =
        translator(from, to).translate(text).await()
}

/** Waits for a Play-services-style Task without pulling in the kotlinx-coroutines-play-services library. */
private suspend fun <T> Task<T>.await(): T = suspendCancellableCoroutine { cont ->
    addOnSuccessListener { cont.resume(it) }
    addOnFailureListener { cont.resumeWithException(it) }
    addOnCanceledListener { cont.cancel() }
}
