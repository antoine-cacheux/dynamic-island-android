# Dynamic Island pour Android

Une « Dynamic Island » façon iPhone pour Android (testée sur Pixel / Android 16) : une pilule noire autour de la caméra frontale et une carte flottante détachée pour le contenu déplié.

## Rôle
La pilule donne un **aperçu bref** qui complète Android sans faire doublon. Les notifications des autres applis ne sont jamais désactivées ni modifiées.

## Ce qui s'affiche (une seule information à la fois)
- **Au repos** : petit cercle autour de la caméra.
- **Messages** (WhatsApp, Messenger, Instagram, Signal, SMS, e-mails…) : à l'arrivée d'un message, la pilule affiche **3 s** l'**icône de l'appli** à gauche de la caméra et le **nombre de messages** de cette appli à droite, puis le contenu précédent revient. Jamais de contenu, d'expéditeur ni d'objet, pas de grande notification.
- **Alertes** : un nouveau message (3 s) ou la mise en charge (4 s) remplace le contenu, puis le précédent revient.
- **Infos persistantes** : musique / vidéo, téléchargement. Priorité : musique > téléchargement.
- **Lampe torche** : quand elle est allumée, la pilule le montre (icône + bague d'intensité). Appui : curseur d'intensité et bouton « Éteindre » ; appui long : éteindre.
- **Batterie du téléphone** : alerte brève à 20 % et 10 %, « Chargé » à 100 % ou à la limite de charge. Pendant la charge, un appui sur l'île montre le pourcentage et le temps restant avant charge complète.
- **Écouteurs** : la batterie s'affiche une fois à la connexion (bague façon iOS, style Material), puis en appuyant sur l'île. Pilule repliée : image + bague, sans pourcentage (affiché dans la vue agrandie). Elle reste dans la pilule seulement si elle est faible (seuil réglable, 30 % par défaut). On peut choisir une image pour chaque paire d'écouteurs.

## Gestes
| Geste | Action |
|---|---|
| Appui | agrandir (musique / vidéo : barre de progression réglable, bouton de sortie audio) |
| Double appui | lecture / pause |
| Appui long | ouvrir l'appli concernée (lampe torche : l'éteindre) |
| Balayage gauche / droite | info suivante, en boucle (points de repère dans la vue agrandie ; inactif s'il n'y a qu'une info) |
| Balayage vers le bas | volet de notifications |

La vue agrandie se replie après **5 s** sans interaction.

## Discrétion et confort
- Pas d'alerte de message pour l'appli déjà ouverte.
- Applis exclues : l'île se masque quand elles sont au premier plan (jeux, vidéo…).
- Applis sans alerte de message.
- Heures calmes (par défaut 23 h – 7 h) : aucune alerte brève.
- Tuile Réglages rapides pour activer / désactiver l'île.
- Pilule blanche le temps du réglage, pour vérifier sa position autour de la caméra.
- Boutons de test pour chaque affichage.

## Jamais affiché
Alertes caméra / micro, appels, agenda, activités en direct d'Android (minuteurs, livraisons…). La pilule est masquée quand le téléphone est **verrouillé**, en **plein écran** (vidéo, jeu) et en paysage. Elle se **réduit** autour de la caméra quand le volet de notifications est ouvert.

## Thème
L'appli suit le thème **Material You** du téléphone : couleurs tirées du fond d'écran / de la palette choisie dans *Fond d'écran et style*, et mode clair / sombre. La pilule reste noire (elle se fond avec la caméra), mais tout ce qu'elle contient suit le thème : pastille du nombre de messages, charge, bague de batterie, bouton lecture/pause rond et plein comme le lecteur d'Android, barre de progression, points de la boucle, police Google Sans, coins Material 3 (28 dp). On peut revenir au noir et blanc dans les réglages.

## Permissions
| Permission | Usage |
|---|---|
| Service d'accessibilité | Dessiner autour de la caméra, ouvrir le volet de notifications, connaître le type et la position des fenêtres système (volet ouvert, verrouillage, plein écran). Le contenu des fenêtres n'est jamais lu. |
| Accès aux notifications | Musique en cours, téléchargements, arrivée d'un message (seule l'appli est retenue, lecture seule). |
| Appareils à proximité (facultatif) | Niveau de batterie des écouteurs Bluetooth. |

L'appli **ne demande pas l'accès Internet** : aucune donnée ne quitte le téléphone.

## Compiler
Prérequis : JDK 17+, Android SDK (platform 35, build-tools 35).

```bash
echo "sdk.dir=/chemin/vers/android-sdk" > local.properties
gradle assembleRelease
# APK : app/build/outputs/apk/release/app-release.apk
```

## Installer
1. Play Protect peut bloquer l'installation (appli hors Play Store demandant l'accessibilité) : désactiver temporairement *Play Store → Play Protect → ⚙ → Analyser les applis*, installer, puis réactiver. Ou `adb install`.
2. Infos de l'appli → ⋮ → **Autoriser les paramètres restreints**.
3. Activer le service d'accessibilité puis l'accès aux notifications depuis l'écran de l'appli.
4. Si l'île n'apparaît pas, la ligne « Île : … » en bas de l'écran de l'appli indique pourquoi (service non connecté, masquée…).

## Structure
- `IslandService` — service d'accessibilité qui héberge les fenêtres overlay.
- `IslandView` — pilule, carte flottante, animations, gestes.
- `NotifListener` — sessions média, téléchargements, arrivée des messages (lecture seule).
- `HeadsetMonitor` — batterie et image des écouteurs Bluetooth.
- `MainActivity` — écran de configuration.
- `TorchMonitor` — état et intensité de la lampe torche.
- `BatteryMonitor` — batterie du téléphone (faible, chargé, temps de charge).
- `IslandTile` — tuile Réglages rapides.
- `Palette` — couleurs Material You (teintes système d'Android 12+).
- `Edition` — étapes d'installation et liens avec les services.
