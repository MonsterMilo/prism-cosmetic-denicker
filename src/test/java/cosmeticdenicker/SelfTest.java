package cosmeticdenicker;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

import prism.api.json.Json;

/**
 * Plain-Java self test (no test framework): the packet reader, kill lines, and whole games played
 * through a stand-in for the game (players, tab list, Aurora), ported from the Lua plugin's tests.
 */
public final class SelfTest {
    private static int pass, fail;

    private static void check(String name, boolean ok) {
        if (ok) pass++;
        else fail++;
        System.out.println((ok ? "PASS " : "FAIL ") + name);
    }

    // ------------------------------------------------------------------ the stand-in game

    static final class Fake implements Env {
        long clock;
        long seq;
        final PriorityQueue<long[]> order = new PriorityQueue<>((a, b) -> a[0] != b[0] ? Long.compare(a[0], b[0]) : Long.compare(a[1], b[1]));
        final Map<Long, Runnable> tasks = new HashMap<>();
        final List<P> players = new ArrayList<>();
        final List<Tab> tab = new ArrayList<>();
        final Map<String, String> prefixes = new HashMap<>();
        String meName = "Alex";
        final List<String> chat = new ArrayList<>();
        final List<String[]> auroraCalls = new ArrayList<>();
        final Map<String, String> auroraReplies = new HashMap<>();
        final Map<String, String> real = new HashMap<>();
        Object saved;
        boolean guesses = true, auto;
        int uid = 100, eid = 1000;

        @Override public long now() { return clock; }

        @Override public long wallNow() { return 1700000000000L + clock; }

        @Override public void later(long ms, Runnable task) {
            long id = ++seq;
            tasks.put(id, task);
            order.add(new long[] {clock + ms, id});
        }

        void advance(long ms) {
            long target = clock + ms;
            while (!order.isEmpty() && order.peek()[0] <= target) {
                long[] t = order.poll();
                clock = t[0];
                tasks.remove(t[1]).run();
            }
            clock = target;
        }

        @Override public List<P> players() { return new ArrayList<>(players); }

        @Override public List<Tab> tab() {
            List<Tab> out = new ArrayList<>();
            for (Tab t : tab) out.add(new Tab(t.name, t.uuid, prefixes.getOrDefault(t.name, ""), t.textures));
            return out;
        }

        @Override public P me() {
            for (P p : players) if (p.name.equals(meName)) return p;
            return null;
        }

        @Override public String realName(String nick) { return real.get(nick.toLowerCase()); }

        @Override public void aurora(String path, String body, BiConsumer<Integer, String> answer) {
            auroraCalls.add(new String[] {path, body});
            String reply = auroraReplies.get(path);
            later(100, () -> answer.accept(reply == null ? 404 : 200, reply == null ? "" : reply));
        }

        @Override public boolean auroraReady() { return true; }

        boolean leavesOn;
        String leavesReply;
        final List<String> leavesAsked = new ArrayList<>();

        @Override public boolean leavesOn() { return leavesOn; }

        @Override public void leaves(String path, Consumer<String> answer) {
            leavesAsked.add(path);
            later(100, () -> answer.accept(leavesReply));
        }

        @Override public void mojang(String name, Consumer<String> answer) { later(100, () -> answer.accept(null)); }

        @Override public void chat(String text, String hover, String[]... buttons) {
            StringBuilder b = new StringBuilder(Engine.plain(text));
            for (String[] x : buttons) b.append(' ').append(Engine.plain(x[0]));
            chat.add(b.toString());
            System.out.println("  [chat] " + b);
        }

        @Override public void say(String text, String hover) { chat("[Prism] " + text, hover); }

        @Override public void log(String text) { if (Boolean.getBoolean("cd.debug")) System.out.println("  [log] " + text); }

        @Override public boolean summaryOn() { return true; }

        @Override public boolean showGuesses() { return guesses; }

        @Override public boolean autoSearch() { return auto; }

        @Override public Object loadSaved() { return saved; }

