package fr.jarvis.telephone

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import com.google.android.gms.wearable.CapabilityClient
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.Wearable
import com.google.android.gms.wearable.WearableListenerService
import fr.jarvis.commun.Chemins
import fr.jarvis.commun.Demande
import fr.jarvis.commun.Evenement
import fr.jarvis.commun.Voix
import fr.jarvis.commun.ecouteursBluetooth
import org.json.JSONObject

/**
 * La montre parle à Jarvis par le téléphone. Android réveille ce service à chaque message de la montre, même
 * téléphone verrouillé en poche ; seule l'appli Jarvis de la montre (même signature) peut lui écrire.
 */
class MontreService : WearableListenerService() {
    override fun onMessageReceived(m: MessageEvent) {
        val o = runCatching { JSONObject(String(m.data)) }.getOrNull() ?: return
        val app = applicationContext
        when (m.path) {
            Chemins.DEMANDE -> runCatching { Demande.lire(o) }.getOrNull()?.let { Relais.demande(app, m.sourceNodeId, it) }
            Chemins.STOP -> Relais.stop(app, o.optString("id"))
            Chemins.MESURE -> Jarvis.mesure(app, "montre", o.optLong("ms"), if (o.optBoolean("telephone")) "telephone" else "montre")
        }
    }
}

/** Transmet la phrase de la montre à Jarvis et lui renvoie la réponse ; la lit si les écouteurs sont sur le téléphone. */
object Relais {
    private const val EVEIL_MAX_MS = 4 * 60_000L
    private val ui = Handler(Looper.getMainLooper())
    private var voix: Voix? = null
    private var enCours: Tour? = null

    private class Tour(val id: String, val noeud: String, val lire: Boolean, val eveil: PowerManager.WakeLock) {
        var n = 0
        var parle = false
        var echange: Echange? = null
    }

    fun demande(ctx: Context, noeud: String, d: Demande) {
        // Le téléphone reste éveillé le temps de la réponse, et le service permanent garde l'appli en vie.
        val eveil = ctx.getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "jarvis:montre")
        eveil.setReferenceCounted(false)
        eveil.acquire(EVEIL_MAX_MS)
        runCatching { ListenerService.demarrer(ctx) }
        ui.post {
            terminer()
            val t = Tour(d.id, noeud, !d.ecouteursMontre && ecouteursBluetooth(ctx), eveil)
            enCours = t
            envoyer(ctx, t, Evenement.Recu(luParTelephone = t.lire))
            t.echange = Echange(ctx, d) { e -> if (enCours === t) recevoir(ctx, t, e) }.lancer()
        }
    }

    private fun recevoir(ctx: Context, t: Tour, e: Evenement) {
        if (e is Evenement.Recu) return // déjà dit à la montre, avec qui lit la réponse
        envoyer(ctx, t, e)
        val texte = (e as? Evenement.Phrase)?.texte ?: (e as? Evenement.Erreur)?.texte
        if (t.lire && texte != null) {
            val v = voix ?: Voix(ctx).also { voix = it }
            v.dire(texte) {
                if (enCours === t && !t.parle) {
                    t.parle = true
                    envoyer(ctx, t, Evenement.Lecture(finie = false))
                }
            }
        }
        if (e == Evenement.Fin) {
            if (!t.lire) return terminer()
            val fini = {
                if (enCours === t) {
                    envoyer(ctx, t, Evenement.Lecture(finie = true))
                    terminer()
                }
            }
            voix?.quandFini(fini) ?: fini()
        }
    }

    fun stop(ctx: Context, id: String) {
        ui.post { if (enCours?.id == id) terminer() }
    }

    private fun terminer() {
        val t = enCours ?: return
        enCours = null
        t.echange?.annuler()
        voix?.taire()
        if (t.eveil.isHeld) t.eveil.release()
    }

    private fun envoyer(ctx: Context, t: Tour, e: Evenement) {
        val o = e.json().put("id", t.id).put("n", t.n++)
        Wearable.getMessageClient(ctx).sendMessage(t.noeud, Chemins.REPONSE, o.toString().toByteArray())
    }

    /** État affiché dans l'appli : montre jointe et appli installée dessus ? */
    fun etat(ctx: Context, rendre: (String) -> Unit) {
        Wearable.getCapabilityClient(ctx).getCapability(Chemins.CAPACITE_MONTRE, CapabilityClient.FILTER_REACHABLE)
            .addOnSuccessListener { c ->
                val noms = c.nodes.joinToString { it.displayName }
                if (noms.isNotEmpty()) return@addOnSuccessListener rendre("⌚ Montre prête : $noms")
                Wearable.getNodeClient(ctx).connectedNodes
                    .addOnSuccessListener { n -> rendre(if (n.isEmpty()) "⌚ Aucune montre connectée" else "⌚ ${n.first().displayName} connectée, mais Jarvis n'y est pas installé") }
                    .addOnFailureListener { rendre("⌚ Aucune montre connectée") }
            }
            .addOnFailureListener { rendre("⌚ Montres non prises en charge sur ce téléphone") }
    }
}
