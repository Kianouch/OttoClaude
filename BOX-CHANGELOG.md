# Journal des modifications du boîtier (OttoAibox P3 Pro)

Ce fichier liste tout ce qui a été changé sur le boîtier lui-même (pas dans l'application OttoClaude, dont l'historique est dans [CHANGELOG.md](CHANGELOG.md)).

Chaque changement est réversible sans root. Le détail technique complet, les sauvegardes et le script d'annulation sont conservés en privé, hors de ce dépôt.

Boîtier : Ottocast OttoAibox P3 Pro, Android 13, famille de firmware A0611 (Europe).

## 2026-12-15

### Accès à distance
- Première connexion au boîtier par ADB en Wi-Fi (débogage sans fil d'Android), sans écran ni clic sur le boîtier.
- État des lieux enregistré avant toute modification : liste des applications, mémoire, processeur.

### Nettoyage, lot 1
Applications mises en pause (`pm disable-user --user 0`), rien n'est désinstallé :
- `com.qualcomm.qti.devicestatisticsservice`
- `com.qti.qualcomm.mstatssystemservice`
- `com.qualcomm.qti.workloadclassifier`
- `com.facebook.katana` (Facebook)
- `com.google.android.apps.photos` (Google Photos)

Puis optimisation des applications : `pm compile -m speed-profile -a` (256 sur 257 réussies).

### Nettoyage, lot 2 (applications du fabricant)
Les APK ont été sauvegardés avant la mise en pause :
- `com.cartizan.heynano` (assistant Hey Nano)
- `com.cxinventor.file.explorer`
- `com.cartizan.appstore`
- `com.cartizan.guide`
- `com.cartizan.lzylog`
- `com.glgjing.stark` (moniteur processeur)
- `com.chartcross.gpstest`
- `com.ly.factory` (outils d'usine)

### Nettoyage, lot 3 (CloudSIM)
Le boîtier utilise sa propre carte SIM, les services CloudSIM sont donc inutiles :
- `com.ucloudlink.uservice`
- `com.cartizan.simhelper`

Vérifié après coup : la carte SIM reste en service et la 4G est connectée.

### À ne jamais mettre en pause
Ces éléments font fonctionner la barre du bas, la liaison avec la voiture ou l'écran partagé :
`com.android.systemui`, `com.cartizan.ctzpanel`, `com.android.launcher3` (bureau d'origine Ottocast), `com.cartizan.widgetcenter`, `mylink`, `com.ap.play`, `com.goodocom.bttek`, `bluetoothcaller`, `networkupgrade`, `ctzdevice`, `controlserver`, `com.ly.storageservice`.

### Écran partagé (split screen) réparé
- Cause trouvée : le bouton « écran partagé » de la barre du bas envoie un ordre (`com.cartizan.ACTION_SPLIT_SCREEN_APPS`) que seul le bureau d'origine Ottocast sait exécuter, et seulement s'il a été ouvert une fois depuis le démarrage. Avec un autre lanceur comme écran d'accueil, personne n'écoutait.
- Correctif manuel : ouvrir une fois le bureau d'origine après chaque démarrage.
- Correctif automatique : installation de **SplitHelper** (`net.kianouch.splithelper`, 13 Ko, sans écran, sans accès Internet). Au démarrage, il ouvre le bureau d'origine moins d'une seconde puis remet l'application qui était devant. Quand le bouton est pressé, il rouvre le bureau d'origine si besoin et relance l'ordre. Autorisation « afficher par-dessus les autres applis » accordée. Testé sur 5 redémarrages.
- Le sens du découpage suit la forme de l'écran : côte à côte sur un écran large, haut et bas sur l'écran vertical de la voiture.
- Pour l'enlever : désinstaller SplitHelper.

### Réglages
- Animations d'Android réduites de 1 à 0,5 (fenêtres, transitions, animateur).
- Bouton Assistant de la barre du bas : `persist.ctz.dock.custom_app` passe de `com.google.android.apps.googleassistant` à `com.google.android.apps.bard` (Gemini).

### Constats sans modification
- `cnss_diag` (diagnostic Wi-Fi, 15 à 40 % du processeur) est un service système du fabricant : impossible à arrêter sans root.
- Mises à jour automatiques : le boîtier interroge bien le serveur Ottocast au démarrage, qui répond qu'il n'y a pas de version plus récente. Le firmware est à jour.
- Application Claude officielle : la connexion est refusée côté serveur sur ce matériel non certifié par Google. Pas de solution, on utilise OttoClaude.

### Applications
- OttoClaude 0.22 réinstallée depuis la release GitHub. Lancée une fois : pas de plantage. Aucune autorisation accordée et aucune connexion faite à la place du propriétaire.
- Génépi Ops 1.9 installée depuis la release GitHub, avec les mêmes précautions.
- L'écran partagé a été re-testé après ces installations : il marche toujours.

### Bluetooth
- Constat : l'application Home Assistant cherchait des appareils Bluetooth toutes les 8 secondes (mode le plus gourmand, sans filtre). Cela fait environ 900 recherches en 2 heures, et le service Bluetooth occupait environ 14 % du processeur en permanence.
- Correctif : retrait à Home Assistant du seul droit « appareils à proximité / recherche Bluetooth » (`pm revoke … BLUETOOTH_SCAN`). Son droit de connexion Bluetooth est conservé.
- Résultat : le service Bluetooth passe à environ 0,2 % du processeur. Le Bluetooth reste allumé, les appareils appairés sont inchangés et Home Assistant tourne normalement. Torque, le boîtier OBD2 et le téléphone ne sont pas concernés.
- Pour annuler : `pm grant io.homeassistant.companion.android android.permission.BLUETOOTH_SCAN`.

### Accueil du lanceur (projekt.auto)
- Le lanceur n'autorise pas la sauvegarde de ses réglages. Des captures ont donc été faites avant les changements.
- Tuile « Enregistreur numérique » (le boîtier n'a pas de caméra) renommée « Caméras ». Elle ouvre Home Assistant.
- Tuiles personnelles ajoutées : Génépi Ops, Belib' (recharge) et Musique locale (Musicolet).
- Déjà en place, donc pas modifiés : Radio ouvre Podcast Addict, Films ouvre VLC, Store ouvre le Play Store.
- Ordre des tuiles et bouton Assistant vocal : laissés tels quels pour l'instant.

### Sauvegarde automatique
- Un script sur le serveur de la maison sauvegarde chaque semaine la configuration du boîtier, quand celui-ci est joignable : réglages, propriétés, liste et état des applications, autorisations des applications importantes, et toutes les applications installées. Les 5 dernières sauvegardes sont gardées.
- La sauvegarde ne fait que lire : rien n'est écrit sur le boîtier.
- Un script de restauration remet les réglages ci-dessus après une remise à zéro. Il demande une confirmation avant d'agir.

### Écran de démarrage (étude, rien changé)
- L'animation de démarrage est dans une partie du système en lecture seule. La remplacer demanderait de rooter ou de reflasher le boîtier, avec un risque qu'il ne démarre plus. Ce n'est donc pas fait.

### Résultat mesuré
Mémoire utilisée 10 minutes après un démarrage : 2,74 Go (contre 2,9 Go avant). Avec les applications ouvertes, environ 4,4 Go disponibles, alors que la mémoire était presque pleine avant le nettoyage.

## 2026-12-12

- Mise à jour officielle du firmware par carte SD (paquet A0611, environ 15 minutes).
