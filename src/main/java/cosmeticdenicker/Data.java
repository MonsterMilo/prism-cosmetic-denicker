package cosmeticdenicker;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import prism.api.json.Json;

/**
 * What cosmetics look like in packets (cosmetics.json): the signs of kill effects, bed destroys,
 * trails and victory dances, island looks, death cry sounds and kill message packs, recorded from
 * real games.
 */
final class Data {
    /** A sign: what has to show up (at least min, at most max) for these ids. */
    static final class Sign {
        final List<String> ids;
        final Map<String, Integer> min, max;
        final String kind;
        final boolean confirmed;
        final int colours;
        final List<String> anyOf;
        final int anyOfMin;
        final double share;

        Sign(List<String> ids, Map<String, Integer> min, Map<String, Integer> max, String kind, boolean confirmed,
             int colours, List<String> anyOf, int anyOfMin, double share) {
            this.ids = ids;
            this.min = min;
            this.max = max;
            this.kind = kind;
            this.confirmed = confirmed;
            this.colours = colours;
            this.anyOf = anyOf;
            this.anyOfMin = anyOfMin;
            this.share = share;
        }

        static Sign of(Object o) {
            Map<String, Object> m = obj(o);
            Object anyOfMin = m.get("anyOfMin"), colours = m.get("colours"), share = m.get("share");
            return new Sign(strings(m.get("ids")), counts(m.get("min")), counts(m.get("max")), (String) m.get("kind"),
                    Boolean.TRUE.equals(m.get("confirmed")), colours instanceof Number ? ((Number) colours).intValue() : 0,
                    m.get("anyOf") == null ? null : strings(m.get("anyOf")),
                    anyOfMin instanceof Number ? ((Number) anyOfMin).intValue() : 1,
                    share instanceof Number ? ((Number) share).doubleValue() : 0);
        }
    }

    /** A dance worked out from what the winner holds or rides. */
    static final class Named {
        final String words;
        final List<String> ids;
        final boolean sure;

        Named(String words, List<String> ids, boolean sure) {
            this.words = words;
            this.ids = ids;
            this.sure = sure;
        }
    }

    final Map<Integer, String> particleNames = new HashMap<>();
    final Map<Integer, String> worldEventNames = new HashMap<>();
    final List<Sign> fxSigns = new ArrayList<>();
    final List<Sign> trailSigns = new ArrayList<>();
    final Map<Integer, double[]> trailObjects = new HashMap<>();
    final Map<String, List<String>> killPacks = new LinkedHashMap<>();
    /** Category (npc, topper, figurine, glyph) -> look -> id(s, comma separated). */
    final Map<String, Map<String, String>> islandLooks = new HashMap<>();
    final java.util.Set<Integer> notShopkeepers = new java.util.HashSet<>();
    final java.util.Set<String> upsideDown = new java.util.HashSet<>();
    final java.util.Set<Integer> topperKeepData = new java.util.HashSet<>();
    final List<String> topperStandBlocks = new ArrayList<>();
    final java.util.Set<String> topperTextBlocks = new java.util.HashSet<>();
    final Map<String, String> deathCrySounds = new HashMap<>();
    final java.util.Set<String> deathCryShared = new java.util.HashSet<>();
    final List<Sign> danceSigns = new ArrayList<>();
    /** Mob type (or "object" for a minecart) -> the dance riding it. */
    final Map<String, Sign> danceRides = new HashMap<>();
    final Map<String, String> danceItems = new HashMap<>();
    final List<Named> danceItemNames = new ArrayList<>();
    final Map<String, Integer> itemIds = new HashMap<>();
    final Map<String, Integer> mobIds = new HashMap<>();
    /** Effect kind (kill, bed, trail) -> looks learned from real games. */
    final Map<String, List<Sign>> learned = new HashMap<>();
    /** Wool colour -> team colour code. */
    final Map<Integer, String> woolTeams = new HashMap<>();

    static Data load() throws IOException {
        try (InputStream in = Data.class.getResourceAsStream("/cosmetics.json")) {
            if (in == null) throw new IOException("cosmetics.json is missing");
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            byte[] chunk = new byte[16384];
            for (int n; (n = in.read(chunk)) > 0; ) b.write(chunk, 0, n);
            return new Data(Json.parse(new String(b.toByteArray(), StandardCharsets.UTF_8)));
        }
    }

