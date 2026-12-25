package fr.jarvis.montre

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.AudioAttributes
import android.os.Bundle
import android.os.VibrationEffect
import android.os.Vibrator
import android.speech.RecognizerIntent
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import fr.jarvis.commun.Dialogue
import fr.jarvis.commun.Ecoute
import fr.jarvis.commun.Etat
import fr.jarvis.commun.HorlogeAndroid
import fr.jarvis.commun.Phase
import fr.jarvis.commun.Voix

/** Un seul écran : on l'ouvre, on parle, Jarvis répond, on enchaîne. */
class MontreActivity : Activity() {
    private companion object {
        const val MICRO = 1
        const val DICTEE = 2
    }

    private lateinit var dialogue: Dialogue
    private lateinit var voix: Voix
    private lateinit var transport: TransportTelephone
    private lateinit var statut: TextView
    private lateinit var entendu: TextView
    private lateinit var reponse: TextView
    private lateinit var temps: TextView
    private lateinit var brouillon: LinearLayout
    private lateinit var principal: TextView
    private lateinit var defilement: ScrollView
    private var phase = Phase.PRET
    private var dictee = false // écran de dictée du système affiché par-dessus

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        construire()
        voix = Voix(this, AudioAttributes.USAGE_ASSISTANT) { temps.text = "Pas de voix française sur la montre" }
        transport = TransportTelephone(applicationContext)
        dialogue = Dialogue(Ecoute(this, ::dicter), voix, transport, HorlogeAndroid, ::montrer)
        commencer()
    }

    /** Rouverte par la tuile, le cadran ou l'icône : on écoute tout de suite. */
    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        if (!dictee) commencer()
    }

    private fun commencer() {
        if (Ecoute.autorisee(this)) dialogue.parler() else requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), MICRO)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) dialogue.parler()
        else statut.text = "Autorise le micro"
    }

    /** Aucun service de transcription ne nous accepte : écran de dictée du système (il faut valider la phrase). */
    @Suppress("DEPRECATION")
    private fun dicter() {
        dictee = true
        runCatching { startActivityForResult(Ecoute.intention(), DICTEE) }.onFailure {
            dictee = false
            dialogue.stop()
            statut.text = "Pas de dictée sur cette montre"
        }
    }

    @Deprecated("Suffit ici")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (requestCode != DICTEE) return
        dictee = false
        dialogue.entendu(data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.trim().orEmpty())
    }

    override fun onStop() {
        // Poignet baissé : micro fermé. Une réponse en cours continue d'être lue.
        if (phase == Phase.ECOUTE && !dictee) dialogue.stop()
        super.onStop()
    }

    override fun onDestroy() {
        dialogue.fermer()
        voix.fermer()
        transport.fermer()
        super.onDestroy()
    }

    private fun montrer(e: Etat) {
        if (e.phase == Phase.ECOUTE && phase != Phase.ECOUTE) {
            getSystemService(Vibrator::class.java)?.vibrate(VibrationEffect.createOneShot(40, VibrationEffect.DEFAULT_AMPLITUDE))
        }
        phase = e.phase
        statut.text = e.message.ifEmpty {
            when (e.phase) {
                Phase.PRET -> "Jarvis"
                Phase.ECOUTE -> "Je t'écoute…"
                Phase.REFLEXION -> "Je réfléchis…"
                Phase.REPONSE -> "Jarvis"
            }
        }
        entendu.text = e.entendu
        val c = e.confirmer
        reponse.text = if (c == null) e.reponse else "${c.titre}\n${c.numero}\n${c.texte}".trim()
        brouillon.visibility = if (c == null) View.GONE else View.VISIBLE
        temps.text = e.tempsMs?.let { "⏱ ${it / 100 / 10.0} s".replace('.', ',') } ?: ""
        principal.text = if (e.phase == Phase.PRET) "Parler" else "Stop"
        rond(principal, if (e.phase == Phase.PRET) "#0E7C86" else "#B3261E")
        if (e.phase == Phase.REPONSE && c == null) defilement.post { defilement.fullScroll(View.FOCUS_DOWN) }
        if (e.phase == Phase.PRET) window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    private val dp get() = resources.displayMetrics.density

    private fun rond(v: View, couleur: String) {
        v.background = GradientDrawable().apply { cornerRadius = 100 * dp; setColor(Color.parseColor(couleur)) }
    }

    private fun texte(taille: Float, couleur: String) = TextView(this).apply {
        textSize = taille
        gravity = Gravity.CENTER
        setTextColor(Color.parseColor(couleur))
        layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
    }

    private fun bouton(t: String, couleur: String, largeur: Int, quoi: () -> Unit) = texte(15f, "#FFFFFF").apply {
        text = t
        isClickable = true
        isFocusable = false // la lunette tactile et la couronne font défiler le texte
        rond(this, couleur)
        layoutParams = LinearLayout.LayoutParams((largeur * dp).toInt(), (44 * dp).toInt()).apply { setMargins((3 * dp).toInt(), (3 * dp).toInt(), (3 * dp).toInt(), 0) }
        setOnClickListener { quoi() }
    }

    private fun construire() {
        statut = texte(15f, "#5CE1E6").apply { setTypeface(typeface, Typeface.BOLD) }
        entendu = texte(13f, "#9FB3C8")
        reponse = texte(16f, "#FFFFFF")
        temps = texte(11f, "#7A8CA0")
        principal = bouton("Stop", "#B3261E", 84) { if (phase == Phase.PRET) commencer() else dialogue.stop() }
        brouillon = LinearLayout(this).apply {
            gravity = Gravity.CENTER
            addView(bouton("Annuler", "#44515F", 74) { dialogue.confirmer(false) })
            addView(bouton("Envoyer", "#1B7F3B", 74) { dialogue.confirmer(true) })
            visibility = View.GONE
        }
        defilement = ScrollView(this).apply {
            isFocusableInTouchMode = true
            isVerticalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f)
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                addView(entendu)
                addView(reponse)
                addView(temps)
            })
        }
        // Écran rond : marges proportionnelles pour que rien ne soit coupé.
        val largeur = resources.displayMetrics.widthPixels
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setBackgroundColor(Color.BLACK)
            setPadding(largeur * 11 / 100, largeur * 10 / 100, largeur * 11 / 100, largeur * 5 / 100)
            addView(statut)
            addView(defilement)
            addView(brouillon)
            addView(principal)
        })
        defilement.requestFocus()
    }
}
