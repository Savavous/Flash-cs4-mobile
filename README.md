# Flash CS4 Mobile — état réel du projet

## Où on en est : étape 1/8 (moteur de pinceau) — fonctionnelle et testée, PAS encore une application

**Il n'existe pas d'APK.** L'environnement de développement utilisé n'a ni SDK Android ni accès réseau
(pas de Gradle/Kotlin téléchargeables). Rien d'Android n'a donc été compilé ni exécuté.
Ce qui existe et a été exécuté : le moteur de pinceau, en Java pur sans dépendance Android,
appelable tel quel depuis Kotlin / Jetpack Compose.

## Architecture du moteur (`engine/`)

| Fichier | Rôle |
|---|---|
| `OneEuro2D` | Filtre « 1€ » : anti-tremblement à basse vitesse, faible retard à haute vitesse |
| `BrushEngine` | Session de geste : aperçu live O(1) par point + ajustement final au relevé |
| `BezierFitter` | Ajustement de cubiques (Schneider) avec terme d'erreur sur l'épaisseur, poignées bornées |
| `BrushStroke` | Modèle **vectoriel éditable** (cubiques + rayon variable) et tessellation dépendante du zoom |
| `BrushParams` | Taille, couleur, pression, lissage, angle de coin |

Principes retenus :
- Le projet conserve les **cubiques**, jamais un raster. Le contour rempli est régénéré à chaque zoom.
- Le contour est une **union de polygones de même orientation** (règle non-zero), ce qui garantit l'absence de trous
  dans les boucles serrées et aux coins. Les coins vifs sont détectés et conservés (jointure ronde).
- Sans pression : épaisseur strictement constante.
- Aperçu pendant le geste : capsules rondes le long d'une courbe lissée (aucun point visible entre segments) ;
  à construire côté Android sur un calque bitmap incrémental pour éviter de redessiner tout le trait.

## Mesures réelles (`engine/run_tests.sh`, entrées synthétiques avec vérité terrain)

