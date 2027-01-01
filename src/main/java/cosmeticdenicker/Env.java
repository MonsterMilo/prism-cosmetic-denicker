package cosmeticdenicker;

import java.util.List;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/** What the logic needs from the game and Prism (the plugin gives the real one, the self test a stand-in). Client thread. */
interface Env {
    /** A steady clock in milliseconds. */
    long now();

    /** The time of day, epoch milliseconds. */
    long wallNow();

    void later(long ms, Runnable task);

    /** A player in the world (or the tab list, then with no position). */
    final class P {
        final String name;
        final UUID uuid;
        final int entityId;
        final Pos pos;

        P(String name, UUID uuid, int entityId, Pos pos) {
            this.name = name;
            this.uuid = uuid;
            this.entityId = entityId;
            this.pos = pos;
        }
    }

    /** Real players in the world near you, you included. */
    List<P> players();

    /** A tab list line: name, uuid, team prefix, skin. */
    final class Tab {
        final String name;
        final UUID uuid;
        final String prefix;
        final String textures;

        Tab(String name, UUID uuid, String prefix, String textures) {
            this.name = name;
            this.uuid = uuid;
            this.prefix = prefix;
            this.textures = textures;
        }
    }

    List<Tab> tab();

    /** You (position may be null), or null outside a world. */
    P me();

    /** The real name of a nick if Prism knows it, else null. */
    String realName(String nick);

    /** POSTs JSON to Aurora (api.bordic.xyz) with the player's key; answers status (0 = not sent) and body. */
    void aurora(String path, String body, BiConsumer<Integer, String> answer);

    /** Whether an Aurora key is set and the source is on. */
    boolean auroraReady();

    /** Whether to ask who left a lobby as a nick joined: the setting is on, and there's an Aurora key. */
    boolean leavesOn();

    /** GETs a path of Prism's server; answers the body, or null. */
    void leaves(String path, Consumer<String> answer);

    /** A player's account id (no dashes) from Mojang, or null. */
    void mojang(String name, Consumer<String> answer);

    /** A line in chat: text, its hover (null: none) and buttons ({text, hover, command}). */
    void chat(String text, String hover, String[]... buttons);

    /** A line in Prism's chat style (with its tag). */
    void say(String text, String hover);

    void log(String text);

    boolean summaryOn();

    boolean showGuesses();

    boolean autoSearch();

    /** The saved nicks file's content, or null. */
    Object loadSaved();

    void save(Object json);
}
