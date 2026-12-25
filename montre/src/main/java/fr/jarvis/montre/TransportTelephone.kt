package fr.jarvis.montre

import android.content.Context
import com.google.android.gms.wearable.CapabilityClient
import com.google.android.gms.wearable.MessageClient
import com.google.android.gms.wearable.Node
import com.google.android.gms.wearable.Wearable
import fr.jarvis.commun.Chemins
import fr.jarvis.commun.Demande
import fr.jarvis.commun.EnOrdre
import fr.jarvis.commun.Evenement
import fr.jarvis.commun.Transport
import fr.jarvis.commun.ecouteursBluetooth
import org.json.JSONObject

/** La montre passe par l'appli Jarvis du téléphone (Wearable Data Layer), qui parle à Jarvis. */
class TransportTelephone(private val ctx: Context) : Transport {
    private val messages = Wearable.getMessageClient(ctx)
    private var telephone: Node? = null
    private var id = ""
    private var ordre: EnOrdre<Evenement>? = null

    // Reçu sur le fil principal.
    private val ecouteur = MessageClient.OnMessageReceivedListener { m ->
        if (m.path != Chemins.REPONSE) return@OnMessageReceivedListener
        val o = runCatching { JSONObject(String(m.data)) }.getOrNull() ?: return@OnMessageReceivedListener
        if (o.optString("id") != id) return@OnMessageReceivedListener // réponse d'une question abandonnée
        ordre?.recevoir(o.optInt("n"), Evenement.lire(o) ?: return@OnMessageReceivedListener)
    }

    init {
        messages.addListener(ecouteur)
        chercher {} // tout de suite, pendant que tu parles
    }

    private fun chercher(rendre: (Node?) -> Unit) {
        Wearable.getCapabilityClient(ctx).getCapability(Chemins.CAPACITE_TELEPHONE, CapabilityClient.FILTER_REACHABLE)
            .addOnSuccessListener { c ->
                telephone = c.nodes.firstOrNull { it.isNearby } ?: c.nodes.firstOrNull()
                rendre(telephone)
            }
            .addOnFailureListener { rendre(null) }
    }

    override fun envoyer(d: Demande, recevoir: (Evenement) -> Unit) {
        id = d.id
        ordre = EnOrdre(recevoir)
        fun echec(texte: String) {
            if (id != d.id) return
            recevoir(Evenement.Erreur(texte))
            recevoir(Evenement.Fin)
        }
        fun poster(n: Node, dernierEssai: Boolean) {
            messages.sendMessage(n.id, Chemins.DEMANDE, d.json().toString().toByteArray()).addOnFailureListener {
                // Le téléphone a pu changer de liaison (Bluetooth, Wi-Fi) : on le cherche encore une fois.
                if (dernierEssai) echec("Téléphone hors de portée.")
                else chercher { m -> if (m != null) poster(m, true) else echec("Téléphone hors de portée.") }
            }
        }
        telephone?.let { return poster(it, false) }
        chercher { n -> if (n != null) poster(n, true) else echec("Je ne trouve pas l'appli Jarvis du téléphone. Est-il à portée, et l'appli à jour ?") }
    }

    override fun stop(id: String) = poster(Chemins.STOP, JSONObject().put("id", id))

    override fun mesurer(ms: Long, parTelephone: Boolean) =
        poster(Chemins.MESURE, JSONObject().put("ms", ms).put("telephone", parTelephone))

    private fun poster(chemin: String, o: JSONObject) {
        telephone?.let { messages.sendMessage(it.id, chemin, o.toString().toByteArray()) }
    }

    override fun ecouteursIci() = ecouteursBluetooth(ctx)

    fun fermer() {
        messages.removeListener(ecouteur)
    }
}
