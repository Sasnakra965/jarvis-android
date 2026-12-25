# Jarvis — appli Android

Petite appli Android qui reçoit les notifications et les réveils de [Jarvis](https://github.com/Azhabel/jarvis-assistant)
via [ntfy](https://ntfy.sh), sans MacroDroid ni Chrome :

- connexion permanente (service au premier plan), démarre avec le téléphone, se reconnecte seule et récupère les messages manqués ;
- notifications immédiates, même écran éteint ;
- **briefing du matin lu à voix haute** (synthèse vocale d'Android), relu après l'arrêt du réveil ;
- **SMS et WhatsApp envoyés à la demande de Jarvis** (autorisations SMS et Contacts, service d'accessibilité « Jarvis : envoi WhatsApp ») ;
- **briefing calé sur le réveil** et **rappel de recharge au bon moment** : l'appli signale à Jarvis le prochain réveil à chaque changement (toute appli d'horloge, `heure: null` s'il n'y en a plus) et quand la batterie passe sous le seuil hors charge (`POST /api/telephone/evenement`) ;
- **appels passés à la demande de Jarvis**, après confirmation du nom et du numéro, en Bluetooth si la voiture ou des oreillettes sont connectées (autorisation Téléphone) ;
- vrais réveils (`AlarmManager.setAlarmClock`) : écran plein avec sonnerie, boutons **Arrêter** et **Snooze 10 min**, annulation à distance ;
- écran unique : serveur, sujet, autorisations, tests, réveils programmés, historique.
- **partage vers la télé** : dans Google Photos (ou la galerie), « Partager › Jarvis (télé) » envoie une photo,
  plusieurs photos (diaporama, vitesse au choix) ou une vidéo sur l'écran choisi. L'appli se lie une fois à Jarvis
  avec « Lier à Jarvis » en scannant le QR code de Jarvis › Téléphone (elle reçoit son propre jeton d'appareil).

- **parler à Jarvis**, même téléphone verrouillé (`VoixActivity`) : icône « Parler à Jarvis », tuile des réglages rapides,
  bouton de la notification permanente ou appui long d'un casque. Le micro s'ouvre tout de suite, la réponse est lue phrase
  par phrase, puis le micro se rouvre jusqu'au silence ou à « Stop » ;
- **montre Wear OS** (module `:montre`) : pareil depuis le poignet, téléphone en poche. Tuile et raccourci de cadran.

## Installer

Sur le téléphone, ouvrir **https://github.com/Sasnakra965/jarvis-android/releases/latest/download/jarvis.apk**,
installer (autoriser « sources inconnues » pour le navigateur la première fois), ouvrir Jarvis,
renseigner le **sujet** (le même que `NTFY_TOPIC` dans le `.env` de Jarvis) puis accorder les autorisations listées.

## Installer sur la montre

Il faut d'abord la dernière version de l'appli sur le téléphone, liée à Jarvis, et le cerveau vocal sur le PC de Jarvis
(`voix/cerveau/installer.sh` dans jarvis-assistant).

1. Montre : *Paramètres › À propos de la montre › Infos logiciel*, toucher 7 fois « Version du logiciel ».
2. Montre : *Paramètres › Options de développement* : activer « Débogage ADB », puis « Débogage sans fil ».
3. Sur un ordinateur du même Wi-Fi (le PC de Jarvis convient) :

```bash
curl -fsSLO https://github.com/Sasnakra965/jarvis-android/raw/main/installer-montre.sh && bash installer-montre.sh
```

Le script demande le code et les adresses affichés par la montre, puis installe. Mise à jour : relancer la même commande.

## Parler à Jarvis : le trajet

```
montre ──(Bluetooth, Data Layer)──► téléphone ──(HTTPS, Tailscale)──► Jarvis /api/voix/flux ──► claude -p sur le PC
```

- `:commun` : `Dialogue` (déroulé, testé sans Android), `Ecoute` (transcription du système, en français), `Voix`.
- Qui lit : la montre si des écouteurs lui sont connectés ; sinon le téléphone s'il a des écouteurs Bluetooth ; sinon le
  haut-parleur de la montre. Depuis le téléphone, c'est toujours le téléphone.
- SMS, WhatsApp, appels : Jarvis ne garde qu'un brouillon ; il ne part qu'après « oui » ou le bouton « Envoyer ».
- Temps de réponse (fin de la phrase → début de la voix) : affiché sur la montre, dans l'historique de l'appli et dans
  `GET /api/voix/mesures` de Jarvis.
- La montre et le téléphone doivent avoir le même `applicationId` et la même signature (vérifié par GitHub Actions).

## Format des messages

Corps d'un message publié sur le sujet ntfy (`POST https://ntfy.sh/<sujet>`), en JSON :

| type | champs | effet |
|---|---|---|
| `notif` | `titre`, `message`, `priorite` : `basse` \| `normale` \| `haute` \| `urgente`, `url`, `vocal`, `envoye` (ms), `ack`, `id` (facultatifs ; même `id` = remplace la notification sans nouvelle sonnerie) | notification (haute/urgente : canal « Alertes importantes ») ; toucher ouvre `url`. Priorité haute/urgente, `vocal: true` ou tag ntfy `vocal` : titre et texte lus à voix haute (réglage « Lecture vocale ») ; `ack` reçoit `{lu, recu}` en POST au début de la lecture |
| `reveil` | `id`, `timestamp` (secondes) **ou** `heure` + `minute`, `libelle`, `musique` (facultatif) | programme une alarme ; même `id` = remplace. `musique` (lien `https://`, ex. YouTube Music) : à l'heure du réveil, le lien s'ouvre dans l'appli YouTube Music, volume qui monte jusqu'au maximum en 30 s ; si rien ne joue au bout de 15 s, sonnerie d'alarme du téléphone. Arrêter met la musique en pause. Demande « Afficher par-dessus les autres applis » (sinon la musique ne s'ouvre qu'avec l'écran du réveil) |
| `annuler_reveil` | `id` (facultatif) | annule ce réveil, ou tous sans `id` |
| `annuler_notif` | `id` | retire la notification de cet `id` |
| `choix` | `titre`, `message`, `url` (facultatif), `choix` : `[{libelle, url}]` (3 au plus) | notification à boutons : chaque bouton envoie un `POST` à son `url` sans ouvrir l'appli, puis affiche « ✅ Noté » ; toucher ouvre `url` |
| `message` | `id`, `destinataire` (nom de contact ou numéro), `texte`, `canal` : `sms` \| `whatsapp`, `ack` | SMS envoyé par le téléphone (contact cherché par nom ; plusieurs → la liste repart dans l'accusé), ou WhatsApp : conversation ouverte avec le texte pré-rempli et « Envoyer » appuyé par le service d'accessibilité (verrouillé : notification à valider). `ack` reçoit `{statut: envoye\|echec\|choix\|pret, detail?, numero?, choix?}` |
| `appel` | `id`, `action` : `chercher` \| `appeler`, `destinataire` (nom de contact ou numéro), `nom`, `numero`, `ack` | `chercher` : contact cherché comme pour les SMS, **sans appeler** ; `ack` reçoit `{statut: trouve\|choix\|echec, nom?, numero?, choix?}`. `appeler` : appel de `numero` par le système d'appel d'Android (même verrouillé), le son part vers l'appareil Bluetooth mains libres s'il y en a un ; `ack` reçoit `{statut: appel_lance\|echec, audio: bluetooth\|telephone, detail?}` |
| `briefing` | `titre`, `message`, `parole` (texte lu), `url`, `attendre_reveil` (facultatifs) | notification lue à voix haute (voix française, écran verrouillé, haut-parleur ou écouteurs) ; boutons **Relire**, **Stop**, **Ouvrir dans Claude** (nouvelle conversation avec « Jarvis, donne-moi le briefing » déjà écrit : Claude présente lui-même le briefing grâce à l'outil `briefing` de Jarvis. Lien `claude.ai/new?q=…` ouvert par l'appli Claude, sinon par le navigateur ; à défaut, message copié, « Collez et envoyez ») ; toucher ouvre `url` (le Kanban). Pendant un réveil, ou avec `attendre_reveil`, la lecture attend l'arrêt de l'alarme (20 min au plus) |

```json
{"type":"notif","titre":"Jarvis","message":"Sauvegarde ratée","priorite":"haute"}
{"type":"reveil","id":"r-1761198600","heure":7,"minute":30,"timestamp":1761198600,"libelle":"Chantier Dupont"}
{"type":"annuler_reveil","id":"r-1761198600"}
```

`timestamp` prime sur `heure`/`minute` ; sans lui, c'est la prochaine fois qu'il est `heure:minute` (heure du
téléphone) après l'envoi. Un réveil dont l'heure est passée est ignoré. Un message qui n'est pas du JSON
s'affiche tel quel comme notification (titre et priorité ntfy).

Le sujet fait office de mot de passe : quiconque le connaît peut envoyer des messages. Choisir un nom long et aléatoire.

**Chiffrement de bout en bout** : une fois l'appli liée à Jarvis (« Lier à Jarvis »), elle récupère une clé
(`GET /api/ntfy/cle`, avec le serveur et le sujet) et Jarvis chiffre chaque message : corps
`{"chiffre": base64(iv 12 octets | texte | tag 16 octets)}`, AES-256-GCM. ntfy.sh ne voit plus le contenu.

## Développer

Kotlin, API Android seules, plus les services Google (lecteur de QR code, Wearable Data Layer) et, sur la montre, les bibliothèques `androidx.wear` de la tuile et du cadran. `gradle assembleRelease` (Gradle 8.11, JDK 17, SDK 35).
Chaque push sur `main` compile, teste, signe et publie une Release (`.github/workflows/apk.yml`) ;
secrets du dépôt : `KEYSTORE_B64`, `KEYSTORE_PASSWORD`, `KEY_PASSWORD`, `KEY_ALIAS`.
