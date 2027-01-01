package cosmeticdenicker;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

import prism.api.Plugin;
import prism.api.PluginContext;
import prism.api.chat.Button;
import prism.api.chat.Style;
import prism.api.command.Command;
import prism.api.command.CommandCall;
import prism.api.command.CommandException;
import prism.api.event.ChatReceiveEvent;
import prism.api.event.DisconnectEvent;
import prism.api.event.LocationEvent;
import prism.api.event.PacketReceiveEvent;
import prism.api.event.TickEvent;
import prism.api.event.TitleEvent;
import prism.api.game.LocalPlayer;
import prism.api.game.Player;
import prism.api.game.TabEntry;
import prism.api.game.World;
import prism.api.hypixel.Location;
import prism.api.json.Json;
import prism.api.nicks.NickNamedEvent;
import prism.api.settings.Section;
import prism.api.settings.Setting;
import prism.api.source.Source;

/**
 * Cosmetic Denicker: watches the cosmetics nicked players use in Bed Wars and, after the game,
 * lists each nick with what was seen and asks Aurora which players have those cosmetics.
 * Packets are read on the network thread only while you're in a Bed Wars game; everything else
 * runs on the client thread.
 */
public final class CosmeticDenickerPlugin implements Plugin {
    private PluginContext ctx;
    private Engine engine;
    private Packets packets;
    private final Decoder decoder = new Decoder();
    private final ConcurrentLinkedQueue<Ev> queue = new ConcurrentLinkedQueue<>();
    /** On while a Bed Wars game (pregame included) is being watched: packets are read only then. */
    private volatile boolean active;
    private volatile boolean packetsBroken;
    private Source aurora, mojang, server;
    private Setting<Boolean> summary, guesses, autoSearch, lobbyLeaves;
    /** Real names Prism's nick finder worked out, by lowercase nick. */
    private final Map<String, String> found = new HashMap<>();
    private Path savedFile;
    private int ticks;

    @Override
    public void onEnable(PluginContext ctx) {
        this.ctx = ctx;
        Data data;
        try {
            data = Data.load();
        } catch (IOException | RuntimeException e) {
            ctx.log().error("Couldn't read the cosmetics data", e);
            return;
        }
        aurora = ctx.sources().source("aurora", "Aurora", "Names nicks from their cosmetics", "api.bordic.xyz").key("?key");
        mojang = ctx.sources().source("mojang", "Mojang", "Players' names to accounts", "api.mojang.com");
        server = ctx.sources().source("prism", "Prism", "Who left a lobby as a nick joined", "bedwars-backend.onrender.com");

        Section after = ctx.settings().section("summary", "After each game");
        summary = after.toggle("summary", "Nick list", true).describe("Lists the game's nicks and their cosmetics when it ends");
        guesses = after.toggle("guesses", "Show guesses", true).describe("Includes cosmetics that aren't certain");
        Section find = ctx.settings().section("finding", "Finding nicks").describe("Asks Aurora who owns a nick's cosmetics");
        find.source(aurora);
        autoSearch = find.toggle("auto", "Auto search", false).describe("Asks Aurora after each game for nicks with 2 or more cosmetics seen").needs(aurora);
        lobbyLeaves = find.toggle("leaves", "Lobby leaves", true).describe("Lists players who left a lobby as the nick joined first").needs(aurora);

        savedFile = ctx.dataFolder().resolve("saved-nicks.json");
        packets = new Packets(ctx.game());
        engine = new Engine(new PrismEnv(), data);

        ctx.commands().register(Command.builder("cd")
                .alias("cosmeticdenicker")
                .description("Nicks from your last game and their cosmetics")
                .usage("[list | search <nick> | remove <nick|all>]")
                .executes(this::command)
                .build());
        ctx.events().on(PacketReceiveEvent.class, this::packet);
        ctx.events().on(TickEvent.class, e -> tick());
        ctx.events().on(ChatReceiveEvent.class, this::chat);
        ctx.events().on(TitleEvent.class, e -> {
            drain();
            if (e.kind() == TitleEvent.Kind.TITLE) engine.title(e.text());
        });
        ctx.events().on(LocationEvent.class, e -> moved(e.location()));
        ctx.events().on(DisconnectEvent.class, e -> ctx.scheduler().runOnClientThread(() -> moved(null)));
        ctx.events().on(NickNamedEvent.class, e -> {
            if (e.nickName() == null || e.realName() == null) return;
            found.put(e.nickName().toLowerCase(Locale.ROOT), e.realName());
            engine.named(e.nickName(), e.realName());
        });
        ctx.scheduler().runOnClientThread(() -> {
            Location here = ctx.hypixel().location();
            if (here != null) moved(here);
        });
    }

