package fr.jarvis.commun

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DialogueTest {
    private class FauxMicro : Oreille {
        var retour: Oreille.Retour? = null
        var ouvertures = 0
        override fun ecouter(retour: Oreille.Retour) { this.retour = retour; ouvertures++ }
        override fun arreter() { retour = null }
    }

    private class FausseVoix : Bouche {
        val dites = mutableListOf<String>()
        var apres: (() -> Unit)? = null
        var coupee = 0
        override fun dire(phrase: String, auDebut: () -> Unit) { dites += phrase; auDebut() }
        override fun quandFini(apres: () -> Unit) { this.apres = apres }
        override fun taire() { coupee++; apres = null }
    }

    private class FauxTransport : Transport {
        val demandes = mutableListOf<Demande>()
        val stops = mutableListOf<String>()
        val mesures = mutableListOf<Pair<Long, Boolean>>()
        lateinit var recevoir: (Evenement) -> Unit
        override fun envoyer(d: Demande, recevoir: (Evenement) -> Unit) { demandes += d; this.recevoir = recevoir }
        override fun stop(id: String) { stops += id }
        override fun mesurer(ms: Long, parTelephone: Boolean) { mesures += ms to parTelephone }
        override fun ecouteursIci() = false
    }

    private class FausseHorloge : Horloge {
        var t = 0L
        private val prevus = mutableListOf<Pair<Long, () -> Unit>>()
        override fun maintenant() = t
        override fun plusTard(ms: Long, action: () -> Unit): () -> Unit {
            val p = (t + ms) to action
            prevus += p
            return { prevus.removeAll { it === p } }
        }
        fun avancer(ms: Long) {
            t += ms
            val dus = prevus.filter { it.first <= t }
            prevus.removeAll(dus)
            dus.forEach { it.second() }
        }
    }

    private val micro = FauxMicro()
    private val voix = FausseVoix()
    private val transport = FauxTransport()
    private val horloge = FausseHorloge()
    private var etat = Etat()
    private val d = Dialogue(micro, voix, transport, horloge) { etat = it }
    private val brouillon = Evenement.Confirmer("b1", "SMS à Marie", "06", "J'arrive")

    private fun question(texte: String) {
        d.parler()
        micro.retour!!.entendu(texte)
    }

    @Test fun conversationQuiSEnchaine() {
        d.parler()
        assertEquals(Phase.ECOUTE, etat.phase)
        micro.retour!!.partiel("qu'est-ce")
        assertEquals("qu'est-ce", etat.entendu)
        micro.retour!!.entendu("qu'est-ce que j'ai demain")
        assertEquals(Phase.REFLEXION, etat.phase)
        transport.recevoir(Evenement.Recu())
        horloge.avancer(1500)
        transport.recevoir(Evenement.Phrase("Un rendez-vous."))
        transport.recevoir(Evenement.Phrase("À 9 h."))
        transport.recevoir(Evenement.Fin)
        assertEquals(listOf("Un rendez-vous.", "À 9 h."), voix.dites)
        assertEquals("Un rendez-vous. À 9 h.", etat.reponse)
        assertEquals(listOf(1500L to false), transport.mesures)
        assertEquals("micro fermé tant que Jarvis parle", 1, micro.ouvertures)
        voix.apres!!()
        horloge.avancer(Dialogue.AVANT_MICRO_MS)
        assertEquals(2, micro.ouvertures)
        assertEquals(Phase.ECOUTE, etat.phase)
        micro.retour!!.entendu("et après-demain")
        assertEquals(transport.demandes[0].conversation, transport.demandes[1].conversation)
        assertNotEquals(transport.demandes[0].id, transport.demandes[1].id)
    }

    @Test fun silenceFermeLeMicro() {
        d.parler()
        micro.retour!!.rien()
        assertEquals(Phase.PRET, etat.phase)
        assertTrue(transport.demandes.isEmpty())
    }

    @Test fun lectureParLeTelephone() {
        question("salut")
        transport.recevoir(Evenement.Recu(luParTelephone = true))
        transport.recevoir(Evenement.Phrase("Bonjour."))
        horloge.avancer(900)
        transport.recevoir(Evenement.Lecture(finie = false))
        transport.recevoir(Evenement.Fin)
        assertTrue("la montre se tait", voix.dites.isEmpty())
        assertEquals("Bonjour.", etat.reponse)
        assertEquals(listOf(900L to true), transport.mesures)
        assertEquals(1, micro.ouvertures)
        transport.recevoir(Evenement.Lecture(finie = true))
        horloge.avancer(Dialogue.AVANT_MICRO_MS)
        assertEquals(2, micro.ouvertures)
    }

    @Test fun stopArreteToutEtIgnoreLaSuite() {
        question("raconte")
        transport.recevoir(Evenement.Phrase("Il était une fois."))
        d.stop()
        assertEquals(listOf(transport.demandes[0].id), transport.stops)
        assertEquals(Phase.PRET, etat.phase)
        transport.recevoir(Evenement.Phrase("Un dragon."))
        assertEquals(listOf("Il était une fois."), voix.dites)
        horloge.avancer(200_000)
        assertEquals("pas de micro rouvert, pas d'alerte", Phase.PRET, etat.phase)
        assertEquals("", etat.message)
    }

    @Test fun stopPendantLaLectureDuTelephone() {
        question("salut")
        transport.recevoir(Evenement.Recu(luParTelephone = true))
        transport.recevoir(Evenement.Phrase("Bonjour."))
        transport.recevoir(Evenement.Fin)
        d.stop()
        assertEquals("le téléphone doit se taire", 1, transport.stops.size)
    }

    @Test fun direStopNEnvoieRien() {
        question("Stop")
        assertTrue(transport.demandes.isEmpty())
        assertEquals(Phase.PRET, etat.phase)
    }

    @Test fun brouillonConfirmeParBouton() {
        question("écris à Marie")
        transport.recevoir(Evenement.Phrase("Je l'envoie ?"))
        transport.recevoir(brouillon)
        assertEquals(brouillon, etat.confirmer)
        d.confirmer(true)
        assertEquals("b1" to true, transport.demandes.last().let { it.confirmer to it.oui })
        assertNull("un seul appui possible", etat.confirmer)
        d.confirmer(true)
        assertEquals(2, transport.demandes.size)
    }

    @Test fun brouillonConfirmeALaVoix() {
        question("écris à Marie")
        transport.recevoir(brouillon)
        transport.recevoir(Evenement.Fin)
        voix.apres!!()
        horloge.avancer(Dialogue.AVANT_MICRO_MS)
        assertEquals("boutons encore là pendant l'écoute", brouillon, etat.confirmer)
        micro.retour!!.entendu("oui")
        // C'est Jarvis qui décide si « oui » suffit : l'appli transmet la phrase telle quelle.
        assertEquals("oui" to null, transport.demandes.last().let { it.texte to it.confirmer })
    }

    @Test fun stopOuFermetureAbandonneLeBrouillon() {
        for (action in listOf(d::stop, d::fermer)) {
            question("écris à Marie")
            transport.recevoir(brouillon)
            action()
            val derniere = transport.demandes.last()
            assertEquals("b1", derniere.confirmer)
            assertFalse(derniere.oui)
        }
    }

    @Test fun telephoneAbsent() {
        question("salut")
        horloge.avancer(Dialogue.SANS_REPONSE_MS)
        assertEquals(Phase.PRET, etat.phase)
        assertTrue(etat.message.contains("Pas de réponse"))
    }

    @Test fun panneSansMicroEnBoucle() {
        question("salut")
        transport.recevoir(Evenement.Erreur("Jarvis injoignable"))
        transport.recevoir(Evenement.Fin)
        voix.apres!!()
        horloge.avancer(5_000)
        assertEquals(1, micro.ouvertures)
        assertEquals("Jarvis injoignable", etat.message)
    }

    @Test fun messagesDansLOrdreEtSansDouble() {
        val recus = mutableListOf<String>()
        val o = EnOrdre<String> { recus += it }
        o.recevoir(1, "b"); o.recevoir(0, "a"); o.recevoir(0, "a"); o.recevoir(3, "d"); o.recevoir(2, "c")
        assertEquals(listOf("a", "b", "c", "d"), recus)
    }

    @Test fun allerRetourJson() {
        val demande = Demande("i", "c", "salut", "b1", true, true)
        assertEquals(demande, Demande.lire(JSONObject(demande.json().toString())))
        val simple = Demande("i", "c", "salut")
        assertEquals(simple, Demande.lire(JSONObject(simple.json().toString())))
        for (e in listOf(Evenement.Recu(true), Evenement.Phrase("a"), brouillon, Evenement.Erreur("x"), Evenement.Fin, Evenement.Lecture(true)))
            assertEquals(e, Evenement.lire(JSONObject(e.json().toString())))
        assertNull(Evenement.lire(JSONObject("""{"t":"nouveaute"}""")))
        assertFalse(simple.pourJarvis().has("confirmer"))
    }
}
