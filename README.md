# Dynamic Island pour Android

Une « Dynamic Island » façon iPhone pour Android (testée sur Pixel / Android 16) : une pilule noire autour de la caméra frontale et une carte flottante détachée pour le contenu déplié.

## Rôle
La pilule donne un **aperçu bref** qui complète Android sans faire doublon. Les notifications des autres applis ne sont jamais désactivées ni modifiées.

## Ce qui s'affiche (une seule information à la fois)
- **Au repos** : petit cercle autour de la caméra.
- **Messages** (WhatsApp, Messenger, Instagram, Signal, SMS, e-mails…) : icône de l'appli + compteur de non-lus. Jamais de contenu, d'expéditeur ni d'objet, pas de grande notification. Disparaît une fois les messages lus.
- **Alertes** : un nouveau message ou la mise en charge remplace le contenu **4 s**, puis le précédent revient.
- **Infos persistantes** : musique / vidéo, téléchargement, météo. Priorité : musique > téléchargement > météo.
- **Écouteurs** : la batterie s'affiche une fois à la connexion (bague façon iOS, style Material), puis en appuyant sur l'île. Elle reste dans la pilule seulement si elle est faible (seuil réglable, 30 % par défaut). On peut choisir une image pour chaque paire d'écouteurs.
- **Météo** : alerte quand une averse, une forte pluie, de la neige, un orage ou des rafales (≥ 70 km/h) arrivent dans l'heure (Open-Meteo).

## Gestes
| Geste | Action |
|---|---|
| Appui | agrandir (musique / vidéo : barre de progression réglable) |
| Appui long | ouvrir l'appli concernée |
| Balayage gauche / droite | info suivante, en boucle (points de repère dans la vue agrandie ; inactif s'il n'y a qu'une info) |
| Balayage vers le bas | volet de notifications |

La vue agrandie se replie après **5 s** sans interaction.

## Jamais affiché
Alertes caméra / micro, appels, agenda, activités en direct d'Android (minuteurs, livraisons…). La pilule est masquée quand le téléphone est **verrouillé**, en **plein écran** (vidéo, jeu) et en paysage. Elle se **réduit** autour de la caméra quand le volet de notifications est ouvert.

## Thème
L'appli suit le thème **Material You** du téléphone : couleurs tirées du fond d'écran / de la palette choisie dans *Fond d'écran et style*, et mode clair / sombre. La vue agrandie de l'île reste sombre (elle prolonge la pilule noire) mais prend la couleur d'accent du thème ; on peut revenir au noir et blanc dans les réglages.

## Permissions
| Permission | Usage |
|---|---|
| Service d'accessibilité | Dessiner autour de la caméra, ouvrir le volet de notifications, connaître le type et la position des fenêtres système (volet ouvert, verrouillage, plein écran). Le contenu des fenêtres n'est jamais lu. |
| Accès aux notifications | Musique en cours, téléchargements, nombre de messages non lus (lecture seule). |
| Appareils à proximité (facultatif) | Niveau de batterie des écouteurs Bluetooth. |
| Position approximative + Internet (facultatif) | Alertes météo : seule la position arrondie à ~5 km est envoyée à Open-Meteo. |

Internet sert **uniquement** aux alertes météo (position approximative vers Open-Meteo). Aucune autre donnée ne quitte le téléphone ; sans l'autorisation de position, rien n'est envoyé.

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
- `NotifListener` — sessions média, téléchargements, nombre de messages non lus (lecture seule).
- `HeadsetMonitor` — batterie et image des écouteurs Bluetooth.
- `WeatherMonitor` — alertes météo (Open-Meteo).
- `MainActivity` — écran de configuration.
- `Palette` — couleurs Material You (teintes système d'Android 12+).
- `Edition` — étapes d'installation et liens avec les services.