    @Override
    public void onDisable() {
        active = false;
        queue.clear();
        if (engine != null && engine.game != null) engine.endGame();
        if (packets != null) packets.close();
    }

    // ------------------------------------------------------------------ events

    private void moved(Location loc) {
        drain();
        boolean game = loc != null && loc.is("BEDWARS") && loc.inGame();
        engine.location(loc == null ? null : loc.server(), game, loc == null ? null : loc.mode());
        active = game && !packetsBroken;
        if (!active) queue.clear();
    }

    /** Network thread: the packets the cosmetics show in, read and handed to the client thread. */
    private void packet(PacketReceiveEvent e) {
        if (!active) return;
        Integer id = Decoder.IDS.get(e.name());
        if (id == null) return;
        long at = System.nanoTime() / 1_000_000L;
        try {
            if (!packets.ready()) {
                packetsBroken = true;
                active = false;
                ctx.log().warn("Can't read packets on this client: cosmetics won't be seen");
                return;
            }
            byte[] b = packets.bytes(e.packet(), id == 0x0F);
            queue.addAll(decoder.decode(id, b, at));
        } catch (Exception | LinkageError bad) {
            // one odd packet is skipped
        }
    }

    private void drain() {
        for (Ev e; (e = queue.poll()) != null; ) {
            try {
                engine.handle(e);
            } catch (RuntimeException bad) {
                ctx.log().warn("Cosmetic Denicker skipped a " + e.kind + ": " + bad);
            }
        }
    }

    private void tick() {
        drain();
        if (++ticks % 100 == 0) engine.tick5s();
    }

    private void chat(ChatReceiveEvent e) {
        if (e.type() == ChatReceiveEvent.Type.ACTION_BAR) return;
        drain();
        engine.chat(e.message());
    }

    // ------------------------------------------------------------------ commands

    private void command(CommandCall call) throws CommandException {
        List<String> args = call.args();
        String sub = args.isEmpty() ? "list" : args.get(0).toLowerCase(Locale.ROOT);
        switch (sub) {
            case "list":
                engine.list();
                break;
            case "search": {
                if (args.size() < 2) throw CommandException.usage();
                Engine.Nick n = engine.findNick(args.get(1));
                if (n == null) throw new CommandException(args.get(1) + " isn't a nick from your recent games. See /cd list");
                engine.search(n, false);
                break;
            }
            case "remove": {
                if (args.size() < 2) throw CommandException.usage();
                String who = args.get(1);
                if (who.equalsIgnoreCase("all")) {
                    if (engine.saved.isEmpty()) {
                        ctx.game().say("No saved nicks.");
                    } else if (args.size() < 3 || !args.get(2).equalsIgnoreCase("confirm")) {
                        int n = engine.saved.size();
                        ctx.game().say("Forget " + Style.NUMBER + n + Style.TEXT + " saved nick" + (n == 1 ? "" : "s") + "?", null,
                                Button.of("§c[Confirm]", "§7Click to forget them all", "/cd remove all confirm"));
                    } else {
                        int n = engine.removeAll();
                        ctx.game().say("Forgot " + Style.NUMBER + n + Style.TEXT + " saved nick" + (n == 1 ? "" : "s") + ".");
                    }
                } else if (engine.remove(who)) {
                    ctx.game().say("Forgot " + Style.BAD + who + Style.TEXT + ".");
                } else {
                    throw new CommandException(who + " isn't saved");
                }
                break;
            }
            default:
                throw CommandException.usage();
        }
    }

    // ------------------------------------------------------------------ the game and Prism, for the logic

