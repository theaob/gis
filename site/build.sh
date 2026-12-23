#!/bin/sh
# Puts the page and the prototype's web build together in build/site.
# Run ./gradlew :prototype:wasmJsBrowserDistribution first.
set -eu
cd "$(dirname "$0")/.."
web=prototype/build/dist/wasmJs/productionExecutable
rm -rf build/site
mkdir -p build/site/demo
cp site/index.html build/site/
cp "$web"/index.html "$web"/*.mjs "$web"/*.wasm "$web"/land.geojson build/site/demo/
rm -f build/site/demo/importmap-loader.*
