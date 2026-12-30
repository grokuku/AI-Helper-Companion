#!/usr/bin/env bash
# ─────────────────────────────────────────────────────────────────────────────
# make-keystore.sh — génère la clé de signature STABLE de AI-Helper-Companion
#
# Pourquoi : la CI GitHub Actions signe l'APK debug avec un debug.keystore
# régénéré à chaque run (runner neuf) → la signature change à chaque build et
# Android refuse la mise à jour (il faut désinstaller/réinstaller). Un keystore
# stable, stocké dans les secrets GitHub, règle le problème.
#
# Ce script crée un keystore PKCS12 (alias « aih », validité 10000 jours) HORS
# du dépôt (dépôt public : aucun secret ne doit y être écrit) puis affiche :
#   - le mot de passe généré,
#   - la valeur base64 à coller dans le secret GitHub ANDROID_KEYSTORE_B64.
#
# Prérequis : un JDK local (commande `keytool`), rien à installer d'autre.
#
# Usage :
#   scripts/make-keystore.sh                 # ~/aih-signing/release.keystore
#   scripts/make-keystore.sh /chemin/out.keystore
#   KEYSTORE_PASSWORD='mon-mot-de-passe' scripts/make-keystore.sh
# ─────────────────────────────────────────────────────────────────────────────
set -euo pipefail

ALIAS="${KEY_ALIAS:-aih}"
VALIDITY="${VALIDITY:-10000}"
KEYSTORE_PATH="${1:-${HOME}/aih-signing/release.keystore}"

if ! command -v keytool >/dev/null 2>&1; then
  echo "ERREUR : 'keytool' introuvable. Installez un JDK (17 de préférence) et relancez." >&2
  exit 1
fi

# Le keystore ne doit jamais lander dans le dépôt (dépôt public).
REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
case "$(cd "$(dirname "$KEYSTORE_PATH")" 2>/dev/null && pwd || echo "$KEYSTORE_PATH")" in
  "$REPO_ROOT"*)
    echo "ERREUR : le keystore ne doit pas être écrit dans le dépôt ($REPO_ROOT)." >&2
    echo "         Choisissez un chemin hors du dépôt, ex. $HOME/aih-signing/release.keystore" >&2
    exit 1
    ;;
esac

if [ -e "$KEYSTORE_PATH" ]; then
  echo "ERREUR : $KEYSTORE_PATH existe déjà — je ne l'écrase pas (une clé perdue = plus de mise à jour possible)." >&2
  echo "         Supprimez-le explicitement ou passez un autre chemin en argument." >&2
  exit 1
fi

# Mot de passe aléatoire (alphanumérique : évite tout problème de quoting dans
# les secrets GitHub, le shell et Gradle). PKCS12 impose le même mot de passe
# pour le store et la clé → on en utilise un seul.
if [ -z "${KEYSTORE_PASSWORD:-}" ]; then
  if command -v openssl >/dev/null 2>&1; then
    KEYSTORE_PASSWORD="$(openssl rand -base64 48 | tr -dc 'A-Za-z0-9' | cut -c1-24)"
  else
    KEYSTORE_PASSWORD="$(head -c 96 /dev/urandom | base64 | tr -dc 'A-Za-z0-9' | cut -c1-24)"
  fi
fi
if [ "${#KEYSTORE_PASSWORD}" -lt 6 ]; then
  echo "ERREUR : KEYSTORE_PASSWORD doit faire au moins 6 caractères (exigence PKCS12)." >&2
  exit 1
fi

mkdir -p "$(dirname "$KEYSTORE_PATH")"
umask 077

keytool -genkeypair \
  -keystore "$KEYSTORE_PATH" \
  -storetype PKCS12 \
  -alias "$ALIAS" \
  -keyalg RSA -keysize 2048 \
  -validity "$VALIDITY" \
  -storepass "$KEYSTORE_PASSWORD" \
  -keypass "$KEYSTORE_PASSWORD" \
  -dname "CN=AI-Helper Companion, OU=AIH, O=AIH, L=Paris, ST=IDF, C=FR"

chmod 600 "$KEYSTORE_PATH"

KEYSTORE_B64="$(base64 < "$KEYSTORE_PATH" | tr -d '\n')"

cat <<EOF

════════════════════════════════════════════════════════════════════════════
Keystore créé : $KEYSTORE_PATH  (alias « $ALIAS », validité ${VALIDITY} jours)
════════════════════════════════════════════════════════════════════════════

1) Créez ces 3 secrets dans GitHub :
   Settings → Secrets and variables → Actions → New repository secret

   ANDROID_KEYSTORE_B64
   ANDROID_KEYSTORE_PASSWORD
   ANDROID_KEY_ALIAS = $ALIAS

2) Mot de passe (à coller dans ANDROID_KEYSTORE_PASSWORD, et aussi dans
   ANDROID_KEY_PASSWORD — ou laissez ANDROID_KEY_PASSWORD vide) :

$KEYSTORE_PASSWORD

3) Contenu base64 à coller dans ANDROID_KEYSTORE_B64 (une seule ligne) :

$KEYSTORE_B64

════════════════════════════════════════════════════════════════════════════
Conservez $KEYSTORE_PATH ET le mot de passe en lieu sûr (gestionnaire de mots
de passe / sauvegarde) : sans eux, plus aucune mise à jour signée n'est possible.
EOF