        @Override public void save(Object json) { saved = Json.parse(Json.write(json)); }

        P add(String name, int version, double x, double y, double z) {
            uid++;
            eid++;
            UUID u = UUID.fromString(String.format("bbbbbbbb-0000-%d000-8000-%012d", version, uid));
            P p = new P(name, u, eid, new Pos(x, y, z));
            players.add(p);
            tab.add(new Tab(name, u, "", null));
            return p;
        }

        void clearWorld() {
            players.clear();
            tab.clear();
            prefixes.clear();
        }

        boolean said(String needle) {
            for (String s : chat) if (s.contains(needle)) return true;
            return false;
        }
    }

    static Fake env;
    static Engine e;

    static Ev ev(Ev.Kind k) {
        Ev x = new Ev(k);
        x.at = env.clock;
        return x;
    }

    static void particle(int id, double x, double y, double z, int count, float ox, float oy, float oz) {
        Ev p = ev(Ev.Kind.PARTICLE);
        p.type = id;
        p.x = x;
        p.y = y;
        p.z = z;
        p.count = count;
        p.ox = ox;
        p.oy = oy;
        p.oz = oz;
        p.extra = new int[0];
        e.handle(p);
    }

    static void spawnObject(int id, int type, double x, double y, double z) {
        Ev s = ev(Ev.Kind.SPAWN_OBJECT);
        s.id = id;
        s.type = type;
        s.x = x;
        s.y = y;
        s.z = z;
        e.handle(s);
    }

    static void spawnMob(int id, int type, double x, double y, double z, Map<Integer, Object> meta) {
        Ev s = ev(Ev.Kind.SPAWN_MOB);
        s.id = id;
        s.type = type;
        s.x = x;
        s.y = y;
        s.z = z;
        s.meta = meta == null ? new HashMap<>() : meta;
        e.handle(s);
    }

    static void equip(int id, int slot, Wire.Stack item, UUID player) {
        Ev q = ev(Ev.Kind.EQUIPMENT);
        q.id = id;
        q.data = slot;
        q.item = item;
        q.uuid = player;
        q.flag = player != null;
        e.handle(q);
    }

    static void block(int x, int y, int z, int id, int meta) {
        Ev b = ev(Ev.Kind.BLOCK);
        b.x = x;
        b.y = y;
        b.z = z;
        b.type = id;
        b.data = meta;
        e.handle(b);
    }

    static String clue(String nick, String kind) {
        Engine.Game g = e.game != null ? e.game : e.lastGame;
        Engine.Nick n = g == null ? null : g.nicks.get(nick.toLowerCase());
        TreeSet<String> out = new TreeSet<>();
        if (n != null) {
            for (Map.Entry<String, Engine.Clue> c : n.clues.getOrDefault(kind, Collections.<String, Engine.Clue>emptyMap()).entrySet()) {
                out.add(c.getKey() + (c.getValue().sure ? "!" : "?"));
            }
        }
        return String.join(",", out);
    }

    static void bedwars(String server, String mode) { e.location(server, true, mode); }

    static void lobby(String server) { e.location(server, false, "LOBBY"); }

    public static void main(String[] args) throws Exception {
        Data data = Data.load();
        wire();
        killLines(data);
        gameWithNick(data);
        islandsAndMore(data);
        dodge(data);
        newLooks(data);
        lobbyLeaves(data);
        System.out.printf("%n%d passed, %d failed%n", pass, fail);
        if (fail > 0) System.exit(1);
    }

    // ------------------------------------------------------------------ packets

