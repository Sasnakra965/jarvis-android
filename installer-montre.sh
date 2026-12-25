#!/usr/bin/env bash
# Installe Jarvis sur la montre Wear OS par le Wi-Fi (débogage sans fil). À lancer depuis un ordinateur Linux ou
# macOS sur le MÊME Wi-Fi que la montre (le PC de Jarvis convient). Relançable sans risque : garde les réglages.
#   bash installer-montre.sh                 dernière version publiée
#   bash installer-montre.sh fichier.apk     un fichier précis
set -euo pipefail
DEPOT=${JARVIS_ANDROID:-Sasnakra965/jarvis-android}
APPLI=fr.jarvis.telephone
DOSSIER="$HOME/.cache/jarvis-montre"
mkdir -p "$DOSSIER"
dire() { printf '\n%s\n' "$*"; }
demander() { local r; read -r -p "$1 " r </dev/tty; printf '%s' "$r" | tr -d '[:space:]'; }
adresse() { # demande jusqu'à obtenir une adresse du genre 192.168.1.42:37123
  local r
  while :; do
    r=$(demander "$1")
    [[ $r =~ ^[0-9]{1,3}(\.[0-9]{1,3}){3}:[0-9]{2,5}$ ]] && { printf '%s' "$r"; return; }
    echo "   Il faut les chiffres exactement comme sur la montre, par exemple 192.168.1.42:37123" >&2
  done
}

ADB=$(command -v adb || true)
[ -n "$ADB" ] || ADB="$DOSSIER/platform-tools/adb"
if ! "$ADB" version >/dev/null 2>&1; then
  dire "📦 Téléchargement de l'outil d'installation d'Android (adb)…"
  case $(uname -s) in Darwin) os=darwin ;; *) os=linux ;; esac
  curl -fL --progress-bar "https://dl.google.com/android/repository/platform-tools-latest-$os.zip" -o "$DOSSIER/adb.zip"
  python3 -m zipfile -e "$DOSSIER/adb.zip" "$DOSSIER"
  chmod +x "$ADB"
fi

APK=${1:-}
if [ -z "$APK" ]; then
  APK="$DOSSIER/jarvis-montre.apk"
  dire "📦 Téléchargement de Jarvis pour la montre…"
  curl -fL --progress-bar "https://github.com/$DEPOT/releases/latest/download/jarvis-montre.apk" -o "$APK" ||
    { echo "❌ La version montre n'est pas encore publiée."; exit 1; }
fi

dire "⌚ Sur la montre : Paramètres › Options de développement › Débogage sans fil (activé)."
echo "   Touche « Associer un nouvel appareil » : un code à 6 chiffres et une adresse s'affichent. Laisse cet écran ouvert."
echo "   (Montre déjà associée à cet ordinateur ? Appuie juste sur Entrée.)"
while :; do
  code=$(demander "   Code à 6 chiffres :")
  [ -z "$code" ] && break
  ou=$(adresse "   Adresse affichée SOUS LE CODE :")
  "$ADB" pair "$ou" "$code" >"$DOSSIER/pair.log" 2>&1 || true
  if grep -q "Successfully paired" "$DOSSIER/pair.log"; then echo "✔ Montre associée"; break; fi
  echo "❌ Association refusée. Le code change à chaque fois : touche encore « Associer un nouvel appareil » et réessaie."
  echo "   ($(tail -1 "$DOSSIER/pair.log"))"
done

dire "⌚ Reviens d'un écran en arrière, sur « Débogage sans fil » : une autre adresse est affichée (les chiffres après « : » sont différents)."
while :; do
  ou=$(adresse "   Adresse de cet écran :")
  "$ADB" disconnect "$ou" >/dev/null 2>&1 || true
  "$ADB" connect "$ou" >"$DOSSIER/connect.log" 2>&1 || true
  grep -q "connected to" "$DOSSIER/connect.log" && break
  echo "❌ Connexion impossible. Même Wi-Fi que cet ordinateur ? Bonne adresse (pas celle du code) ? Écran de la montre allumé ?"
done
montre() { "$ADB" -s "$ou" "$@"; }

if [[ $(montre shell getprop ro.build.characteristics) != *watch* ]]; then
  echo "❌ Cet appareil n'est pas une montre : je n'installe rien."; exit 1
fi
modele=$(montre shell getprop ro.product.model | tr -d '\r')
dire "📲 Installation sur $modele (1 à 2 minutes, garde l'écran allumé)…"
montre install -r "$APK" >"$DOSSIER/install.log" 2>&1 || true
if ! grep -q Success "$DOSSIER/install.log"; then
  if grep -q UPDATE_INCOMPATIBLE "$DOSSIER/install.log"; then
    echo "❌ Une version avec une autre signature est déjà là. Désinstalle Jarvis de la montre (appui long sur l'icône), puis relance."
  else echo "❌ Installation refusée : $(tail -1 "$DOSSIER/install.log")"; fi
  exit 1
fi
montre shell pm grant $APPLI android.permission.RECORD_AUDIO && echo "✔ Micro autorisé"
montre shell am start -n $APPLI/fr.jarvis.montre.MontreActivity >/dev/null
"$ADB" disconnect "$ou" >/dev/null 2>&1 || true
dire "✅ Jarvis est sur ta montre, et il t'écoute : parle !"
echo "   Tu peux maintenant couper « Débogage sans fil » sur la montre : ça économise la batterie."
