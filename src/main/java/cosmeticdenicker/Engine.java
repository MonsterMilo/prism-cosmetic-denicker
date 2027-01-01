package cosmeticdenicker;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import prism.api.json.Json;

/**
 * Spots the cosmetics nicked players use in Bed Wars: kill effects and bed destroys (what shows up
 * where a final kill or bed break happens), projectile trails, kill message packs, plus the island,
 * death cry, glyph, dance and wood skin clues in {@link Islands}. After the game it lists the nicks
 * with what was seen, and asks Aurora for players with those cosmetics. Client thread only.
 */
final class Engine {
    static final long SIGN_MS = 3000, EARLY_MS = 1000;
    static final double SIGN_BLOCKS = 8, MAX_UP = 60, CLEAR_BLOCKS = 16;
    static final long TRAIL_MS = 3000;
    static final double TRAIL_BLOCKS = 2.5, SHOOTER_BLOCKS = 3;
    static final long TWIN_MS = 150;
    static final int HEAL_POOL_PUFF = 40;
    static final long DANCE_WAIT_MS = 10000;
    static final int SAVED_MAX = 200;
    static final String LOOKUP = "/v3/lookup/players";

    /** Mobs (and lightning, "L") that kill effects and bed destroys spawn where they play, by 1.8 mob id. */
    static final class FxMob {
        final List<String> ids, babyIds, manyIds;
        final String maybe;
        final boolean adultOnly, unnamedOnly, anyCount;
        final int manyAt;

        FxMob(String[] ids, String[] babyIds, String[] manyIds, int manyAt, String maybe, boolean adultOnly, boolean unnamedOnly, boolean anyCount) {
            this.ids = Arrays.asList(ids);
            this.babyIds = babyIds == null ? null : Arrays.asList(babyIds);
            this.manyIds = manyIds == null ? null : Arrays.asList(manyIds);
            this.manyAt = manyAt;
            this.maybe = maybe;
            this.adultOnly = adultOnly;
            this.unnamedOnly = unnamedOnly;
            this.anyCount = anyCount;
        }

        static FxMob of(String... ids) { return new FxMob(ids, null, null, 0, null, false, false, false); }
    }

    static final Map<String, Map<Integer, FxMob>> FX_MOBS = new HashMap<>();
    static final int LIGHTNING = -1;

    static {
        Map<Integer, FxMob> kill = new HashMap<>();
        kill.put(92, FxMob.of("killeffect_cow_rocket"));
        kill.put(90, new FxMob(new String[] {"killeffect_pigsmash"}, null, null, 0, "a pig with no hearts seen - Pig Smash shows hearts too", true, false, false));
        kill.put(94, FxMob.of("killeffect_squid_missile"));
        kill.put(68, FxMob.of("killeffect_guardian_rocket"));
        kill.put(101, FxMob.of("killeffect_bunny_explosion"));
        kill.put(99, new FxMob(new String[] {"killeffect_golemyeet"}, null, null, 0, null, false, true, false));
        kill.put(93, new FxMob(new String[] {"killeffect_hatching_eggs"}, new String[] {"killeffect_chicken_tower"}, null, 0, null, false, false, true));
        kill.put(LIGHTNING, FxMob.of("killeffect_lighting_strike"));
        kill.put(65, new FxMob(new String[] {"killeffect_blood_bats", "killeffect_draculas_flight", "killeffect_batcrux"}, null, null, 0, "several effects use bats", false, false, false));
        FX_MOBS.put("kill", kill);
        Map<Integer, FxMob> bed = new HashMap<>();
        bed.put(90, new FxMob(new String[] {"beddestroy_pig_missile"}, new String[] {"beddestroy_pigsplosion"}, new String[] {"beddestroy_pigsplosion"}, 3, null, false, false, false));
        bed.put(94, FxMob.of("beddestroy_squid_missile"));
        bed.put(LIGHTNING, FxMob.of("beddestroy_lighting_strike"));
        FX_MOBS.put("bed", bed);
    }

    static final Set<Integer> FIREBALLS = new HashSet<>(Arrays.asList(63, 64));
    static final Set<String> FIREBALL_OWN = new HashSet<>(Arrays.asList("explode", "largeexplode", "hugeexplosion", "smoke"));
    static final List<String> FIREBALL_BLAST = Arrays.asList("explode", "largeexplode", "hugeexplosion", "smoke", "largesmoke");
    static final Set<String> COLOURED = new HashSet<>(Arrays.asList("reddust", "mobSpell", "mobSpellAmbient", "note"));
    static final Set<Integer> TRAIL_SKIP_ITEMS = new HashSet<>(Arrays.asList(264, 265, 266, 388));

    /** 1.8 object and mob type numbers -> names, as the signs name them. */
    static final Map<Integer, String> OBJECT_KINDS = new HashMap<>(), MOB_KINDS = new HashMap<>();
    static final Map<String, String> KIND_ALIASES = new HashMap<>();
    static final Set<String> OBJECTS = new HashSet<>(Arrays.asList("armor stand", "firework", "tnt", "xp orb", "falling block",
            "item", "snowball", "fireball", "small fireball", "egg", "arrow"));
    static final Map<String, Integer> SHOT_TYPES = new HashMap<>();

    static {
        Object[] o = {1, "boat", 2, "item", 10, "minecart", 50, "tnt", 51, "ender_crystal", 60, "arrow", 61, "snowball", 62, "egg",
            63, "fireball", 64, "small_fireball", 65, "ender_pearl", 66, "wither_skull", 70, "falling_block", 71, "item_frame",
            72, "eye_of_ender", 73, "potion", 75, "xp_bottle", 76, "firework_rocket", 77, "leash_knot", 78, "armor_stand", 90, "fishing_hook"};
        for (int i = 0; i < o.length; i += 2) OBJECT_KINDS.put((Integer) o[i], (String) o[i + 1]);
        Object[] m = {50, "creeper", 51, "skeleton", 52, "spider", 53, "giant", 54, "zombie", 55, "slime", 56, "ghast", 57, "zombie_pigman",
            58, "enderman", 59, "cave_spider", 60, "silverfish", 61, "blaze", 62, "magma_cube", 63, "ender_dragon", 64, "wither",
            65, "bat", 66, "witch", 67, "endermite", 68, "guardian", 90, "pig", 91, "sheep", 92, "cow", 93, "chicken", 94, "squid",
            95, "wolf", 96, "mooshroom", 97, "snow_golem", 98, "ocelot", 99, "iron_golem", 100, "horse", 101, "rabbit", 120, "villager"};
        for (int i = 0; i < m.length; i += 2) MOB_KINDS.put((Integer) m[i], (String) m[i + 1]);
        String[] a = {"firework rocket", "firework", "fireworks rocket", "firework", "primed tnt", "tnt", "experience orb", "xp orb",
            "falling sand", "falling block", "large fireball", "fireball"};
        for (int i = 0; i < a.length; i += 2) KIND_ALIASES.put(a[i], a[i + 1]);
        SHOT_TYPES.put("arrow", 60);
        SHOT_TYPES.put("snowball", 61);
        SHOT_TYPES.put("egg", 62);
        SHOT_TYPES.put("fireball", 63);
        SHOT_TYPES.put("small fireball", 64);
    }

    /** One kind of cosmetic: Aurora's field, the ids' prefix, its label and short tag. */
    static final class Kind {
        final String key, field, prefix, label, tag;

        Kind(String key, String field, String prefix, String label, String tag) {
            this.key = key;
            this.field = field;
            this.prefix = prefix;
            this.label = label;
            this.tag = tag;
        }
    }

    static final Map<String, Kind> KINDS = new LinkedHashMap<>();

    static {
        String[][] k = {
            {"effect", "activekilleffect", "killeffect_", "Kill effect", "Kill"},
            {"bed", "activebeddestroy", "beddestroy_", "Bed destroy", "Bed"},
            {"trail", "activeprojectiletrail", "projectiletrail_", "Trail", "Trail"},
            {"killmsg", "activekillmessages", "killmessages_", "Kill messages", "Msg"},
            {"deathcry", "activedeathcry", "deathcry_", "Death cry", "Cry"},
            {"dance", "activevictorydance", "victorydance_", "Victory dance", "Dance"},
            {"glyph", "activeglyph", "glyph_", "Glyph", "Glyph"},
            {"npc", "activenpcskin", "npcskin_", "Shopkeeper", "NPC"},
            {"topper", "activeislandtopper", "islandtopper_", "Island topper", "Topper"},
            {"figurine", "active_figurine", "figurine_", "Figurine", "Fig"},
            {"wood", "activewoodtype", "woodSkin_", "Wood skin", "Wood"},
        };
        for (String[] r : k) KINDS.put(r[0], new Kind(r[0], r[1], r[2], r[3], r[4]));
    }

    /** Two different ones seen for sure: they use Random. */
    static final Set<String> RANDOM_KINDS = new HashSet<>(Arrays.asList("effect", "bed", "trail", "deathcry", "dance", "glyph"));

    // ------------------------------------------------------------------ state

    static final class Clue {
        List<String> ids;
        boolean sure, carried, random;
        String why;
        int count;

        Clue(List<String> ids) { this.ids = ids; }
    }