    private final class PrismEnv implements Env {
        @Override public long now() { return System.nanoTime() / 1_000_000L; }

        @Override public long wallNow() { return System.currentTimeMillis(); }

        @Override public void later(long ms, Runnable task) { ctx.scheduler().later(ms, task); }

        @Override public List<P> players() {
            World w = ctx.game().world();
            if (w == null) return Collections.emptyList();
            LocalPlayer me = ctx.game().player();
            List<P> out = new ArrayList<>();
            for (Player p : w.players()) {
                if (p.npc() && (me == null || p.entityId() != me.entityId())) continue;
                String name = me != null && p.entityId() == me.entityId() ? me.shownName() : p.name();
                out.add(new P(name, p.uuid(), p.entityId(), new Pos(p.x(), p.y(), p.z())));
            }
            return out;
        }

        @Override public List<Tab> tab() {
            List<Tab> out = new ArrayList<>();
            for (TabEntry t : ctx.game().tabList()) {
                out.add(new Tab(t.name(), t.uuid(), t.team() == null ? "" : t.team().prefix(), t.textures()));
            }
            return out;
        }

        @Override public P me() {
            LocalPlayer me = ctx.game().player();
            return me == null ? null : new P(me.shownName(), me.uuid(), me.entityId(), new Pos(me.x(), me.y(), me.z()));
        }

        @Override public String realName(String nick) { return found.get(nick.toLowerCase(Locale.ROOT)); }

        @Override public void aurora(String path, String body, BiConsumer<Integer, String> answer) {
            aurora.post(path, body).whenComplete((r, err) -> ctx.scheduler().runOnClientThread(() -> {
                if (r == null) answer.accept(0, err == null ? "no answer" : err.getMessage());
                else answer.accept(r.status(), r.status() == 0 ? r.error() : r.body());
            }));
        }

        @Override public boolean auroraReady() { return aurora.usable(); }

        @Override public boolean leavesOn() { return lobbyLeaves.get() && aurora.usable() && server.usable(); }

        @Override public void leaves(String path, Consumer<String> answer) {
            server.get(path).whenComplete((r, err) -> ctx.scheduler().runOnClientThread(() -> answer.accept(r != null && r.ok() ? r.body() : null)));
        }

        @Override public void mojang(String name, Consumer<String> answer) {
            mojang.get("/users/profiles/minecraft/" + name).whenComplete((r, err) -> {
                String id = null;
                if (r != null && r.ok()) {
                    try {
                        id = Json.str(Json.parse(r.body()), "id");
                    } catch (RuntimeException bad) {
                        id = null;
                    }
                }
                String got = id;
                ctx.scheduler().runOnClientThread(() -> answer.accept(got));
            });
        }

        @Override public void chat(String text, String hover, String[]... buttons) {
            Button[] b = new Button[buttons.length];
            for (int i = 0; i < buttons.length; i++) b[i] = Button.of(buttons[i][0], buttons[i][1], buttons[i][2]);
            ctx.game().chat(text, hover, b);
        }

        @Override public void say(String text, String hover) { ctx.game().say(text, hover); }

        @Override public void log(String text) {
            if (Boolean.getBoolean("cosmeticdenicker.debug")) ctx.log().info(text);
        }

        @Override public boolean summaryOn() { return summary.get(); }

        @Override public boolean showGuesses() { return guesses.get(); }

        @Override public boolean autoSearch() { return autoSearch.get(); }

        @Override public Object loadSaved() {
            try {
                if (!Files.exists(savedFile)) return null;
                return Json.parse(new String(Files.readAllBytes(savedFile), StandardCharsets.UTF_8));
            } catch (IOException | RuntimeException e) {
                ctx.log().warn("Couldn't read the saved nicks: " + e.getMessage());
                return null;
            }
        }

        @Override public void save(Object json) {
            try {
                Path tmp = savedFile.resolveSibling("saved-nicks.json.tmp");
                Files.write(tmp, Json.write(json).getBytes(StandardCharsets.UTF_8));
                Files.move(tmp, savedFile, StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException e) {
                ctx.log().warn("Couldn't save the nicks: " + e.getMessage());
            }
        }
    }
}
