package fr.jarvis.commun

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale

/**
 * Lecture des phrases à la suite, par la synthèse vocale du système (voix française). Son « média » : le système
 * l'envoie aux écouteurs Bluetooth connectés à cet appareil, sinon au haut-parleur. La musique se met en pause.
 * muette : appelé si aucune voix française n'est installée (la réponse reste affichée).
 */
class Voix(ctx: Context, usage: Int = AudioAttributes.USAGE_MEDIA, private val muette: () -> Unit = {}) : Bouche {
    private val app = ctx.applicationContext
    private val ui = Handler(Looper.getMainLooper())
    private val am = app.getSystemService(AudioManager::class.java)
    private val attributs = AudioAttributes.Builder()
        .setUsage(usage)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT).setAudioAttributes(attributs).build()

    private enum class Moteur { DEMARRE, PRET, ABSENT }

    private var moteur = Moteur.DEMARRE
    private var tts: TextToSpeech? = null
    private val moteursEssayes = mutableSetOf<String>()
    private var numero = 0
    private val debuts = HashMap<String, () -> Unit>()
    private val attente = ArrayDeque<String>() // identifiants pas encore lus
    private val aDire = ArrayList<Pair<String, String>>() // avant que le moteur soit prêt
    private var apres: (() -> Unit)? = null
    private var ferme = false

    init {
        demarrer(null)
    }

    private fun demarrer(nom: String?) {
        var t: TextToSpeech? = null
        t = TextToSpeech(app, { statut -> ui.post { initialise(t!!, statut) } }, nom)
        tts = t
    }

    private fun initialise(t: TextToSpeech, statut: Int) {
        if (ferme || t !== tts) return
        val francais = statut == TextToSpeech.SUCCESS && t.setLanguage(Locale.FRANCE) >= TextToSpeech.LANG_AVAILABLE
        if (!francais) {
            // Pas de français avec ce moteur (Samsung ou Google) : on essaie les autres.
            t.defaultEngine?.let { if (moteursEssayes.isEmpty()) moteursEssayes += it }
            val autre = runCatching { t.engines.map { it.name } }.getOrDefault(emptyList()).firstOrNull { it !in moteursEssayes }
            t.shutdown()
            if (autre != null) {
                moteursEssayes += autre
                return demarrer(autre)
            }
            moteur = Moteur.ABSENT
            aDire.clear()
            attente.clear()
            debuts.clear()
            muette()
            verifierFin()
            return
        }
        t.setAudioAttributes(attributs)
        t.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String) {
                ui.post { debuts.remove(id)?.invoke() }
            }
            override fun onDone(id: String) = lu(id)
            @Deprecated("API 21") override fun onError(id: String) = lu(id)
        })
        moteur = Moteur.PRET
        aDire.toList().also { aDire.clear() }.forEach { (id, p) -> parler(id, p) }
    }

    private fun lu(id: String) {
        ui.post {
            if (attente.remove(id)) verifierFin()
        }
    }

    override fun dire(phrase: String, auDebut: () -> Unit) {
        if (moteur == Moteur.ABSENT) return
        val id = "p${numero++}"
        attente += id
        debuts[id] = auDebut
        if (moteur == Moteur.PRET) parler(id, phrase) else aDire += id to phrase
    }

    private fun parler(id: String, phrase: String) {
        am.requestAudioFocus(focus)
        if (tts?.speak(phrase, TextToSpeech.QUEUE_ADD, Bundle(), id) != TextToSpeech.SUCCESS) lu(id)
    }

    override fun quandFini(apres: () -> Unit) {
        this.apres = apres
        verifierFin()
    }

    private fun verifierFin() {
        if (attente.isNotEmpty()) return
        val a = apres ?: return
        apres = null
        am.abandonAudioFocusRequest(focus)
        a()
    }

    override fun taire() {
        apres = null
        aDire.clear()
        attente.clear()
        debuts.clear()
        tts?.stop()
        am.abandonAudioFocusRequest(focus)
    }

    fun fermer() {
        ferme = true
        taire()
        tts?.shutdown()
        tts = null
    }
}

/** Écouteurs Bluetooth connectés à cet appareil (le téléphone peut aussi voir la montre : elle ne compte pas). */
fun ecouteursBluetooth(ctx: Context): Boolean =
    ctx.getSystemService(AudioManager::class.java).getDevices(AudioManager.GET_DEVICES_OUTPUTS).any {
        (it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP || it.type == AudioDeviceInfo.TYPE_BLE_HEADSET || it.type == AudioDeviceInfo.TYPE_HEARING_AID) &&
            !it.productName.contains("watch", ignoreCase = true)
    }

/** L'horloge du fil principal. */
object HorlogeAndroid : Horloge {
    private val ui = Handler(Looper.getMainLooper())
    override fun maintenant() = android.os.SystemClock.elapsedRealtime()
    override fun plusTard(ms: Long, action: () -> Unit): () -> Unit {
        val r = Runnable(action)
        ui.postDelayed(r, ms)
        return { ui.removeCallbacks(r) }
    }
}