    static final class Nick {
        final String name;
        final UUID uuid;
        /** kind -> ids joined with | -> clue. */
        final Map<String, Map<String, Clue>> clues = new LinkedHashMap<>();
        Set<String> killPacks;
        boolean killConflict;
        final Map<String, Integer> numbers = new HashMap<>();
        /** Who left a lobby as they joined, by account id. */
        final Map<String, Leaves.Left> left = new LinkedHashMap<>();
        String real;
        boolean saved;
        long seq;

        Nick(String name, UUID uuid) {
            this.name = name;
            this.uuid = uuid;
        }
    }

    /** A final kill, bed break or victory: what shows up near it is counted. */
    static final class Event {
        final String kind;   // kill, bed, dance
        boolean fin;
        String owner, victim, mobMaybe;
        final long at;
        Pos pos, me;
        final Map<String, Integer> features = new HashMap<>();
        long window = SIGN_MS, early = EARLY_MS;
        boolean custom;
        double radius = SIGN_BLOCKS, minUp = -5, maxUp = MAX_UP;

        Event(String kind, long at) {
            this.kind = kind;
            this.at = at;
        }
    }

    static final class Recent {
        final String key;
        final Pos pos;
        final int count;
        final long at;

        Recent(String key, Pos pos, int count, long at) {
            this.key = key;
            this.pos = pos;
            this.count = count;
            this.at = at;
        }
    }

    static final class Shot {
        final int id, type;
        String shooter;
        long at;
        Pos start;
        double vx, vy, vz;
        Pos known;
        long knownAt;
        boolean merged;
        final Map<String, Integer> seen = new HashMap<>(), packing = new HashMap<>();
        final Map<Long, Integer> hv = new HashMap<>();

        Shot(int id, int type) {
            this.id = id;
            this.type = type;
        }
    }

    static final class Mob {
        final int id, type;
        final Pos pos;
        final long at;

        Mob(int id, int type, Pos pos, long at) {
            this.id = id;
            this.type = type;
            this.pos = pos;
            this.at = at;
        }
    }

    static final class MobMeta {
        boolean baby, named;
    }

    static final class Item {
        final Pos pos;
        boolean done;
        Integer num;

        Item(Pos pos) { this.pos = pos; }
    }

    static final class Game {
        final Map<String, Nick> nicks = new HashMap<>();
        final List<String> order = new ArrayList<>();
        List<Event> events = new ArrayList<>();
        ArrayDeque<Recent> recent = new ArrayDeque<>();
        Map<Integer, Shot> flying = new LinkedHashMap<>();
        Map<String, Pos> lastPos = new HashMap<>();
        Map<String, Object[]> breaking = new HashMap<>();
        final List<Mob> mobs = new ArrayList<>();
        final Map<Integer, MobMeta> mobMeta = new HashMap<>();
        Long endAt, startAt, overAt;
        String mode;
        boolean solo;
        Islands.State x;
        final Leaves.State joins = new Leaves.State();
    }

    final Env env;
    final Data d;
    final Islands islands;
    final Leaves leaves = new Leaves(this);
    Game game, lastGame;
    final List<Game> recentGames = new ArrayList<>();
    final Map<Integer, Item> items = new HashMap<>();
    /** Saved nicks (lowercase name -> nick): every unresolved nick stays until it's found or removed. */
    final Map<String, Nick> saved = new LinkedHashMap<>();
    long savedSeq;
    boolean hinted;
    private final List<Template> templates = new ArrayList<>();
    /** Searches running, by lowercase nick. */
    final Set<String> searching = new HashSet<>();

    Engine(Env env, Data d) {
        this.env = env;
        this.d = d;
        for (Map.Entry<String, List<String>> e : d.killPacks.entrySet()) {
            for (String line : e.getValue()) templates.add(new Template(e.getKey(), line.startsWith("{BED}"), compile(line)));
        }
        this.islands = new Islands(this);
        loadSaved();
    }

    long now() { return env.now(); }

    static String lower(String s) { return s == null ? "" : s.toLowerCase(Locale.ROOT); }

    static String plain(String s) { return s == null ? "" : s.replaceAll("§.", ""); }

    static char uuidVersion(UUID u) { return u == null ? 0 : Character.forDigit(u.version(), 16); }

    String meName() {
        Env.P me = env.me();
        return me == null ? null : me.name;
    }

    Pos mePos() {
        Env.P me = env.me();
        return me == null ? null : me.pos;
    }

    /** A real player's position by name, or null. */
    Pos playerPos(String name) {
        for (Env.P p : env.players()) if (p.name.equalsIgnoreCase(name)) return p.pos;
        return null;
    }

    String realNameOf(String nick) { return nick == null ? null : env.realName(nick); }

    // ------------------------------------------------------------------ nicks

    boolean isNick(String name, UUID uuid) {
        if (name == null || name.equals(meName())) return false;
        return uuidVersion(uuid) == '1';
    }

    Nick noteNick(Game g, String name, UUID uuid) {
        if (g == null || !isNick(name, uuid)) return null;
        String key = lower(name);
        Nick n = g.nicks.get(key);
        if (n == null) {
            n = new Nick(name, uuid);
            // seen before and still unresolved: keep what earlier games found
            Nick old = saved.get(key);
            if (old != null) {
                for (Map.Entry<String, Map<String, Clue>> k : old.clues.entrySet()) {
                    Map<String, Clue> m = new LinkedHashMap<>();
                    for (Map.Entry<String, Clue> c : k.getValue().entrySet()) {
                        Clue cc = copy(c.getValue());
                        cc.carried = true;
                        m.put(c.getKey(), cc);
                    }
                    n.clues.put(k.getKey(), m);
                }
                n.numbers.putAll(old.numbers);
                n.killPacks = old.killPacks == null ? null : new HashSet<>(old.killPacks);
                n.killConflict = old.killConflict;
                Leaves.copy(old, n);
            }
            g.nicks.put(key, n);
            g.order.add(key);
        }
        return n;
    }

    Nick nickByName(Game g, String name) {
        if (g == null || name == null) return null;
        Nick n = g.nicks.get(lower(name));
        if (n != null) return n;
        for (Env.Tab t : env.tab()) if (t.name.equalsIgnoreCase(name)) return noteNick(g, t.name, t.uuid);
        return null;
    }

    void scanTab(Game g) {
        for (Env.Tab t : env.tab()) noteNick(g, t.name, t.uuid);
    }

    static Clue copy(Clue c) {
        Clue o = new Clue(new ArrayList<>(c.ids));
        o.sure = c.sure;
        o.why = c.why;
        o.count = c.count;
        o.carried = c.carried;
        return o;
    }

    // ------------------------------------------------------------------ clues

    void addClue(Game g, String name, String kind, List<String> ids, boolean sure, String why) {
        Nick n = nickByName(g, name);
        if (n == null) return;
        String token = String.join("|", ids);
        Map<String, Clue> m = n.clues.computeIfAbsent(kind, k -> new LinkedHashMap<>());
        Clue c = m.get(token);
        if (c == null) {
            c = new Clue(new ArrayList<>(ids));
            m.put(token, c);
        }
        c.count++;
        c.carried = false;
        if (sure) {
            c.sure = true;
            c.why = null;
        } else if (!c.sure) {
            c.why = why;
        }
        env.log(n.name + ": " + kind + " " + token + " (" + (sure ? "sure" : why == null ? "maybe" : why) + ")");
    }

    void removeClue(Game g, String name, String kind, String token) {
        Nick n = g == null ? null : g.nicks.get(lower(name));
        Map<String, Clue> m = n == null ? null : n.clues.get(kind);
        Clue c = m == null ? null : m.get(token);
        if (c != null && !c.carried) m.remove(token);
    }

    void clearKind(Game g, String name, String kind) {
        Nick n = g == null ? null : g.nicks.get(lower(name));
        Map<String, Clue> m = n == null ? null : n.clues.get(kind);
        if (m == null) return;
        m.values().removeIf(c -> !c.carried);
        if (m.isEmpty()) n.clues.remove(kind);
    }

    // ------------------------------------------------------------------ kill messages

    static final class Part {
        final String lit, ph;

        Part(String lit, String ph) {
            this.lit = lit;
            this.ph = ph;
        }
    }

    static final class Template {
        final String pack;
        final boolean bed;
        final List<Part> parts;

        Template(String pack, boolean bed, List<Part> parts) {
            this.pack = pack;
            this.bed = bed;
            this.parts = parts;
        }
    }

    private static final Pattern COLOUR_TAG = Pattern.compile("\\[([0-9a-fk-or]):([^\\]]+)\\]");
    private static final Pattern PLACEHOLDER = Pattern.compile("\\{([A-Z]+)\\}");
    private static final List<String> MOBS = Arrays.asList("Iron Golem", "Golem", "Silverfish", "Bed Bug");

    static List<Part> compile(String line) {
        String text = COLOUR_TAG.matcher(line).replaceAll("$2");
        if (text.endsWith(".") || text.endsWith("!")) text = text.substring(0, text.length() - 1);
        List<Part> parts = new ArrayList<>();
        Matcher m = PLACEHOLDER.matcher(text);
        int i = 0;
        while (m.find()) {
            if (m.start() > i) parts.add(new Part(text.substring(i, m.start()), null));
            parts.add(new Part(null, m.group(1)));
            i = m.end();
        }
        if (i < text.length()) parts.add(new Part(text.substring(i), null));
        return parts;
    }

