package cosmeticdenicker;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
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

import static cosmeticdenicker.Engine.lower;
import static cosmeticdenicker.Engine.plain;

/**
 * Island cosmetics (shopkeeper skins, toppers, figurines), death cries, victory dances, glyphs and
 * wood skins. Islands are tied to players by where they spawn; on team modes a teammate's own
 * cosmetics are ruled out with Aurora's copy of their Hypixel data. Client thread only.
 */
final class Islands {
    static final double ISLAND_NEAR = 16, ISLAND_MAX_UP = 75, ISLAND_APART = 32, ISLAND_LOBBY_BLOCKS = 30;
    static final long ISLAND_START_MS = 1000, RESPAWN_MIN = 4000, RESPAWN_MAX = 6500, SETTLE_MS = 10000;
    static final long TOPPER_WATCH_MS = 8000, TOPPER_BUILD_MS = 2500;
    static final int TOPPER_MIN_BLOCKS = 10, TOPPER_NEAR_MIN = 3, TOPPER_NEAR_MIN_BLOCKS = 20;
    static final double TOPPER_NEAR_SHARE = 0.04;
    static final long EFFECT_MS = 8000;
    static final double EFFECT_BLOCKS = 16;
    static final long COPY_MS = 5000, STALE_MS = 7 * 86400000L;
    static final String CACHE = "/v3/cache/hypixel";
    static final long CRY_MS = 1500;
    static final double CRY_BLOCKS = 3, CRY_FALL = 12;
    static final long GLYPH_MS = 2000;
    static final double GLYPH_BLOCKS = 3, GLYPH_UP_LO = 0.5, GLYPH_UP_HI = 8;
    static final int GLYPH_MIN = 2;
    static final long DANCE_MS = 9000;
    static final double DANCE_BLOCKS = 32;
    static final int DANCE_CLONES = 5;
    static final long LATE_START_MS = 6000;
    static final double LATE_SNAP = 10;
    static final long BED_MATCH_MS = 3000;
    static final long[] WOOL_MS = {2000, 120000};
    static final double WOOL_BLOCKS = 6, WOOL_SHARE = 0.8;
    static final int WOOL_MIN = 4;
    static final Set<String> RANDOM = new HashSet<>(Arrays.asList("random_cosmetic", "random_favorite_cosmetic"));
    static final Map<String, String> BED_CODES = new HashMap<>();

    static {
        String[] c = {"red", "c", "blue", "9", "green", "a", "yellow", "e", "aqua", "b", "white", "f", "pink", "d", "gray", "8", "grey", "8"};
        for (int i = 0; i < c.length; i += 2) BED_CODES.put(c[i], c[i + 1]);
    }

    static final class Home {
        final Pos pos;
        final String how;
        boolean late;

        Home(Pos pos, String how) {
            this.pos = pos;
            this.how = how;
        }
    }

    static final class Thing {
        final int id;
        final String kind;   // npc, stand, mob
        final Pos pos;
        final long at;
        long changedAt;
        double moved;
        final Map<String, Wire.Stack> equip = new HashMap<>();
        UUID uuid;
        int type;
        Map<Integer, Object> meta;
        String name;
        boolean invisible;

        Thing(int id, String kind, Pos pos, long at) {
            this.id = id;
            this.kind = kind;
            this.pos = pos;
            this.at = at;
            this.changedAt = at;
        }
    }

    static final class Found {
        String key, cat, look, skin;
        boolean upsideDown;
        Pos pos;
        long at;
        List<String> tokens;
    }

    static final class Spot {
        final Pos pos;
        String look;
        boolean everyman;

        Spot(Pos pos, String look) {
            this.pos = pos;
            this.look = look;
        }
    }

    static final class Blk {
        final int x, y, z, id, m;
        final long at;

        Blk(int x, int y, int z, int id, int m, long at) {
            this.x = x;
            this.y = y;
            this.z = z;
            this.id = id;
            this.m = m;
            this.at = at;
        }
    }

    static final class Topper {
        final String key, look;
        final Pos pos;

        Topper(String key, String look, Pos pos) {
            this.key = key;
            this.look = look;
            this.pos = pos;
        }
    }

    static final class Bed {
        final int x, y, z;
        final List<int[]> parts = new ArrayList<>();
        Long gone;
        boolean used, woolDone;
        final Map<Integer, Integer> wool = new HashMap<>();
        int woolN;

        Bed(int x, int y, int z) {
            this.x = x;
            this.y = y;
            this.z = z;
            parts.add(new int[] {x, y, z});
        }

        Pos pos() { return new Pos(x + 0.5, y, z + 0.5); }
    }

    static final class BedLine {
        final String word, code;
        final boolean own;
        final long at;
        boolean done;

        BedLine(String word, boolean own, String code, long at) {
            this.word = word;
            this.own = own;
            this.code = code;
            this.at = at;
        }
    }

    static final class Cry {
        final String id, sound;
        final Pos pos;
        final long at;
        boolean done;

        Cry(String id, String sound, Pos pos, long at) {
            this.id = id;
            this.sound = sound;
            this.pos = pos;
            this.at = at;
        }
    }

    static final class Cap {
        final String name;
        final Pos pos;
        final long at;
        final Map<String, Integer> colours = new HashMap<>();

        Cap(String name, Pos pos, long at) {
            this.name = name;
            this.pos = pos;
            this.at = at;
        }
    }

    static final class Real {
        final String name, real;
        String uuid;

        Real(String name, String real, String uuid) {
            this.name = name;
            this.real = real;
            this.uuid = uuid;
        }
    }

    static final class Ask {
        final String key, cat;
        final Engine.Game g;
        final List<String> ids, nicks;
        final List<Real> reals = new ArrayList<>();
        /** Only a look-alike: never more than a maybe. */
        boolean likely;

        Ask(String key, Engine.Game g, String cat, List<String> ids, List<String> nicks) {
            this.key = key;
            this.g = g;
            this.cat = cat;
            this.ids = ids;
            this.nicks = nicks;
        }
    }

    /** One game's island state. */
    static final class State {
        final Map<String, Home> homes = new HashMap<>();
        final Set<String> bad = new HashSet<>();
        final Map<String, Long> died = new HashMap<>(), finalDied = new HashMap<>();
        final Map<Integer, Thing> things = new LinkedHashMap<>();
        final Set<String> done = new HashSet<>();
        final Map<String, Set<String>> ids = new HashMap<>();
        final Map<String, String> teamOf = new HashMap<>();
        final List<Ask> asks = new ArrayList<>();
        final List<Spot> keeperSpots = new ArrayList<>();
        final List<Pos> figSpots = new ArrayList<>();
        List<Blk> startBlocks = new ArrayList<>();
        final List<Topper> toppers = new ArrayList<>();
        final Map<UUID, String> byUuid = new HashMap<>();
        final List<Cry> cries = new ArrayList<>();
        final List<Cap> glyphs = new ArrayList<>(), glyphDone = new ArrayList<>();
        final Map<String, Set<UUID>> clones = new HashMap<>();
        final List<String[]> rides = new ArrayList<>();   // {rider, type key}
        final List<Bed> beds = new ArrayList<>();
        final List<BedLine> bedLines = new ArrayList<>();
        final Set<String> woolMaybes = new HashSet<>();
        Map<String, String> winners;
        boolean lastLeftDone, timer;
    }

    private final Engine c;
    private final Data d;
    /** Skins seen this session (from the tab list), and the names they came with. */
    final Map<UUID, String> skins = new HashMap<>(), skinNames = new HashMap<>();
    /** Aurora's copy of players' Hypixel data: uuid -> {fields map or null, updated, at}. */
    final Map<String, Object[]> hyCache = new HashMap<>();

    Islands(Engine c) {
        this.c = c;
        this.d = c.d;
    }

    private long now() { return c.now(); }

    private void log(String s) { c.env.log(s); }

    static String ukey(UUID u) { return u == null ? null : u.toString().replace("-", "").toLowerCase(Locale.ROOT); }

    static List<String> idsOf(String id) { return Arrays.asList(id.split(",")); }

    static String token(List<String> ids) { return String.join("|", ids); }

    State s(Engine.Game g) {
        if (g.x == null) g.x = new State();
        return g.x;
    }

    // ------------------------------------------------------------------ skins and names

    void noteSkin(UUID uuid, String name, String textures) {
        String id = Decoder.skinId(textures);
        if (id == null || uuid == null) return;
        skins.put(uuid, id);
        skinNames.put(uuid, name == null ? "" : name);
    }

    void rememberTab(Engine.Game g) {
        State s = s(g);
        for (Env.Tab t : c.env.tab()) {
            if (t.uuid == null || t.name == null) continue;
            s.byUuid.put(t.uuid, t.name);
            noteSkin(t.uuid, t.name, t.textures);
        }
    }

    String nameOfUuid(Engine.Game g, UUID uuid) {
        if (uuid == null) return null;
        State s = s(g);
        String n = s.byUuid.get(uuid);
        if (n != null) return n;
        for (Env.Tab t : c.env.tab()) {
            if (uuid.equals(t.uuid) && t.name != null) {
                s.byUuid.put(uuid, t.name);
                return t.name;
            }
        }
        return null;
    }

