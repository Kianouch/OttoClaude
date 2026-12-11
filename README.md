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
- **Micro** accordé à claude.ai
- **Connexion** : « Continuer avec l'e-mail » (Google bloque souvent sa connexion dans les navigateurs intégrés aux applis).
- **Mises à jour** : proposées dans l'appli depuis les [releases](https://github.com/Kianouch/OttoClaude/releases) ; appui long sur le bouton rond pour vérifier.
- **Compilation** automatique par GitHub Actions à chaque envoi sur `main`.
- **Clé de signature** hors du dépôt, fournie par les Secrets GitHub (voir ci-dessous).

## Clé de signature

La compilation lit quatre Secrets du dépôt (Settings > Secrets and variables > Actions) :
`KEYSTORE_BASE64` (le fichier .jks encodé en base64), `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`.
Sans eux, la compilation s'arrête avec « Secret KEYSTORE_BASE64 manquant ».

## Fonctions

Boutons sur le bord droit, de haut en bas :

| Bouton | Appui | Appui long |
|---|---|---|
| ⚡ Raccourcis | Questions toutes prêtes, contexte voiture, nom de la voiture, **Audio** (micro, sortie, test), **station Total**, **Fonctions automatiques** (activer / couper) | — |
| 🏠 Je rentre | Claude prépare l'appart selon l'arrivée Waze | — |
| 🔊 Haut-parleur | Lecture auto des réponses oui/non (pendant une lecture : stop) | — |
| 🎙️ Mode vocal (orange) | Lance/arrête le mode vocal de claude.ai, musique en pause | Vérifier les mises à jour |

- **Mode conduite** automatique au-delà de 15 km/h : texte et boutons plus grands (lecture seulement via 🔊).
- **Hors réseau** : page « tunnel », nouvel essai toutes les 5 s, question en attente envoyée au retour du réseau.
- **Tableau de bord** : « écoute », « réfléchit », puis la réponse courte ; touches piste suivante/précédente du volant = mode vocal.
- **Liens** : cartes → Waze, le reste → Firefox ; seul claude.ai reste dans l'appli.
- Rouvre la dernière conversation ; « Partager vers Claude » depuis les autres applis ; thème jour/nuit d'Android.
- Numéro de version : `appVersion` dans `app/build.gradle` ; historique ci-dessous et dans `CHANGELOG.md`.

## Alertes Home Assistant

Home Assistant peut faire parler OttoClaude via l'appli compagnon HA installée sur la box :

```yaml
action: script.ottoclaude_annonce
data:
  message: "La porte d'entrée est ouverte."
```

Le script appelle `notify.mobile_app_kianouch_voiture` avec une commande `command_broadcast_intent`
(action `net.kianouch.ottoclaude.ANNOUNCE`, extras `text` et `ts`). Une alerte de plus de 10 min est ignorée.

### Essence basse : station Total

Une automatisation Home Assistant envoie le niveau d'essence à OttoClaude (même appli compagnon, commande
`command_broadcast_intent`) quand il passe sous 10 % ou remonte au-dessus, et à chaque départ tant qu'il est bas :

- action `net.kianouch.ottoclaude.FUEL`, récepteur `net.kianouch.ottoclaude.FuelReceiver` ;
- extras `low` (true/false), `pct`, `moving` (la voiture roule), `ts` ;
- facultatif : `lat`, `lon`, `course`, `speed` (position de la box, si le GPS d'OttoClaude n'en a pas)
  et `dest_lat`, `dest_lon`, `dest_name` (destination connue, pour calculer le détour).

OttoClaude cherche alors la station Total la plus pratique (OpenStreetMap), calcule le détour (OSRM, sans trafic)
par rapport à la destination qu'il connaît, l'annonce et propose « Ajouter l'arrêt » (envoi à Waze). Waze ne donne
pas son itinéraire aux autres applis et n'accepte pas d'étape par lien : après l'arrêt, OttoClaude propose de relancer
la destination d'origine. Aucune position ni adresse n'est écrite dans le journal de diagnostic.