    private static boolean nameChar(char c) {
        return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9') || c == '_';
    }

    static boolean matchParts(List<Part> parts, int pi, String s, int si, Map<String, String> out) {
        if (pi >= parts.size()) return si >= s.length();
        Part p = parts.get(pi);
        if (p.lit != null) {
            if (!s.startsWith(p.lit, si)) return false;
            return matchParts(parts, pi + 1, s, si + p.lit.length(), out);
        }
        switch (p.ph) {
            case "V": case "K": {
                int j = si;
                while (j < s.length() && j - si < 16 && nameChar(s.charAt(j))) j++;
                for (int e = j; e > si; e--) {
                    if (matchParts(parts, pi + 1, s, e, out)) {
                        out.put(p.ph, s.substring(si, e));
                        return true;
                    }
                }
                return false;
            }
            case "N": {
                int j = si;
                while (j < s.length() && (Character.isDigit(s.charAt(j)) || s.charAt(j) == ',')) j++;
                for (int e = j; e > si; e--) {
                    if (matchParts(parts, pi + 1, s, e, out)) {
                        out.put("N", s.substring(si, e));
                        return true;
                    }
                }
                return false;
            }
            case "MOB":
                for (String mob : MOBS) {
                    if (s.startsWith(mob, si) && matchParts(parts, pi + 1, s, si + mob.length(), out)) return true;
                }
                return false;
            case "BED": {
                int start = s.startsWith("BED DESTRUCTION > ", si) ? si + 18 : si;
                int e = s.indexOf(" Bed", start);
                while (e >= 0) {
                    if (matchParts(parts, pi + 1, s, e + 4, out)) return true;
                    e = s.indexOf(" Bed", e + 1);
                }
                return false;
            }
            default:
                return false;
        }
    }

    static final class KillHit {
        String killer, victim;
        List<String> packs = new ArrayList<>();
        boolean bed;
        Integer number;
    }

    KillHit readKillLine(String line) {
        String body = line.endsWith(" FINAL KILL!") ? line.substring(0, line.length() - 12) : line;
        if (!(body.endsWith(".") || body.endsWith("!"))) return null;
        body = body.substring(0, body.length() - 1);
        KillHit first = null;
        Set<String> seen = new HashSet<>();
        String number = null;
        for (Template t : templates) {
            Map<String, String> out = new HashMap<>();
            if (!matchParts(t.parts, 0, body, 0, out) || out.get("K") == null) continue;
            if (first == null) {
                first = new KillHit();
                first.killer = out.get("K");
                first.victim = out.get("V");
                first.bed = t.bed;
            }
            if (out.get("K").equals(first.killer) && seen.add(t.pack)) {
                first.packs.add(t.pack);
                if (number == null) number = out.get("N");
            }
        }
        if (first == null) return null;
        if (number != null) {
            try {
                first.number = Integer.parseInt(number.replace(",", ""));
            } catch (NumberFormatException ignored) {
                first.number = null;
            }
        }
        return first;
    }

    void noteKillPacks(Game g, KillHit hit) {
        Nick n = nickByName(g, hit.killer);
        if (n == null) return;
        if (hit.number != null) {
            String stat = hit.bed ? "beds" : "finals";
            n.numbers.put(stat, Math.max(n.numbers.getOrDefault(stat, 0), hit.number));
        }
        if (n.killConflict) return;
        if (n.killPacks == null) {
            n.killPacks = new HashSet<>(hit.packs);
            return;
        }
        Set<String> both = new HashSet<>();
        for (String p : hit.packs) if (n.killPacks.contains(p)) both.add(p);
        if (!both.isEmpty()) n.killPacks = both;
        else n.killConflict = true;
    }

    // ------------------------------------------------------------------ effects at kills and bed breaks

    static boolean fits(Event ev, Pos pos, long at) {
        if (ev.pos == null || pos == null || at < ev.at - ev.early || at > ev.at + ev.window) return false;
        if (ev.pos.flat(pos) > ev.radius) return false;
        double up = pos.y - ev.pos.y;
        return up >= ev.minUp && up <= ev.maxUp;
    }

    void tally(String kind, String name, Pos pos, int count, long t) {
        Game g = game;
        if (g == null || pos == null) return;
        String key = kind + ":" + name;
        g.recent.addLast(new Recent(key, pos, count, t));
        while (!g.recent.isEmpty() && (t - g.recent.peekFirst().at > EARLY_MS || g.recent.size() > 3000)) g.recent.pollFirst();
        for (int i = g.events.size() - 1; i >= 0; i--) {
            Event ev = g.events.get(i);
            if (t - ev.at > ev.window + 1000) {
                if (!ev.custom) break;
            } else if (!(g.endAt != null && t > g.endAt + 250) && fits(ev, pos, t)) {
                ev.features.merge(key, count, Integer::sum);
            }
        }
    }

    static int signCount(Map<String, Integer> features, String key) {
        if (!key.endsWith("*")) return features.getOrDefault(key, 0);
        String head = key.substring(0, key.length() - 1);
        int n = 0;
        for (Map.Entry<String, Integer> e : features.entrySet()) if (e.getKey().startsWith(head)) n += e.getValue();
        return n;
    }

    static boolean signFits(Map<String, Integer> features, Data.Sign sign) {
        if (sign.colours > 0) {
            int n = 0;
            for (Map.Entry<String, Integer> e : features.entrySet()) {
                if (e.getKey().startsWith("particle:reddust colour ") && e.getValue() >= 20) n++;
            }
            if (n < sign.colours) return false;
        }
        for (Map.Entry<String, Integer> e : sign.min.entrySet()) if (signCount(features, e.getKey()) < e.getValue()) return false;
        for (Map.Entry<String, Integer> e : sign.max.entrySet()) if (signCount(features, e.getKey()) > e.getValue()) return false;
        return true;
    }

    static final class Meaning {
        final List<String> ids;
        final String maybe;

        Meaning(List<String> ids, String maybe) {
            this.ids = ids;
            this.maybe = maybe;
        }
    }

    /** What the mobs at a kill or bed break mean, or null. */
    Meaning mobMeaning(Game g, Event ev) {
        Map<Integer, FxMob> byType = FX_MOBS.get(ev.kind);
        if (byType == null) return null;
        Map<Integer, List<MobMeta>> groups = new LinkedHashMap<>();
        for (Mob m : g.mobs) {
            if (byType.containsKey(m.type) && fits(ev, m.pos, m.at)) {
                MobMeta meta = g.mobMeta.get(m.id);
                groups.computeIfAbsent(m.type, k -> new ArrayList<>()).add(meta == null ? new MobMeta() : meta);
            }
        }
        Meaning best = null;
        for (Map.Entry<Integer, List<MobMeta>> e : groups.entrySet()) {
            FxMob mean = byType.get(e.getKey());
            List<MobMeta> list = e.getValue();
            int babies = 0;
            boolean named = false;
            for (MobMeta x : list) {
                if (x.baby) babies++;
                if (x.named) named = true;
            }
            int grown = list.size() - babies;
            Meaning out = null;
            if (mean.unnamedOnly && named) {
                out = null;
            } else if (mean.manyIds != null && babies == 0 && grown >= mean.manyAt) {
                out = new Meaning(mean.manyIds, null);
            } else if (mean.babyIds != null) {
                if (babies > 0 && grown == 0) out = new Meaning(mean.babyIds, mean.maybe);
                else if (babies == 0 && (grown == 1 || mean.anyCount)) out = new Meaning(mean.ids, mean.maybe);
                else {
                    List<String> both = new ArrayList<>(mean.ids);
                    both.addAll(mean.babyIds);
                    out = new Meaning(both, grown + " grown and " + babies + " baby mobs appeared");
                }
            } else if (babies == 0) {
                if (mean.adultOnly && grown != 1) out = new Meaning(mean.ids, grown + " appeared at once");
                else out = new Meaning(mean.ids, mean.maybe);
            }
            // a sure meaning beats a guess
            if (out != null && (best == null || (best.maybe != null && out.maybe == null))) best = out;
        }
        return best;
    }

