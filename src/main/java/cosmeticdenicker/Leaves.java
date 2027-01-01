package cosmeticdenicker;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.regex.Pattern;

import prism.api.json.Json;

/**
 * Who left a Bed Wars lobby right as a nick joined your pregame. Pregame names and accounts are
 * scrambled, but a player keeps their entity id when the game starts, so a nick in the game is tied
 * to the moment they joined. Prism's server hears lobby bots tell who leaves each lobby, and is asked
 * only about those moments (in 168 recorded games every nick and real player who stayed kept their id). It's a hint (most leaves aren't heard): it only moves players Aurora also
 * gave to the top. Client thread only.
 */
final class Leaves {
    static final String PATH = "/prism/lobbies/leaves?ago=";
    private static final Pattern JOIN = Pattern.compile("^\\S{1,40} has joined \\(\\d+/\\d+\\)!$");
    /** A player who joined shows up this close to their join line; anyone else was there before you. */
    static final long LINE_MS = 1000;
    /** Nicks found around the same time share one ask, sent this long after the first. */
    static final long GATHER_MS = 3000;
    /** The server's limits: joins in one ask, and how long it remembers. */
    static final int ASK_MAX = 8;
    static final long KEEP_MS = 29 * 60_000L;
    private static final int LEFT_MAX = 300;

    /** Someone who left a lobby as a nick joined. */
    static final class Left {
        final String uuid, name;
        /** How long before the nick's join (negative: after), the last time. */
        long before;
        /** In how many games. */
        int times = 1;

        Left(String uuid, String name, long before) {
            this.uuid = uuid;
            this.name = name;
            this.before = before;
        }

        Left copy() {
            Left l = new Left(uuid, name, before);
            l.times = times;
            return l;
        }
    }

    /** A game's joins. */
    static final class State {
        final List<Long> lines = new ArrayList<>();
        /** Entity id -> when it first showed up, still scrambled. */
        final Map<Integer, Long> shown = new HashMap<>();
        final Set<UUID> linked = new HashSet<>();
        /** Nicks to ask about -> when they joined. */
        final Map<UUID, Long> ask = new LinkedHashMap<>();
        boolean waiting;
    }

    private final Engine c;

    Leaves(Engine c) { this.c = c; }

    void chat(Engine.Game g, String text) {
        if (g.startAt == null && JOIN.matcher(Engine.plain(text).trim()).matches()) g.joins.lines.add(c.now());
    }

    void spawn(Engine.Game g, int id, UUID uuid, long at) {
        State s = g.joins;
        char v = Engine.uuidVersion(uuid);
        if (v == '2' && g.startAt == null) {
            s.shown.putIfAbsent(id, at);
        } else if (v == '1') {
            Long joined = s.shown.get(id);
            if (joined == null || !s.linked.add(uuid)) return;
            boolean line = false;
            for (long l : s.lines) if (Math.abs(l - joined) <= LINE_MS) line = true;
            if (!line || !c.env.leavesOn()) return;
            s.ask.put(uuid, joined);
            if (!s.waiting) {
                s.waiting = true;
                c.env.later(GATHER_MS, () -> send(g));
            }
        }
    }

