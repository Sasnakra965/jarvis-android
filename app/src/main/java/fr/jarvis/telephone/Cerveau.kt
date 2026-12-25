package fr.jarvis.telephone

import android.content.Context
import android.os.Handler
import android.os.Looper
import fr.jarvis.commun.Demande
import fr.jarvis.commun.Evenement
import fr.jarvis.commun.Transport
import fr.jarvis.commun.ecouteursBluetooth
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Une phrase envoyée au cerveau vocal de Jarvis (POST /api/voix/flux, par l'adresse Tailscale de l'appli liée) :
 * chaque phrase de la réponse arrive dès qu'elle est prête, sur le fil principal. Marche téléphone verrouillé.
 */
class Echange(private val ctx: Context, private val demande: Demande, private val recevoir: (Evenement) -> Unit) {
    private val ui = Handler(Looper.getMainLooper())
    @Volatile private var annule = false
    @Volatile private var connexion: HttpURLConnection? = null

    private fun rendre(e: Evenement) {
        ui.post { if (!annule) recevoir(e) }
    }

    fun lancer() = apply { Thread(::echanger, "jarvis-voix").start() }

    /** Coupe la connexion : Jarvis s'arrête de réfléchir. */
    fun annuler() {
        annule = true
        Thread { connexion?.disconnect() }.start()
    }

    private fun echouer(texte: String) {
        rendre(Evenement.Erreur(texte))
        rendre(Evenement.Fin)
    }

    private fun echanger() {
        if (Prefs.jetonJarvis(ctx).isEmpty()) return echouer("L'appli n'est pas liée à Jarvis. Ouvre-la sur le téléphone et touche « Lier à Jarvis ».")
        var fini = false
        try {
            val c = URL("${Prefs.jarvis(ctx)}/api/voix/flux").openConnection() as HttpURLConnection
            connexion = c
            if (annule) return
            c.requestMethod = "POST"
            c.connectTimeout = 10_000
            c.readTimeout = 60_000
            c.doOutput = true
            c.setRequestProperty("Authorization", "Bearer ${Prefs.jetonJarvis(ctx)}")
            c.setRequestProperty("Content-Type", "application/json")
            c.setRequestProperty("Accept-Encoding", "identity") // compressé, le flux arriverait par paquets
            c.outputStream.use { it.write(demande.pourJarvis().toString().toByteArray()) }
            when (val code = c.responseCode) {
                200 -> Unit
                401 -> return echouer("L'appli n'est plus liée à Jarvis : ouvre-la sur le téléphone et touche « Lier à Jarvis ».")
                404, 405 -> return echouer("Jarvis doit être mis à jour sur le PC pour parler ici.")
                else -> return echouer("Jarvis a répondu une erreur $code.")
            }
            c.inputStream.bufferedReader().useLines { lignes ->
                for (l in lignes) {
                    if (annule) return
                    val e = runCatching { Evenement.lire(JSONObject(l)) }.getOrNull() ?: continue
                    if (e == Evenement.Fin) fini = true
                    rendre(e)
                }
            }
            if (!fini) echouer("La réponse a été coupée.")
        } catch (e: java.io.IOException) {
            if (!annule && !fini) echouer("Jarvis est injoignable. Le PC est-il allumé, et le téléphone connecté à Internet ?")
        } finally {
            connexion?.disconnect()
        }
    }
}

/** Depuis le téléphone lui-même : Jarvis en direct. */
class TransportDirect(private val ctx: Context) : Transport {
    private var echange: Echange? = null

    override fun envoyer(d: Demande, recevoir: (Evenement) -> Unit) {
        echange = Echange(ctx, d, recevoir).lancer()
    }

    override fun stop(id: String) {
        echange?.annuler()
        echange = null
    }

    override fun mesurer(ms: Long, parTelephone: Boolean) = Jarvis.mesure(ctx, "telephone", ms, "telephone")
    override fun ecouteursIci() = ecouteursBluetooth(ctx)
}