    void judgeEvent(Game g, Event ev) {
        if (ev.owner == null || !("bed".equals(ev.kind) || ev.fin)) return;
        List<Data.Sign> matched = new ArrayList<>();
        for (Data.Sign s : d.fxSigns) if (ev.kind.equals(s.kind) && signFits(ev.features, s)) matched.add(s);
        if (matched.isEmpty()) {
            Meaning m = mobMeaning(g, ev);
            if (m != null) {
                matched.add(simple(m.ids, m.maybe == null));
                ev.mobMaybe = m.maybe;
            }
        }
        if (matched.isEmpty()) {
            // looks learned from real games (only when no sign fits)
            for (Data.Sign s : d.learned.getOrDefault(ev.kind, Collections.<Data.Sign>emptyList())) {
                if (signFits(ev.features, s)) matched.add(simple(s.ids, true));
            }
            if (matched.isEmpty()) return;
        }
        List<String> ids;
        boolean confirmed = true;
        if (matched.size() == 1) {
            ids = matched.get(0).ids;
            confirmed = matched.get(0).confirmed;
        } else {
            // several matched: the ids they share, else all of them
            Map<String, Integer> count = new HashMap<>();
            for (Data.Sign s : matched) {
                for (String id : s.ids) count.merge(id, 1, Integer::sum);
                confirmed = confirmed && s.confirmed;
            }
            Set<String> shared = new TreeSet<>();
            for (Map.Entry<String, Integer> e : count.entrySet()) if (e.getValue() == matched.size()) shared.add(e.getKey());
            if (shared.isEmpty()) shared.addAll(count.keySet());
            ids = new ArrayList<>(shared);
        }
        boolean others = false;
        for (Event o : g.events) {
            if (o != ev && (o.fin || "bed".equals(o.kind)) && !(o.kind.equals(ev.kind) && eq(o.owner, ev.owner))
                    && o.at >= ev.at - 1000 && o.at <= ev.at + SIGN_MS) {
                if (o.pos != null) {
                    if (o.pos.flat(ev.pos) <= CLEAR_BLOCKS) others = true;
                } else if (!(ev.me != null && ev.me.dist(ev.pos) <= 16)) {
                    others = true;
                }
            }
        }
        String kind = "bed".equals(ev.kind) ? "bed" : "effect";
        if (others) addClue(g, ev.owner, kind, ids, false, "another kill was close by");
        else if (!confirmed) addClue(g, ev.owner, kind, ids, false, ev.mobMaybe != null ? ev.mobMaybe : "not confirmed yet");
        else if (matched.size() > 1 && ids.size() > 1) addClue(g, ev.owner, kind, ids, false, "looks like more than one");
        else addClue(g, ev.owner, kind, ids, true, null);
    }

    static Data.Sign simple(List<String> ids, boolean confirmed) {
        return new Data.Sign(ids, Collections.<String, Integer>emptyMap(), Collections.<String, Integer>emptyMap(), null, confirmed, 0, null, 1, 0);
    }

    static boolean eq(String a, String b) { return a == null ? b == null : a.equals(b); }

    private static final Pattern PLAYER_LINE = Pattern.compile("^[^:]*\\w+: ");
    private static final Pattern FIRST_NAME = Pattern.compile("^(\\w+)");

    void onKillLine(Game g, String line) {
        // a player's chat line is never a kill
        if (PLAYER_LINE.matcher(line).find() && !line.startsWith("BED DESTRUCTION")) return;
        boolean fin = line.endsWith(" FINAL KILL!");
        KillHit hit = readKillLine(line);
        boolean bed = hit != null ? hit.bed : line.startsWith("BED DESTRUCTION > ");
        if (hit == null && !fin && !bed) return;
        if (hit != null) noteKillPacks(g, hit);
        String owner = hit != null ? hit.killer : null;
        String victim = null;
        if (!bed) {
            Matcher m = FIRST_NAME.matcher(line);
            if (m.find()) victim = m.group(1);
        }
        long t = now();
        Pos pos = null;
        if (bed && owner != null) {
            Object[] spot = g.breaking.get(lower(owner));
            pos = spot != null && t - (Long) spot[1] < 3000 ? (Pos) spot[0] : playerPos(owner);
        } else if (victim != null) {
            pos = g.lastPos.get(lower(victim));
            if (pos == null) pos = playerPos(victim);
            if (pos == null && lower(victim).equals(lower(meName()))) pos = mePos();
        }
        Event ev = new Event(bed ? "bed" : "kill", t);
        ev.fin = fin;
        ev.owner = owner;
        ev.pos = pos;
        ev.me = mePos();
        g.events.add(ev);
        islands.kill(g, ev, victim, fin);
        if (bed) islands.bedLine(g, line);
        if (pos == null) return;
        for (Recent r : g.recent) if (fits(ev, r.pos, r.at)) ev.features.merge(r.key, r.count, Integer::sum);
        env.later(SIGN_MS + 500, () -> {
            if (game == g || lastGame == g) judgeEvent(g, ev);
        });
    }

    // ------------------------------------------------------------------ projectile trails

    Pos shotAt(Shot shot, long at) {
        if (shot.known != null && at - shot.knownAt < 300) return shot.known;
        double[] phys = d.trailObjects.getOrDefault(shot.type, new double[] {0.05, 0.99});
        double x = shot.start.x, y = shot.start.y, z = shot.start.z, vx = shot.vx, vy = shot.vy, vz = shot.vz;
        long ticks = Math.min(100, Math.round((at - shot.at) / 50.0));
        for (long i = 0; i < ticks; i++) {
            x += vx;
            y += vy;
            z += vz;
            vx *= phys[1];
            vy = vy * phys[1] - phys[0];
            vz *= phys[1];
        }
        return new Pos(x, y, z);
    }

    Shot nearestShot(Game g, Pos pos, long t) {
        Shot best = null;
        double bestDist = TRAIL_BLOCKS;
        for (Shot s : g.flying.values()) {
            double dd = shotAt(s, t).dist(pos);
            if (dd <= bestDist) {
                best = s;
                bestDist = dd;
            }
        }
        return best;
    }

    String shooterNear(Pos pos, int shooterId) {
        List<Env.P> players = env.players();
        if (shooterId > 0) {
            for (Env.P p : players) if (p.entityId == shooterId) return p.name;
            for (Env.P p : players) if (p.entityId == shooterId - 1) return p.name;
        }
        String best = null;
        double bestDist = SHOOTER_BLOCKS;
        for (Env.P p : players) {
            if (p.pos == null) continue;
            double dd = new Pos(p.pos.x, p.pos.y + 1.5, p.pos.z).dist(pos);
            if (dd <= bestDist) {
                best = p.name;
                bestDist = dd;
            }
        }
        return best;
    }

    static int trailCount(Map<String, Integer> seen, String k) {
        if (k.endsWith("*")) {
            String head = k.substring(0, k.length() - 1);
            int n = 0;
            for (Map.Entry<String, Integer> e : seen.entrySet()) if (e.getKey().startsWith(head)) n += e.getValue();
            return n;
        }
        int bar = k.indexOf('|');
        if (bar < 0) return seen.getOrDefault(k, 0);
        int colon = k.indexOf(':');
        String kind = colon < 0 ? "" : k.substring(0, colon + 1);
        int n = 0;
        for (String id : k.substring(colon + 1).split("\\|")) if (!id.isEmpty()) n += seen.getOrDefault(kind + id, 0);
        return n;
    }

    static boolean trailFits(Map<String, Integer> seen, Data.Sign sign) {
        for (Map.Entry<String, Integer> e : sign.min.entrySet()) if (trailCount(seen, e.getKey()) < e.getValue()) return false;
        for (Map.Entry<String, Integer> e : sign.max.entrySet()) if (trailCount(seen, e.getKey()) > e.getValue()) return false;
        if (sign.anyOf != null) {
            int hits = 0;
            for (String k : sign.anyOf) if (trailCount(seen, k) > 0) hits++;
            if (hits < sign.anyOfMin) return false;
        }
        if (sign.share <= 0) return true;
        int own = 0, all = 0;
        for (Map.Entry<String, Integer> e : seen.entrySet()) {
            if (e.getKey().contains(" colour ")) {
                all += e.getValue();
                if (sign.min.containsKey(e.getKey())) own += e.getValue();
            }
        }
        return own >= sign.share * all;
    }

    void endShot(Game g, Shot shot) {
        if (shot.merged) return;
        g.flying.remove(shot.id);
        if (shot.seen.containsKey("hugeexplosion") || shot.seen.containsKey("largeexplode")) {
            for (String k : FIREBALL_BLAST) shot.seen.remove(k);
        }
        for (int n : shot.hv.values()) {
            if (n >= HEAL_POOL_PUFF) {
                int rest = shot.seen.getOrDefault("happyVillager", 0) - n;
                if (rest > 0) shot.seen.put("happyVillager", rest);
                else shot.seen.remove("happyVillager");
            }
        }
        if (shot.shooter == null || g.endAt != null || shot.seen.isEmpty()) return;
        Map<String, Integer> seen = new HashMap<>(shot.seen);
        seen.putAll(shot.packing);
        List<Data.Sign> signs = new ArrayList<>();
        for (Data.Sign s : d.trailSigns) if (trailFits(seen, s)) signs.add(s);
        if (signs.isEmpty()) {
            for (Data.Sign s : d.learned.getOrDefault("trail", Collections.<Data.Sign>emptyList())) {
                if (trailFits(shot.seen, s)) signs.add(simple(s.ids, true));
            }
        }
        if (signs.isEmpty()) return;
        List<String> ids = new ArrayList<>();
        boolean sure = false;
        Set<String> sets = new HashSet<>();
        for (Data.Sign s : signs) {
            for (String id : s.ids) if (!ids.contains(id)) ids.add(id);
            sure = sure || s.confirmed;
            List<String> set = new ArrayList<>(s.ids);
            Collections.sort(set);
            sets.add(String.join(",", set));
        }
        // two signs for the same trail are one match (sure if either is)
        if (sets.size() > 1) addClue(g, shot.shooter, "trail", ids, false, "looks like more than one");
        else if (!sure) addClue(g, shot.shooter, "trail", ids, false, "not confirmed yet");
        else addClue(g, shot.shooter, "trail", ids, true, null);
    }

