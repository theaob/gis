#!/bin/sh
# Loads the Blue Marble tiles of the demo from NASA GIBS, unchanged. They cover the world up to level 4,
# where a pixel is 4 km wide at the equator.
set -eu
target="$(dirname "$0")/../prototype/src/commonMain/resources/bluemarble"
server=https://gibs.earthdata.nasa.gov/wmts/epsg4326/best/BlueMarble_ShadedRelief_Bathymetry/default/500m
# Level, last row and last column.
for level in "0 0 1" "1 1 2" "2 2 4" "3 4 9" "4 9 19"; do
  set -- $level
  for row in $(seq 0 "$2"); do
    curl -sSf --retry 3 --create-dirs -o "$target/$1/$row/#1.jpeg" "$server/$1/$row/[0-$3].jpeg"
  done
done
