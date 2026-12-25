package fr.jarvis.commun

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognitionService
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer

/**
 * Micro et transcription en français par le service du système. Plusieurs services peuvent être installés (Google,
 * Samsung), et certains refusent les autres applis : on essaie Google, puis celui par défaut, et on retient le bon.
 * sansService : aucun ne marche (montre : écran de dictée du système à la place).
 */
class Ecoute(private val ctx: Context, private val sansService: (() -> Unit)? = null) : Oreille {
    companion object {
        /** Demande de transcription, aussi utilisée pour l'écran de dictée du système. */
        fun intention(): Intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "fr-FR")
            .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)

        fun autorisee(ctx: Context) = ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
    }

    private val ui = Handler(Looper.getMainLooper())
    private val prefs = ctx.getSharedPreferences("ecoute", Context.MODE_PRIVATE)
    private var micro: SpeechRecognizer? = null
    private var session = 0

    /** Services à essayer, le dernier qui a marché en tête ; null : celui par défaut du système. */
    private fun services(): List<ComponentName?> {
        val tous = ctx.packageManager.queryIntentServices(Intent(RecognitionService.SERVICE_INTERFACE), 0)
            .map { ComponentName(it.serviceInfo.packageName, it.serviceInfo.name) }
        val google = tous.filter { it.packageName.startsWith("com.google.") }
        val liste: List<ComponentName?> = google + null + (tous - google.toSet())
        val bon = prefs.getString("service", null)
        return liste.sortedBy { if ((it?.flattenToString() ?: "") == bon) 0 else 1 }
    }

    override fun ecouter(retour: Oreille.Retour) {
        arreter()
        if (!autorisee(ctx)) return retour.erreur("Jarvis n'a pas le droit d'utiliser le micro.")
        essayer(services(), 0, 0, ++session, retour)
    }

    private fun essayer(services: List<ComponentName?>, i: Int, reprises: Int, s: Int, retour: Oreille.Retour) {
        if (s != session) return
        if (i >= services.size) {
            prefs.edit().remove("service").apply()
            sansService?.invoke() ?: retour.erreur("Aucun service de reconnaissance vocale en français sur cet appareil.")
            return
        }
        micro?.destroy()
        val service = services[i]
        val m = runCatching { SpeechRecognizer.createSpeechRecognizer(ctx, service) }.getOrNull()
            ?: return essayer(services, i + 1, 0, s, retour)
        micro = m
        var pret = false
        var fini = false
        var dernier = ""
        fun terminer(action: () -> Unit) {
            if (fini || s != session) return
            fini = true
            action()
        }
        m.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                pret = true
            }
            override fun onBeginningOfSpeech() = Unit
            override fun onRmsChanged(rms: Float) = Unit
            override fun onBufferReceived(b: ByteArray?) = Unit
            override fun onEndOfSpeech() = Unit
            override fun onEvent(type: Int, params: Bundle?) = Unit

            override fun onPartialResults(r: Bundle?) {
                texte(r)?.let { if (!fini && s == session) { dernier = it; retour.partiel(it) } }
            }

            override fun onResults(r: Bundle?) = terminer {
                prefs.edit().putString("service", service?.flattenToString() ?: "").apply()
                val t = texte(r) ?: dernier
                if (t.isBlank()) retour.rien() else retour.entendu(t)
            }

            override fun onError(e: Int) = terminer {
                when (e) {
                    SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> retour.rien()
                    SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT, SpeechRecognizer.ERROR_SERVER ->
                        retour.erreur("La transcription a besoin d'Internet : vérifie la connexion.")
                    SpeechRecognizer.ERROR_AUDIO -> retour.erreur("Le micro est déjà utilisé par une autre appli.")
                    SpeechRecognizer.ERROR_RECOGNIZER_BUSY ->
                        if (reprises < 3) ui.postDelayed({ essayer(services, i, reprises + 1, s, retour) }, 350)
                        else essayer(services, i + 1, 0, s, retour)
                    // Refusé avant même d'écouter : ce service ne veut pas de nous (ou pas de français), au suivant.
                    else -> if (!pret || e >= 12) essayer(services, i + 1, 0, s, retour) else retour.erreur("Le micro s'est arrêté. Réessaie.")
                }
            }
        })
        runCatching { m.startListening(intention()) }.onFailure { terminer { essayer(services, i + 1, 0, s, retour) } }
    }

    private fun texte(r: Bundle?): String? =
        r?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim()?.takeIf { it.isNotEmpty() }

    override fun arreter() {
        session++
        micro?.destroy()
        micro = null
    }
}
