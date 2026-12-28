#!/bin/sh
# Puts the page and the prototype's web build together in build/site.
# Run ./gradlew :prototype:wasmJsBrowserDistribution first.
set -eu
cd "$(dirname "$0")/.."
web=prototype/build/dist/wasmJs/productionExecutable
rm -rf build/site
mkdir -p build/site/demo
cp site/index.html logo/logo-on-dark.svg logo/icon-small.svg logo/icon-touch.png build/site/
cp "$web"/index.html "$web"/*.mjs "$web"/*.css "$web"/*.wasm "$web"/icons.svg "$web"/icon-small.svg "$web"/icon-touch.png "$web"/mark-on-dark.svg "$web"/version.txt "$web"/land.geojson "$web"/epsg.txt build/site/demo/
# The DTED files that the demo loads when someone chooses to see terrain.
cp -R "$web/terrain" "$web/dted0" build/site/demo/
# The nautical chart that the demo shows as an example.
cp -R "$web/charts" build/site/demo/
# The tiles of the Blue Marble, which the demo also loads only when it shows them.
cp -R "$web/bluemarble" build/site/demo/
# The military symbols, which the demo loads by itself after the map.
symbols=vendors/@armyc2.c5isr.renderer/mil-sym-ts-web
mkdir -p "build/site/demo/$symbols"
cp "$web/$symbols/C5Ren.mjs" "$web/$symbols/LICENSE" "build/site/demo/$symbols/"

# Browsers keep each file for ten minutes, so after a release they could run a new page with old code.
# A version in every address, made from the contents of all files, lets a page load only what belongs to it.
cd build/site
version=$(find . -type f | LC_ALL=C sort | xargs cat | git hash-object --stdin | cut -c1-12)
pages="index.html $(find demo -maxdepth 1 -name '*.html' -o -maxdepth 1 -name '*.mjs')"
for file in $(find demo \( -name terrain -o -name dted0 -o -name bluemarble \) -prune -o -type f ! -name '*.html' ! -name LICENSE -print); do
  name=$(basename "$file" | sed 's/\./\\./g')
  sed -i.bak -E "s~([\"'\`/])$name([\"'\`#])~\1$(basename "$file")?v=$version\2~g" $pages
done
find . -name '*.bak' -exec rm {} +