    void onShot(Game g, Ev e, int typeId, Pos pos) {
        long t = e.at;
        String shooter = shooterNear(pos, e.data);
        if (shooter != null && shooter.equals(meName())) shooter = null;
        // a thrown fireball comes with an arrow at the same spot: one throw
        for (Iterator<Shot> it = g.flying.values().iterator(); it.hasNext(); ) {
            Shot o = it.next();
            if (!o.merged && eq(o.shooter, shooter) && t - o.at <= TWIN_MS && o.start.dist(pos) <= 2) {
                if (FIREBALLS.contains(o.type) && typeId == 60) return;
                if (FIREBALLS.contains(typeId) && o.type == 60) {
                    o.merged = true;
                    it.remove();
                }
            }
        }
        Shot shot = new Shot(e.id, typeId);
        shot.shooter = shooter;
        shot.at = t;
        shot.start = pos;
        if (e.hasVel) {
            shot.vx = e.vx;
            shot.vy = e.vy;
            shot.vz = e.vz;
        }
        g.flying.put(e.id, shot);
        env.later(TRAIL_MS, () -> endShot(g, shot));
    }

    void trailParticle(Game g, String name, Ev e, Pos pos, int count, String colour) {
        if (g.flying.isEmpty()) return;
        Shot shot = nearestShot(g, pos, e.at);
        if (shot == null) return;
        if ((FIREBALLS.contains(shot.type) && FIREBALL_OWN.contains(name)) || "crit".equals(name)) return;
        if ("happyVillager".equals(name) && count >= HEAL_POOL_PUFF) return;
        String key = e.count == 0 && COLOURED.contains(name) ? name + " colour " + colour : name;
        shot.seen.merge(key, count, Integer::sum);
        if ("fireworksSpark".equals(name)) {
            if (count >= 5) shot.packing.merge("fireworksSpark in fives", 1, Integer::sum);
            else if (count <= 1) shot.packing.merge("fireworksSpark one by one", 1, Integer::sum);
        } else if ("lava".equals(name)) {
            if (count == 2) shot.packing.merge("lava in twos", 1, Integer::sum);
            else if (count <= 1) shot.packing.merge("lava one by one", 1, Integer::sum);
        } else if ("mobSpell".equals(name) && count == 3) {
            shot.packing.merge("mobSpell in threes", 1, Integer::sum);
        }
        if ("happyVillager".equals(name)) shot.hv.merge(e.at / 100, count, Integer::sum);
    }

    // ------------------------------------------------------------------ packets in

    static String colourOf(float x, float y, float z) { return c(x) + "," + c(y) + "," + c(z); }

    private static long c(float v) { return (long) Math.floor(Math.max(0, Math.min(1, v)) * 255 + 0.5); }

    /** One packet's event. */
    void handle(Ev e) {
        if (e.kind == Ev.Kind.WORLD) {
            items.clear();
            return;
        }
        if (e.kind == Ev.Kind.SKIN) {
            islands.noteSkin(e.uuid, e.name, e.textures);
            return;
        }
        Game g = game;
        if (g == null) return;
        switch (e.kind) {
            case PARTICLE: particle(g, e); break;
            case SOUND: {
                Pos pos = e.pos();
                tally("sound", e.name, pos, 1, e.at);
                tally("sound", e.name + "@" + String.format(Locale.ROOT, "%.1f", e.pitch), pos, 1, e.at);
                islands.sound(g, e);
                break;
            }
            case EFFECT: {
                Pos pos = new Pos(e.x + 0.5, e.y + 0.5, e.z + 0.5);
                String name = d.worldEventNames.getOrDefault(e.type, "event " + e.type);
                if (e.type == 2001) name = name + " " + Math.floorMod(e.data, 4096) + ":" + Math.floorDiv(e.data, 4096);
                else if (e.data != 0) name = name + " [" + e.data + "]";
                tally("event", name, pos, 1, e.at);
                break;
            }
            case LIGHTNING: {
                tally("lightning", "bolt", e.pos(), 1, e.at);
                g.mobs.add(new Mob(e.id, LIGHTNING, e.pos(), e.at));
                break;
            }
            case SPAWN_ORB: tally("object", "xp orb", e.pos(), 1, e.at); break;
            case SPAWN_OBJECT: {
                String raw = OBJECT_KINDS.getOrDefault(e.type, "object_" + e.type).replace('_', ' ');
                String name = KIND_ALIASES.getOrDefault(raw, raw);
                Pos pos = e.pos();
                tally(OBJECTS.contains(name) ? "object" : "mob", name, pos, 1, e.at);
                if ("item".equals(name)) items.put(e.id, new Item(pos));
                Integer shot = SHOT_TYPES.get(name);
                if (shot != null) onShot(g, e, shot, pos);
                if (e.type == 78) islands.spawnStand(g, e);
                break;
            }
            case SPAWN_MOB: {
                String raw = MOB_KINDS.getOrDefault(e.type, "mob_" + e.type).replace('_', ' ');
                String name = KIND_ALIASES.getOrDefault(raw, raw);
                Pos pos = e.pos();
                tally(OBJECTS.contains(name) ? "object" : "mob", name, pos, 1, e.at);
                if (MOB_KINDS.containsKey(e.type) && g.startAt != null) {
                    g.mobs.add(new Mob(e.id, e.type, pos, e.at));
                    if (g.mobs.size() > 400) g.mobs.remove(0);
                    MobMeta mm = g.mobMeta.computeIfAbsent(e.id, k -> new MobMeta());
                    noteMobMeta(mm, e.meta);
                }
                islands.spawnMob(g, e);
                break;
            }
            case SPAWN_PLAYER:
                leaves.spawn(g, e.id, e.uuid, e.at);
                islands.spawnPlayer(g, e);
                break;
            case METADATA: {
                MobMeta mm = g.mobMeta.get(e.id);
                if (mm != null) noteMobMeta(mm, e.meta);
                Item it = mm == null ? items.get(e.id) : null;
                if (it != null && !it.done) {
                    for (Object v : e.meta.values()) {
                        if (!(v instanceof Wire.Stack)) continue;
                        Wire.Stack s = (Wire.Stack) v;
                        it.done = true;
                        it.num = s.id;
                        tally("item", String.valueOf(s.id), it.pos, 1, e.at);
                        Shot shot = TRAIL_SKIP_ITEMS.contains(s.id) ? null : nearestShot(g, it.pos, e.at);
                        if (shot != null) shot.seen.merge("item:" + s.id, 1, Integer::sum);
                        String nm = plain(s.name);
                        if (!nm.isEmpty()) tally("itemname", nm, it.pos, 1, e.at);
                        break;
                    }
                }
                islands.metadata(g, e);
                break;
            }
            case MOVE: {
                Shot shot = g.flying.get(e.id);
                if (shot != null) {
                    if (e.hasPos) {
                        shot.known = e.pos();
                        shot.knownAt = e.at;
                    }
                    break;
                }
                if (e.flag && e.hasPos) {
                    String name = islands.nameOfUuid(g, e.uuid);
                    if (name != null) g.lastPos.put(lower(name), e.pos());
                }
                islands.move(g, e);
                break;
            }
            case DESTROY:
                for (int id : e.ids) items.remove(id);
                break;
            case VELOCITY: {
                Shot shot = g.flying.get(e.id);
                if (shot == null) break;
                shot.start = shot.known != null && e.at - shot.knownAt < 300 ? shot.known : shotAt(shot, e.at);
                shot.at = e.at;
                shot.vx = e.vx;
                shot.vy = e.vy;
                shot.vz = e.vz;
                shot.known = null;
                break;
            }
            case BREAK: {
                String name = e.uuid == null ? null : islands.nameOfUuid(g, e.uuid);
                if (name != null) g.breaking.put(lower(name), new Object[] {new Pos(e.x + 0.5, e.y, e.z + 0.5), e.at});
                break;
            }
            case EQUIPMENT: islands.equipment(g, e); break;
            case ATTACH: islands.attach(g, e); break;
            case COLLECT: islands.collect(g, e); break;
            case BLOCK: islands.block(g, e); break;
            default: break;
        }
    }

    private void particle(Game g, Ev e) {
        Pos pos = e.pos();
        String name = d.particleNames.getOrDefault(e.type, String.valueOf(e.type));
        int count = Math.max(1, e.count);
        String key = name;
        if (e.extra.length > 0) {
            int dd = e.extra[0];
            if ("iconcrack".equals(name)) key = name + "[" + dd + "]";
            else if ("blockcrack".equals(name) || "blockdust".equals(name)) key = name + "[" + Math.floorMod(dd, 4096) + "]";
        }
        tally("particle", key, pos, count, e.at);
        String colour = colourOf(e.ox, e.oy, e.oz);
        if (e.count == 0 && "reddust".equals(name)) tally("particle", "reddust colour " + colour, pos, count, e.at);
        trailParticle(g, name, e, pos, count, colour);
        islands.particle(g, e, name, colour);
    }

    /** Baby (age below 0) and custom name, from a mob's metadata. */
    static void noteMobMeta(MobMeta mm, Map<Integer, Object> md) {
        if (md == null) return;
        Object age = md.get(12);
        if (age instanceof Number) mm.baby = ((Number) age).intValue() < 0;
        Object name = md.get(2);
        if (name instanceof String && !plain((String) name).trim().isEmpty()) mm.named = true;
    }