    private void send(Engine.Game g) {
        State s = g.joins;
        s.waiting = false;
        if (c.game != g) {   // left already
            s.ask.clear();
            return;
        }
        long now = c.now();
        List<UUID> who = new ArrayList<>();
        StringBuilder ago = new StringBuilder();
        for (Map.Entry<UUID, Long> e : s.ask.entrySet()) {
            if (who.size() == ASK_MAX) break;
            if (now - e.getValue() > KEEP_MS) continue;
            ago.append(who.isEmpty() ? "" : ",").append(Math.max(0, now - e.getValue()));
            who.add(e.getKey());
        }
        if (who.size() == ASK_MAX) s.ask.keySet().removeAll(who);
        else s.ask.clear();
        if (who.isEmpty()) return;
        if (!s.ask.isEmpty()) {
            s.waiting = true;
            c.env.later(GATHER_MS, () -> send(g));
        }
        c.env.leaves(PATH + ago, text -> {
            Object joins;
            try {
                joins = text == null ? null : Json.at(Json.parse(text), "joins");
            } catch (RuntimeException bad) {
                joins = null;
            }
            List<Object> lists = Data.list(joins);
            if (lists.size() != who.size()) return;
            // real players in your game can't be the nick
            Set<String> here = new HashSet<>();
            for (Env.Tab t : c.env.tab()) if (Engine.uuidVersion(t.uuid) == '4') here.add(t.uuid.toString().replace("-", ""));
            Env.P me = c.env.me();
            if (me != null && me.uuid != null) here.add(me.uuid.toString().replace("-", ""));
            for (int i = 0; i < who.size(); i++) {
                Engine.Nick n = nick(g, who.get(i));
                if (n != null) add(n, Data.list(lists.get(i)), here);
            }
        });
    }

    private Engine.Nick nick(Engine.Game g, UUID uuid) {
        for (int pass = 0; pass < 2; pass++) {
            for (Engine.Nick n : g.nicks.values()) if (uuid.equals(n.uuid)) return n;
            if (c.game != g) return null;
            c.scanTab(g);
        }
        return null;
    }

    private static void add(Engine.Nick n, List<Object> players, Set<String> here) {
        for (Object p : players) {
            String uuid = Json.str(p, "uuid"), name = Json.str(p, "name");
            if (uuid == null || here.contains(uuid)) continue;
            long before = (long) Data.num(Json.at(p, "before"));
            Left had = n.left.get(uuid);
            Left l = new Left(uuid, name != null ? name : had == null ? null : had.name, before);
            l.times = had == null ? 1 : had.times + 1;
            n.left.remove(uuid);   // at the end: the oldest go first
            n.left.put(uuid, l);
        }
        while (n.left.size() > LEFT_MAX) n.left.remove(n.left.keySet().iterator().next());
    }

    static void copy(Engine.Nick from, Engine.Nick to) {
        for (Left l : from.left.values()) to.left.put(l.uuid, l.copy());
    }

    // ------------------------------------------------------------------ Aurora's players among them

    static Left find(Engine.Nick n, String name, String uuid) {
        if (uuid != null && n.left.containsKey(uuid)) return n.left.get(uuid);
        for (Left l : n.left.values()) if (name.equalsIgnoreCase(l.name)) return l;
        return null;
    }

    /**
     * Asks Aurora for the ranks of the players given, and answers which can nick. Only MVP++ (and
     * YouTubers and staff) can; a player whose rank Aurora doesn't know stays, as "unknown" (false).
     */
    void canNick(List<Left> who, Consumer<Map<Left, Boolean>> done) {
        if (who.isEmpty()) {
            done.accept(Collections.<Left, Boolean>emptyMap());
            return;
        }
        List<Object> uuids = new ArrayList<>();
        for (Left l : who) uuids.add(l.uuid);
        c.env.aurora(Islands.CACHE, Json.write(Collections.<String, Object>singletonMap("uuids", uuids)), (status, text) -> {
            Map<String, Object> byId = new HashMap<>();
            try {
                if (status >= 200 && status < 300)
                    for (Map.Entry<String, Object> e : Data.obj(Json.parse(text)).entrySet()) byId.put(e.getKey().replace("-", "").toLowerCase(Locale.ROOT), e.getValue());
            } catch (RuntimeException bad) {
                byId.clear();
            }
            Map<Left, Boolean> out = new LinkedHashMap<>();
            for (Left l : who) {
                Map<String, Object> p = Data.obj(Json.at(byId.get(l.uuid), "player"));
                Object rank = p.get("rank");
                if ("SUPERSTAR".equals(p.get("monthlyPackageRank")) || (rank != null && !"NORMAL".equals(rank))) out.put(l, true);
                else if (!p.containsKey("monthlyPackageRank") && !p.containsKey("newPackageRank")) out.put(l, false);
            }
            done.accept(out);
        });
    }
}
