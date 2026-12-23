# Dynamic Island pour Android

Une « Dynamic Island » façon iPhone pour Android (testée sur Pixel / Android 16) : une pilule noire autour de la caméra frontale et une carte flottante détachée pour le contenu déplié.

## Fonctions
- **Au repos** : petit cercle collé autour de la caméra.
- **Notifications** : carte flottante (icône, titre, texte) ; toucher pour ouvrir l'appli. Respecte « Ne pas déranger ».
- **Musique** (Spotify, YouTube Music, Deezer…) : pochette + égaliseur dans la pilule ; carte avec pochette carrée, titre, progression et commandes.
- **Charge** : éclair + pourcentage au branchement / débranchement.
- **Alarmes de l'Horloge** : carte avec Arrêter / Répéter quand une alarme sonne.
- **Caméra / micro** : point vert (caméra) ou orange (micro) dans la pilule quand une appli les utilise, alerte brève au démarrage, détail au toucher et journal des utilisations dans les réglages. Android ne dit pas quelle appli s'en sert : l'appli indiquée est celle au premier plan à ce moment-là.
- Toucher n'importe où ailleurs referme la carte ; glisser vers le haut aussi.
- Réglages : largeurs, marge autour de la caméra, décalages, durée des notifications, interrupteurs par fonction.

## Deux versions
| | Complète (`DynamicIsland.apk`) | Lite (`DynamicIsland-Lite.apk`) |
|---|---|---|
| Notifications dans l'île | ✅ | ❌ |
| Musique | titre, pochette, progression, commandes | « Lecture en cours » + lecture/pause/suivant (sans titre ni pochette) |
| Charge | ✅ | ✅ |
| Alarmes de l'Horloge | ✅ | ❌ |
| Point caméra / micro + journal | ✅ (avec l'appli au premier plan) | ✅ (sans le nom de l'appli) |
| Autorisations | accessibilité + accès aux notifications | « Afficher par-dessus les autres applis » uniquement |
| Play Protect | bloquée à l'installation hors Play Store | non bloquée par la protection anti-fraude |

Les deux peuvent être installées en même temps (identifiants différents). Compiler : `gradle assembleCompleteRelease` ou `gradle assembleLiteRelease`.

La Lite dessine l'île sous la couche de la barre d'état : les icônes système restent au-dessus, et un toucher sur la pilule peut ouvrir le volet de notifications au lieu de la carte.

## Permissions (version complète)
| Permission | Usage |
|---|---|
| Service d'accessibilité | Seul moyen de dessiner par-dessus la barre d'état. `canRetrieveWindowContent="false"` : aucun contenu d'écran n'est lu. |
| Accès aux notifications | Notifications, musique en cours, alarmes. |

L'appli **ne demande pas l'accès Internet** : aucune donnée ne quitte le téléphone.

## Compiler
Prérequis : JDK 17+, Android SDK (platform 35, build-tools 35).

```bash
echo "sdk.dir=/chemin/vers/android-sdk" > local.properties
gradle assembleRelease
# APK : app/build/outputs/apk/{complete,lite}/release/
```

## Installer
1. Play Protect peut bloquer l'installation (appli hors Play Store demandant l'accessibilité) : désactiver temporairement *Play Store → Play Protect → ⚙ → Analyser les applis*, installer, puis réactiver. Ou `adb install`.
2. Infos de l'appli → ⋮ → **Autoriser les paramètres restreints**.
3. Activer le service d'accessibilité puis l'accès aux notifications depuis l'écran de l'appli.

## Structure
- `IslandService` — service d'accessibilité qui héberge les fenêtres overlay.
- `IslandView` — pilule, carte flottante, animations, gestes.
- `NotifListener` — notifications, sessions média, alarmes.
- `PrivacyMonitor` — détection caméra / micro et journal.
- `MainActivity` — écran de configuration.
