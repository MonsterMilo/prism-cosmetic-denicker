#!/usr/bin/env bash
# Runs Cosmetic Denicker in Prism's stand-in game (Linux): Prism's own end-to-end test starts the game with
# Prism injected and this plugin in its plugins folder, then tests/fake-game-steps.sh drives it
# (a Bed Wars game with a nick, a death cry sound packet, the list after the game, /cd).
# Usage: tests/fake-game.sh /path/to/prism   (a Prism checkout; needs Java, Gradle, Rust, python3)
set -euo pipefail
HERE="$(cd "$(dirname "$0")/.." && pwd)"
PRISM="$(cd "${1:?usage: tests/fake-game.sh /path/to/prism}" && pwd)"
RUN="$PRISM/tests/run.sh"
V=$(sed -n 's/.*String VERSION = "\(.*\)".*/\1/p' "$PRISM"/java/core/src/main/java/prism/core/Prism.java | head -1)
# built for the Prism in that checkout, so its version check lets it load
(cd "$PRISM/java" && gradle -q :api:jar)
mkdir -p "$HERE/libs" && cp "$PRISM/java/api/build/libs/prism-api.jar" "$HERE/libs/"
(cd "$HERE" && gradle -q jar -PprismVersion="$V")
OUT="$(mktemp -d)"; trap 'rm -rf "$OUT"' EXIT
cp "$HERE/build/libs/cosmetic-denicker.jar" "$OUT/cosmetic-denicker.jar"
# Prism's test up to its first connection, with this plugin added and short waits, then our steps
STOP=$(grep -n 'echo "ok  connect event' "$RUN" | cut -d: -f1)
HOOK=$(grep -n 'jar cf "$W/home/plugins/hooktest.jar"' "$RUN" | head -1 | cut -d: -f1)
head -n "$STOP" "$RUN" \
  | sed -e "s#^ROOT=.*#ROOT=\"$PRISM\"#" \
        -e "${HOOK}a cp \"$OUT/cosmetic-denicker.jar\" \"\$W/home/plugins/cosmetic-denicker.jar\"" \
        -e 's#-Djava.awt.headless=true#-Dcosmeticdenicker.debug=true -Djava.awt.headless=true#' \
        -e 's#with §fExample§7, §fHookTest#with §fCosmetic Denicker§7, §fExample§7, §fHookTest#' > "$OUT/run.sh"
cat "$HERE/tests/fake-game-steps.sh" >> "$OUT/run.sh"
bash "$OUT/run.sh"