    UUID uuidOfName(Engine.Game g, String name) {
        for (Map.Entry<UUID, String> e : s(g).byUuid.entrySet()) if (e.getValue().equalsIgnoreCase(name)) return e.getKey();
        return null;
    }

    /** The name as it's shown (case), from the uuid seen for it. */
    private String shownName(Engine.Game g, String name) {
        UUID u = uuidOfName(g, name);
        String n = u == null ? null : s(g).byUuid.get(u);
        return n != null ? n : name;
    }

    boolean isNickName(Engine.Game g, String name) {
        for (Env.Tab t : c.env.tab()) if (t.name.equalsIgnoreCase(name)) return c.isNick(t.name, t.uuid);
        UUID u = uuidOfName(g, name);
        return u != null && u.version() == 1;
    }

    static boolean npcUuid(UUID u) { return u != null && u.version() == 2; }

    void islandAdd(Engine.Game g, String owner, String cat, String id, String how) {
        State s = s(g);
        String k = lower(owner) + "|" + cat;
        Set<String> set = s.ids.computeIfAbsent(k, x -> new HashSet<>());
        set.add(id);
        List<String> all = new ArrayList<>();
        for (String i : set) all.addAll(idsOf(i));
        Collections.sort(all);
        if (all.size() > idsOf(id).size()) {
            c.clearKind(g, owner, cat);
            c.addClue(g, owner, cat, all, false, "their island showed more than one");
            return;
        }
        c.addClue(g, owner, cat, idsOf(id), true, how);
    }

    // ------------------------------------------------------------------ spawn points

    static Double median(List<Double> list) {
        if (list.isEmpty()) return null;
        Collections.sort(list);
        return list.get(list.size() / 2);
    }

    private List<Double> startHeights(State s) {
        List<Double> hs = new ArrayList<>();
        for (Home h : s.homes.values()) if ("at the start".equals(h.how)) hs.add(h.pos.y);
        return hs;
    }

    /** False when the spot doesn't look like an island (a respawn at the wrong height). */
    boolean islandHome(Engine.Game g, String name, Pos pos, String how) {
        if (name == null || pos == null) return true;
        State s = s(g);
        String key = lower(name);
        if ("respawned".equals(how)) {
            Double m = median(startHeights(s));
            if (m != null && Math.abs(pos.y - m) > 8) return false;
        }
        Home old = s.homes.get(key);
        if (old != null && "their wool".equals(old.how) && !"their wool".equals(how)) {
            log("island: " + name + " " + how + " replaces the guess from the wool");
        } else if (old != null) {
            if (old.pos.flat(pos) > 8) s.bad.add(key);
            return true;
        }
        s.homes.put(key, new Home(pos, how));
        log("island: " + name + " spawns at " + pos + " (" + how + ")");
        soon(g);
        return true;
    }

    /**
     * Far islands' players show up a second or two after the spawn points are read. Where one first
     * appears then is their spawn, snapped to the nearest spot made by turning and mirroring the
     * on-time spawns about 0,0.
     */
    void lateStart(Engine.Game g, String name, Pos pos) {
        State s = s(g);
        if (name == null || pos == null || g.startAt == null || s.homes.containsKey(lower(name))) return;
        if (now() - g.startAt > LATE_START_MS) return;
        if (Math.sqrt(pos.x * pos.x + pos.z * pos.z) < ISLAND_LOBBY_BLOCKS) return;
        Double m = median(startHeights(s));
        if (m != null && Math.abs(pos.y - m) > 4) return;
        double[] best = null;
        for (Home h : s.homes.values()) {
            if (!"at the start".equals(h.how) || h.late) continue;
            double x = h.pos.x, z = h.pos.z;
            double[][] spots = {{x, z}, {-x, z}, {x, -z}, {-x, -z}, {z, x}, {-z, x}, {z, -x}, {-z, -x}};
            for (double[] sp : spots) {
                double dd = Math.sqrt((sp[0] - pos.x) * (sp[0] - pos.x) + (sp[1] - pos.z) * (sp[1] - pos.z));
                if (dd <= LATE_SNAP && (best == null || dd < best[2])) best = new double[] {sp[0], sp[1], dd};
            }
        }
        Pos at = best != null ? new Pos(best[0], pos.y, best[1]) : pos;
        if (best != null) for (Home h : s.homes.values()) if (h.pos.flat(at) < 4) return;   // someone's already there
        if (islandHome(g, name, at, "at the start") && s.homes.containsKey(lower(name))) s.homes.get(lower(name)).late = true;
    }

    void readTeams(Engine.Game g) {
        State s = s(g);
        for (Env.Tab t : c.env.tab()) {
            String p = plain(t.prefix).trim();
            if (p.isEmpty()) continue;
            String letter = p.split("\\s+")[0];
            String l = lower(t.name);
            if (!s.teamOf.containsKey(l) && uuidOfName(g, t.name) != null) s.teamOf.put(l, letter);
        }
    }

    List<String> roster(Engine.Game g, String name) {
        State s = s(g);
        readTeams(g);
        String letter = s.teamOf.get(lower(name));
        if (letter == null) return null;
        List<String> out = new ArrayList<>();
        for (Map.Entry<String, String> e : s.teamOf.entrySet()) if (e.getValue().equals(letter)) out.add(e.getKey());
        Collections.sort(out);
        return out;
    }

    List<String> owners(State s, Pos pos) {
        List<String> out = new ArrayList<>();
        for (Map.Entry<String, Home> e : s.homes.entrySet()) {
            double dd = e.getValue().pos.flat(pos), up = pos.y - e.getValue().pos.y;
            if (dd <= ISLAND_NEAR && up >= -15 && up <= ISLAND_MAX_UP) out.add(e.getKey());
            else if (dd <= ISLAND_APART) return null;
        }
        for (String o : out) if (s.bad.contains(o)) return null;
        Collections.sort(out);
        return out.isEmpty() ? null : out;
    }

    // ------------------------------------------------------------------ looks

    String topperKey(int id, int m) {
        if (d.topperKeepData.contains(id)) return id + ":" + (id == 6 ? m % 8 : m);
        if (id == 44 || id == 126 || id == 182 || id == 175) return id + ":" + m % 8;
        if (id == 17 || id == 162 || id == 18 || id == 161) return id + ":" + m % 4;
        if (id == 155) return id + ":" + (m >= 2 ? 2 : m);
        return String.valueOf(id);
    }

    private static int[] keyNums(String k) {
        int colon = k.indexOf(':');
        try {
            if (colon < 0) return new int[] {Integer.parseInt(k), 0};
            return new int[] {Integer.parseInt(k.substring(0, colon)), Integer.parseInt(k.substring(colon + 1))};
        } catch (NumberFormatException e) {
            return new int[] {0, 0};
        }
    }

    /** A topper's look ("blocks:id:metaxcount|...|size:HhAxB") and where it stands. */
    Object[] topperLook(List<Blk> blocks) {
        Map<String, Integer> counts = new HashMap<>();
        List<String> order = new ArrayList<>();
        int lx = Integer.MAX_VALUE, ly = Integer.MAX_VALUE, lz = Integer.MAX_VALUE, hx = Integer.MIN_VALUE, hy = Integer.MIN_VALUE, hz = Integer.MIN_VALUE;
        for (Blk b : blocks) {
            String k = topperKey(b.id, b.m);
            if (!counts.containsKey(k)) {
                counts.put(k, 0);
                order.add(k);
            }
            counts.merge(k, 1, Integer::sum);
            lx = Math.min(lx, b.x);
            ly = Math.min(ly, b.y);
            lz = Math.min(lz, b.z);
            hx = Math.max(hx, b.x);
            hy = Math.max(hy, b.y);
            hz = Math.max(hz, b.z);
        }
        order.sort((p, q) -> {
            int[] a = keyNums(p), b = keyNums(q);
            return a[0] != b[0] ? Integer.compare(a[0], b[0]) : Integer.compare(a[1], b[1]);
        });
        List<String> parts = new ArrayList<>();
        for (String k : order) parts.add(k + "x" + counts.get(k));
        int a = hx - lx + 1, cc = hz - lz + 1;
        if (a > cc) {
            int t = a;
            a = cc;
            cc = t;
        }
        String look = "blocks:" + String.join("|", parts) + "|size:" + (hy - ly + 1) + "h" + a + "x" + cc;
        return new Object[] {look, new Pos((lx + hx) / 2.0 + 0.5, ly, (lz + hz) / 2.0 + 0.5)};
    }

    static final class Parsed {
        final Map<String, Integer> counts = new HashMap<>();
        int total;
    }

    private static final Pattern COUNT = Pattern.compile("^(.*?)x(\\d+)$");

    static Parsed parseTopper(String look) {
        Parsed p = new Parsed();
        for (String part : look.substring(Math.min(7, look.length())).split("\\|")) {
            if (part.startsWith("size:")) continue;
            Matcher m = COUNT.matcher(part);
            if (m.find()) {
                int n = Integer.parseInt(m.group(2));
                p.counts.put(m.group(1), n);
                p.total += n;
            }
        }
        return p;
    }

