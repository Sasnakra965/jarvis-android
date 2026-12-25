package fr.jarvis.commun

import java.util.UUID

/** Le micro : une phrase à la fois. */
interface Oreille {
    fun ecouter(retour: Retour)
    fun arreter()

    interface Retour {
        fun partiel(texte: String)
        fun entendu(texte: String)
        /** Personne n'a parlé. */
        fun rien()
        fun erreur(message: String)
    }
}

/** La voix : les phrases à la suite. */
interface Bouche {
    /** auDebut : appelé quand le son commence. */
    fun dire(phrase: String, auDebut: () -> Unit)
    /** Appelle `apres` une fois tout ce qui attend lu. */
    fun quandFini(apres: () -> Unit)
    fun taire()
}

/** Le chemin vers Jarvis : direct depuis le téléphone, par le téléphone depuis la montre. */
interface Transport {
    fun envoyer(d: Demande, recevoir: (Evenement) -> Unit)
    fun stop(id: String)
    /** Temps mesuré entre la fin de la phrase et le début de la voix. */
    fun mesurer(ms: Long, parTelephone: Boolean)
    fun ecouteursIci(): Boolean
}

/** Temps qui passe (remplacé dans les tests). */
interface Horloge {
    fun maintenant(): Long
    /** Rend de quoi annuler. */
    fun plusTard(ms: Long, action: () -> Unit): () -> Unit
}

enum class Phase { PRET, ECOUTE, REFLEXION, REPONSE }

data class Etat(
    val phase: Phase = Phase.PRET,
    val entendu: String = "",
    val reponse: String = "",
    val confirmer: Evenement.Confirmer? = null,
    val message: String = "",
    val tempsMs: Long? = null,
)

/**
 * Une conversation vocale : écoute → Jarvis → lecture phrase par phrase → micro rouvert, jusqu'au silence ou au
 * bouton stop. Même déroulé sur le téléphone et la montre. Tout se passe sur le fil principal.
 */