    Data(Object root) {
        for (Map.Entry<String, Object> e : obj(Json.at(root, "PARTICLE_NAMES")).entrySet())
            particleNames.put(Integer.parseInt(e.getKey()), (String) e.getValue());
        for (Map.Entry<String, Object> e : obj(Json.at(root, "WORLD_EVENT_NAMES")).entrySet())
            worldEventNames.put(Integer.parseInt(e.getKey()), (String) e.getValue());
        for (Object o : list(Json.at(root, "FX_SIGNS"))) fxSigns.add(Sign.of(o));
        for (Object o : list(Json.at(root, "TRAIL_SIGNS"))) trailSigns.add(Sign.of(o));
        // Blood's trail: its blockdust alone counts (some recordings had no sparks with it)
        Map<String, Integer> blood = new HashMap<>();
        blood.put("blockdust", 30);
        trailSigns.add(new Sign(Collections.singletonList("projectiletrail_blood"), blood, Collections.<String, Integer>emptyMap(),
                null, true, 0, null, 1, 0));
        for (Map.Entry<String, Object> e : obj(Json.at(root, "TRAIL_OBJECTS")).entrySet()) {
            Map<String, Object> p = obj(e.getValue());
            trailObjects.put(Integer.parseInt(e.getKey()), new double[] {num(p.get("gravity")), num(p.get("drag"))});
        }
        for (Map.Entry<String, Object> e : obj(Json.at(root, "KILL_PACKS")).entrySet()) killPacks.put(e.getKey(), strings(e.getValue()));
        for (Map.Entry<String, Object> e : obj(Json.at(root, "ISLAND_LOOKS")).entrySet()) {
            Map<String, String> looks = new HashMap<>();
            for (Map.Entry<String, Object> l : obj(e.getValue()).entrySet()) looks.put(l.getKey(), (String) l.getValue());
            islandLooks.put(e.getKey(), looks);
        }
        for (String k : obj(Json.at(root, "ISLAND_NOT_SHOPKEEPERS")).keySet()) notShopkeepers.add(Integer.parseInt(k));
        upsideDown.addAll(obj(Json.at(root, "UPSIDE_DOWN")).keySet());
        for (String k : obj(Json.at(root, "TOPPER_KEEP_DATA")).keySet()) topperKeepData.add(Integer.parseInt(k));
        topperStandBlocks.addAll(strings(Json.at(root, "TOPPER_STAND_BLOCKS")));
        topperTextBlocks.addAll(obj(Json.at(root, "TOPPER_TEXT_BLOCKS")).keySet());
        for (Map.Entry<String, Object> e : obj(Json.at(root, "DEATH_CRY_SOUNDS")).entrySet()) deathCrySounds.put(e.getKey(), (String) e.getValue());
        deathCryShared.addAll(obj(Json.at(root, "DEATH_CRY_SHARED")).keySet());
        for (Object o : list(Json.at(root, "DANCE_SIGNS"))) danceSigns.add(Sign.of(o));
        for (Map.Entry<String, Object> e : obj(Json.at(root, "DANCE_RIDES")).entrySet()) danceRides.put(e.getKey(), Sign.of(e.getValue()));
        // the mob the winner rides
        String[][] rides = {{"63", "victorydance_dragon_rider"}, {"64", "victorydance_wither_rider"}, {"56", "victorydance_ghast_rider"},
            {"100", "victorydance_yeehaw"}, {"68", "victorydance_elder_guardian_rider"}, {"93", "victorydance_chicken_rider"}};
        for (String[] r : rides) {
            if (!danceRides.containsKey(r[0])) danceRides.put(r[0], new Sign(Collections.singletonList(r[1]),
                    Collections.<String, Integer>emptyMap(), Collections.<String, Integer>emptyMap(), null, true, 0, null, 1, 0));
        }
        for (Map.Entry<String, Object> e : obj(Json.at(root, "DANCE_ITEMS")).entrySet()) danceItems.put(e.getKey(), (String) e.getValue());
        for (Object o : list(Json.at(root, "DANCE_ITEM_NAMES"))) {
            Map<String, Object> m = obj(o);
            danceItemNames.add(new Named((String) m.get("words"), strings(m.get("ids")), Boolean.TRUE.equals(m.get("sure"))));
        }
        for (Map.Entry<String, Object> e : obj(Json.at(root, "ITEM_IDS")).entrySet()) itemIds.put(e.getKey(), (int) num(e.getValue()));
        for (Map.Entry<String, Object> e : obj(Json.at(root, "MOB_IDS")).entrySet()) mobIds.put(e.getKey(), (int) num(e.getValue()));
        for (Map.Entry<String, Object> e : obj(Json.at(root, "LEARNED")).entrySet()) {
            List<Sign> signs = new ArrayList<>();
            for (Object o : list(e.getValue())) signs.add(Sign.of(o));
            learned.put(e.getKey(), signs);
        }
        for (Map.Entry<String, Object> e : obj(Json.at(root, "WOOL_TEAMS")).entrySet()) woolTeams.put(Integer.parseInt(e.getKey()), (String) e.getValue());
    }

    // ------------------------------------------------------------------ JSON bits

    @SuppressWarnings("unchecked")
    static Map<String, Object> obj(Object o) {
        return o instanceof Map ? (Map<String, Object>) o : Collections.<String, Object>emptyMap();
    }

    @SuppressWarnings("unchecked")
    static List<Object> list(Object o) {
        return o instanceof List ? (List<Object>) o : Collections.emptyList();
    }

    static List<String> strings(Object o) {
        List<String> out = new ArrayList<>();
        for (Object x : list(o)) out.add(String.valueOf(x));
        return out;
    }

    static Map<String, Integer> counts(Object o) {
        Map<String, Integer> out = new HashMap<>();
        for (Map.Entry<String, Object> e : obj(o).entrySet()) out.put(e.getKey(), (int) num(e.getValue()));
        return out;
    }

    static double num(Object o) { return o instanceof Number ? ((Number) o).doubleValue() : 0; }
}
