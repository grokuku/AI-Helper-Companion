# Clé de signature stable — option B (versionnée dans le dépôt)

Ce dossier contient la clé qui signe **tous** les APK « test » (build `debug`)
produits par la CI (`.github/workflows/android.yml`), afin qu'ils s'installent
par-dessus l'application déjà installée sur le téléphone (même signature →
mise à jour en place, sans désinstallation).

| Fichier | Contenu |
| --- | --- |
| `aih.keystore.b64` | le keystore PKCS12 encodé en base64, **sur une seule ligne** (aucun binaire `.keystore` dans le dépôt) |
| `aih-signing.properties` | l'alias et le mot de passe à utiliser par le workflow |

- **Alias** : `aih`
- **Mot de passe** (store et clé) : `store.password` / `key.password` dans `aih-signing.properties`
- **Type** : PKCS12, RSA 2048, SHA384withRSA, validité 10000 jours
- **DN** : `CN=AI Helper Companion, O=AIH`

> ⚠️ **Cette clé est PUBLIQUE** (le dépôt est public, il n'y a aucun secret
> ici). Elle ne sert qu'à des mises à jour de build de test ; elle ne doit
> **jamais** servir à publier sur le Play Store. Voir la section
> « Stable signing » du `README.md` à la racine pour passer plus tard au
> secret GitHub (option A).

Vérifier localement le contenu :

```bash
tr -d ' \n\r\t' < .github/signing/aih.keystore.b64 | base64 -d > /tmp/aih.keystore
keytool -list -v -keystore /tmp/aih.keystore -storepass '<store.password>' -alias aih
```