class Dialogue(
    private val oreille: Oreille,
    private val bouche: Bouche,
    private val transport: Transport,
    private val horloge: Horloge,
    private val afficher: (Etat) -> Unit,
) {
    companion object {
        const val SANS_REPONSE_MS = 12_000L // aucun signe du téléphone ou de Jarvis
        const val SANS_SUITE_MS = 75_000L // Jarvis a entendu, puis plus rien
        const val LECTURE_MAX_MS = 180_000L
        const val AVANT_MICRO_MS = 250L // le micro ne doit pas entendre la fin de la voix
        private val TERMINE = Regex("(jarvis )?(stop|arrête|arrête-toi|c'est tout|terminé|c'est bon merci|merci c'est tout)[ .!]*", RegexOption.IGNORE_CASE)
    }

    private val conversation = UUID.randomUUID().toString()
    private var etat = Etat()
    /** Numéro du tour : tout ce qui arrive d'un tour abandonné est ignoré. */
    private var tour = 0
    private var demande: String? = null
    private var luParTelephone = false
    private var erreur = false
    private var garde: (() -> Unit)? = null

    val phase get() = etat.phase

    private fun changer(e: Etat) {
        etat = e
        afficher(e)
    }

    private fun surveiller(ms: Long, message: String) {
        garde?.invoke()
        val t = tour
        garde = horloge.plusTard(ms) { if (t == tour) echouer(message) }
    }

    private fun echouer(message: String) {
        couper()
        changer(etat.copy(phase = Phase.PRET, message = message, confirmer = null))
    }

    /** Arrête tout ce qui est en cours : micro, voix, Jarvis. */
    private fun couper() {
        tour++
        garde?.invoke()
        garde = null
        oreille.arreter()
        bouche.taire()
        demande?.let { transport.stop(it) }
        demande = null
    }

    /** Ouvre le micro (à l'ouverture, ou bouton « Parler ») ; coupe Jarvis s'il parle. */
    fun parler() {
        couper()
        ecouter()
    }

    private fun ecouter() {
        val t = ++tour
        changer(etat.copy(phase = Phase.ECOUTE, entendu = "", message = ""))
        oreille.ecouter(object : Oreille.Retour {
            override fun partiel(texte: String) {
                if (t == tour) changer(etat.copy(entendu = texte))
            }

            override fun entendu(texte: String) {
                if (t == tour) this@Dialogue.entendu(texte.trim())
            }

            override fun rien() {
                if (t == tour) changer(etat.copy(phase = Phase.PRET, message = if (etat.confirmer != null) "Rien n'est envoyé" else ""))
            }

            override fun erreur(message: String) {
                if (t == tour) echouer(message)
            }
        })
    }

    /** Phrase transcrite (par le micro, ou par l'écran de dictée de la montre). */
    fun entendu(texte: String) {
        if (texte.isEmpty()) return changer(etat.copy(phase = Phase.PRET))
        if (TERMINE.matches(texte)) return stop()
        envoyer(texte, null, false)
    }

    /** Bouton « Envoyer » ou « Annuler » du brouillon affiché. */
    fun confirmer(oui: Boolean) {
        val c = etat.confirmer ?: return
        couper()
        envoyer(if (oui) "Envoyer" else "Annuler", c.id, oui)
    }

    /** Bouton stop : tout s'arrête, et un brouillon en attente est abandonné. */
    fun stop() {
        val c = etat.confirmer
        couper()
        abandonner(c)
        changer(etat.copy(phase = Phase.PRET, confirmer = null, message = if (c != null) "Rien n'est envoyé" else ""))
    }

    /** Brouillon abandonné, sans rien dire à voix haute (ecouteursMontre : le téléphone ne lit pas). */
    private fun abandonner(c: Evenement.Confirmer?) {
        if (c != null) transport.envoyer(Demande(UUID.randomUUID().toString(), conversation, confirmer = c.id, oui = false, ecouteursMontre = true)) {}
    }

    private fun envoyer(texte: String, confirmer: String?, oui: Boolean) {
        val t = ++tour
        val debut = horloge.maintenant()
        val id = UUID.randomUUID().toString()
        demande = id
        luParTelephone = false
        erreur = false
        changer(Etat(Phase.REFLEXION, entendu = texte))
        surveiller(SANS_REPONSE_MS, "Pas de réponse. Le téléphone est-il connecté à Internet ?")
        transport.envoyer(Demande(id, conversation, if (confirmer == null) texte else "", confirmer, oui, transport.ecouteursIci())) { e ->
            if (t == tour) recevoir(e, t, debut)
        }
    }

    private fun voixCommencee(debut: Long) {
        if (etat.tempsMs != null) return
        val ms = horloge.maintenant() - debut
        changer(etat.copy(tempsMs = ms))
        transport.mesurer(ms, luParTelephone)
    }

    private fun recevoir(e: Evenement, t: Int, debut: Long) {
        surveiller(SANS_SUITE_MS, "Jarvis n'a pas fini sa réponse. Réessaie.")
        fun lire(texte: String) {
            if (!luParTelephone) bouche.dire(texte) { if (t == tour) voixCommencee(debut) }
        }
        when (e) {
            is Evenement.Recu -> luParTelephone = luParTelephone || e.luParTelephone
            is Evenement.Phrase -> {
                changer(etat.copy(phase = Phase.REPONSE, reponse = (etat.reponse + " " + e.texte).trim()))
                lire(e.texte)
            }
            is Evenement.Confirmer -> changer(etat.copy(confirmer = e))
            is Evenement.Erreur -> {
                erreur = true
                changer(etat.copy(phase = Phase.REPONSE, message = e.texte))
                lire(e.texte)
            }
            is Evenement.Lecture -> if (e.finie) finir(t) else voixCommencee(debut)
            Evenement.Fin -> {
                surveiller(LECTURE_MAX_MS, "") // la lecture peut durer plus longtemps que la réponse
                if (!luParTelephone) {
                    demande = null // plus rien à arrêter chez Jarvis ; sinon, stop doit encore faire taire le téléphone
                    bouche.quandFini { if (t == tour) finir(t) }
                }
            }
        }
    }

    /** Réponse lue : on rouvre le micro pour enchaîner (sauf après une panne). */
    private fun finir(t: Int) {
        demande = null
        garde?.invoke()
        if (erreur) return changer(etat.copy(phase = Phase.PRET))
        garde = horloge.plusTard(AVANT_MICRO_MS) { if (t == tour) ecouter() }
    }

    fun fermer() {
        val c = etat.confirmer
        couper()
        abandonner(c)
    }
}