    static void wire() {
        System.out.println("== packet reader");
        Decoder dec = new Decoder();
        // a sound: name, x*8, y*8, z*8, volume, pitch*63
        java.io.ByteArrayOutputStream b = new java.io.ByteArrayOutputStream();
        byte[] name = "mob.bat.death".getBytes(StandardCharsets.UTF_8);
        b.write(name.length);
        b.write(name, 0, name.length);
        for (int v : new int[] {800, 512, -16}) writeInt(b, v);
        writeInt(b, Float.floatToIntBits(0.8f));
        b.write(100);
        List<Ev> got = dec.decode(0x29, b.toByteArray(), 5);
        Ev s = got.get(0);
        check("sound read", s.name.equals("mob.bat.death") && s.x == 100 && s.y == 64 && s.z == -2 && Math.abs(s.pitch - 100 / 63f) < 1e-6);
        // spawn a player, step it, then it picks up an item
        b.reset();
        b.write(7);
        UUID u = UUID.fromString("bbbbbbbb-0000-1000-8000-000000000001");
        writeLong(b, u.getMostSignificantBits());
        writeLong(b, u.getLeastSignificantBits());
        for (int v : new int[] {320, 2048, 320}) writeInt(b, v);
        dec.decode(0x0C, b.toByteArray(), 0);
        dec.decode(0x15, new byte[] {7, 32, 0, -16, 1}, 0);
        Ev pick = dec.decode(0x0D, new byte[] {9, 7}, 0).get(0);
        check("pickup by a tracked player", u.equals(pick.uuid) && pick.x == 11 && pick.z == 9.5);
        // an item stack with a name
        byte[] meta = itemMeta(264, "§bShiny");
        Wire w = new Wire(meta);
        Map<Integer, Object> m = w.metadata();
        Wire.Stack st = (Wire.Stack) m.get(10);
        check("item stack with a name", st != null && st.id == 264 && "§bShiny".equals(st.name));
        // a particle with an item
        b.reset();
        writeInt(b, 36);
        b.write(0);
        for (int i = 0; i < 7; i++) writeInt(b, Float.floatToIntBits(1f));
        writeInt(b, 3);
        b.write(0x88);
        b.write(0x02);   // 264
        b.write(0);
        Ev p = dec.decode(0x2A, b.toByteArray(), 0).get(0);
        check("iconcrack particle", p.type == 36 && p.count == 3 && p.extra[0] == 264);
    }

    static byte[] itemMeta(int id, String name) {
        java.io.ByteArrayOutputStream b = new java.io.ByteArrayOutputStream();
        b.write((5 << 5) | 10);
        b.write(id >> 8);
        b.write(id);
        b.write(1);
        b.write(0);
        b.write(0);
        b.write(10);   // compound
        b.write(0);
        b.write(0);   // root name ""
        b.write(10);
        nbtStr(b, "display");
        b.write(8);
        nbtStr(b, "Name");
        nbtStr(b, name);
        b.write(0);
        b.write(0);
        b.write(127);
        return b.toByteArray();
    }

    static void nbtStr(java.io.ByteArrayOutputStream b, String s) {
        byte[] x = s.getBytes(StandardCharsets.UTF_8);
        b.write(x.length >> 8);
        b.write(x.length);
        b.write(x, 0, x.length);
    }

    static void writeInt(java.io.ByteArrayOutputStream b, int v) {
        b.write(v >> 24);
        b.write(v >> 16);
        b.write(v >> 8);
        b.write(v);
    }

    static void writeLong(java.io.ByteArrayOutputStream b, long v) {
        writeInt(b, (int) (v >> 32));
        writeInt(b, (int) v);
    }

    // ------------------------------------------------------------------ kill lines

    static void killLines(Data data) {
        System.out.println("== kill lines");
        env = new Fake();
        e = new Engine(env, data);
        Engine.KillHit h = e.readKillLine("Bob was killed by Nicky.");
        check("default kill", h != null && "Nicky".equals(h.killer) && "Bob".equals(h.victim));
        h = e.readKillLine("Bob was Nicky's final #1,234. FINAL KILL!");
        check("numbered final", h != null && "Nicky".equals(h.killer) && h.number != null && h.number == 1234);
        h = e.readKillLine("BED DESTRUCTION > Red Bed was bed #57 destroyed by Nicky!");
        check("numbered bed", h != null && h.bed && "Nicky".equals(h.killer) && h.number != null && h.number == 57);
        h = e.readKillLine("Bob was ripped to shreds by Nicky's Iron Golem.");
        check("mob line", h != null && "Nicky".equals(h.killer));
        h = e.readKillLine("Bob was too shy to meet Nicky.");
        check("social distancing pack", h != null && "killmessages_social_distancing".equals(h.packs.get(0)));
    }

