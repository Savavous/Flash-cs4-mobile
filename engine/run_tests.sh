#!/usr/bin/env bash
# Compile le moteur (Java pur) et lance le banc de test. Aucune dépendance externe.
set -euo pipefail
cd "$(dirname "$0")"
rm -rf build out && mkdir -p build out
javac -Xlint:all -d build $(find src -name '*.java')
java -Xss16m -cp build com.flashmobile.engine.BrushTest out
python3 -I tools/check_raster.py out cercle_rapide spirale zigzag huit cursif zoom1 zoom4 zoom16 zoom64
python3 -I tools/check_raster.py out --holes-only flashcoins flashzig
java -Xss16m -cp build com.flashmobile.engine.FeelTest
java -Xss16m -cp build com.flashmobile.engine.ModelTest