    // ------------------------------------------------------------------ chat, titles, places

    void chat(String text) {
        Game g = game;
        if (g == null) return;
        leaves.chat(g, text);
        if (g.startAt == null && text.contains("Protect your bed and destroy the enemy beds")) islands.start(g);
        if (g.startAt != null && g.overAt == null && text.contains("1st Killer - ")) islands.over(g);
        onKillLine(g, text);
    }

    void title(String text) {
        Game g = game;
        if (g != null && g.startAt != null && g.overAt == null && (text.contains("VICTORY") || text.contains("GAME OVER"))) islands.over(g);
    }

    private String server;

    /** Hypixel's place: a Bed Wars game (pregame included) starts tracking, anything else ends it. */
    void location(String serverName, boolean bedwarsGame, String mode) {
        boolean wasGame = game != null;
        boolean changed = !eq(serverName, server);
        server = serverName;
        if (wasGame && (changed || !bedwarsGame)) endGame();
        if (bedwarsGame && (changed || game == null)) {
            game = newGame();
            game.mode = mode;
            game.solo = mode != null && mode.contains("EIGHT_ONE");
            scanTab(game);
            Game g = game;
            env.later(5000, () -> {
                if (game == g) scanTab(g);
            });
        }
    }

    /** Every few seconds while a game is under way: nicks that joined the tab list. */
    void tick5s() {
        if (game != null && game.startAt != null) scanTab(game);
    }

    Game newGame() {
        items.clear();
        return new Game();
    }

    void endGame() {
        Game g = game;
        if (g == null) return;
        game = null;
        g.endAt = now();
        items.clear();
        // a pregame left without playing (a dodge or /l) isn't a game
        if (g.startAt == null) return;
        if (g.nicks.isEmpty() && lastGame != null) return;
        if (lastGame != null) recentGames.add(0, lastGame);
        while (recentGames.size() > 5) recentGames.remove(recentGames.size() - 1);
        lastGame = g;
        saveNicks(g);
        // wait for the last effects (and the victory dance) to be judged
        long wait = SIGN_MS + 1000;
        if (g.overAt != null) wait = Math.max(wait, g.overAt + DANCE_WAIT_MS - now());
        env.later(wait, () -> {
            saveNicks(g);
            if (env.summaryOn()) showSummary(g);
            if (!g.nicks.isEmpty() && !hinted && !env.auroraReady()) {
                hinted = true;
                writeSaved();
                env.say("To find who nicks are, paste your " + "§fAurora" + "§7 key in Prism's Sources and keys.", null);
            }
            autoLookups(g);
            // only the nicks are needed from here on
            env.later(15000, () -> {
                g.events = new ArrayList<>();
                g.recent = new ArrayDeque<>();
                g.flying = new LinkedHashMap<>();
                g.lastPos = new HashMap<>();
                g.breaking = new HashMap<>();
            });
        });
    }

    /** Prism found who a nick is: shown as found, dropped from the saved ones, island checks it shared redone. */
    void named(String nick, String real) {
        Nick old = saved.remove(lower(nick));
        if (old != null) writeSaved();
        List<Game> games = new ArrayList<>();
        if (game != null) games.add(game);
        if (lastGame != null) games.add(lastGame);
        games.addAll(recentGames);
        for (Game g : games) {
            Nick n = g.nicks.get(lower(nick));
            if (n != null && n.real == null) {
                n.real = real;
                islands.resolved(g, nick, real, () -> resave(g));
            }
        }
    }

    // ------------------------------------------------------------------ the list after a game

    Clue randomClue(Nick n, String kind) {
        if (!RANDOM_KINDS.contains(kind)) return null;
        List<String> seen = new ArrayList<>();
        for (Clue c : n.clues.getOrDefault(kind, Collections.<String, Clue>emptyMap()).values()) {
            if (c.sure && c.ids.size() == 1) seen.add(shown(kind, c.ids.get(0)));
        }
        if (seen.size() < 2) return null;
        Collections.sort(seen);
        Clue r = new Clue(Collections.singletonList("random_cosmetic"));
        r.sure = true;
        r.random = true;
        r.count = seen.size();
        r.why = "saw " + String.join(", ", seen);
        return r;
    }

    static final class Best {
        final String kind;
        final Clue clue;

        Best(String kind, Clue clue) {
            this.kind = kind;
            this.clue = clue;
        }
    }

    List<Best> bestClues(Nick n, boolean maybes) {
        List<Best> out = new ArrayList<>();
        for (String kind : KINDS.keySet()) {
            Clue best = randomClue(n, kind);
            for (Clue c : n.clues.getOrDefault(kind, Collections.<String, Clue>emptyMap()).values()) {
                if ((c.sure || maybes) && !(best != null && best.random)) {
                    if (best == null || (c.sure && !best.sure) || (c.sure == best.sure && c.count > best.count)) best = c;
                }
            }
            if (best != null) out.add(new Best(kind, best));
        }
        if (n.killPacks != null && !n.killConflict) {
            List<String> packs = new ArrayList<>();
            for (String p : n.killPacks) if (!"killmessages_default".equals(p)) packs.add(p);
            Collections.sort(packs);
            if (!packs.isEmpty() && packs.size() <= 3 && (maybes || packs.size() == 1)) {
                Clue c = new Clue(packs);
                c.sure = packs.size() == 1;
                c.why = packs.size() > 1 ? "look-alike packs" : null;
                out.add(new Best("killmsg", c));
            }
        }
        return out;
    }

    /** One cosmetic (or none) is too little for Aurora to narrow down. */
    int cosmeticCount(Nick n) {
        int count = 0;
        for (Best b : bestClues(n, false)) if (b.clue.sure && b.clue.ids.size() == 1) count++;
        return count;
    }

    static String shown(String kind, String id) {
        if ("random_cosmetic".equals(id)) return "Random";
        if ("random_favorite_cosmetic".equals(id)) return "Random favorite";
        Kind k = KINDS.get(kind);
        String prefix = k == null ? "" : k.prefix;
        if (id.toLowerCase(Locale.ROOT).startsWith(prefix.toLowerCase(Locale.ROOT))) id = id.substring(prefix.length());
        id = id.replace('_', ' ');
        return id.isEmpty() ? id : Character.toUpperCase(id.charAt(0)) + id.substring(1);
    }

    static String idsText(String kind, List<String> ids) {
        List<String> out = new ArrayList<>();
        for (String id : ids) out.add(shown(kind, id));
        return String.join(" or ", out);
    }

    void nickLine(Nick n, boolean buttons) {
        String real = n.real != null ? n.real : realNameOf(n.name);
        List<Best> clues = bestClues(n, env.showGuesses());
        List<String> parts = new ArrayList<>();
        StringBuilder hover = new StringBuilder("§d" + n.name + (real != null ? " §8→ §a" + real : " §8(not found yet)"));
        hover.append("\n").append(prism.api.chat.Style.HOVER_RULE);
        for (Best b : clues) {
            Clue c = b.clue;
            String text = idsText(b.kind, c.ids);
            parts.add("§8" + KINDS.get(b.kind).tag + " " + (c.sure ? "§f" : "§7") + text + (c.sure ? "" : "?"));
            hover.append("\n§7").append(KINDS.get(b.kind).label).append(": ").append(c.sure ? "§f" : "§e").append(text)
                    .append(c.why != null ? " §8(" + c.why + ")" : "");
        }
        if (n.numbers.containsKey("finals")) hover.append("\n§7Finals: §e").append(n.numbers.get("finals"));
        if (n.numbers.containsKey("beds")) hover.append("\n§7Beds: §e").append(n.numbers.get("beds"));
        String line = " " + (real != null ? "§a" + n.name + " §8→ §a" + real : "§c" + n.name) + " §8· "
                + (parts.isEmpty() ? "§8no cosmetics seen" : String.join("§8, ", parts));
        List<String[]> b = new ArrayList<>();
        if (real == null && buttons) {
            if (cosmeticCount(n) <= 1) line += " §8few clues";
            b.add(new String[] {"§b[Search]", "§7Click to ask Aurora who has these cosmetics", "/cd search " + n.name});
            if (n.saved) b.add(new String[] {"§7[Remove]", "§7Click to forget this nick", "/cd remove " + n.name});
        }
        env.chat(line, hover.toString(), b.toArray(new String[0][]));
    }

    boolean showSummary(Game g) {
        if (g == null || g.order.isEmpty()) return false;
        for (String key : g.order) {
            Nick n = g.nicks.get(key);
            if (n.real == null) n.real = realNameOf(n.name);
        }
        env.say("§e" + g.order.size() + "§7 nick" + (g.order.size() == 1 ? "" : "s") + " this game", null);
        for (String key : g.order) nickLine(g.nicks.get(key), true);
        return true;
    }

    // ------------------------------------------------------------------ saved nicks