    // ------------------------------------------------------------------ a game with a nick

    static void gameWithNick(Data data) {
        System.out.println("== a game with a nick");
        env = new Fake();
        e = new Engine(env, data);
        env.add("Alex", 4, 100, 64, 100);
        env.add("Nicky", 1, 10, 64, 10);
        env.add("Bob", 4, 12, 64, 10);
        bedwars("mini1", "BEDWARS_FOUR_FOUR");
        e.chat("Protect your bed and destroy the enemy beds.");
        env.advance(6000);
        // Tornado: fireworks sparks and large smoke where Bob died, a final kill
        e.chat("Bob was thrown to the ground by Nicky. FINAL KILL!");
        for (int i = 0; i < 20; i++) {
            particle(3, 12, 66, 10, 50, 0.2f, 0.2f, 0.2f);
            particle(12, 12, 65, 11, 10, 0.2f, 0.2f, 0.2f);
            env.advance(100);
        }
        env.advance(4000);
        // Notes trail on Nicky's arrow
        spawnObject(5001, 60, 10, 65.6, 10);
        for (int i = 0; i < 10; i++) {
            particle(23, 10, 65.6, 10, 1, 0.2f, 0.2f, 0.2f);
            env.advance(50);
        }
        env.advance(3500);
        // Glorious kill messages, numbered
        e.chat("Bob was stomped by Nicky.");
        e.chat("Bob was Nicky's final #812. FINAL KILL!");
        e.chat("[MVP+] Nicky: was killed by me.");
        env.advance(4000);
        System.out.println("== game end");
        lobby("lobby1");
        env.advance(5000);
        check("summary lists Nicky", env.said("Nicky"));
        check("summary has tornado", env.said("Tornado"));
        check("summary has notes trail", env.said("Notes"));
        check("summary has glorious", env.said("Glorious"));
        check("saved for later", e.saved.containsKey("nicky"));

        System.out.println("== search");
        StringBuilder many = new StringBuilder("{\"success\":true,\"data\":[{\"displayname\":\"Alpha\",\"finals\":900},{\"displayname\":\"RealGuy\",\"finals\":800}");
        for (int i = 1; i <= 23; i++) many.append(",{\"displayname\":\"Other").append(i).append("\",\"finals\":").append(500 - i).append('}');
        env.auroraReplies.put(Engine.LOOKUP, many.append("]}").toString());
        e.search(e.findNick("Nicky"), false);
        env.advance(200);
        Object body = env.auroraCalls.isEmpty() ? null : Json.parse(env.auroraCalls.get(0)[1]);
        check("aurora asked", env.auroraCalls.size() == 1);
        check("body has effect", "killeffect_tornado".equals(Json.str(body, "activekilleffect")));
        check("body has trail", "projectiletrail_notes".equals(Json.str(body, "activeprojectiletrail")));
        check("body has finals", Json.num(body, "final_kills", 0).intValue() == 812);
        check("body has kill messages", "killmessages_glorious".equals(Json.str(body, "activekillmessages")));
        check("every player Aurora gave", env.said("Possible players for Nicky (25)") && env.said("Other23"));
        check("closest finals first", env.said("  RealGuy Other1"));
        check("more finals than the nick go last", env.chat.get(env.chat.size() - 1).trim().equals("Alpha"));

        System.out.println("== found by Prism");
        env.real.put("nicky", "RealGuy");
        e.named("Nicky", "RealGuy");
        check("no longer saved", !e.saved.containsKey("nicky"));
        env.chat.clear();
        e.list();
        check("list shows the real name", env.said("Nicky → RealGuy"));

        System.out.println("== saved nicks survive a restart");
        Fake env2 = new Fake();
        env2.saved = Json.parse("{\"hinted\":true,\"nicks\":{\"ghosty\":{\"name\":\"Ghosty\",\"seq\":3,\"clues\":{\"trail\":{\"projectiletrail_notes\":"
                + "{\"ids\":[\"projectiletrail_notes\"],\"sure\":true,\"count\":2}}},\"numbers\":{\"finals\":50}}}}");
        Engine e2 = new Engine(env2, data);
        e2.list();
        check("saved nick listed", env2.said("Ghosty · Trail Notes"));
    }

