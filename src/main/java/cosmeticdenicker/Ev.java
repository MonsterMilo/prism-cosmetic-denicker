package cosmeticdenicker;

import java.util.Map;
import java.util.UUID;

/**
 * One thing the server showed, read from its packet on the network thread and handled on the
 * client thread. Only the fields its kind uses are set.
 */
final class Ev {
    enum Kind {
        PARTICLE, SOUND, EFFECT, SPAWN_OBJECT, SPAWN_MOB, SPAWN_PLAYER, SPAWN_ORB, LIGHTNING, METADATA, EQUIPMENT,
        VELOCITY, MOVE, DESTROY, ATTACH, COLLECT, BLOCK, BREAK, SKIN, WORLD
    }

    /** Equipment slots, 1.8 numbering: 0 held, 1 boots, 2 legs, 3 chest, 4 head. */
    static final String[] SLOTS = {"held", "boots", "legs", "chest", "head"};

    final Kind kind;
    /** When it came, on {@link Engine#now()}'s clock. */
    long at;

    int id;
    /** Object / mob type, particle id, effect id, block id. */
    int type;
    double x, y, z;
    boolean hasPos = true;
    double vx, vy, vz;
    boolean hasVel;
    /** Spawn data (an object's shooter), effect data, block meta, equipment slot, the other entity. */
    int data;
    float ox, oy, oz;
    int count;
    /** A particle's extra numbers (an item's id, a block's id). */
    int[] extra;
    /** A sound's name; a player's name (skins). */
    String name;
    float volume, pitch;
    Map<Integer, Object> meta;
    /** The player it is or concerns (null: not a player, or unknown). */
    UUID uuid;
    /** A move that put it somewhere (teleport), not a step. */
    boolean teleport;
    Wire.Stack item;
    boolean flag;
    int[] ids;
    /** A vehicle's mob type (attach), or 0; -1 for an object (a minecart). */
    int vehicle;
    /** Base64 textures (skins). */
    String textures;

    Ev(Kind kind) { this.kind = kind; }

    Pos pos() { return hasPos ? new Pos(x, y, z) : null; }
}
