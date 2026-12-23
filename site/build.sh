#!/bin/sh
# Puts the page and the prototype's web build together in build/site.
# Run ./gradlew :prototype:wasmJsBrowserDistribution first.
set -eu
cd "$(dirname "$0")/.."
web=prototype/build/dist/wasmJs/productionExecutable
rm -rf build/site
mkdir -p build/site/demo
cp site/index.html build/site/
cp "$web"/index.html "$web"/*.mjs "$web"/*.css "$web"/*.wasm "$web"/icons.svg "$web"/land.geojson build/site/demo/
# The DTED files that the demo loads when someone chooses to see terrain.
cp -R "$web/terrain" build/site/demo/
# The military symbols, which the demo loads by itself after the map.
symbols=vendors/@armyc2.c5isr.renderer/mil-sym-ts-web
mkdir -p "build/site/demo/$symbols"
cp "$web/$symbols/C5Ren.mjs" "$web/$symbols/LICENSE" "build/site/demo/$symbols/"
