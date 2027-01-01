# Cosmetic Denicker

A [Prism](https://github.com/MonsterMilo/prism) plugin that watches the cosmetics nicked players use
in Bed Wars and, after the game, asks [Aurora](https://api.bordic.xyz) which players own them.

While you're in a Bed Wars game it reads the packets cosmetics show up in: kill effects, projectile
trails, kill messages, death cries, victory dances, glyphs, wood skins, and island cosmetics
(shopkeeper skins, toppers, figurines). Each nick gets what was seen, marked sure or maybe. When the
game ends it lists the game's nicks with a Search button. Search sends the cosmetics, plus the
nick's finals and beds when kill messages showed them, to Aurora and lists every player it gives,
closest first, each one a button that looks them up. Players who left a Bed Wars lobby right as the nick
joined your pregame come first.

It never runs Hypixel commands and never looks at `/profile`. To block nicks (so they show their real name
once they change nick), turn on Auto block nicks in Prism's Nicks.

## Install

1. Prism 0.52.0 or newer.
2. Download `cosmetic-denicker.jar` from the [latest release](https://github.com/MonsterMilo/prism-cosmetic-denicker/releases/latest)
   and put it in Prism's plugins folder (or add it from the Prism app).
3. Turn it on in Prism's menu (plugins you add by hand start off).
4. Paste your Aurora key in Prism's Sources and keys to search.

## Use

| Command | What it does |
|---|---|
| `/cd` or `/cd list` | Nicks from your last game and saved nicks, with what was seen |
| `/cd search <nick>` | Asks Aurora who has that nick's cosmetics |
| `/cd remove <nick>` | Forgets a saved nick |
| `/cd remove all` | Forgets every saved nick (asks first) |

Nicks with clues are saved, so a nick seen again in a later game adds to what's known. A nick that
Prism's nick finder works out shows its real name and is no longer saved.

## Settings

**After each game**

- Nick list (on): lists the game's nicks and their cosmetics when it ends
- Show guesses (on): includes cosmetics that aren't certain

**Finding nicks**

- Aurora: the key and on/off switch
- Lobby leaves (on): lists players who left a Bed Wars lobby as the nick joined first, if Aurora gave them
  too and they can nick (MVP++). Only for nicks who join after you. It's a hint: many leaves aren't seen.
  Prism's server is asked how long ago the nick joined, nothing else.
- Auto search (off): asks Aurora after each game for nicks with 2 or more cosmetics seen

## Cosmetics data

[`src/main/resources/cosmetics.json`](src/main/resources/cosmetics.json) holds the packet signs for
each cosmetic, from recorded games. Add signs there and make a new release.

## Build

```sh
mkdir -p libs
curl -fsSL -o libs/prism-api.jar https://github.com/MonsterMilo/prism/releases/download/v0.52.0/prism-api.jar
gradle build      # runs the self test, makes build/libs/cosmetic-denicker.jar
```

`tests/fake-game.sh /path/to/prism` runs the plugin in Prism's stand-in game on Linux (a game with
a nick, a death cry packet, the list after the game, `/cd`), using a Prism checkout.

## License

MIT