Vérification raster contre l'union exacte de disques le long de la ligne centrale
(trou/excès = pixel à plus d'1 px du bord) :

| Scénario | Trous | Excès |
|---|---|---|
| Cercle rapide (900 px/s, 120 Hz) | 0 | 0 |
| Spirale serrée (cœur de rayon 4 pour un pinceau de 18) | 0 | 0 |
| Zigzag à coins aigus | 0 | 0 |
| Huit (auto-intersection) | 0 | 0 |
| Boucles cursives (épaisseur 30, boucles de ~8 px) | 0 | 0 |
| Zoom ×1, ×4, ×16, ×64 | 0 | 0 |

Autres mesures :
- Ligne lente avec bruit tactile simulé (σ = 0,6 px) : écart brut 0,62 px RMS → tracé final 0,34 px RMS
  (lissage 0,5), 0,25 px RMS (lissage 0).
- Performance : `add()` ≈ 0,2 µs en moyenne et p99 < 0,4 µs, identique à 10 000 et 100 000 points
  (pas de ralentissement sur les longs traits). Un trait de 100 000 points est ajusté en ~170 ms,
  tessellé en ~20 ms. Les pics isolés (max ~70 µs) sont à confirmer sur appareil (GC/JIT).
- Pression : erreur de rayon max 0,53 pour un rayon max de 17.
- Zoom ×64 : 3 214 sommets, 0,8 ms.

## Limites connues (honnêtes)

- **Entrées très rapides et clairsemées** : à 2600 px/s échantillonné à 60 Hz (un point tous les 43 px),
  le tracé final s'écarte de la vérité de ~10 px au pire (7 px à 120 Hz). L'information entre deux points
  n'existe pas ; sur appareil, il faudra exploiter les points historiques (`MotionEvent.getHistoricalX`)
  et la prédiction de mouvement pour réduire cet écart.
- **Écart au sommet des coins** : 3 à 8 px selon la vitesse (le filtre arrondit légèrement les coins et
  l'échantillonnage les rate). À affiner (corriger le retard du filtre à l'approche d'un coin).
- **Cœur de spirale minuscule** : le filtre écrase les cercles plus petits que ~5 px (écart 3,5 px).
- Le comportement de **fusion des tracés qui se croisent** (formes Flash fusionnées/découpées selon la couleur)
  appartient au modèle de scène (étape 3) et n'est pas encore implémenté. Ici seule l'auto-intersection
  d'un même trait est gérée.
- **« Même sensation que Flash CS4 »** n'est pas vérifiable sans appareil ni comparaison côte à côte.
  Les mesures prouvent la propreté géométrique, pas le ressenti. Réglages à ajuster sur un vrai stylet :
  `minCutoff`, `beta`, `smoothing`.
- La pression n'a été testée qu'avec des valeurs simulées, aucun stylet réel.

## Pas encore fait (rien de ceci n'existe)

Gomme, Pencil, Selection, Subselection, Line, Rectangle, Oval, Paint Bucket, Eyedropper, Hand, Zoom ;
calques, timeline, onion skin, tweens ; format de projet, sauvegarde, undo/redo ; import d'images,
exports PNG/GIF/vidéo ; interface Compose ; projet Gradle Android ; APK.

## Lancer les tests

```
cd engine && ./run_tests.sh      # Java 17+ et Python 3 (numpy, scipy, pillow)
```
Les rendus sont écrits dans `engine/out/` (`*.png` : noir = tracé, cyan = ligne centrale ajustée,
rouge = points saisis, vert = jonctions de cubiques).

## Prochaine étape

Construire le projet Android (module `app` Kotlin + Compose, vue de dessin personnalisée branchée sur
`BrushEngine`, calque d'aperçu incrémental, `MotionEvent` historiques + pression/stylet) — à compiler
sur une machine disposant du SDK Android, ou ici si l'accès aux dépôts Gradle/SDK est autorisé.

---

## Mise à jour — style « Flash CS4 » du pinceau

Constat : le premier jet était un pinceau rond lissé partout. Les tracés Flash CS4 (capture de référence) ont :
des segments quasi droits entre des coins vifs **en pointe**, des courbes douces seulement où le geste est doux,
et des extrémités effilées. Changements :

- **Coins vifs (miter)** : détection de coins plus sensible (seuil lié au Smoothing), jointure en pointe
  jusqu'à une limite (`miterLimit`, 6 par défaut), biseau au-delà.
- **Position des coins corrigée** : le filtre arrondit les coins ; le sommet est recalculé à l'intersection des
  deux droites ajustées de part et d'autre. Écart au vrai sommet : 3–8 px → 0,1–0,6 px (tests synthétiques).
- **Smoothing 0–100** (défaut 41, comme la capture) : plus bas = plus fidèle, plus haut = plus simplifié.
- **Pointes** aux deux extrémités (curseur, 0 = extrémités rondes pleines). Au départ elles sont visibles en direct ;
  la pointe finale et les coins vifs apparaissent au relevé, comme Flash qui remplace le trait brut à la fin.

Limites : les épingles à cheveux presque parallèles (angle < ~12° entre les deux droites) ne peuvent pas être
repositionnées avec précision. Les courbes très rapides échantillonnées à 60 Hz produisent de faux coins.
Rien de tout cela ne remplace un essai sur appareil pour ajuster le ressenti.

## Mise à jour — 12 outils, pinceau plus lisse (état honnête)

**Testé automatiquement (banc Java, CI) :** pinceau (lissage continu, crochets de fin/début supprimés, coins vifs, pointes),
formes (aires rectangle/ovale), gomme vectorielle (coupe exacte au bord du disque), ancres/poignées, tests de touche, annuler/rétablir.

**Compilé en CI mais NON testé sur appareil :** toute l'interface (barre d'outils, 12 outils, panneau de propriétés,
sélecteur de couleurs), le ressenti du pinceau au doigt/stylet, la pression du stylet.

**Limites connues :** le pot de peinture ne remplit qu'une forme fermée seule (pas une zone délimitée par plusieurs traits) ;
l'aperçu en direct du pinceau est arrondi, les coins vifs apparaissent au relâchement ; pas encore de calques, ligne de temps,
sauvegarde ni export (étapes suivantes).