    void saveNicks(Game g) {
        for (Nick s : saved.values()) savedSeq = Math.max(savedSeq, s.seq);
        for (String key : g.order) {
            Nick n = g.nicks.get(key);
            if (n.real == null && realNameOf(n.name) == null && (!n.clues.isEmpty() || !n.numbers.isEmpty() || n.killPacks != null)) {
                Nick s = new Nick(n.name, n.uuid);
                for (Map.Entry<String, Map<String, Clue>> k : n.clues.entrySet()) {
                    Map<String, Clue> m = new LinkedHashMap<>();
                    for (Map.Entry<String, Clue> c : k.getValue().entrySet()) m.put(c.getKey(), copy(c.getValue()));
                    s.clues.put(k.getKey(), m);
                }
                s.killPacks = n.killPacks == null ? null : new HashSet<>(n.killPacks);
                s.killConflict = n.killConflict;
                s.numbers.putAll(n.numbers);
                Leaves.copy(n, s);
                s.seq = ++savedSeq;
                s.saved = true;
                saved.put(key, s);
            }
        }
        if (saved.size() > SAVED_MAX) {
            List<Nick> all = new ArrayList<>(saved.values());
            all.sort((a, b) -> Long.compare(a.seq, b.seq));
            for (int i = 0; i < all.size() - SAVED_MAX; i++) saved.remove(lower(all.get(i).name));
        }
        writeSaved();
    }

    /** Updates the saved nicks of a game whose clues changed later. */
    void resave(Game g) {
        boolean changed = false;
        for (String key : g.order) {
            Nick n = g.nicks.get(key), s = saved.get(key);
            if (s != null && n.real == null) {
                s.clues.clear();
                for (Map.Entry<String, Map<String, Clue>> k : n.clues.entrySet()) {
                    Map<String, Clue> m = new LinkedHashMap<>();
                    for (Map.Entry<String, Clue> c : k.getValue().entrySet()) m.put(c.getKey(), copy(c.getValue()));
                    s.clues.put(k.getKey(), m);
                }
                changed = true;
            }
        }
        if (changed) writeSaved();
    }

    void writeSaved() {
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("hinted", hinted);
        Map<String, Object> nicks = new LinkedHashMap<>();
        for (Map.Entry<String, Nick> e : saved.entrySet()) {
            Nick n = e.getValue();
            Map<String, Object> o = new LinkedHashMap<>();
            o.put("name", n.name);
            o.put("uuid", n.uuid == null ? null : n.uuid.toString());
            o.put("seq", n.seq);
            Map<String, Object> clues = new LinkedHashMap<>();
            for (Map.Entry<String, Map<String, Clue>> k : n.clues.entrySet()) {
                Map<String, Object> m = new LinkedHashMap<>();
                for (Map.Entry<String, Clue> c : k.getValue().entrySet()) {
                    Map<String, Object> co = new LinkedHashMap<>();
                    co.put("ids", new ArrayList<Object>(c.getValue().ids));
                    co.put("sure", c.getValue().sure);
                    co.put("why", c.getValue().why);
                    co.put("count", (long) c.getValue().count);
                    m.put(c.getKey(), co);
                }
                clues.put(k.getKey(), m);
            }
            o.put("clues", clues);
            if (n.killPacks != null) o.put("killPacks", new ArrayList<Object>(new TreeSet<>(n.killPacks)));
            o.put("killConflict", n.killConflict);
            Map<String, Object> nums = new LinkedHashMap<>();
            for (Map.Entry<String, Integer> x : n.numbers.entrySet()) nums.put(x.getKey(), (long) x.getValue());
            o.put("numbers", nums);
            List<Object> left = new ArrayList<>();
            for (Leaves.Left l : n.left.values()) {
                Map<String, Object> lo = new LinkedHashMap<>();
                lo.put("uuid", l.uuid);
                lo.put("name", l.name);
                lo.put("before", l.before);
                lo.put("times", (long) l.times);
                left.add(lo);
            }
            if (!left.isEmpty()) o.put("left", left);
            nicks.put(e.getKey(), o);
        }
        root.put("nicks", nicks);
        env.save(root);
    }

    void loadSaved() {
        Object root = env.loadSaved();
        if (root == null) return;
        hinted = Boolean.TRUE.equals(Json.at(root, "hinted"));
        for (Map.Entry<String, Object> e : Json.obj(root, "nicks").entrySet()) {
            Map<String, Object> o = Data.obj(e.getValue());
            String name = (String) o.get("name");
            if (name == null) continue;
            UUID uuid = null;
            try {
                if (o.get("uuid") instanceof String) uuid = UUID.fromString((String) o.get("uuid"));
            } catch (IllegalArgumentException ignored) {
                uuid = null;
            }
            Nick n = new Nick(name, uuid);
            n.seq = (long) Data.num(o.get("seq"));
            n.saved = true;
            for (Map.Entry<String, Object> k : Data.obj(o.get("clues")).entrySet()) {
                Map<String, Clue> m = new LinkedHashMap<>();
                for (Map.Entry<String, Object> c : Data.obj(k.getValue()).entrySet()) {
                    Map<String, Object> co = Data.obj(c.getValue());
                    Clue cl = new Clue(Data.strings(co.get("ids")));
                    cl.sure = Boolean.TRUE.equals(co.get("sure"));
                    cl.why = co.get("why") instanceof String ? (String) co.get("why") : null;
                    cl.count = (int) Data.num(co.get("count"));
                    m.put(c.getKey(), cl);
                }
                n.clues.put(k.getKey(), m);
            }
            if (o.get("killPacks") instanceof List) n.killPacks = new HashSet<>(Data.strings(o.get("killPacks")));
            n.killConflict = Boolean.TRUE.equals(o.get("killConflict"));
            for (Map.Entry<String, Integer> x : Data.counts(o.get("numbers")).entrySet()) n.numbers.put(x.getKey(), x.getValue());
            for (Object l : Data.list(o.get("left"))) {
                String id = Json.str(l, "uuid");
                if (id == null) continue;
                Leaves.Left left = new Leaves.Left(id, Json.str(l, "name"), (long) Data.num(Json.at(l, "before")));
                left.times = Math.max(1, (int) Data.num(Json.at(l, "times")));
                n.left.put(id, left);
            }
            saved.put(lower(name), n);
            savedSeq = Math.max(savedSeq, n.seq);
        }
    }

    /** Saved nicks not found yet, newest first (found ones are dropped). */
    List<Nick> savedNicks(Set<String> skip) {
        List<Nick> list = new ArrayList<>();
        boolean dropped = false;
        for (Iterator<Map.Entry<String, Nick>> it = saved.entrySet().iterator(); it.hasNext(); ) {
            Nick n = it.next().getValue();
            if (realNameOf(n.name) != null) {
                it.remove();
                dropped = true;
            } else if (skip == null || !skip.contains(lower(n.name))) {
                list.add(n);
            }
        }
        if (dropped) writeSaved();
        list.sort((a, b) -> Long.compare(b.seq, a.seq));
        return list;
    }

    Nick findNick(String name) {
        String k = lower(name);
        if (game != null && game.nicks.containsKey(k)) return game.nicks.get(k);
        if (lastGame != null && lastGame.nicks.containsKey(k)) return lastGame.nicks.get(k);
        for (Game g : recentGames) if (g.nicks.containsKey(k)) return g.nicks.get(k);
        return saved.get(k);
    }

    /** /cd list: the last game's nicks, then saved ones. */
    void list() {
        Game g = game != null ? game : lastGame;
        boolean shownAny = g != null && showSummary(g);
        Set<String> skip = new HashSet<>();
        if (shownAny) skip.addAll(g.nicks.keySet());
        List<Nick> list = savedNicks(skip);
        if (!list.isEmpty()) {
            env.say("§e" + list.size() + "§7 saved nick" + (list.size() == 1 ? "" : "s") + (shownAny ? " from earlier" : ""), null);
            for (Nick n : list) nickLine(n, true);
        } else if (!shownAny) {
            env.say("No nicks seen yet.", null);
        }
    }

    boolean remove(String name) {
        if (saved.remove(lower(name)) == null) return false;
        writeSaved();
        return true;
    }

    int removeAll() {
        int n = saved.size();
        saved.clear();
        writeSaved();
        return n;
    }

    // ------------------------------------------------------------------ Aurora

    static final class Body {
        final Map<String, Object> fields = new LinkedHashMap<>();
        final List<String> used = new ArrayList<>(), randoms = new ArrayList<>();
    }

    Body lookupBody(Nick n) {
        Body b = new Body();
        for (Best best : bestClues(n, false)) {
            Clue c = best.clue;
            if (c.sure && c.ids.size() == 1) {
                Kind k = KINDS.get(best.kind);
                b.fields.put(k.field, c.ids.get(0));
                b.used.add(k.label + " " + shown(best.kind, c.ids.get(0)));
                if (c.random) b.randoms.add(k.field);
            }
        }
        if (n.numbers.containsKey("finals")) {
            b.fields.put("final_kills", (long) n.numbers.get("finals"));
            b.used.add(n.numbers.get("finals") + " finals");
        }
        if (n.numbers.containsKey("beds")) {
            b.fields.put("beds_broken", (long) n.numbers.get("beds"));
            b.used.add(n.numbers.get("beds") + " beds");
        }
        return b.used.isEmpty() ? null : b;
    }

