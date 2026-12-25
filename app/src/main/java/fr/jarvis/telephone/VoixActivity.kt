package fr.jarvis.telephone

import android.Manifest
import android.app.Activity
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.service.quicksettings.TileService
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import fr.jarvis.commun.Dialogue
import fr.jarvis.commun.Ecoute
import fr.jarvis.commun.Etat
import fr.jarvis.commun.HorlogeAndroid
import fr.jarvis.commun.Phase
import fr.jarvis.commun.Voix

/**
 * Parler à Jarvis depuis le téléphone, même verrouillé : le micro s'ouvre tout de suite, la réponse est lue phrase
 * par phrase, puis le micro se rouvre. Ouvert par l'icône « Parler à Jarvis » (à mettre sur la touche latérale), la
 * tuile des réglages rapides, le bouton de la notification permanente ou l'appui long d'un casque.
 */
class VoixActivity : Activity() {
    companion object {
        fun intention(ctx: Context): Intent = Intent(ctx, VoixActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        fun enAttente(ctx: Context): PendingIntent =
            PendingIntent.getActivity(ctx, 12, intention(ctx), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    private lateinit var dialogue: Dialogue
    private lateinit var voix: Voix
    private lateinit var ecoute: Ecoute
    private lateinit var statut: TextView
    private lateinit var entendu: TextView
    private lateinit var reponse: TextView
    private lateinit var brouillon: LinearLayout
    private lateinit var principal: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        construire()
        ecoute = Ecoute(this)
        voix = Voix(this) { statut.text = "Aucune voix française installée : la réponse s'affiche seulement." }
        dialogue = Dialogue(ecoute, voix, TransportDirect(applicationContext), HorlogeAndroid, ::montrer)
        commencer()
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        commencer()
    }

    private fun commencer() {
        if (Ecoute.autorisee(this)) dialogue.parler() else requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) dialogue.parler()
        else statut.text = "Autorise le micro pour parler à Jarvis (déverrouille d'abord le téléphone)."
    }

    private var coupeA = 0L

    override fun onStart() {
        super.onStart()
        // Écran qui s'allume sur le verrouillage : Android arrête puis relance l'écran aussitôt, on réécoute.
        if (coupeA > 0 && HorlogeAndroid.maintenant() - coupeA < 2_000) commencer()
        coupeA = 0
    }

    override fun onStop() {
        // Écran éteint ou autre appli : on ne laisse pas le micro ouvert ; une réponse en cours continue d'être lue.
        if (dialogue.phase == Phase.ECOUTE) {
            dialogue.stop()
            coupeA = HorlogeAndroid.maintenant()
        }
        super.onStop()
    }

    override fun onDestroy() {
        dialogue.fermer()
        voix.fermer()
        super.onDestroy()
    }

    private fun montrer(e: Etat) {
        statut.text = e.message.ifEmpty {
            when (e.phase) {
                Phase.PRET -> "Touche « Parler »"
                Phase.ECOUTE -> "Je t'écoute…"
                Phase.REFLEXION -> "Je réfléchis…"
                Phase.REPONSE -> "Jarvis"
            }
        }
        entendu.text = if (e.entendu.isEmpty()) "" else "« ${e.entendu} »"
        val c = e.confirmer
        reponse.text = if (c == null) e.reponse else "${c.titre}\n${c.numero}\n\n${c.texte}"
        brouillon.visibility = if (c == null) View.GONE else View.VISIBLE
        principal.text = if (e.phase == Phase.PRET) "🎤 Parler" else "■ Stop"
        if (e.phase == Phase.PRET) window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    private fun construire() {
        val dp = resources.displayMetrics.density
        fun texte(taille: Float, couleur: String) = TextView(this).apply {
            textSize = taille
            setTextColor(Color.parseColor(couleur))
            setPadding(0, (8 * dp).toInt(), 0, (8 * dp).toInt())
        }
        fun bouton(t: String, quoi: () -> Unit) = Button(this).apply {
            text = t
            textSize = 20f
            isAllCaps = false
            layoutParams = LinearLayout.LayoutParams(0, (72 * dp).toInt(), 1f)
            setOnClickListener { quoi() }
        }
        statut = texte(24f, "#5CE1E6").apply { setTypeface(typeface, Typeface.BOLD); gravity = Gravity.CENTER }
        entendu = texte(18f, "#9FB3C8")
        reponse = texte(22f, "#FFFFFF")
        principal = bouton("■ Stop") { if (dialogue.phase == Phase.PRET) commencer() else dialogue.stop() }
        brouillon = LinearLayout(this).apply {
            addView(bouton("Annuler") { dialogue.confirmer(false) })
            addView(bouton("✔ Envoyer") { dialogue.confirmer(true) })
            visibility = View.GONE
        }
        val m = (24 * dp).toInt()
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#0B1F3A"))
            setPadding(m, m * 2, m, m * 2)
            addView(statut)
            addView(ScrollView(context).apply {
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
                addView(LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(entendu)
                    addView(reponse)
                })
            })
            addView(brouillon)
            addView(LinearLayout(context).apply {
                addView(principal)
                addView(bouton("Fermer") { finish() })
            })
        })
    }
}

/** Tuile « Parler à Jarvis » des réglages rapides (volet du haut), utilisable téléphone verrouillé. */
class TuileVoix : TileService() {
    @Suppress("DEPRECATION")
    @android.annotation.SuppressLint("StartActivityAndCollapseDeprecated")
    override fun onClick() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) startActivityAndCollapse(VoixActivity.enAttente(this))
        else startActivityAndCollapse(VoixActivity.intention(this))
    }
}
