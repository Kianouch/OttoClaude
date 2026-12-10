# Claude pour la box Ottocast

Petite appli Android qui ouvre claude.ai en plein écran, avec le micro autorisé.
Elle embarque GeckoView (moteur de Firefox) : elle ne dépend pas de la WebView système de la box, trop ancienne pour claude.ai.
Seul claude.ai s'ouvre dans l'appli, et uniquement en HTTPS.

- Compilation automatique par GitHub Actions à chaque envoi : onglet Actions, puis l'artefact « Claude-box-apk ».
- Connexion : utiliser « Continuer avec l'e-mail » (Google bloque souvent la connexion Google dans les navigateurs intégrés aux applis).
- Les liens hors claude.ai s'ouvrent dans Firefox, ou à défaut dans le navigateur par défaut.
- La clé de signature n'est pas dans le dépôt : elle est fournie par les Secrets GitHub (voir ci-dessous).

## Clé de signature

La compilation lit quatre Secrets du dépôt (Settings > Secrets and variables > Actions) :
`KEYSTORE_BASE64` (le fichier .jks encodé en base64), `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`.
Sans eux, la compilation s'arrête avec « Secret KEYSTORE_BASE64 manquant ».

## Fonctions (0.4)
- Hors réseau : page « tunnel » avec nouvel essai toutes les 5 s.
- Rouvre la dernière conversation ; « Partager vers Claude » depuis les autres applis.
- Version courte de chaque réponse publiée comme titre en cours (affichage tableau de bord via la box).
- Thème clair/sombre suivant le mode nuit d'Android ; texte agrandi.
- Bouton « mode vocal » sur le bord droit.
- Numéro de version : `appVersion` dans `app/build.gradle` ; historique dans `CHANGELOG.md`.

## Historique des versions

### 0.5
- Nouvelle clé de signature, gardée hors du dépôt (Secrets GitHub) : le dépôt peut devenir public.
- Aucun mot de passe dans le code.
- À l'installation : désinstaller une fois l'ancienne Claude-box (signature différente), puis se reconnecter.

### 0.4
- Page « La Captur est dans un tunnel » quand le réseau manque, avec nouvel essai automatique toutes les 5 s.
- Rouvre la dernière conversation au lancement (au lieu d'en créer une nouvelle).
- Texte agrandi (x1,15) pour la lecture en voiture.
- « Partager vers Claude » : un texte ou un lien partagé depuis une autre appli ouvre une nouvelle conversation pré-remplie.
- Tableau de bord : une version courte de chaque réponse est publiée comme « titre en cours » pendant 30 s.
- Thème clair / sombre de claude.ai calé sur le mode jour / nuit d'Android.
- Bouton rond « mode vocal » sur le bord droit, qui déclenche le mode vocal de claude.ai.
- Petit module interne (extension GeckoView) limité à claude.ai pour faire le pont avec l'appli.

### 0.3
- Seul claude.ai s'ouvre dans l'appli, en HTTPS uniquement.
- Tous les autres liens partent dans Firefox, ou à défaut dans le navigateur par défaut.

### 0.2
- Moteur Firefox (GeckoView) embarqué : l'appli ne dépend plus de la WebView trop ancienne de la box.
- Micro accordé à claude.ai uniquement, caméra jamais autorisée.

### 0.1
- Première version, basée sur la WebView système (refusée par claude.ai : navigateur trop ancien).

Le même historique est dans `CHANGELOG.md`.
