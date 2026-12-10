# Versions

## 0.7
- Le projet et l'appli s'appellent désormais **OttoClaude** (nom affiché, dépôt, fichiers APK, identifiant interne `net.kianouch.ottoclaude`).
- Mise à jour intégrée branchée sur le dépôt `Kianouch/OttoClaude`.
- Rien à garder des versions « Claude-box » : désinstaller l'ancienne appli si elle est présente.

## 0.6
- Mise à jour intégrée : au lancement (une fois par jour), l'appli regarde la dernière release GitHub et propose de l'installer.
- Appui long sur le bouton rond : vérifier les mises à jour tout de suite.
- Chaque version compilée est publiée comme release GitHub (v0.6, v0.7…) avec son APK et son empreinte SHA-256.
- Android n'installe une mise à jour que si elle est signée avec la même clé : une APK piégée serait refusée.

## 0.5
- Nouvelle clé de signature, gardée hors du dépôt (Secrets GitHub) : le dépôt peut devenir public.
- Aucun mot de passe dans le code.
- À l'installation : désinstaller une fois l'ancienne Claude-box (signature différente), puis se reconnecter.

## 0.4
- Page « La Captur est dans un tunnel » quand le réseau manque, avec nouvel essai automatique toutes les 5 s.
- Rouvre la dernière conversation au lancement (au lieu d'en créer une nouvelle).
- Texte agrandi (x1,15) pour la lecture en voiture.
- « Partager vers Claude » : un texte ou un lien partagé depuis une autre appli ouvre une nouvelle conversation pré-remplie.
- Tableau de bord : une version courte de chaque réponse est publiée comme « titre en cours » pendant 30 s.
- Thème clair / sombre de claude.ai calé sur le mode jour / nuit d'Android.
- Bouton rond « mode vocal » sur le bord droit, qui déclenche le mode vocal de claude.ai.
- Petit module interne (extension GeckoView) limité à claude.ai pour faire le pont avec l'appli.

## 0.3
- Seul claude.ai s'ouvre dans l'appli, en HTTPS uniquement.
- Tous les autres liens partent dans Firefox, ou à défaut dans le navigateur par défaut.

## 0.2
- Moteur Firefox (GeckoView) embarqué : l'appli ne dépend plus de la WebView trop ancienne de la box.
- Micro accordé à claude.ai uniquement, caméra jamais autorisée.

## 0.1
- Première version, basée sur la WebView système (refusée par claude.ai : navigateur trop ancien).