    // ------------------------------------------------------------------ islands, glyphs, wood, cries, dances

    static String b64(String json) { return Base64.getEncoder().encodeToString(json.getBytes(StandardCharsets.UTF_8)); }

    static void islandsAndMore(Data data) {
        System.out.println("== island cosmetics");
        env = new Fake();
        e = new Engine(env, data);
        env.add("Alex", 4, -100, 64, 0);
        Env.P nick = env.add("Nicky", 1, 100, 64, 0);
        Env.P realo = env.add("Realo", 4, 101, 64, 1);
        env.prefixes.put("Nicky", "§9§lB §9");
        env.prefixes.put("Realo", "§9§lB §9");
        env.prefixes.put("Alex", "§c§lR §c");
        bedwars("mini9", "BEDWARS_EIGHT_TWO");
        String realoKey = realo.uuid.toString().replace("-", "");
        env.auroraReplies.put(Islands.CACHE, "{\"" + realoKey + "\":{\"success\":true,\"lastUpdated\":1700000000000,\"player\":{\"stats\":{\"Bedwars\":"
                + "{\"activeNPCSkin\":\"npcskin_blacksmith\",\"activeIslandTopper\":\"islandtopper_none\",\"figurines\":{\"active\":\"figurine_none\"}}}}}}");
        e.chat("                Protect your bed and destroy the enemy beds.");
        // topper "Note": 29 black clay, 3x4 footprint, 7 high, built at +0.5s
        env.advance(500);
        for (int x = 0; x <= 2; x++) for (int z = 0; z <= 3; z++) {
            block(104 + x, 70, 4 + z, 159, 15);
            block(104 + x, 72, 4 + z, 159, 15);
        }
        for (int y = 3; y <= 6; y++) block(104, 70 + y, 4, 159, 15);
        block(104, 76, 5, 159, 15);
        // Santa shopkeeper: an NPC (version 2 uuid) with Santa's skin
        UUID npc = UUID.fromString("cccccccc-0000-2000-8000-000000000001");
        Ev skin = ev(Ev.Kind.SKIN);
        skin.uuid = npc;
        skin.name = "Shopkeeper";
        skin.textures = b64("{\"textures\":{\"SKIN\":{\"url\":\"http://textures.minecraft.net/texture/6b48fe213593828c5768f6561448984645159655eddacb080b711eabcb50\"}}}");
        e.handle(skin);
        env.advance(600);
        Ev sp = ev(Ev.Kind.SPAWN_PLAYER);
        sp.id = 7001;
        sp.uuid = npc;
        sp.x = 103;
        sp.y = 64;
        sp.z = -4;
        e.handle(sp);
        // Sniper figurine: two stands with a head, a bow and an arrow
        spawnObject(7101, 78, 96, 64, 5);
        spawnObject(7102, 78, 96.5, 64.5, 5);
        equip(7101, 4, new Wire.Stack(397, 1, 0, null), null);
        equip(7101, 0, new Wire.Stack(261, 1, 0, null), null);
        equip(7102, 0, new Wire.Stack(262, 1, 0, null), null);
        env.advance(6000);
        System.out.println("  npc " + clue("Nicky", "npc") + " topper " + clue("Nicky", "topper") + " figurine " + clue("Nicky", "figurine"));
        check("santa shopkeeper is the nick's", clue("Nicky", "npc").equals("npcskin_santa!"));
        check("note topper is the nick's", clue("Nicky", "topper").equals("islandtopper_note!"));
        check("sniper figurine is the nick's", clue("Nicky", "figurine").equals("figurine_sniper!"));
        check("aurora cache asked", !env.auroraCalls.isEmpty() && env.auroraCalls.get(0)[0].equals(Islands.CACHE));

        System.out.println("== teammate has it");
        env.auroraReplies.put(Islands.CACHE, env.auroraReplies.get(Islands.CACHE).replace("npcskin_blacksmith", "npcskin_skeleton"));
        e.islands.hyCache.clear();   // as if Realo's data was looked up only now
        spawnMob(7201, 51, 99, 64, -6, null);
        env.advance(13000);
        check("skeleton is the teammate's", clue("Nicky", "npc").equals("npcskin_santa!"));

        System.out.println("== glyph");
        spawnObject(8001, 2, 100, 64, 0);
        Ev md = ev(Ev.Kind.METADATA);
        md.id = 8001;
        md.meta = new HashMap<>();
        md.meta.put(10, new Wire.Stack(264, 1, 0, null));
        e.handle(md);
        Ev col = ev(Ev.Kind.COLLECT);
        col.id = 8001;
        col.data = nick.entityId;
        col.uuid = nick.uuid;
        col.x = 100;
        col.y = 64;
        col.z = 0;
        e.handle(col);
        for (int i = 0; i < 5; i++) {
            particle(30, 100, 67, 0, 0, 166 / 255f, 253 / 255f, 77 / 255f);
            particle(30, 100.2, 67.2, 0, 0, 81 / 255f, 124 / 255f, 38 / 255f);
        }
        env.advance(2500);
        check("glyph yes", clue("Nicky", "glyph").equals("glyph_yes!"));

        System.out.println("== wood skin");
        equip(nick.entityId, 0, new Wire.Stack(5, 16, 1, null), nick.uuid);
        check("spruce wood", clue("Nicky", "wood").equals("woodSkin_spruce!"));

        System.out.println("== death cry");
        Ev snd = ev(Ev.Kind.SOUND);
        snd.name = "mob.bat.death";
        snd.x = 100;
        snd.y = 64;
        snd.z = 0;
        snd.volume = 0.8f;
        snd.pitch = 1.59f;
        e.handle(snd);
        e.chat("Nicky was killed by Alex.");
        check("evil laugh", clue("Nicky", "deathcry").equals("deathcry_evil_laugh!"));

        System.out.println("== victory dance");
        env.advance(8000);
        e.chat("Realo was killed by Alex. FINAL KILL!");
        e.chat("                     1st Killer - Alex - 5");
        for (int i = 1; i <= 6; i++) spawnMob(9000 + i, 95, 102 + i, 64, 2, null);
        env.advance(10000);
        check("puppy party", clue("Nicky", "dance").equals("victorydance_puppy_party!"));

        System.out.println("== summary + search body");
        lobby("lobby3");
        env.advance(15000);
        env.auroraCalls.clear();
        env.auroraReplies.put(Engine.LOOKUP, "{\"success\":true,\"data\":[]}");
        e.search(e.findNick("Nicky"), false);
        env.advance(200);
        Object body = env.auroraCalls.isEmpty() ? null : Json.parse(env.auroraCalls.get(0)[1]);
        check("body npc", "npcskin_santa".equals(Json.str(body, "activenpcskin")));
        check("body topper", "islandtopper_note".equals(Json.str(body, "activeislandtopper")));
        check("body figurine", "figurine_sniper".equals(Json.str(body, "active_figurine")));
        check("body glyph", "glyph_yes".equals(Json.str(body, "activeglyph")));
        check("body dance", "victorydance_puppy_party".equals(Json.str(body, "activevictorydance")));
        check("body wood", "woodSkin_spruce".equals(Json.str(body, "activewoodtype")));
        check("body death cry", "deathcry_evil_laugh".equals(Json.str(body, "activedeathcry")));
        env.advance(5000);
        check("nobody found: fields dropped one at a time", env.auroraCalls.size() > 3 && env.said("Aurora found nobody for Nicky"));

        System.out.println("== solos: the nick's own island");
        env.clearWorld();
        env.add("Alex", 4, -100, 64, 0);
        env.add("Solonick", 1, 0, 64, 100);
        bedwars("mini10", "BEDWARS_EIGHT_ONE");
        e.chat("                Protect your bed and destroy the enemy beds.");
        env.advance(1500);
        spawnMob(7301, 61, 3, 64, 104, null);
        env.advance(13000);
        check("solo blaze shopkeeper", clue("Solonick", "npc").equals("npcskin_blaze!"));
    }

