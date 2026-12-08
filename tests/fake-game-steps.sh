# ---- Cosmetic Denicker in the fake game
L="$W/home/logs/prism.log"; O="$W/out.txt"
NICK=1b6c3a4e-5d2f-11ee-8c99-0242ac120002   # a version 1 uuid: a nick
wait_for "$L" "enabled Cosmetic Denicker"
say "/cd"
wait_for "$O" "No nicks seen yet"
echo "ok  enabled, /cd with nothing seen"

# a Bed Wars game: Nicky (a nick) stands at 3 64 4
flag location "mini1 BEDWARS - BEDWARS_FOUR_FOUR Lighthouse"
wait_for "$L" "location .*mini1"
flag tabadd "$NICK Nicky -"
flag system "Protect your bed and destroy the enemy beds."
sleep 1
# Nicky dies and the bat death cry (mob.bat.death, volume 0.8, pitch 100/63) plays where they stood
flag packets "S29PacketSoundEffect 0d6d6f622e6261742e64656174680000001800000200000000203f4ccccd64"
flag system "Nicky was killed by Steve."
wait_for "$L" "Nicky: deathcry deathcry_evil_laugh (sure)"
echo "ok  sound packet read, death cry put on the nick"

# the game ends: the list comes a few seconds later
flag location "lobby1 BEDWARS lobby1 LOBBY -"
wait_for "$L" "location .*lobby1"
for _ in $(seq 1 100); do grep -q "CHAT\[Client thread\].*Nicky" "$O" && break; sleep 0.1; done
grep "CHAT\[Client thread\].*Nicky" "$O" | grep -q "Evil laugh" || fail "no list with Nicky's death cry after the game"
grep -q "BUTTON{[^}]*/cd search Nicky}" "$O" || fail "no Search button"
echo "ok  list after the game, with the death cry and a Search button"

say "/cd list"
sleep 1
[ "$(grep -c "CHAT\[Client thread\].*Nicky" "$O")" -ge 2 ] || fail "/cd list didn't show Nicky"
say "/cd search Nicky"
wait_for "$O" "Aurora"
say "/cd remove Nicky"
wait_for "$O" "Forgot .*Nicky"
grep -q '"nicky"' "$W/home/data/cosmetic-denicker/saved-nicks.json" && fail "Nicky still saved"
echo "ok  /cd list, search without a key, remove"
# reloaded during a Bed Wars game: it starts the game on the client thread and stays loaded
flag location "mini2 BEDWARS - BEDWARS_FOUR_FOUR Lighthouse"
wait_for "$L" "location .*mini2"
mkdir -p "$W/cd2"; (cd "$W/cd2" && unzip -q "$W/home/plugins/cosmetic-denicker.jar" && sed -i 's/^version=.*/version=9.9.9/' plugin.properties && jar cf "$W/cd2.jar" .)
cp "$W/cd2.jar" "$W/home/plugins/cosmetic-denicker.jar"
wait_for "$L" "enabled Cosmetic Denicker 9.9.9"
sleep 1
grep -q "cosmetic-denicker.jar failed to load\|Cosmetic Denicker failed to load" "$L" "$O" && fail "failed to load when reloaded mid-game"
echo "ok  reloaded during a game"
grep -i "exception\|error" "$L" | grep -i "cosmetic" && fail "errors in the log"
echo "ok  Cosmetic Denicker fake game"
