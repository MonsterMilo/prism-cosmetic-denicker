package cosmeticdenicker;

import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Turns 1.8.9 packet bytes into {@link Ev}s, and keeps track of where entities are (spawns, moves,
 * removals), so a move or a pickup comes with a position and whose it is. Network thread only.
 */
final class Decoder {
    /** MCP packet class names -> 1.8.9 packet ids, for the packets read here. */
    static final Map<String, Integer> IDS = new HashMap<>();

    static {
        String[][] s = {
            {"S01PacketJoinGame", "1"}, {"S04PacketEntityEquipment", "4"}, {"S07PacketRespawn", "7"},
            {"S0CPacketSpawnPlayer", "12"}, {"S0DPacketCollectItem", "13"}, {"S0EPacketSpawnObject", "14"},
            {"S0FPacketSpawnMob", "15"}, {"S11PacketSpawnExperienceOrb", "17"}, {"S12PacketEntityVelocity", "18"},
            {"S13PacketDestroyEntities", "19"}, {"S15PacketEntityRelMove", "21"}, {"S17PacketEntityLookMove", "23"},
            {"S18PacketEntityTeleport", "24"}, {"S1BPacketEntityAttach", "27"}, {"S1CPacketEntityMetadata", "28"},
            {"S22PacketMultiBlockChange", "34"}, {"S23PacketBlockChange", "35"}, {"S25PacketBlockBreakAnim", "37"},
            {"S28PacketEffect", "40"}, {"S29PacketSoundEffect", "41"}, {"S2APacketParticles", "42"},
            {"S2CPacketSpawnGlobalEntity", "44"}, {"S38PacketPlayerListItem", "56"},
        };
        for (String[] e : s) IDS.put(e[0], Integer.parseInt(e[1]));
    }

    /** What's known of an entity: what it is, whose (players) and where. */
    static final class Ent {
        /** 'P' player, 'O' object, 'M' mob, 'X' xp orb. */
        final char what;
        final int type;
        final UUID uuid;
        double x, y, z;

        Ent(char what, int type, UUID uuid, double x, double y, double z) {
            this.what = what;
            this.type = type;
            this.uuid = uuid;
            this.x = x;
            this.y = y;
            this.z = z;
        }
    }

    final Map<Integer, Ent> ents = new HashMap<>();

