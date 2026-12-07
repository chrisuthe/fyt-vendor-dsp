#!/usr/bin/env bash
# Decompile the vendor's car-374 canbus handler (k0.ec in com.syu.ms) with jadx 1.5.1.
# "simple" mode keeps very large methods (its U2 frame parser is ~11.5k instructions)
# that the default mode skips.
# Point S at a working dir holding jadx/ (the jadx 1.5.1 install) and vendor/ (ms.apk + outputs).
S="${DECOMPILE_WORKDIR:-./scratchpad}"
"$S/jadx/bin/jadx" --no-res --log-level error -m simple --show-bad-code \
  --single-class k0.ec --single-class-output "$S/vendor/ec-simple" "$S/vendor/ms.apk"
echo "done: $(find "$S/vendor/ec-simple" -name '*.java' -exec wc -l {} + | tail -1)"