    static void dodge(Data data) {
        System.out.println("== pregame left by a dodge");
        env = new Fake();
        e = new Engine(env, data);
        env.add("Alex", 4, 0, 64, 0);
        env.add("Dodgy", 1, 1, 64, 0);
        bedwars("mini11", "BEDWARS_FOUR_FOUR");
        env.advance(3000);
        lobby("lobby4");
        env.advance(15000);
        check("no list for a dodged pregame", !env.said("Dodgy") && e.lastGame == null);
    }

    static void spawnPlayer(int id, UUID uuid) {
        Ev s = ev(Ev.Kind.SPAWN_PLAYER);
        s.id = id;
        s.uuid = uuid;
        s.y = 64;
        e.handle(s);
    }

    static UUID scrambled(int n) { return UUID.fromString(String.format("cccccccc-0000-2000-8000-%012d", n)); }

    static void lobbyLeaves(Data data) {
        System.out.println("== who left a lobby as a nick joined");
        String gone = "11111111000040008000000000000001", plus = "11111111000040008000000000000002";
        env = new Fake();
        env.leavesOn = true;
        e = new Engine(env, data);
        env.add("Alex", 4, 0, 64, 0);
        bedwars("mini20", "BEDWARS_FOUR_FOUR");
        spawnPlayer(50, scrambled(1));          // there before you: no join line
        env.advance(10000);
        spawnPlayer(51, scrambled(2));
        env.advance(34);
        e.chat("§kabcd§r§e has joined (§b9§e/§b16§e)!");
        env.advance(20000);
        Env.P early = env.add("Earlynick", 1, 0, 64, 0), nick = env.add("Joinednick", 1, 0, 64, 0);
        Env.P real = env.add("Realone", 4, 0, 64, 0);
        spawnPlayer(50, early.uuid);
        spawnPlayer(51, nick.uuid);
        env.advance(500);
        e.chat("                Protect your bed and destroy the enemy beds.");
        env.leavesReply = "{\"live\":true,\"joins\":[[{\"uuid\":\"" + gone + "\",\"name\":\"PlainGuy\",\"before\":900},{\"uuid\":\"" + plus
                + "\",\"name\":\"PlusGuy\",\"before\":1200},{\"uuid\":\"" + real.uuid.toString().replace("-", "") + "\",\"name\":\"Realone\",\"before\":500}]]}";
        env.advance(4000);
        check("one ask, for the nick who joined after you", env.leavesAsked.equals(Collections.singletonList(Leaves.PATH + "23034")));
        Engine.Nick n = e.findNick("Joinednick");
        check("leaves kept, without players in the game", n.left.size() == 2 && n.left.containsKey(plus) && e.findNick("Earlynick").left.isEmpty());

        env.auroraReplies.put(Engine.LOOKUP, "{\"data\":[{\"displayname\":\"Nobody\"},{\"displayname\":\"PlainGuy\"},{\"displayname\":\"plusguy\"},{\"displayname\":\"Last\"}]}");
        env.auroraReplies.put(Islands.CACHE, "{\"" + gone + "\":{\"player\":{\"newPackageRank\":\"MVP_PLUS\",\"monthlyPackageRank\":\"NONE\"}},\""
                + plus + "\":{\"player\":{\"newPackageRank\":\"MVP_PLUS\",\"monthlyPackageRank\":\"SUPERSTAR\"}}}");
        n.numbers.put("finals", 10);
        env.chat.clear();
        e.search(n, false);
        env.advance(500);
        check("the MVP++ who left first, everyone else still listed", env.chat.size() == 5 && env.said("(4)") && env.chat.get(2).contains("Left a lobby")
                && env.chat.get(3).trim().equals("plusguy") && env.chat.get(4).trim().equals("Nobody PlainGuy Last"));

        env.auroraReplies.remove(Islands.CACHE);
        env.chat.clear();
        e.search(n, false);
        env.advance(500);
        check("ranks unknown: both stay first", env.chat.get(3).trim().equals("PlainGuy plusguy"));

        System.out.println("== the same nick in a later game");
        lobby("lobby1");
        env.advance(20000);
        e = new Engine(env, data);              // and a restart
        check("saved with the nick", e.findNick("Joinednick").left.size() == 2);
        env.leavesAsked.clear();
        bedwars("mini21", "BEDWARS_FOUR_FOUR");
        spawnPlayer(80, scrambled(3));
        e.chat("abcd has joined (9/16)!");
        spawnPlayer(80, nick.uuid);
        env.leavesReply = "{\"live\":true,\"joins\":[[{\"uuid\":\"" + plus + "\",\"name\":null,\"before\":-200}]]}";
        env.advance(4000);
        Leaves.Left again = e.findNick("Joinednick").left.get(plus);
        check("seen leaving twice", again.times == 2 && "PlusGuy".equals(again.name) && again.before == -200);

        env.leavesOn = false;
        env.leavesAsked.clear();
        bedwars("mini22", "BEDWARS_FOUR_FOUR");
        spawnPlayer(90, scrambled(4));
        e.chat("abcd has joined (9/16)!");
        spawnPlayer(90, nick.uuid);
        env.advance(4000);
        check("off: nothing asked", env.leavesAsked.isEmpty());
    }

