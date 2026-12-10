# Claude pour la box Ottocast

Petite appli Android qui ouvre claude.ai en plein écran, avec le micro autorisé.
Elle embarque GeckoView (moteur de Firefox) : elle ne dépend pas de la WebView système de la box, trop ancienne pour claude.ai.
Seul claude.ai s'ouvre dans l'appli, et uniquement en HTTPS.

- Compilation automatique par GitHub Actions à chaque envoi : onglet Actions, puis l'artefact « Claude-box-apk ».
- Connexion : utiliser « Continuer avec l'e-mail » (Google bloque la connexion Google dans une WebView).
- Les liens hors claude.ai s'ouvrent dans Firefox, ou à défaut dans le navigateur par défaut.
- La clé de signature est dans `keystore/` (dépôt privé uniquement) pour que les mises à jour s'installent par-dessus.

## Fonctions (0.4)
- Hors réseau : page « tunnel » avec nouvel essai toutes les 5 s.
- Rouvre la dernière conversation ; « Partager vers Claude » depuis les autres applis.
- Version courte de chaque réponse publiée comme titre en cours (affichage tableau de bord via la box).
- Thème clair/sombre suivant le mode nuit d'Android ; texte agrandi.
- Bouton « mode vocal » sur le bord droit.
- Numéro de version : `appVersion` dans `app/build.gradle` ; historique dans `CHANGELOG.md`.