### Itinéraire envoyé par Claude

Le script Home Assistant « Envoyer une navigation » passe la destination à OttoClaude (commande
`command_broadcast_intent`, action `net.kianouch.ottoclaude.NAVIGATE`, récepteur
`net.kianouch.ottoclaude.NavReceiver`, extras `q` = destination en texte, ou `lat` et `lon` + `name`).
OttoClaude ouvre Waze en navigation s'il est à l'écran, sinon il affiche une notification « Y aller avec Waze ».

## Historique des versions

### 0.22
- **Mode vocal : plus de double voix.** Le bouton vocal de l'appli touchait toujours « Utiliser le mode vocal », même pour arrêter : la conversation vocale continuait, l'appli la croyait arrêtée, et elle relisait en plus chaque réponse avec sa propre voix (ou relançait une deuxième session). Désormais l'appli suit l'état réel du mode vocal sur la page, touche « Arrêter » quand il tourne, et ne lit jamais une réponse pendant le mode vocal.
- **Micro coupé pendant que Claude parle** (nouveau, activé par défaut) : le micro de la box entendait la voix de Claude dans les haut-parleurs, claude.ai croyait qu'on lui parlait (« Hein ça… ») et se coupait. Le micro est maintenant mis en silence tant que la voix de Claude sort, puis rallumé aussitôt. On ne peut plus interrompre Claude à la voix ; réglable dans Raccourcis > Fonctions automatiques.
- **Itinéraires de Claude ouverts directement dans Waze** (nouveau) : quand Claude envoie une destination par Home Assistant, l'appli compagnon ne peut pas ouvrir Waze elle-même (Android l'interdit en arrière-plan) et sa notification n'apparaît pas forcément. Home Assistant passe maintenant la destination à OttoClaude (`net.kianouch.ottoclaude.NAVIGATE`), qui ouvre Waze en navigation s'il est à l'écran, sinon affiche une notification « Y aller avec Waze ». La destination sert aussi au calcul du détour vers une station essence.