    static final List<String> DROP = Arrays.asList("final_kills", "beds_broken", "activewoodtype", "activedeathcry", "activeglyph",
            "activevictorydance", "active_figurine", "activeislandtopper", "activenpcskin");

    void search(Nick n, boolean quiet) {
        if (searching.contains(lower(n.name))) return;
        if (!env.auroraReady()) {
            env.say("§cPaste your Aurora key in Prism's Sources and keys first.", null);
            return;
        }
        Body body = lookupBody(n);
        if (body == null) {
            if (!quiet) env.say("Not enough clues for §c" + n.name + "§7.", null);
            return;
        }
        searching.add(lower(n.name));
        env.say("Searching §c" + n.name + "§7...", "§7Asking Aurora for:\n§f" + String.join("\n§f", body.used));
        // nobody with everything: Aurora can be behind on a cosmetic, so the less certain ones are
        // dropped one at a time; Random is tried as Random, then Random favorite, then left out
        List<String> drop = new ArrayList<>(body.randoms);
        drop.addAll(DROP);
        ask(n, body.fields, drop, new boolean[1], body.randoms.isEmpty());
    }

    private void ask(Nick n, Map<String, Object> b, List<String> drop, boolean[] triedFavorite, boolean noRandoms) {
        env.aurora(LOOKUP, Json.write(b), (status, text) -> {
            if (status == 422) {
                Map<String, Object> nb = withoutRandoms(b);
                if (nb != null) {
                    ask(n, nb, drop, triedFavorite, noRandoms);
                    return;
                }
            }
            Object data = null;
            if (status >= 200 && status < 300) {
                try {
                    data = Json.at(Json.parse(text), "data");
                } catch (RuntimeException bad) {
                    data = null;
                }
            }
            if (!(data instanceof List)) {
                if (status != 404) {
                    String why = status == 401 ? "Aurora rejected the key." : status == 403 ? "Aurora refused this key."
                            : status == 422 ? "Aurora couldn't use those values." : status == 429 ? "rate limited, try later."
                            : status == 0 ? "couldn't reach it (" + (text == null || text.isEmpty() ? "no answer" : text) + ")." : "error, try later.";
                    searching.remove(lower(n.name));
                    env.say("§cAurora: " + why, null);
                    return;
                }
                data = Collections.emptyList();
            }
            List<Object[]> rows = new ArrayList<>();   // {row, index, gap}
            int i = 0;
            for (Object c : Data.list(data)) if (c instanceof Map) rows.add(new Object[] {c, i++, 0.0});
            Integer finals = n.numbers.get("finals"), beds = n.numbers.get("beds");
            if (finals != null || beds != null) {
                // Aurora's stats can be behind: rank by how close their numbers are; more than the nick's go last
                for (Object[] r : rows) {
                    Double gap = gapOf(finals, beds, Data.obj(r[0]));
                    r[2] = gap == null ? Double.POSITIVE_INFINITY : gap;
                }
                rows.sort((x, y) -> {
                    int c = Double.compare((Double) x[2], (Double) y[2]);
                    return c != 0 ? c : Integer.compare((Integer) x[1], (Integer) y[1]);
                });
            }
            List<String> names = new ArrayList<>();
            Map<String, Leaves.Left> left = new LinkedHashMap<>();   // those who left a lobby as the nick joined
            Set<String> seen = new HashSet<>();
            for (Object[] r : rows) {
                Map<String, Object> c = Data.obj(r[0]);
                Object name = c.get("displayname") != null ? c.get("displayname") : c.get("name") != null ? c.get("name") : c.get("username");
                if (!(name instanceof String) || !seen.add(lower((String) name))) continue;
                names.add((String) name);
                String id = c.get("uuid") instanceof String ? lower((String) c.get("uuid")).replace("-", "") : null;
                Leaves.Left l = Leaves.find(n, (String) name, id);
                if (l != null) left.put((String) name, l);
            }
            if (names.isEmpty()) {
                if (!triedFavorite[0] && !noRandoms) {
                    triedFavorite[0] = true;
                    Map<String, Object> fb = new LinkedHashMap<>();
                    for (Map.Entry<String, Object> e : b.entrySet())
                        fb.put(e.getKey(), "random_cosmetic".equals(e.getValue()) ? "random_favorite_cosmetic" : e.getValue());
                    ask(n, fb, drop, triedFavorite, noRandoms);
                    return;
                }
                for (String f : drop) {
                    if (b.containsKey(f) && b.size() > 1) {
                        Map<String, Object> nb = new LinkedHashMap<>(b);
                        nb.remove(f);
                        env.log("Aurora: nobody with " + f + " - asking without it");
                        ask(n, nb, drop, triedFavorite, noRandoms);
                        return;
                    }
                }
                searching.remove(lower(n.name));
                env.say("Aurora found nobody for §c" + n.name + "§7.", null);
                return;
            }
            leaves.canNick(new ArrayList<>(left.values()), ranks -> {
                searching.remove(lower(n.name));
                left.values().retainAll(ranks.keySet());
                candidates(n, names, b, left, ranks);
            });
        });
    }

    static Map<String, Object> withoutRandoms(Map<String, Object> b) {
        Map<String, Object> nb = new LinkedHashMap<>();
        boolean cut = false;
        for (Map.Entry<String, Object> e : b.entrySet()) {
            if ("random_cosmetic".equals(e.getValue()) || "random_favorite_cosmetic".equals(e.getValue())) cut = true;
            else nb.put(e.getKey(), e.getValue());
        }
        return cut && !nb.isEmpty() ? nb : null;
    }

    static Double gapOf(Integer finals, Integer beds, Map<String, Object> c) {
        double gap = 0;
        boolean any = false;
        Object[][] pairs = {{finals, first(c, "finals", "final_kills")}, {beds, first(c, "beds", "beds_broken")}};
        for (Object[] f : pairs) {
            if (f[0] != null && f[1] != null) {
                any = true;
                double mine = ((Integer) f[0]).doubleValue(), theirs = (Double) f[1];
                double dd = mine - theirs;
                if (dd < -25) return null;
                gap += Math.abs(dd) / Math.max(mine, 1);
            }
        }
        return any ? gap : Double.MAX_VALUE;
    }

    private static Double first(Map<String, Object> c, String a, String b) {
        Object v = c.get(a) != null ? c.get(a) : c.get(b);
        if (v instanceof Number) return ((Number) v).doubleValue();
        if (v instanceof String) {
            try {
                return Double.parseDouble((String) v);
            } catch (NumberFormatException e) {
                return null;
            }
        }
        return null;
    }

    /**
     * Every player Aurora gave, each a button that looks them up: first those who left a lobby as the
     * nick joined ({@code left}, by name; {@code ranks}: true for a known MVP++), then the rest, closest first.
     */
    void candidates(Nick n, List<String> names, Map<String, Object> asked, Map<String, Leaves.Left> left, Map<Leaves.Left, Boolean> ranks) {
        List<String> first = new ArrayList<>(left.keySet()), rest = new ArrayList<>(names);
        first.sort((a, b) -> Integer.compare(left.get(b).times, left.get(a).times));
        rest.removeAll(first);
        StringBuilder hover = new StringBuilder("§dPossible players for " + n.name + "\n" + prism.api.chat.Style.HOVER_RULE);
        int i = 0;
        for (String name : first) hover.append("\n§7").append(++i).append(". §a").append(name);
        for (String name : rest) hover.append("\n§7").append(++i).append(". §f").append(name);
        hover.append("\n\n§8Asked for: ").append(String.join(", ", asked.keySet()));
        env.say("Possible players for §c" + n.name + "§7 (§f" + names.size() + "§7):", hover.toString());
        if (!first.isEmpty()) {
            env.chat(" §7Left a lobby as they joined:", "§7A hint, not proof");
            List<String[]> buttons = new ArrayList<>();
            for (String name : first) {
                Leaves.Left l = left.get(name);
                String when = l.before >= 0 ? " before" : " after";
                buttons.add(new String[] {"§a" + name, "§7Left a lobby §f" + String.format(Locale.ROOT, "%.1f", Math.abs(l.before) / 1000.0) + "s" + when
                        + "§7 they joined" + (l.times > 1 ? "\n§7In §f" + l.times + "§7 games" : "")
                        + (ranks.get(l) ? "" : "\n§7Rank unknown") + "\n§7Click to look up §f" + name, "/player " + name});
            }
            buttonLines(buttons);
        }
        List<String[]> buttons = new ArrayList<>();
        for (String name : rest) buttons.add(new String[] {"§f" + name, "§7Click to look up §f" + name, "/player " + name});
        buttonLines(buttons);
    }

    private void buttonLines(List<String[]> buttons) {
        for (int at = 0; at < buttons.size(); at += CANDIDATES_PER_LINE)
            env.chat(" ", null, buttons.subList(at, Math.min(buttons.size(), at + CANDIDATES_PER_LINE)).toArray(new String[0][]));
    }

    static final int CANDIDATES_PER_LINE = 6;

    void autoLookups(Game g) {
        if (!env.autoSearch() || g == null || !env.auroraReady()) return;
        for (String key : g.order) {
            Nick n = g.nicks.get(key);
            if (n.real == null && realNameOf(n.name) == null && lookupBody(n) != null && cosmeticCount(n) > 1) search(n, true);
        }
    }
}