    /** The events in a packet (most have one, a multi block change several); empty for none. */
    List<Ev> decode(int id, byte[] b, long at) {
        List<Ev> out = new ArrayList<>(1);
        Wire w = new Wire(b);
        switch (id) {
            case 0x01: case 0x07: {
                ents.clear();
                add(out, new Ev(Ev.Kind.WORLD), at);
                break;
            }
            case 0x04: {
                Ev e = new Ev(Ev.Kind.EQUIPMENT);
                e.id = w.varint();
                e.data = w.i16();
                e.item = w.slot();
                Ent en = ents.get(e.id);
                e.uuid = en != null && en.what == 'P' ? en.uuid : null;
                e.flag = en != null && en.what == 'P';
                add(out, e, at);
                break;
            }
            case 0x0C: {
                Ev e = new Ev(Ev.Kind.SPAWN_PLAYER);
                e.id = w.varint();
                e.uuid = w.uuid();
                e.x = w.i32() / 32.0;
                e.y = w.i32() / 32.0;
                e.z = w.i32() / 32.0;
                ents.put(e.id, new Ent('P', 0, e.uuid, e.x, e.y, e.z));
                add(out, e, at);
                break;
            }
            case 0x0D: {
                Ev e = new Ev(Ev.Kind.COLLECT);
                e.id = w.varint();
                e.data = w.varint();
                Ent who = ents.get(e.data);
                if (who != null) {
                    e.uuid = who.uuid;
                    e.x = who.x;
                    e.y = who.y;
                    e.z = who.z;
                } else {
                    e.hasPos = false;
                }
                add(out, e, at);
                break;
            }
            case 0x0E: {
                Ev e = new Ev(Ev.Kind.SPAWN_OBJECT);
                e.id = w.varint();
                e.type = w.i8();
                e.x = w.i32() / 32.0;
                e.y = w.i32() / 32.0;
                e.z = w.i32() / 32.0;
                w.skip(2);   // pitch, yaw
                e.data = w.i32();
                if (e.data > 0) {
                    e.hasVel = true;
                    e.vx = w.i16() / 8000.0;
                    e.vy = w.i16() / 8000.0;
                    e.vz = w.i16() / 8000.0;
                }
                ents.put(e.id, new Ent('O', e.type, null, e.x, e.y, e.z));
                add(out, e, at);
                break;
            }
            case 0x0F: {
                Ev e = new Ev(Ev.Kind.SPAWN_MOB);
                e.id = w.varint();
                e.type = w.u8();
                e.x = w.i32() / 32.0;
                e.y = w.i32() / 32.0;
                e.z = w.i32() / 32.0;
                w.skip(3);   // yaw, pitch, head pitch
                w.skip(6);   // velocity
                try {
                    e.meta = w.metadata();
                } catch (RuntimeException partly) {
                    if (e.meta == null) e.meta = new HashMap<>();
                }
                ents.put(e.id, new Ent('M', e.type, null, e.x, e.y, e.z));
                add(out, e, at);
                break;
            }
            case 0x11: {
                Ev e = new Ev(Ev.Kind.SPAWN_ORB);
                e.id = w.varint();
                e.x = w.i32() / 32.0;
                e.y = w.i32() / 32.0;
                e.z = w.i32() / 32.0;
                ents.put(e.id, new Ent('X', 0, null, e.x, e.y, e.z));
                add(out, e, at);
                break;
            }
            case 0x12: {
                Ev e = new Ev(Ev.Kind.VELOCITY);
                e.id = w.varint();
                e.hasVel = true;
                e.vx = w.i16() / 8000.0;
                e.vy = w.i16() / 8000.0;
                e.vz = w.i16() / 8000.0;
                add(out, e, at);
                break;
            }
            case 0x13: {
                Ev e = new Ev(Ev.Kind.DESTROY);
                int n = w.varint();
                if (n < 0 || n > 4096) break;
                e.ids = new int[n];
                for (int k = 0; k < n; k++) {
                    e.ids[k] = w.varint();
                    ents.remove(e.ids[k]);
                }
                add(out, e, at);
                break;
            }
            case 0x15: case 0x17: case 0x18: {
                Ev e = new Ev(Ev.Kind.MOVE);
                e.id = w.varint();
                Ent en = ents.get(e.id);
                if (id == 0x18) {
                    e.teleport = true;
                    e.x = w.i32() / 32.0;
                    e.y = w.i32() / 32.0;
                    e.z = w.i32() / 32.0;
                    if (en != null) {
                        en.x = e.x;
                        en.y = e.y;
                        en.z = e.z;
                    }
                } else {
                    double dx = w.i8() / 32.0, dy = w.i8() / 32.0, dz = w.i8() / 32.0;
                    if (en == null) {
                        e.hasPos = false;
                    } else {
                        en.x += dx;
                        en.y += dy;
                        en.z += dz;
                        e.x = en.x;
                        e.y = en.y;
                        e.z = en.z;
                    }
                }
                if (en != null && en.what == 'P') e.uuid = en.uuid;
                e.flag = en != null && en.what == 'P';
                add(out, e, at);
                break;
            }
            case 0x1B: {
                Ev e = new Ev(Ev.Kind.ATTACH);
                e.id = w.i32();
                e.data = w.i32();
                e.flag = w.u8() != 0;   // a leash
                Ent rider = ents.get(e.id), vehicle = ents.get(e.data);
                e.uuid = rider != null && rider.what == 'P' ? rider.uuid : null;
                e.vehicle = vehicle == null ? 0 : vehicle.what == 'M' ? vehicle.type : vehicle.what == 'O' && vehicle.type == 10 ? -1 : 0;
                add(out, e, at);
                break;
            }
            case 0x1C: {
                Ev e = new Ev(Ev.Kind.METADATA);
                e.id = w.varint();
                try {
                    e.meta = w.metadata();
                } catch (RuntimeException bad) {
                    break;
                }
                add(out, e, at);
                break;
            }
            case 0x22: {
                int cx = w.i32(), cz = w.i32(), n = w.varint();
                for (int k = 0; k < n && k < 65536; k++) {
                    int xz = w.u8(), y = w.u8(), state = w.varint();
                    Ev e = new Ev(Ev.Kind.BLOCK);
                    e.x = cx * 16 + (xz >> 4);
                    e.y = y;
                    e.z = cz * 16 + (xz & 15);
                    e.type = state >> 4;
                    e.data = state & 15;
                    add(out, e, at);
                }
                break;
            }
            case 0x23: {
                int[] p = w.pos();
                int state = w.varint();
                Ev e = new Ev(Ev.Kind.BLOCK);
                e.x = p[0];
                e.y = p[1];
                e.z = p[2];
                e.type = state >> 4;
                e.data = state & 15;
                add(out, e, at);
                break;
            }
            case 0x25: {
                Ev e = new Ev(Ev.Kind.BREAK);
                e.id = w.varint();
                int[] p = w.pos();
                e.x = p[0];
                e.y = p[1];
                e.z = p[2];
                Ent en = ents.get(e.id);
                e.uuid = en != null && en.what == 'P' ? en.uuid : null;
                add(out, e, at);
                break;
            }
            case 0x28: {
                Ev e = new Ev(Ev.Kind.EFFECT);
                e.type = w.i32();
                int[] p = w.pos();
                e.x = p[0];
                e.y = p[1];
                e.z = p[2];
                e.data = w.i32();
                add(out, e, at);
                break;
            }
            case 0x29: {
                Ev e = new Ev(Ev.Kind.SOUND);
                e.name = w.str();
                e.x = w.i32() / 8.0;
                e.y = w.i32() / 8.0;
                e.z = w.i32() / 8.0;
                e.volume = w.f32();
                e.pitch = w.u8() / 63f;
                add(out, e, at);
                break;
            }
            case 0x2A: {
                Ev e = new Ev(Ev.Kind.PARTICLE);
                e.type = w.i32();
                w.bool();
                e.x = w.f32();
                e.y = w.f32();
                e.z = w.f32();
                e.ox = w.f32();
                e.oy = w.f32();
                e.oz = w.f32();
                w.f32();   // speed
                e.count = w.i32();
                int extra = e.type == 36 ? 2 : e.type == 37 || e.type == 38 ? 1 : 0;
                e.extra = new int[extra];
                for (int k = 0; k < extra; k++) e.extra[k] = w.varint();
                add(out, e, at);
                break;
            }
            case 0x2C: {
                Ev e = new Ev(Ev.Kind.LIGHTNING);
                e.id = w.varint();
                w.u8();
                e.x = w.i32() / 32.0;
                e.y = w.i32() / 32.0;
                e.z = w.i32() / 32.0;
                add(out, e, at);
                break;
            }
            case 0x38: {
                int action = w.varint(), n = w.varint();
                if (action != 0) break;
                for (int k = 0; k < n && k < 1024; k++) {
                    Ev e = new Ev(Ev.Kind.SKIN);
                    e.uuid = w.uuid();
                    e.name = w.str();
                    int props = w.varint();
                    for (int p = 0; p < props; p++) {
                        String pn = w.str(), value = w.str();
                        if (w.bool()) w.str();
                        if ("textures".equals(pn)) e.textures = value;
                    }
                    w.varint();   // game mode
                    w.varint();   // ping
                    if (w.bool()) w.str();   // display name
                    add(out, e, at);
                }
                break;
            }
            default:
                break;
        }
        return out;
    }

    private static void add(List<Ev> out, Ev e, long at) {
        e.at = at;
        out.add(e);
    }

    /** The file name of a skin, from base64 textures: e.g. "3d54babdbf90...". Null if there's none. */
    static String skinId(String textures) {
        if (textures == null) return null;
        try {
            String json = new String(Base64.getDecoder().decode(textures.trim()), java.nio.charset.StandardCharsets.UTF_8);
            Object url = prism.api.json.Json.at(prism.api.json.Json.parse(json), "textures.SKIN.url");
            if (!(url instanceof String)) return null;
            String u = (String) url;
            return u.substring(u.lastIndexOf('/') + 1);
        } catch (RuntimeException bad) {
            return null;
        }
    }
}