### 0.21
- **Mode vocal : moteur audio OpenSL ES par défaut.** Le journal de la 0.20 montre que l'erreur « Permission denied » a bien disparu et que la connexion vocale s'établit, mais l'horloge audio de la page reste bloquée dès que le micro est ouvert (le test du son tourne sans micro, se bloque avec). Firefox ouvre alors un flux son + micro couplé avec AAudio, qui ne démarre pas sur la box. L'appli utilise maintenant OpenSL ES, l'autre moteur audio d'Android pris en charge par Firefox. Réglable dans Raccourcis > Audio > Moteur audio (redémarrage de l'appli).

### 0.20
- **Menu « Fonctions automatiques »** (Raccourcis > ⚙️) pour activer ou couper chaque fonction automatique : alertes Home Assistant lues à voix haute, alerte essence (station Total et détour), proposition de reprendre l'itinéraire après la station, mode conduite (texte et boutons agrandis), musique en pause pendant le mode vocal, liens de carte ouverts dans Waze, avis de mise à jour automatique, envoi automatique du journal sur GitHub. Tout est activé par défaut ; le réglage reste sur la box.

### 0.19
- **Essence sous 10 % : station Total.** Quand Home Assistant signale que le réservoir passe sous 10 % (puis à chaque départ tant que c'est le cas), OttoClaude cherche les stations Total (TotalEnergies, Total Access) autour de la voiture, choisit la plus pratique et l'annonce à voix haute, avec une notification (ou une fenêtre si OttoClaude est à l'écran) et un bouton **« Ajouter l'arrêt »** qui l'envoie à Waze. Aussi à la main : Raccourcis > « Station Total la plus pratique ».
- **Détour** : Waze ne laisse aucune appli lire l'itinéraire en cours. Le détour est donc calculé par rapport à la destination qu'OttoClaude a lui-même envoyée à Waze (lien de carte ouvert depuis claude.ai, gardé 4 h) ou que Home Assistant indique (retour à la maison). Sans destination connue : distance et temps jusqu'à la station, en préférant celles devant la voiture. Temps de trajet estimés sans trafic (OSRM), stations d'OpenStreetMap.
- **Reprise de l'itinéraire** : Waze ne permet pas d'ajouter une étape depuis une autre appli. Après l'arrêt à la station, quand la voiture repart, OttoClaude propose de relancer la destination d'origine dans Waze (si elle est connue).
- **Position « Toujours autoriser »** demandée une fois : sans elle, Android coupe le GPS d'OttoClaude quand Waze est à l'écran.

### 0.18
- **Mode vocal : vraie cause trouvée et corrigée.** Le diagnostic ajouté en 0.15 remplaçait quelques fonctions de la page (reprise de l'audio, WebRTC, console) et appelait l'original d'une façon que Firefox interdit entre l'extension et la page (« Permission denied to access property "length" »). Résultat : l'audio de claude.ai ne pouvait jamais démarrer (« suspended »), le mode vocal échouait au lancement (« VoiceSession Failed to start ») puis affichait « Mode vocal déconnecté », et la dictée pouvait échouer aussi. Les fonctions d'origine sont maintenant appelées correctement.
- **Son : retour au comportement d'origine de Firefox** par défaut (la 0.17 changeait aussi l'entrée du micro, et la box a redémarré une fois juste après). Option expérimentale dans Raccourcis > Audio > Sortie du son : « musique », qui ne change que la sortie, pas le micro.
- **Journal conservé** dans un fichier de l'appli : il survit à un plantage ou à un redémarrage de la box, et s'il n'avait pas encore été envoyé, il part sur GitHub 20 s après le démarrage suivant.

### 0.17
- **Mode vocal : mode audio « média »** (nouveau réglage par défaut). Quand claude.ai ouvre le micro avec annulation d'écho, le moteur Firefox basculait le son sur le canal « appel ». Sur la box, ce canal fige l'horloge audio de la page : claude.ai la voyait bloquée (« suspended »), la remplaçait puis abandonnait (« Mode vocal déconnecté »). Désormais le son reste sur le canal musique et le micro sur l'entrée normale ; l'annulation d'écho est faite par le moteur. Réglable dans Raccourcis > Audio > Mode audio (redémarrage automatique de l'appli).
- **Choix du micro retiré** : il ne pouvait pas marcher (le moteur Firefox ne voit qu'un micro, « Default audio input device », et Android n'appliquait ce choix qu'au canal « appel »). Un ancien choix enregistré est annulé au démarrage. Le micro par défaut est celui qui capte le mieux au test.
- L'entrée « Type 28 » s'appelle maintenant **« Référence d'écho »** dans la liste des périphériques.
- **Test du son de la page** (Raccourcis > Audio) : vérifie dans claude.ai que l'horloge audio avance (par défaut, 16 kHz, 24 kHz), joue un bip, puis teste micro + Web Audio comme le mode vocal. Résultat dans le journal.
- **Journal de diagnostic** : envoi sur GitHub (bouton « Envoyer sur GitHub », et automatiquement 35 s après chaque lancement du mode vocal et après le test du son) dans un ticket du dépôt, avec un jeton GitHub saisi une fois dans l'appli (Raccourcis > Audio > Jeton GitHub). Identifiants retirés avant l'envoi. Bouton **Partager** aussi (Gmail ou autre). Journal porté à 200 lignes, avec les avertissements audio de claude.ai et l'état de l'horloge audio.

### 0.16
- **Mode vocal** : le bouton de l'appli (et du volant) simule désormais un vrai toucher sur le bouton vocal du site, au lieu d'un clic en JavaScript. Firefox refusait de démarrer l'audio de la page sans vrai geste (journal : « Audio de la page : suspended » puis « closed »), et claude.ai affichait « Mode vocal déconnecté ».
- **Journal de diagnostic** : position du toucher envoyé, et présence d'un geste utilisateur quand la page démarre son audio.

### 0.15
- **Mode vocal** : la lecture automatique du son est autorisée pour claude.ai. Le moteur Firefox la bloquait par défaut, ce qui peut empêcher la voix de Claude de démarrer, surtout quand le mode vocal est lancé par le bouton de l'appli ou du volant.
- **Journal de diagnostic** enrichi : état de la connexion temps réel (WebRTC), état de l'audio de la page, lecture du son, bouton du site réellement cliqué, autorisations demandées par la page.

### 0.14
- **Barre d'avancement** pendant le téléchargement de la mise à jour (pourcentage et Mo), avec bouton Annuler.
- **Avis de mise à jour automatique** : vérification en arrière-plan toutes les 3 h, même appli fermée. Une notification « OttoClaude X.Y est disponible » ouvre directement la proposition d'installation ; si l'appli est ouverte, la proposition s'affiche tout de suite. Vérification aussi à chaque retour dans l'appli (au plus 1 fois par heure).

### 0.13
- **Journal de diagnostic** (Raccourcis > Audio) : connexions de claude.ai (dont le WebSocket du mode vocal et de la dictée, code de réponse, blocage Cloudflare), erreurs de la page, micro accordé ou refusé. Aucun contenu de conversation n'est lu.

### 0.12
- Le mode conduite **ne lit plus les réponses tout seul** : la lecture à voix haute n'a lieu que si le bouton 🔊 est activé.
- Micro : retour au mode « voix d'appel » par défaut (c'est l'entrée qui capte le mieux sur la box d'après le test) ; le mode « brut » reste disponible dans Audio, en expérimental.

### 0.11
- **Micro brut** (par défaut) : le mode vocal ouvre une entrée micro normale, comme Waze ou Maps, au lieu du mode « voix d'appel » avec annulation d'écho qui ne captait rien sur la box.
- **Écran Audio** (Raccourcis > Audio) : mode micro brut / voix d'appel, choix du périphérique d'entrée et de sortie pour le mode « voix d'appel », liste des périphériques de la box.
- **Test du micro** : essaie chaque micro avec trois types d'entrée et affiche lesquels captent la voix.

### 0.10
- Plus aucune donnée personnelle dans le code : le nom de la voiture du « contexte voiture » se règle dans l'appli (Raccourcis > Nom de la voiture).

### 0.9
- **Alertes proactives de Home Assistant** : HA envoie un message à son appli compagnon sur la box, qui le transmet à OttoClaude ; il est lu à voix haute (musique baissée) et affiché au tableau de bord, même si OttoClaude est fermé.
- Alertes de plus de 10 minutes ignorées (box éteinte entre-temps).
- Côté Home Assistant : script `script.ottoclaude_annonce` + automatisations autonomie basse, porte d'entrée ouverte en ton absence, alarme déclenchée.

### 0.8
- **Lecture à voix haute** des réponses (voix d'Android), activable par le bouton haut-parleur.
- **Musique** : baissée pendant la lecture, mise en pause pendant le mode vocal de claude.ai, puis reprise.
- **Mode conduite** (au-delà de 15 km/h pendant 5 s, via le GPS) : texte et boutons plus grands, réponses lues automatiquement ; fin après 1 min à l'arrêt.
- **Cartes vers Waze** : liens Google Maps, Apple Plans, `geo:` et Waze ouverts directement en navigation Waze (sinon Google Maps).
- **Raccourcis** (bouton éclair) : questions toutes prêtes, modifiables dans l'appli.
- **Contexte voiture** : position et vitesse ajoutées à la question ; Claude va chercher autonomie et trajet dans Home Assistant.
- **Je rentre** (bouton maison) : Claude prépare l'appartement selon l'heure d'arrivée Waze.
- **Question en attente** sur la page tunnel : envoyée automatiquement au retour du réseau.
- **Tableau de bord vivant** : « Claude écoute… », « Claude réfléchit… », puis la réponse courte.
- **Boutons du volant** (piste suivante/précédente) : lancent le mode vocal quand OttoClaude est le média en cours.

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
