#!/bin/sh
# Fetches the newest controller layouts for the Linux version (see pc/src/main/kotlin/.../pc/Gamepad.kt).
# Run it from the repository's top folder now and then; commit the file it changes.
set -e
out=pc/src/main/resources/gamecontrollerdb.txt
new=$(mktemp)
curl -fsS https://raw.githubusercontent.com/mdqinc/SDL_GameControllerDB/master/gamecontrollerdb.txt -o "$new"
{ sed -n '/^#/p;/^#/!q' "$out"; grep 'platform:Linux' "$new"; } > "$out.tmp"
mv "$out.tmp" "$out"; rm -f "$new"
echo "$(grep -c 'platform:Linux' "$out") layouts in $out"
