package fr.jarvis.commun

import org.json.JSONObject

/** Messages entre la montre et le téléphone (Wearable Data Layer), et réponses de Jarvis (/api/voix/flux). */
object Chemins {
    const val DEMANDE = "/jarvis/demande"
    const val STOP = "/jarvis/stop"
    const val REPONSE = "/jarvis/reponse"
    const val MESURE = "/jarvis/mesure"

    /** Capacités annoncées par chaque appli (res/values/wear.xml) pour se trouver l'une l'autre. */
    const val CAPACITE_TELEPHONE = "jarvis_telephone"
    const val CAPACITE_MONTRE = "jarvis_montre"
}

/** Une phrase dite, ou la réponse à un brouillon (boutons « Envoyer » / « Annuler »). */
data class Demande(
    val id: String,
    val conversation: String,
    val texte: String = "",
    val confirmer: String? = null,
    val oui: Boolean = false,
    /** Des écouteurs sont connectés à la montre elle-même : c'est elle qui lit. */
    val ecouteursMontre: Boolean = false,
) {
    /** Ce que Jarvis attend. */
    fun pourJarvis(): JSONObject = JSONObject().put("texte", texte).put("conversation", conversation).apply {
        if (confirmer != null) put("confirmer", JSONObject().put("id", confirmer).put("oui", oui))
    }

    fun json(): JSONObject = pourJarvis().put("id", id).put("ecouteurs_montre", ecouteursMontre)

    companion object {
        fun lire(o: JSONObject): Demande {
            val c = o.optJSONObject("confirmer")
            return Demande(
                o.getString("id"), o.getString("conversation"), o.optString("texte"),
                c?.getString("id"), c?.optBoolean("oui") == true, o.optBoolean("ecouteurs_montre"),
            )
        }
    }
}

sealed class Evenement {
    /** Demande bien reçue ; luParTelephone : la réponse sera lue dans les écouteurs du téléphone. */
    data class Recu(val luParTelephone: Boolean = false) : Evenement()
    data class Phrase(val texte: String) : Evenement()
    data class Confirmer(val id: String, val titre: String, val numero: String, val texte: String) : Evenement()
    data class Erreur(val texte: String) : Evenement()
    data object Fin : Evenement()
    /** Lecture par le téléphone : commencée (finie = false), puis terminée. */
    data class Lecture(val finie: Boolean) : Evenement()

    fun json(): JSONObject = when (this) {
        is Recu -> JSONObject().put("t", "recu").put("lu_par_telephone", luParTelephone)
        is Phrase -> JSONObject().put("t", "phrase").put("texte", texte)
        is Confirmer -> JSONObject().put("t", "confirmer").put("id", id).put("titre", titre).put("numero", numero).put("texte", texte)
        is Erreur -> JSONObject().put("t", "erreur").put("texte", texte)
        Fin -> JSONObject().put("t", "fin")
        is Lecture -> JSONObject().put("t", "lecture").put("finie", finie)
    }

    companion object {
        /** null : événement inconnu (Jarvis plus récent que l'appli), à ignorer. */
        fun lire(o: JSONObject): Evenement? = when (o.optString("t")) {
            "recu" -> Recu(o.optBoolean("lu_par_telephone"))
            "phrase" -> Phrase(o.optString("texte"))
            "confirmer" -> Confirmer(o.getString("id"), o.optString("titre"), o.optString("numero"), o.optString("texte"))
            "erreur" -> Erreur(o.optString("texte"))
            "fin" -> Fin
            "lecture" -> Lecture(o.optBoolean("finie"))
            else -> null
        }
    }
}

/** Les messages Bluetooth peuvent se doubler ou se croiser : on les rend dans l'ordre de leur numéro (0, 1, 2…). */
class EnOrdre<T>(private val rendre: (T) -> Unit) {
    private var attendu = 0
    private val avance = sortedMapOf<Int, T>()

    fun recevoir(n: Int, e: T) {
        if (n < attendu) return
        avance[n] = e
        while (true) {
            val suivant = avance.remove(attendu) ?: return
            attendu++
            rendre(suivant)
        }
    }
}