    static final class Known {
        final String id;
        final Parsed p;
        final int[] size;   // high, thin, wide

        Known(String id, Parsed p, int[] size) {
            this.id = id;
            this.p = p;
            this.size = size;
        }
    }

    private List<Known> topperList;

    List<Known> topperLooks() {
        if (topperList == null) {
            topperList = new ArrayList<>();
            for (Map.Entry<String, String> e : d.islandLooks.getOrDefault("topper", Collections.<String, String>emptyMap()).entrySet()) {
                topperList.add(new Known(e.getValue(), parseTopper(e.getKey()), size(e.getKey())));
            }
        }
        return topperList;
    }

    private static final Pattern SIZE = Pattern.compile("\\|size:(\\d+)h(\\d+)x(\\d+)$");

    static int[] size(String look) {
        Matcher m = SIZE.matcher(look);
        if (!m.find()) return null;
        return new int[] {Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)), Integer.parseInt(m.group(3))};
    }

    String topperText(String look) {
        int[] sz = size(look);
        if (sz == null || sz[1] > 2 || sz[2] < 15 || sz[0] < 5 || sz[0] > 14) return null;
        for (String k : parseTopper(look).counts.keySet()) if (!d.topperTextBlocks.contains(k)) return null;
        return "islandtopper_tourney";
    }

    String topperOnStand(Map<String, Integer> x) {
        List<String> fits = new ArrayList<>();
        for (String stair : d.topperStandBlocks) {
            for (Known y : topperLooks()) {
                int extra = x.getOrDefault(stair, 0) - y.p.counts.getOrDefault(stair, 0);
                if (y.p.total >= TOPPER_NEAR_MIN_BLOCKS && extra >= 4 && extra <= 20) {
                    boolean same = true;
                    for (Map.Entry<String, Integer> b : x.entrySet()) if (!b.getKey().equals(stair) && !b.getValue().equals(y.p.counts.getOrDefault(b.getKey(), 0))) same = false;
                    for (Map.Entry<String, Integer> b : y.p.counts.entrySet()) if (!b.getKey().equals(stair) && !b.getValue().equals(x.getOrDefault(b.getKey(), 0))) same = false;
                    if (same && !fits.contains(y.id)) fits.add(y.id);
                }
            }
        }
        return fits.size() == 1 ? fits.get(0) : null;
    }

    String topperNear(String look) {
        String text = topperText(look);
        if (text != null) return text;
        Map<String, Integer> x = parseTopper(look).counts;
        List<Object[]> found = new ArrayList<>();   // {id, off, total}
        for (Known y : topperLooks()) {
            int off = 0;
            for (Map.Entry<String, Integer> b : x.entrySet()) off += Math.abs(b.getValue() - y.p.counts.getOrDefault(b.getKey(), 0));
            for (Map.Entry<String, Integer> b : y.p.counts.entrySet()) if (!x.containsKey(b.getKey())) off += b.getValue();
            found.add(new Object[] {y.id, off, y.p.total});
        }
        found.sort((a, b) -> Integer.compare((Integer) a[1], (Integer) b[1]));
        if (found.isEmpty() || (Integer) found.get(0)[2] < TOPPER_NEAR_MIN_BLOCKS) return null;
        Object[] best = found.get(0), next = found.size() > 1 ? found.get(1) : null;
        int allowed = Math.max(TOPPER_NEAR_MIN, (int) Math.floor((Integer) best[2] * TOPPER_NEAR_SHARE + 0.5));
        if ((Integer) best[1] > allowed || (next != null && !next[0].equals(best[0]) && (Integer) next[1] <= allowed * 3)) return topperOnStand(x);
        return (String) best[0];
    }

    /** Map blocks that leak into topper scans on some maps (stone brick and nether brick stairs, light blue pane). */
    static final Set<String> MAP_BLOCKS = new HashSet<>(Arrays.asList("109", "114", "160:3"));
    static final String LOOK_ALIKE = "looks like it, with map blocks around";

    /**
     * A known topper this look matches once map blocks are left out: the same counts except more
     * map blocks and fewer torches, up to 1 taller and 2 wider. Only when exactly one fits.
     */
    String topperLookAlike(String look) {
        Map<String, Integer> x = parseTopper(look).counts;
        int[] sx = size(look);
        String fit = null;
        for (Known y : topperLooks()) {
            if (y.p.total < TOPPER_NEAR_MIN_BLOCKS) continue;
            if (sx != null && y.size != null && (sx[0] < y.size[0] || sx[0] > y.size[0] + 1
                    || sx[1] < y.size[1] || sx[1] > y.size[1] + 2 || sx[2] < y.size[2] || sx[2] > y.size[2] + 2)) continue;
            Set<String> keys = new HashSet<>(x.keySet());
            keys.addAll(y.p.counts.keySet());
            boolean same = true;
            for (String k : keys) {
                int a = x.getOrDefault(k, 0), b = y.p.counts.getOrDefault(k, 0);
                if (MAP_BLOCKS.contains(k) ? a < b : "50".equals(k) ? a > b : a != b) {
                    same = false;
                    break;
                }
            }
            if (!same) continue;
            if (fit != null && !fit.equals(y.id)) return null;
            fit = y.id;
        }
        return fit;
    }

    // Figurines: compared by slot and item only

    private List<Object[]> figList;   // {id, bag, size}

    static String reduceToken(String t) {
        Matcher m = Pattern.compile("^([A-Za-z]+):(\\d+)").matcher(t);
        return m.find() ? m.group(1) + ":" + m.group(2) : t;
    }

    static Map<String, Integer> bagOf(List<String> tokens) {
        Map<String, Integer> m = new HashMap<>();
        for (String t : tokens) m.merge(t, 1, Integer::sum);
        return m;
    }

    List<Object[]> figLooks() {
        if (figList == null) {
            figList = new ArrayList<>();
            for (Map.Entry<String, String> e : d.islandLooks.getOrDefault("figurine", Collections.<String, String>emptyMap()).entrySet()) {
                List<String> tokens = new ArrayList<>();
                for (String t : e.getKey().split("\\|")) tokens.add(reduceToken(t));
                figList.add(new Object[] {e.getValue(), bagOf(tokens), tokens.size()});
            }
        }
        return figList;
    }

    /** The figurine ids these items fit and whether it's sure, or null. */
    @SuppressWarnings("unchecked")
    Object[] figurineId(List<String> tokens) {
        Map<String, Integer> x = bagOf(tokens);
        TreeSet<String> exact = new TreeSet<>(), partial = new TreeSet<>();
        int looks = 0;
        for (Object[] f : figLooks()) {
            Map<String, Integer> bag = (Map<String, Integer>) f[1];
            boolean inside = true, same = (Integer) f[2] == tokens.size();
            for (Map.Entry<String, Integer> t : x.entrySet()) {
                int have = bag.getOrDefault(t.getKey(), 0);
                if (have < t.getValue()) inside = false;
                if (have != t.getValue()) same = false;
            }
            if (same) looks++;
            for (String id : idsOf((String) f[0])) {
                if (same) exact.add(id);
                if (inside) partial.add(id);
            }
        }
        if (!exact.isEmpty()) return new Object[] {new ArrayList<>(exact), looks == 1 && exact.size() == 1};
        if (!partial.isEmpty() && partial.size() <= 2 && tokens.size() >= 3) return new Object[] {new ArrayList<>(partial), false};
        return null;
    }

    static int n(Map<Integer, Object> m, int k) {
        Object v = m == null ? null : m.get(k);
        return v instanceof Number ? ((Number) v).intValue() : 0;
    }

    static String mobLook(Thing t) {
        Map<Integer, Object> m = t.meta;
        String look = "mob:" + t.type;
        if ((n(m, 0) & 32) != 0 || t.invisible) look += ":invisible";
        if (t.type == 51 && n(m, 13) == 1) look += ":wither";
        if (t.type == 54 && n(m, 12) == 1) look += ":baby";
        if (t.type == 54 && n(m, 13) == 1) look += ":villager";
        if (t.type == 120) look += ":job" + n(m, 16);
        if (t.type == 100) look += ":kind" + n(m, 19);
        if (t.type == 98) look += ":kind" + n(m, 18);
        if (t.type == 91) look += ":colour" + (n(m, 16) % 16);
        Set<Integer> ageable = new HashSet<>(Arrays.asList(90, 92, 93, 95, 96, 100, 101, 120));
        if (ageable.contains(t.type) && n(m, 12) < 0) look += ":baby";
        return look;
    }

    String lookId(String cat, String look) {
        String id = d.islandLooks.getOrDefault(cat, Collections.<String, String>emptyMap()).get(look);
        if (id != null) return id;
        if ("topper".equals(cat)) return topperNear(look);
        return null;
    }

    // ------------------------------------------------------------------ teammates' cosmetics (Aurora)

    interface Fields {
        void got(Map<String, Object[]> infos, String err);
    }

    void hypixelFields(List<String> uuids, Fields cb) {
        List<String> want = new ArrayList<>();
        Map<String, Object[]> out = new HashMap<>();
        for (String u : uuids) {
            Object[] cached = hyCache.get(u);
            if (cached != null && now() - (Long) cached[2] < 600000) out.put(u, cached);
            else want.add(u);
        }
        if (want.isEmpty()) {
            cb.got(out, null);
            return;
        }
        if (!c.env.auroraReady()) {
            cb.got(null, "no Aurora key");
            return;
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("uuids", new ArrayList<Object>(want));
        c.env.aurora(CACHE, Json.write(body), (status, text) -> {
            Object data;
            try {
                data = status >= 200 && status < 300 ? Json.parse(text) : null;
            } catch (RuntimeException bad) {
                data = null;
            }
            if (!(data instanceof Map) || Boolean.FALSE.equals(Json.at(data, "success"))) {
                cb.got(null, "Aurora didn't answer");
                return;
            }
            Map<String, Object> byKey = new HashMap<>();
            for (Map.Entry<String, Object> e : Data.obj(data).entrySet()) {
                if (e.getValue() instanceof Map) byKey.put(e.getKey().replace("-", "").toLowerCase(Locale.ROOT), e.getValue());
            }
            for (String u : want) {
                Object entry = byKey.get(u);
                Object bw = entry != null && !Boolean.FALSE.equals(Json.at(entry, "success")) ? Json.at(entry, "player.stats.Bedwars") : null;
                Object[] v = bw instanceof Map ? new Object[] {bw, (long) Data.num(Json.at(entry, "lastUpdated")), now()} : new Object[] {null, 0L, now()};
                hyCache.put(u, v);
                out.put(u, v);
            }
            cb.got(out, null);
        });
    }

    static String islandField(String cat, Object fields) {
        if (!(fields instanceof Map)) return null;
        Object v = null;
        if ("npc".equals(cat)) v = Json.at(fields, "activeNPCSkin");
        else if ("topper".equals(cat)) v = Json.at(fields, "activeIslandTopper");
        else if ("figurine".equals(cat)) v = Json.at(fields, "figurines.active");
        return v instanceof String ? (String) v : null;
    }

    void checkTeam(Ask ask, Runnable done) {
        Engine.Game g = ask.g;
        String cat = ask.cat;
        List<String> ids = ask.ids;
        List<String> uuids = new ArrayList<>();
        for (Real r : ask.reals) uuids.add(r.uuid);
        hypixelFields(uuids, (infos, err) -> {
            if (err != null) {
                for (String n : ask.nicks) c.addClue(g, n, cat, ids, false, "on their team's island - teammates not checked (" + err + ")");
                if (done != null) done.run();
                return;
            }
            List<String> unsure = new ArrayList<>();
            for (Real r : ask.reals) {
                Object[] info = infos.get(r.uuid);
                boolean on = info != null && info[0] != null;
                String has = on ? islandField(cat, info[0]) : null;
                if (has != null && ids.contains(has)) {
                    log("island: " + token(ids) + " is " + r.name + "'s (Aurora) - not the nicks'");
                    for (String n : ask.nicks) c.removeClue(g, n, cat, token(ids));
                    if (done != null) done.run();
                    return;
                }
                if (!on) unsure.add(r.name + " isn't on Aurora");
                else if ((Long) info[1] == 0 || c.env.wallNow() - (Long) info[1] > STALE_MS) unsure.add(r.name + "'s data is old");
                else if (has != null && RANDOM.contains(has)) unsure.add(r.name + " has it on random");
            }
            for (String n : ask.nicks) c.removeClue(g, n, cat, token(ids));
            if (!unsure.isEmpty()) {
                log("island: " + token(ids) + " likely a teammate's (" + String.join(", ", unsure) + ")");
            } else if (ask.nicks.size() > 1) {
                for (String n : ask.nicks) c.addClue(g, n, cat, ids, false, "one of " + String.join(", ", ask.nicks) + " - can't tell which");
            } else if (ask.nicks.size() == 1 && ask.likely) {
                c.addClue(g, ask.nicks.get(0), cat, ids, false, LOOK_ALIKE);
            } else if (ask.nicks.size() == 1) {
                islandAdd(g, ask.nicks.get(0), cat, String.join(",", ids), "their team's island, not a teammate's");
            }
            if (done != null) done.run();
        });
    }

    void islandTeam(Engine.Game g, List<String> own, String cat, List<String> ids, boolean likely) {
        List<String> team = roster(g, own.get(0));
        if (team == null) {
            log("island: team of " + own.get(0) + " unknown");
            return;
        }
        for (String o : own) if (!team.contains(o)) return;
        List<String> nicks = new ArrayList<>();
        List<Real> reals = new ArrayList<>();
        for (String n : team) {
            String shown = shownName(g, n);
            if (isNickName(g, shown)) {
                String real = c.realNameOf(shown);
                if (real != null) reals.add(new Real(shown, real, null));
                else nicks.add(shown);
            } else {
                reals.add(new Real(shown, null, ukey(uuidOfName(g, n))));
            }
        }
        if (nicks.isEmpty()) return;
        State s = s(g);
        String askKey = token(ids) + "|" + String.join(",", team);
        for (Ask a : s.asks) if (a.key.equals(askKey)) return;
        Ask ask = new Ask(askKey, g, cat, ids, nicks);
        ask.likely = likely;
        s.asks.add(ask);
        for (String n : nicks) c.addClue(g, n, cat, ids, false, "on their team's island - teammates not checked yet");
        // a denicked teammate is checked by their real name (its uuid from Mojang)
        int[] needed = {1};
        Runnable ready = () -> {
            if (--needed[0] <= 0) checkTeam(ask, null);
        };
        for (Real r : reals) {
            if (r.uuid != null) {
                ask.reals.add(r);
            } else if (r.real != null) {
                needed[0]++;
                c.env.mojang(r.real, id -> {
                    ask.reals.add(new Real(r.name, null, id != null ? id.toLowerCase(Locale.ROOT) : "unknown-" + r.name));
                    ready.run();
                });
            }
        }
        ready.run();
    }

    // ------------------------------------------------------------------ judging what's on the islands

    String deathCopy(Engine.Game g, State s, Found f) {
        for (Map.Entry<String, Long> e : s.finalDied.entrySet()) {
            UUID u = uuidOfName(g, e.getKey());
            if (u != null && f.skin.equals(skins.get(u)) && f.at >= e.getValue() - 1000 && f.at <= e.getValue() + COPY_MS) return e.getKey();
        }
        return null;
    }

    boolean nearEffect(Engine.Game g, Thing t) {
        for (Engine.Event ev : g.events) {
            if (ev.pos != null && !"dance".equals(ev.kind) && t.at >= ev.at - 500 && t.at - ev.at <= EFFECT_MS && ev.pos.dist(t.pos) <= EFFECT_BLOCKS) return true;
        }
        return false;
    }

    void decide(Engine.Game g, List<String> own, String cat, String look) {
        String id = lookId(cat, look);
        boolean likely = false;
        if (id == null && "topper".equals(cat)) {
            id = topperLookAlike(look);
            likely = id != null;
        }
        log("island: " + String.join("/", own) + "'s " + cat + " " + look + " = " + id + (likely ? " (look-alike)" : ""));
        if (id == null) return;
        if (own.size() == 1 && g.solo) {
            String nm = shownName(g, own.get(0));
            if (!isNickName(g, nm)) return;
            if (likely) c.addClue(g, nm, cat, idsOf(id), false, LOOK_ALIKE);
            else islandAdd(g, nm, cat, id, "on their island");
            return;
        }
        islandTeam(g, own, cat, idsOf(id), likely);
    }

    boolean woolOnly(State s, List<String> own) {
        for (String o : own) if (s.homes.containsKey(o) && "their wool".equals(s.homes.get(o).how)) return true;
        return false;
    }

    void woolMaybe(Engine.Game g, State s, List<String> own, Found f) {
        String key = f.key + "|" + String.join(",", own);
        if (!s.woolMaybes.add(key)) return;
        String id = !"everyman".equals(f.look) && !"skullstack".equals(f.look) && !"figurine".equals(f.cat) ? lookId(f.cat, f.look) : null;
        if (id == null && "topper".equals(f.cat)) id = topperLookAlike(f.look);
        log("island: " + String.join("/", own) + "'s " + f.cat + " " + f.look + " (known by the wool only) = " + id);
        if (id == null) return;
        for (String o : own) {
            String nm = shownName(g, o);
            if (isNickName(g, nm)) c.addClue(g, nm, f.cat, idsOf(id), false, "only the wool around the bed said whose island it is");
        }
    }

    void judge(Engine.Game g) {
        if (g.startAt == null || g.overAt != null) return;
        State s = s(g);
        readTeams(g);
        lastLeft(g);
        long t0 = now();
        boolean again = false;
        List<Found> found = new ArrayList<>();
        List<Thing> mobs = new ArrayList<>();
        for (Thing t : s.things.values()) {
            if ("npc".equals(t.kind)) {
                String skin = skins.get(t.uuid);
                if (skin != null) {
                    Found f = new Found();
                    f.key = "npc|" + t.id;
                    f.cat = "npc";
                    f.look = "skin:" + skin;
                    f.skin = skin;
                    f.upsideDown = d.upsideDown.contains(skinNames.getOrDefault(t.uuid, ""));
                    f.pos = t.pos;
                    f.at = t.at;
                    found.add(f);
                }
            } else if ("mob".equals(t.kind) && !d.notShopkeepers.contains(t.type) && (t.name == null || d.upsideDown.contains(t.name))) {
                if (t0 - t.at < SETTLE_MS) again = true;
                else if (t.moved <= 0.5 && !nearEffect(g, t)) mobs.add(t);
            }
        }
        // mobs of one kind standing together are one shopkeeper (Cluck Stack...)
        Set<Thing> used = new HashSet<>();
        for (Thing first : mobs) {
            if (used.contains(first)) continue;
            List<Thing> group = new ArrayList<>();
            group.add(first);
            used.add(first);
            for (int i = 0; i < group.size(); i++) {
                for (Thing o : mobs) {
                    if (!used.contains(o) && o.type == first.type && group.get(i).pos.flat(o.pos) <= 2) {
                        used.add(o);
                        group.add(o);
                    }
                }
            }
            Thing upright = group.get(0);
            for (Thing t : group) {
                if (!d.upsideDown.contains(t.name == null ? "" : t.name)) {
                    upright = t;
                    break;
                }
            }
            String look = mobLook(upright);
            if (group.size() > 1) look += ":stack";
            else if (d.upsideDown.contains(first.name == null ? "" : first.name)) look += ":upsidedown";
            int minId = first.id;
            for (Thing t : group) minId = Math.min(minId, t.id);
            Found f = new Found();
            f.key = "npc|" + minId;
            f.cat = "npc";
            f.look = look;
            f.pos = first.pos;
            found.add(f);
        }
        for (Topper t : s.toppers) {
            Found f = new Found();
            f.key = "top|" + t.key;
            f.cat = "topper";
            f.look = t.look;
            f.pos = t.pos;
            found.add(f);
        }
        // figurines: armor stands wearing things, standing together
        List<Thing> stands = new ArrayList<>();
        for (Thing t : s.things.values()) if ("stand".equals(t.kind) && t.name == null && !t.equip.isEmpty() && !nearEffect(g, t)) stands.add(t);
        Set<Thing> usedS = new HashSet<>();
        for (Thing first : stands) {
            if (usedS.contains(first)) continue;
            List<Thing> group = new ArrayList<>();
            group.add(first);
            usedS.add(first);
            for (int i = 0; i < group.size(); i++) {
                for (Thing o : stands) {
                    if (!usedS.contains(o) && group.get(i).pos.dist(o.pos) <= 1.6) {
                        usedS.add(o);
                        group.add(o);
                    }
                }
            }
            boolean quiet = true;
            int minId = first.id;
            for (Thing t : group) {
                if (t0 - t.changedAt < 3000) quiet = false;
                minId = Math.min(minId, t.id);
            }
            if (!quiet) {
                again = true;
                continue;
            }
            String headName = null;
            int skulls = 0;
            List<String> tokens = new ArrayList<>();
            for (Thing t : group) {
                int worn = 0;
                for (Map.Entry<String, Wire.Stack> e : t.equip.entrySet()) {
                    Wire.Stack item = e.getValue();
                    if (item == null) continue;
                    worn++;
                    tokens.add(e.getKey() + ":" + item.id);
                    String nm = item.name == null ? null : plain(item.name);
                    if ("head".equals(e.getKey()) && nm != null && d.islandLooks.getOrDefault("npc", Collections.<String, String>emptyMap()).containsKey("head:" + nm)) headName = nm;
                }
                Wire.Stack head = t.equip.get("head");
                if (worn == 1 && head != null && head.id == 397) skulls++;
            }
            Collections.sort(tokens);
            Found f = new Found();
            f.pos = first.pos;
            if (headName != null) {
                f.key = "npc|" + minId;
                f.cat = "npc";
                f.look = "head:" + headName;
            } else if (group.size() == 3 && skulls == 3) {
                f.key = "npc|" + minId;
                f.cat = "npc";
                f.look = "skullstack";
            } else if (!tokens.isEmpty()) {
                f.key = "fig|" + minId + "|" + group.size();
                f.cat = "figurine";
                f.tokens = tokens;
                f.look = String.join("|", tokens);
            } else {
                continue;
            }
            found.add(f);
        }
        for (Found f : found) {
            if (s.done.contains(f.key)) continue;
            String copyOf = "npc".equals(f.cat) && f.skin != null ? deathCopy(g, s, f) : null;
            List<String> own = copyOf == null ? owners(s, f.pos) : null;
            if (copyOf != null) {
                s.done.add(f.key);
            } else if (own != null && woolOnly(s, own)) {
                woolMaybe(g, s, own, f);
            } else if (own != null) {
                s.done.add(f.key);
                onIsland(g, s, f, own);
            }
        }
        if (again) soon(g);
    }

    private void onIsland(Engine.Game g, State s, Found f, List<String> own) {
        boolean skip = false;
        if ("figurine".equals(f.cat)) {
            for (Pos p : s.figSpots) if (p.dist(f.pos) <= 4) skip = true;
            if (!skip) s.figSpots.add(f.pos);
        }
        // the Everyman changes look during the game; a stack seen before the rest loaded is the same shopkeeper
        if ("npc".equals(f.cat) && !skip) {
            Spot spot = null;
            for (Spot k : s.keeperSpots) if (k.pos.flat(f.pos) <= 1.5 && Math.abs(k.pos.y - f.pos.y) <= 3) spot = k;
            if (spot == null) {
                s.keeperSpots.add(new Spot(f.pos, f.look));
            } else if (spot.everyman) {
                skip = true;
            } else if (f.look.equals(spot.look + ":stack")) {
                for (String o : own) {
                    c.clearKind(g, shownName(g, o), "npc");
                    s.ids.remove(o + "|npc");
                }
                spot.look = f.look;
            } else if (spot.look.equals(f.look + ":stack") || spot.look.equals(f.look)) {
                skip = true;
            } else {
                spot.everyman = true;
                for (String o : own) {
                    c.clearKind(g, shownName(g, o), "npc");
                    s.ids.remove(o + "|npc");
                }
                f.look = "everyman";
                f.skin = null;
            }
        }
        if (skip) return;
        if ("skullstack".equals(f.look)) {
            for (String o : own) {
                String nm = shownName(g, o);
                if (isNickName(g, nm)) c.addClue(g, nm, "npc", Collections.singletonList("npcskin_skull_stack"), false, "a Skull Stack on their island (id not confirmed)");
            }
        } else if ("figurine".equals(f.cat)) {
            Object[] r = figurineId(f.tokens);
            @SuppressWarnings("unchecked")
            List<String> ids = r == null ? null : (List<String>) r[0];
            boolean sure = r != null && (Boolean) r[1];
            log("island: " + String.join("/", own) + "'s figurine " + f.look + " = " + (ids == null ? "?" : token(ids)));
            if (ids == null) return;
            if (own.size() == 1 && g.solo) {
                String nm = shownName(g, own.get(0));
                if (isNickName(g, nm)) {
                    if (sure && ids.size() == 1) islandAdd(g, nm, "figurine", ids.get(0), "on their island");
                    else c.addClue(g, nm, "figurine", ids, false, "figurines that look alike");
                }
            } else if (ids.size() == 1 && sure) {
                islandTeam(g, own, "figurine", ids, false);
            }
        } else {
            // "You!": a shopkeeper in the skin of a player whose island it is
            List<String> self = new ArrayList<>();
            if (f.skin != null) {
                for (String o : own) {
                    UUID u = uuidOfName(g, o);
                    if (u != null && f.skin.equals(skins.get(u))) self.add(o);
                }
            }
            if (self.size() == 1) {
                String nm = shownName(g, self.get(0));
                if (isNickName(g, nm)) islandAdd(g, nm, "npc", f.upsideDown ? "npcskin_you_upside_down" : "npcskin_you", "their own skin on their island");
            } else {
                decide(g, own, f.cat, f.look);
            }
        }
    }

    void soon(Engine.Game g) {
        State s = s(g);
        if (s.timer) return;
        s.timer = true;
        c.env.later(2000, () -> {
            s.timer = false;
            if (c.game == g) judge(g);
        });
    }

    void addThing(Engine.Game g, Thing t) {
        if (g.overAt != null) return;
        s(g).things.put(t.id, t);
        soon(g);
    }

    static List<List<Blk>> blockGroups(List<Blk> blocks) {
        Map<String, Integer> cell = new HashMap<>();
        for (int i = 0; i < blocks.size(); i++) {
            Blk b = blocks.get(i);
            cell.put(b.x + "," + b.y + "," + b.z, i);
        }
        boolean[] used = new boolean[blocks.size()];
        List<List<Blk>> groups = new ArrayList<>();
        for (int f = 0; f < blocks.size(); f++) {
            if (used[f]) continue;
            used[f] = true;
            List<Blk> group = new ArrayList<>();
            group.add(blocks.get(f));
            for (int i = 0; i < group.size(); i++) {
                Blk b = group.get(i);
                for (int dx = -2; dx <= 2; dx++) for (int dy = -2; dy <= 2; dy++) for (int dz = -2; dz <= 2; dz++) {
                    Integer n = cell.get((b.x + dx) + "," + (b.y + dy) + "," + (b.z + dz));
                    if (n != null && !used[n]) {
                        used[n] = true;
                        group.add(blocks.get(n));
                    }
                }
            }
            groups.add(group);
        }
        return groups;
    }

    void buildToppers(Engine.Game g) {
        State s = s(g);
        List<Blk> blocks = new ArrayList<>();
        for (Blk b : s.startBlocks) if (b.at <= TOPPER_BUILD_MS && b.id != 0 && b.id != 26) blocks.add(b);
        for (List<Blk> group : blockGroups(blocks)) {
            if (group.size() < TOPPER_MIN_BLOCKS) continue;
            Object[] lp = topperLook(group);
            String look = (String) lp[0];
            Pos pos = (Pos) lp[1];
            s.toppers.add(new Topper(Math.round(pos.x) + "," + (int) pos.y + "," + Math.round(pos.z), look, pos));
            log("island: topper at " + pos + " (" + group.size() + " blocks): " + look + " = " + lookId("topper", look));
        }
        soon(g);
    }

    // ------------------------------------------------------------------ beds and wool

    /** Scoreboard team colour code -> its players (lowercase) still in this game. */
    Map<String, List<String>> teamsByCode(Engine.Game g) {
        State s = s(g);
        Set<String> inTab = new HashSet<>();
        for (String n : s.byUuid.values()) inTab.add(lower(n));
        Map<String, List<String>> out = new HashMap<>();
        Pattern code = Pattern.compile("§([0-9a-fA-F])");
        for (Env.Tab t : c.env.tab()) {
            if (t.prefix == null) continue;
            Matcher m = code.matcher(t.prefix);
            if (!m.find()) continue;
            String l = lower(t.name);
            if (!inTab.contains(l)) continue;
            List<String> list = out.computeIfAbsent(m.group(1).toLowerCase(Locale.ROOT), k -> new ArrayList<>());
            if (!list.contains(l)) list.add(l);
        }
        return out;
    }

    static Home realHome(Home h) { return h != null && !"their wool".equals(h.how) ? h : null; }

    void placeTeam(Engine.Game g, List<String> team, Pos pos, String how) {
        State s = s(g);
        for (String n : team) {
            Home h = "their wool".equals(how) ? s.homes.get(n) : realHome(s.homes.get(n));
            if (h != null && h.pos.flat(pos) > ISLAND_NEAR + 4) {
                log("island: " + n + " spawns far from " + how + " - not used");
                return;
            }
        }
        for (String n : team) {
            if ("their wool".equals(how)) {
                if (!s.homes.containsKey(n)) islandHome(g, n, pos, how);
            } else if (realHome(s.homes.get(n)) == null) {
                islandHome(g, n, pos, how);
            }
        }
    }

    /** Every island but one known, and every team but one placed: the last is theirs. */
    void lastLeft(Engine.Game g) {
        State s = s(g);
        if (s.lastLeftDone || s.beds.isEmpty()) return;
        Map<String, List<String>> codes = teamsByCode(g);
        if (codes.size() < 2 || s.beds.size() != codes.size()) return;
        Set<String> owned = new HashSet<>();
        List<Bed> unknown = new ArrayList<>();
        for (Bed b : s.beds) {
            String who = null;
            for (Map.Entry<String, List<String>> e : codes.entrySet()) {
                for (String p : e.getValue()) {
                    Home h = realHome(s.homes.get(p));
                    if (h != null && h.pos.flat(b.pos()) <= ISLAND_NEAR + 4) who = e.getKey();
                }
            }
            if (who != null) owned.add(who);
            else unknown.add(b);
        }
        List<String> missing = new ArrayList<>();
        for (String code : codes.keySet()) if (!owned.contains(code)) missing.add(code);
        if (unknown.size() != 1 || missing.size() != 1) return;
        s.lastLeftDone = true;
        placeTeam(g, codes.get(missing.get(0)), unknown.get(0).pos(), "the last island left");
    }

    void bedMatch(Engine.Game g) {
        State s = s(g);
        for (BedLine ln : s.bedLines) {
            if (ln.done) continue;
            List<Bed> gone = new ArrayList<>();
            for (Bed b : s.beds) if (b.gone != null && !b.used && Math.abs(b.gone - ln.at) <= BED_MATCH_MS) gone.add(b);
            if (gone.size() != 1) {
                if (now() - ln.at > BED_MATCH_MS) ln.done = true;
            } else {
                ln.done = true;
                gone.get(0).used = true;
                if (!ln.own) {
                    List<String> team = ln.code == null ? null : teamsByCode(g).get(ln.code);
                    if (team != null && !team.isEmpty()) placeTeam(g, team, gone.get(0).pos(), "their bed");
                    else log("island: " + ln.word + " bed broken - team unknown");
                }
            }
        }
        lastLeft(g);
    }

    /** Wool put down near a bed early on is that island's team colour (what it shows there is only a maybe). */
    void onWool(Engine.Game g, int x, int y, int z, int colour) {
        long since = now() - g.startAt;
        if (since < WOOL_MS[0] || since > WOOL_MS[1]) return;
        State s = s(g);
        Bed bed = null;
        double best = Double.MAX_VALUE;
        for (Bed b : s.beds) {
            double dd = Math.sqrt((double) (b.x - x) * (b.x - x) + (double) (b.z - z) * (b.z - z));
            if (dd <= WOOL_BLOCKS && Math.abs(b.y - y) <= 4 && dd < best) {
                bed = b;
                best = dd;
            }
        }
        if (bed == null || bed.woolDone) return;
        bed.wool.merge(colour, 1, Integer::sum);
        bed.woolN++;
        if (bed.woolN < WOOL_MIN) return;
        int top = -1, n = 0;
        for (Map.Entry<Integer, Integer> e : bed.wool.entrySet()) {
            if (e.getValue() > n) {
                top = e.getKey();
                n = e.getValue();
            }
        }
        if ((double) n / bed.woolN < WOOL_SHARE) return;
        bed.woolDone = true;
        if (owners(s, bed.pos()) != null) return;
        String code = d.woolTeams.get(top);
        List<String> team = code == null ? null : teamsByCode(g).get(code);
        if (team == null || team.isEmpty()) {
            log("island: wool " + top + " around a bed - team unknown");
            return;
        }
        placeTeam(g, team, bed.pos(), "their wool");
    }

    void onBedBlock(Engine.Game g, int x, int y, int z, int id) {
        State s = s(g);
        long since = now() - g.startAt;
        if (id == 26) {
            if (since > TOPPER_WATCH_MS) return;
            for (Bed b : s.beds) {
                if (b.y == y && Math.abs(b.x - x) + Math.abs(b.z - z) <= 1) {
                    for (int[] p : b.parts) if (p[0] == x && p[2] == z) return;
                    b.parts.add(new int[] {x, y, z});
                    return;
                }
            }
            if (s.beds.size() < 16) s.beds.add(new Bed(x, y, z));
            return;
        }
        if (since <= TOPPER_WATCH_MS) return;
        for (Bed b : s.beds) {
            if (b.gone != null) continue;
            for (int[] p : b.parts) {
                if (p[0] == x && p[1] == y && p[2] == z) {
                    b.gone = now();
                    bedMatch(g);
                    return;
                }
            }
        }
    }

    // ------------------------------------------------------------------ game start, kills, end

    void start(Engine.Game g) {
        State s = s(g);
        g.startAt = now();
        rememberTab(g);
        c.env.later(ISLAND_START_MS, () -> {
            if (c.game != g) return;
            rememberTab(g);
            readTeams(g);
            List<Object[]> here = new ArrayList<>();
            for (Env.P p : c.env.players()) {
                String name = p.uuid != null && !npcUuid(p.uuid) ? nameOfUuid(g, p.uuid) : null;
                if (name == null && p.name.equals(c.meName())) name = p.name;
                if (name != null && p.pos != null) here.add(new Object[] {name, p.pos});
            }
            for (Object[] p : here) {
                int close = 0;
                for (Object[] q : here) if (q != p && ((Pos) p[1]).flat((Pos) q[1]) < 8) close++;
                Pos pos = (Pos) p[1];
                if (close <= 3 && Math.sqrt(pos.x * pos.x + pos.z * pos.z) >= ISLAND_LOBBY_BLOCKS) islandHome(g, (String) p[0], pos, "at the start");
            }
        });
        c.env.later(TOPPER_BUILD_MS + 500, () -> {
            if (c.game == g) buildToppers(g);
        });
        c.env.later(TOPPER_WATCH_MS + 1000, () -> s.startBlocks = new ArrayList<>());
    }

    static boolean cryNear(Pos death, Pos cry) {
        if (death.dist(cry) <= CRY_BLOCKS) return true;
        double below = death.y - cry.y;
        return below > 0 && below <= CRY_FALL && death.flat(cry) <= CRY_BLOCKS;
    }

    void cryMatch(Engine.Game g, Cry cry) {
        if (cry.done) return;
        List<String> victims = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        boolean fin = false;
        for (Engine.Event ev : g.events) {
            if ("kill".equals(ev.kind) && ev.victim != null && ev.pos != null && Math.abs(ev.at - cry.at) <= CRY_MS && cryNear(ev.pos, cry.pos)) {
                if (seen.add(lower(ev.victim))) victims.add(ev.victim);
                fin = fin || ev.fin;
            }
        }
        if (victims.isEmpty()) return;
        cry.done = true;
        List<String> ids = Collections.singletonList(cry.id);
        if (victims.size() > 1) {
            for (String v : victims) c.addClue(g, v, "deathcry", ids, false, "more than one player died there");
        } else if (fin && d.deathCryShared.contains(cry.sound)) {
            c.addClue(g, victims.get(0), "deathcry", ids, false, "a final kill effect can make that sound too");
        } else if (!"deathcry_evil_laugh".equals(cry.id)) {
            c.addClue(g, victims.get(0), "deathcry", ids, false, "heard where they died");
        } else {
            c.addClue(g, victims.get(0), "deathcry", ids, true, null);
        }
    }

    void kill(Engine.Game g, Engine.Event ev, String victim, boolean fin) {
        if (victim == null) return;
        State s = s(g);
        s.died.put(lower(victim), now());
        if (fin) s.finalDied.put(lower(victim), now());
        ev.victim = victim;
        for (Cry cry : new ArrayList<>(s.cries)) cryMatch(g, cry);
    }

    private static final Pattern BED_WORD = Pattern.compile("^BED DESTRUCTION > ([A-Za-z]+) Bed");

    void bedLine(Engine.Game g, String line) {
        Matcher m = BED_WORD.matcher(line);
        if (!m.find() || g.startAt == null) return;
        String word = m.group(1);
        State s = s(g);
        s.bedLines.add(new BedLine(word, "your".equals(lower(word)), BED_CODES.get(lower(word)), now()));
        if (s.bedLines.size() > 20) s.bedLines.removeIf(l -> l.done);
        bedMatch(g);
        // the bed's blocks can come just after the line
        c.env.later(BED_MATCH_MS + 100, () -> {
            if (c.game == g) bedMatch(g);
        });
    }

    /** A nick found later: redo the island checks it shared with other nicks. */
    void resolved(Engine.Game g, String nick, String real, Runnable done) {
        State s = g.x;
        if (s == null) return;
        List<Ask> hit = new ArrayList<>();
        for (Ask a : s.asks) {
            for (int i = 0; i < a.nicks.size(); i++) {
                if (lower(a.nicks.get(i)).equals(lower(nick))) {
                    a.nicks.remove(i);
                    hit.add(a);
                    break;
                }
            }
        }
        if (hit.isEmpty()) return;
        c.env.mojang(real, id -> {
            for (Ask a : hit) {
                c.removeClue(g, nick, a.cat, token(a.ids));
                a.reals.add(new Real(nick, null, id != null ? id.toLowerCase(Locale.ROOT) : "unknown-" + nick));
                if (!a.nicks.isEmpty()) checkTeam(a, done);
            }
        });
    }

    void over(Engine.Game g) {
        if (g.overAt != null) return;
        g.overAt = now();
        State s = s(g);
        List<String> winners = new ArrayList<>();
        for (Env.P p : c.env.players()) {
            String name = p.uuid != null && !npcUuid(p.uuid) ? nameOfUuid(g, p.uuid) : null;
            if (name == null && p.name.equals(c.meName())) name = p.name;
            if (name != null && p.pos != null && !s.finalDied.containsKey(lower(name))) {
                winners.add(name);
                Engine.Event ev = new Engine.Event("dance", now());
                ev.owner = name;
                ev.pos = p.pos;
                ev.window = DANCE_MS;
                ev.custom = true;
                ev.radius = DANCE_BLOCKS;
                ev.minUp = -10;
                ev.maxUp = 80;
                ev.early = 0;
                g.events.add(ev);
            }
        }
        s.winners = new HashMap<>();
        for (String w : winners) s.winners.put(lower(w), w);
        if (winners.isEmpty()) return;
        c.env.later(DANCE_MS + 500, () -> judgeDances(g, s));
    }

    private void judgeDances(Engine.Game g, State s) {
        List<Engine.Event> evs = new ArrayList<>();
        for (Engine.Event ev : g.events) if ("dance".equals(ev.kind)) evs.add(ev);
        Set<String> done = new HashSet<>();
        java.util.function.BiConsumer<String, Object[]> call = (owner, x) -> {
            @SuppressWarnings("unchecked")
            List<String> ids = (List<String>) x[0];
            String why = (String) x[1];
            if (!done.add(lower(owner) + "|" + token(ids))) return;
            c.addClue(g, owner, "dance", ids, why == null, why);
        };
        for (String[] r : s.rides) {
            Data.Sign ride = d.danceRides.get(r[1]);
            if (ride != null && s.winners.containsKey(lower(r[0]))) call.accept(r[0], new Object[] {ride.ids, ride.confirmed ? null : "not seen in a real game yet"});
        }
        // many unridden mounts at once: Chicken Apocalypse (3+ chickens) or Dragon Fire (2+ dragons)
        Set<String> ridden = new HashSet<>();
        for (String[] r : s.rides) if (s.winners.containsKey(lower(r[0]))) ridden.add(r[1]);
        Object[][] manys = {{93, 3, "victorydance_chicken_apocalypse", null}, {63, 2, "victorydance_dragon_fire", "several dragons - not seen in a real game yet"}};
        for (Object[] many : manys) {
            int typ = (Integer) many[0];
            if (ridden.contains(String.valueOf(typ))) continue;
            int count = 0;
            Map<String, String> near = new LinkedHashMap<>();
            for (Engine.Mob m : g.mobs) {
                Engine.MobMeta meta = g.mobMeta.get(m.id);
                if (m.type == typ && m.at >= g.overAt - 1000 && m.at <= g.overAt + DANCE_MS && (meta == null || !meta.named)) {
                    List<String> by = new ArrayList<>();
                    for (Engine.Event ev : evs) if (ev.pos.flat(m.pos) <= 8) by.add(ev.owner);
                    if (!by.isEmpty()) {
                        count++;
                        for (String o : by) near.put(lower(o), o);
                    }
                }
            }
            if (count >= (Integer) many[1]) {
                List<String> ids = Collections.singletonList((String) many[2]);
                for (String o : near.values()) {
                    String why = many[3] != null ? (String) many[3] : near.size() > 1 ? "other winners stood close" : null;
                    call.accept(o, new Object[] {ids, why});
                }
            }
        }
        for (Data.Sign sign : d.danceSigns) {
            List<Engine.Event> near = new ArrayList<>();
            for (Engine.Event ev : evs) if (Engine.signFits(ev.features, sign)) near.add(ev);
            for (Engine.Event ev : near) {
                String why = near.size() > 1 ? "more than one winner stood close to it" : sign.confirmed ? null : "not seen in a real game yet";
                call.accept(ev.owner, new Object[] {sign.ids, why});
            }
        }
    }

    // ------------------------------------------------------------------ packets

    void spawnPlayer(Engine.Game g, Ev e) {
        if (g.startAt == null || e.uuid == null) return;
        Pos pos = e.pos();
        State s = s(g);
        if (npcUuid(e.uuid)) {
            if (!skins.containsKey(e.uuid)) {
                for (Env.Tab t : c.env.tab()) if (e.uuid.equals(t.uuid)) noteSkin(t.uuid, t.name, t.textures);
            }
            if (g.overAt != null) {
                // after the game: NPCs in a winner's skin (Twerk Apocalypse)
                String skin = skins.get(e.uuid);
                if (skin == null) return;
                for (Map.Entry<UUID, String> u : s.byUuid.entrySet()) {
                    if (skin.equals(skins.get(u.getKey())) && s.winners != null && s.winners.containsKey(lower(u.getValue()))) {
                        Set<UUID> set = s.clones.computeIfAbsent(u.getValue(), k -> new HashSet<>());
                        set.add(e.uuid);
                        if (set.size() == DANCE_CLONES) c.addClue(g, u.getValue(), "dance", Collections.singletonList("victorydance_twerk_apocalypse"), true, null);
                        return;
                    }
                }
            } else {
                Thing t = new Thing(e.id, "npc", pos, e.at);
                t.uuid = e.uuid;
                addThing(g, t);
            }
            return;
        }
        // a player reappearing just after dying has respawned at home
        String name = nameOfUuid(g, e.uuid);
        lateStart(g, name, pos);
        Long died = name == null ? null : s.died.get(lower(name));
        if (died != null) {
            long since = now() - died;
            if (since >= RESPAWN_MIN && since <= RESPAWN_MAX && islandHome(g, name, pos, "respawned")) s.died.remove(lower(name));
        }
    }

    void spawnStand(Engine.Game g, Ev e) {
        if (g.startAt == null) return;
        addThing(g, new Thing(e.id, "stand", e.pos(), e.at));
    }

    void spawnMob(Engine.Game g, Ev e) {
        if (g.startAt == null || !Engine.MOB_KINDS.containsKey(e.type)) return;
        Thing t = new Thing(e.id, "mob", e.pos(), e.at);
        t.type = e.type;
        t.meta = new HashMap<>(e.meta == null ? Collections.<Integer, Object>emptyMap() : e.meta);
        t.name = customName(t.meta);
        t.invisible = (n(t.meta, 0) & 32) != 0;
        addThing(g, t);
    }

    static String customName(Map<Integer, Object> meta) {
        Object v = meta.get(2);
        if (!(v instanceof String)) return null;
        String n = plain((String) v).trim();
        return n.isEmpty() ? null : n;
    }

    void metadata(Engine.Game g, Ev e) {
        Thing t = g.x == null ? null : g.x.things.get(e.id);
        if (t == null) return;
        if (t.meta != null) t.meta.putAll(e.meta);
        if (e.meta.containsKey(2)) t.name = customName(e.meta);
        if ((n(e.meta, 0) & 32) != 0) t.invisible = true;
    }

    static final Map<Integer, String[]> WOOD = new HashMap<>();

    static {
        WOOD.put(5, new String[] {"oak", "spruce", "birch", "jungle", "acacia", "dark_oak"});
        WOOD.put(17, new String[] {"oak_log", "spruce_log", "birch_log", "jungle_log"});
        WOOD.put(162, new String[] {"acacia_log", "dark_oak_log"});
    }

    void equipment(Engine.Game g, Ev e) {
        String slot = e.data >= 0 && e.data < Ev.SLOTS.length ? Ev.SLOTS[e.data] : null;
        if (!e.flag) {
            Thing t = g.x == null ? null : g.x.things.get(e.id);
            if (t != null && slot != null) {
                if (e.item == null) t.equip.remove(slot);
                else t.equip.put(slot, e.item);
                t.changedAt = now();
                soon(g);
            }
            return;
        }
        if (!"held".equals(slot) || e.item == null) return;
        String name = nameOfUuid(g, e.uuid);
        if (name == null) return;
        Wire.Stack item = e.item;
        // wood skin: the planks or logs they hold (oak planks = no skin)
        String[] woods = WOOD.get(item.id);
        if (woods != null) {
            int i = item.id == 5 ? item.damage : Math.floorMod(item.damage, item.id == 162 ? 2 : 4);
            String kind = i >= 0 && i < woods.length ? woods[i] : null;
            if (kind != null && !"oak".equals(kind)) c.addClue(g, name, "wood", Collections.singletonList("woodSkin_" + kind), true, null);
        }
        // after the game: an item named after their victory dance
        if (g.overAt != null && item.name != null) {
            String words = " " + plain(item.name).toLowerCase(Locale.ROOT).replaceAll("[^a-z ]", "").replaceAll("\\s+", " ") + " ";
            int best = 0;
            String bestId = null;
            for (Map.Entry<String, String> dn : d.danceItems.entrySet()) {
                if (!"none".equals(dn.getKey()) && dn.getKey().length() > best && words.contains(" " + dn.getKey() + " ")) {
                    best = dn.getKey().length();
                    bestId = dn.getValue();
                }
            }
            if (bestId != null) {
                c.addClue(g, name, "dance", Collections.singletonList(bestId), true, null);
                return;
            }
            for (Data.Named dn : d.danceItemNames) {
                if (words.contains(" " + dn.words + " ")) {
                    c.addClue(g, name, "dance", dn.ids, dn.sure, dn.sure ? null : "not confirmed yet");
                    return;
                }
            }
        }
    }

    void move(Engine.Game g, Ev e) {
        if (g.x == null) return;
        Thing t = g.x.things.get(e.id);
        if (t != null) {
            if (e.hasPos) t.moved = Math.max(t.moved, t.pos.dist(e.pos()));
            return;
        }
        // respawning shows up as a jump back to the island
        if (e.teleport && e.uuid != null && !npcUuid(e.uuid)) {
            String name = nameOfUuid(g, e.uuid);
            Long died = name == null ? null : g.x.died.get(lower(name));
            if (died != null) {
                long since = now() - died;
                if (since >= RESPAWN_MIN && since <= RESPAWN_MAX && islandHome(g, name, e.pos(), "respawned")) g.x.died.remove(lower(name));
            }
        }
    }

    void attach(Engine.Game g, Ev e) {
        if (g.overAt == null || e.data == -1 || e.flag || e.uuid == null) return;
        String rider = nameOfUuid(g, e.uuid);
        if (rider == null) return;
        String key = e.vehicle > 0 ? String.valueOf(e.vehicle) : e.vehicle == -1 ? "object" : null;
        if (key != null) s(g).rides.add(new String[] {rider, key});
    }

    void block(Engine.Game g, Ev e) {
        if (g.startAt == null) return;
        int x = (int) e.x, y = (int) e.y, z = (int) e.z, id = e.type, m = e.data;
        if (g.overAt != null) {
            if (id != 0) c.tally("block", String.valueOf(id), new Pos(x + 0.5, y, z + 0.5), 1, e.at);
            return;
        }
        onBedBlock(g, x, y, z, id);
        if (id == 35) onWool(g, x, y, z, m);
        long at = now() - g.startAt;
        State s = s(g);
        if (at <= TOPPER_WATCH_MS && s.startBlocks.size() < 20000) s.startBlocks.add(new Blk(x, y, z, id, m, at));
    }

    void sound(Engine.Game g, Ev e) {
        String key = String.format(Locale.ROOT, "%s|%.2f|%.1f", e.name, e.pitch, e.volume);
        String id = d.deathCrySounds.get(key);
        if (id == null) return;
        State s = s(g);
        Cry cry = new Cry(id, e.name, e.pos(), now());
        s.cries.add(cry);
        if (s.cries.size() > 30) s.cries.remove(0);
        cryMatch(g, cry);
    }

    // glyphs: coloured dust over a player's head when they pick up a diamond or emerald

    void glyphEnd(Engine.Game g, Cap cap) {
        State s = s(g);
        s.glyphs.remove(cap);
        if (cap.colours.size() < GLYPH_MIN) return;
        List<String> cols = new ArrayList<>(cap.colours.keySet());
        Collections.sort(cols);
        String look = String.join("|", cols);
        Map<String, String> known = d.islandLooks.getOrDefault("glyph", Collections.<String, String>emptyMap());
        String id = known.get(look);
        if (id == null) {
            List<String> hits = new ArrayList<>();
            for (Map.Entry<String, String> e : known.entrySet()) {
                Set<String> own = new HashSet<>(Arrays.asList(e.getKey().split("\\|")));
                if (own.containsAll(cols) && cols.size() >= own.size() * 0.8) hits.add(e.getValue());
            }
            if (hits.size() == 1) id = hits.get(0);
        }
        boolean crowded = false;
        for (Cap o : s.glyphDone) {
            if (!o.name.equals(cap.name) && Math.abs(o.at - cap.at) < GLYPH_MS && o.pos.flat(cap.pos) <= GLYPH_BLOCKS * 2) crowded = true;
        }
        s.glyphDone.add(cap);
        if (s.glyphDone.size() > 50) s.glyphDone.remove(0);
        log("glyph: " + cap.name + " " + cols.size() + " colours " + look + " = " + id);
        if (id == null) return;
        c.addClue(g, cap.name, "glyph", idsOf(id), !crowded, crowded ? "another player's glyph was right there" : null);
    }

    void collect(Engine.Game g, Ev e) {
        Engine.Item it = c.items.get(e.id);
        Integer num = it == null ? null : it.num;
        if (num == null || (num != 264 && num != 388)) return;
        String name = e.uuid == null ? null : nameOfUuid(g, e.uuid);
        Pos pos = e.pos();
        if (name == null || pos == null) return;
        State s = s(g);
        for (Cap cp : s.glyphs) if (cp.name.equals(name) && now() - cp.at < GLYPH_MS) return;
        Cap cap = new Cap(name, pos, now());
        s.glyphs.add(cap);
        c.env.later(GLYPH_MS + 200, () -> glyphEnd(g, cap));
    }

    void particle(Engine.Game g, Ev e, String name, String colour) {
        if (g.x == null || g.x.glyphs.isEmpty() || !"reddust".equals(name) || e.count != 0) return;
        Pos pos = e.pos();
        for (Cap cap : g.x.glyphs) {
            double up = pos.y - cap.pos.y;
            if (now() - cap.at <= GLYPH_MS && cap.pos.flat(pos) <= GLYPH_BLOCKS && up >= GLYPH_UP_LO && up <= GLYPH_UP_HI) {
                cap.colours.merge(colour, 1, Integer::sum);
            }
        }
    }
}
