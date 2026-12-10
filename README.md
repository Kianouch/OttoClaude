# OttoClaude

> Projet personnel, **non officiel**, sans lien avec Anthropic ni Ottocast. « Claude » est une marque d'Anthropic.

OttoClaude est une appli Android qui ouvre claude.ai en plein écran sur la box Ottocast P3 Pro d'une Renault Captur, avec le micro et le mode vocal.

## Objectif

Discuter avec Claude directement sur l'écran de la voiture. Aucune solution existante ne marchait :

- **L'appli Claude officielle** boucle à la connexion : la box n'est pas certifiée Play Protect par Google.
- **Chrome** affiche bien claude.ai, mais ne propose pas d'« installer » le site comme une appli (le lanceur Ottocast ne le permet pas), et la demande de micro est bloquée.
- **Les « web apps » (Native Alpha, Hermit)** affichent le site mais ne transmettent pas le micro.
- **Une première version maison (0.1)** utilisait le moteur web d'Android de la box : claude.ai l'a refusé, trop ancien.

D'où cette appli : elle embarque son propre moteur à jour (GeckoView, celui de Firefox), ne dépend de rien sur la box, et est taillée pour la voiture.

## En bref

- **Seul claude.ai** s'ouvre dans l'appli, en HTTPS uniquement ; les autres liens partent dans Firefox (sinon le navigateur par défaut).
- **Micro** accordé à claude.ai seulement, caméra jamais.
- **Connexion** : « Continuer avec l'e-mail » (Google bloque souvent sa connexion dans les navigateurs intégrés aux applis).
- **Mises à jour** : proposées dans l'appli depuis les [releases](https://github.com/Kianouch/OttoClaude/releases) ; appui long sur le bouton rond pour vérifier.
- **Compilation** automatique par GitHub Actions à chaque envoi sur `main`.
- **Clé de signature** hors du dépôt, fournie par les Secrets GitHub (voir ci-dessous).

## Clé de signature

La compilation lit quatre Secrets du dépôt (Settings > Secrets and variables > Actions) :
`KEYSTORE_BASE64` (le fichier .jks encodé en base64), `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`.
Sans eux, la compilation s'arrête avec « Secret KEYSTORE_BASE64 manquant ».

## Fonctions
- Hors réseau : page « tunnel » avec nouvel essai toutes les 5 s.
- Rouvre la dernière conversation ; « Partager vers Claude » depuis les autres applis.
- Version courte de chaque réponse publiée comme titre en cours (affichage tableau de bord via la box).
- Thème clair/sombre suivant le mode nuit d'Android ; texte agrandi.
- Bouton « mode vocal » sur le bord droit (appui long : vérifier les mises à jour).
- Mise à jour intégrée depuis les releases GitHub.
- Numéro de version : `appVersion` dans `app/build.gradle` ; historique dans `CHANGELOG.md`.

## Historique des versions

### 0.7
- Le projet et l'appli s'appellent désormais **OttoClaude** (nom affiché, dépôt, fichiers APK, identifiant interne `net.kianouch.ottoclaude`).
- Mise à jour intégrée branchée sur le dépôt `Kianouch/OttoClaude`.
- Rien à garder des versions « Claude-box » : désinstaller l'ancienne appli si elle est présente.

### 0.6
_(versions 0.1 à 0.6 publiées sous le nom « Claude-box »)_
- Mise à jour intégrée : au lancement (une fois par jour), l'appli regarde la dernière release GitHub et propose de l'installer.
- Appui long sur le bouton rond : vérifier les mises à jour tout de suite.
- Chaque version compilée est publiée comme release GitHub (v0.6, v0.7…) avec son APK et son empreinte SHA-256.
- Android n'installe une mise à jour que si elle est signée avec la même clé : une APK piégée serait refusée.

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
