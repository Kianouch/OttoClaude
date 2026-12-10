# Claude pour la box Ottocast

Petite appli Android qui ouvre claude.ai en plein écran, avec le micro autorisé.
Elle embarque GeckoView (moteur de Firefox) : elle ne dépend pas de la WebView système de la box, trop ancienne pour claude.ai.
Seuls claude.ai et l'authentification Anthropic s'ouvrent dans l'appli, et uniquement en HTTPS.

- Compilation automatique par GitHub Actions à chaque envoi : onglet Actions, puis l'artefact « Claude-box-apk ».
- Connexion : utiliser « Continuer avec l'e-mail » (Google bloque la connexion Google dans une WebView).
- Les liens hors claude.ai s'ouvrent dans le navigateur par défaut.
- La clé de signature est dans `keystore/` (dépôt privé uniquement) pour que les mises à jour s'installent par-dessus.