    static void newLooks(Data data) {
        System.out.println("== looks from the 12-06 games scan");
        Islands is = new Engine(new Fake(), data).islands;
        check("wither skeleton skull topper", "islandtopper_wither_skeleton_skull".equals(
                is.lookId("topper", "blocks:35:15x18|44:6x21|112x59|114x21|159:7x9|159:15x14|size:7h5x6")));
        check("hatching egg topper", "islandtopper_hatching_egg".equals(
                is.lookId("topper", "blocks:44:7x8|155:0x122|156x35|159:9x17|size:10h7x7")));
        check("candy cane glyph", "glyph_candy_cane".equals(
                data.islandLooks.get("glyph").get("148,25,39|196,196,196|207,35,55|235,235,235|255,0,0")));
        check("witch's potion with map blocks", "islandtopper_witchs_potion".equals(is.topperLookAlike(
                "blocks:5:1x12|35:10x35|95:0x46|95:2x11|95:10x65|114x6|126:1x8|134x4|155:0x1|156x1|160:2x2|160:3x4|160:10x26|191x7|size:17h7x9")));
        check("rubix cube with map blocks", "islandtopper_rubix_cube".equals(is.topperLookAlike(
                "blocks:35:0x32|35:1x32|35:4x32|35:5x40|35:11x40|35:14x40|114x18|160:3x12|size:6h6x7")));
        check("angel with map blocks and short torches", "islandtopper_angel".equals(is.topperLookAlike(
                "blocks:5:1x13|18:1x14|50x1|68x1|109x9|118x1|126:1x9|134x16|143x2|155:0x63|155:2x1|159:0x28|159:14x8|size:14h5x6")));
        check("rubix cube seen in a game is known exactly", "islandtopper_rubix_cube".equals(
                is.lookId("topper", "blocks:35:0x32|35:1x32|35:4x32|35:5x40|35:11x40|35:14x40|114x18|160:3x12|size:6h6x7")));
        check("unknown topper stays unknown", is.topperLookAlike("blocks:35:0x73|35:10x28|109x10|size:9h6x6") == null);
        check("too tall isn't a look-alike", is.topperLookAlike(
                "blocks:35:0x32|35:1x32|35:4x32|35:5x40|35:11x40|35:14x40|114x18|size:8h6x6") == null);
    }
}
