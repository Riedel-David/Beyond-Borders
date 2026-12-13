#!/bin/sh
# Subsets the four Inter TTFs in place. Usage: subset_inter.sh <venv-with-fonttools> <dir-with-original-ttfs> <out-dir>
# The originals are Inter 4.001 (see ASSET_SOURCES.md). Kept features: Compose's defaults plus tnum (the theme's only
# fontFeatureSettings), pnum and case; the unused stylistic sets, cv01-14, frac, sups etc. are dropped. Hinting is kept.
set -eu
PY="$1/bin/python"; SRC="$2"; OUT="$3"
FEAT="ccmp,locl,calt,liga,clig,rlig,rclt,kern,mark,mkmk,curs,dist,case,tnum,pnum"
UNI="U+0020-007E,U+00A0-024F,U+02B0-02FF,U+0300-036F,U+0400-052F,U+1E00-1EFF,U+2000-206F,U+20A0-20CF,U+2100-214F,U+2190-21FF,U+2200-22FF,U+25A0-25FF,U+FEFF"
for w in regular medium semibold bold; do
  "$PY" -I -m fontTools.subset "$SRC/inter_$w.ttf" --unicodes="$UNI" --layout-features="$FEAT" \
    --notdef-outline --name-IDs='*' --output-file="$OUT/inter_$w.ttf"
done
