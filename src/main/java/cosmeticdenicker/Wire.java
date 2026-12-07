package cosmeticdenicker;

import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** Reads 1.8.9 packet bytes: numbers, text, positions, entity metadata and item stacks. */
final class Wire {
    private final byte[] b;
    private int i;
    private final int end;

    Wire(byte[] b) { this(b, 0, b.length); }

    Wire(byte[] b, int from, int to) {
        this.b = b;
        this.i = from;
        this.end = to;
    }

    /** The packet ended before what was being read. */
    static final class Short extends RuntimeException {
        Short() { super("packet ended early", null, false, false); }
    }

    private void need(int n) { if (n < 0 || i + n > end) throw new Short(); }

    boolean more() { return i < end; }

    int u8() {
        need(1);
        return b[i++] & 0xff;
    }

    int i8() {
        need(1);
        return b[i++];
    }

    boolean bool() { return u8() != 0; }

    int i16() {
        need(2);
        int v = (short) (((b[i] & 0xff) << 8) | (b[i + 1] & 0xff));
        i += 2;
        return v;
    }

    int u16() { return i16() & 0xffff; }

    int i32() {
        need(4);
        int v = ((b[i] & 0xff) << 24) | ((b[i + 1] & 0xff) << 16) | ((b[i + 2] & 0xff) << 8) | (b[i + 3] & 0xff);
        i += 4;
        return v;
    }

    long i64() {
        long hi = i32() & 0xffffffffL, lo = i32() & 0xffffffffL;
        return (hi << 32) | lo;
    }

    float f32() { return Float.intBitsToFloat(i32()); }

    int varint() {
        int v = 0, shift = 0;
        while (true) {
            int c = u8();
            v |= (c & 0x7f) << shift;
            if ((c & 0x80) == 0) return v;
            shift += 7;
            if (shift > 35) throw new IllegalStateException("varint too long");
        }
    }

    String str() {
        int n = varint();
        if (n < 0 || n > 262144) throw new IllegalStateException("bad string length " + n);
        need(n);
        String s = new String(b, i, n, StandardCharsets.UTF_8);
        i += n;
        return s;
    }

    UUID uuid() { return new UUID(i64(), i64()); }

    /** A block position: x, y, z. */
    int[] pos() {
        long v = i64();
        int x = (int) (v >> 38), y = (int) ((v >> 26) & 0xfff), z = (int) (v << 38 >> 38);
        if (y >= 2048) y -= 4096;
        return new int[] {x, y, z};
    }

    void skip(int n) {
        need(n);
        i += n;
    }

    // ------------------------------------------------------------------ items

    /** An item stack: its number, count, damage and shown name (null when it has none). */
    static final class Stack {
        final int id, count, damage;
        final String name;

        Stack(int id, int count, int damage, String name) {
            this.id = id;
            this.count = count;
            this.damage = damage;
            this.name = name;
        }

        @Override public String toString() { return id + ":" + damage + (name != null ? " " + name : ""); }
    }

    /** An item stack, or null for an empty slot. */
    Stack slot() {
        int id = i16();
        if (id < 0) return null;
        int count = i8();
        int damage = i16();
        String[] name = new String[1];
        int tag = u8();
        if (tag == 10) {
            skip(u16());   // the root's name
            compound(name, 0, false);
        } else if (tag != 0) {
            throw new IllegalStateException("bad item tag " + tag);
        }
        return new Stack(id, count, damage, name[0]);
    }

    /** NBT text: a short length, then modified UTF-8 (plain UTF-8 for anything an item name holds). */
    private String nbtString() {
        int n = u16();
        need(n);
        String s = new String(b, i, n, StandardCharsets.UTF_8);
        i += n;
        return s;
    }

    /** Reads a compound's tags; keeps display.Name in name[0]. */
    private void compound(String[] name, int depth, boolean display) {
        if (depth > 32) throw new IllegalStateException("tags nested too deep");
        while (true) {
            int t = u8();
            if (t == 0) return;
            String key = nbtString();
            if (display && t == 8 && "Name".equals(key)) {
                name[0] = nbtString();
                continue;
            }
            if (t == 10) {
                compound(name, depth + 1, depth == 0 && "display".equals(key));
                continue;
            }
            tag(t, name, depth);
        }
    }

    private void tag(int t, String[] name, int depth) {
        switch (t) {
            case 1: skip(1); break;
            case 2: skip(2); break;
            case 3: case 5: skip(4); break;
            case 4: case 6: skip(8); break;
            case 7: skip(i32()); break;
            case 8: skip(u16()); break;
            case 9: {
                int inner = u8(), n = i32();
                if (n < 0 || n > 65536) throw new IllegalStateException("bad list length");
                for (int k = 0; k < n; k++) {
                    if (inner == 10) compound(name, depth + 2, false);
                    else tag(inner, name, depth + 1);
                }
                break;
            }
            case 10: compound(name, depth + 1, false); break;
            case 11: {
                int n = i32();
                if (n < 0 || n > 65536) throw new IllegalStateException("bad array length");
                skip(n * 4);
                break;
            }
            default: throw new IllegalStateException("bad tag " + t);
        }
    }

    // ------------------------------------------------------------------ entity metadata

    /** Entity metadata: index to value (Byte, Short, Integer, Float, String, Stack, int[] or float[]). */
    Map<Integer, Object> metadata() {
        Map<Integer, Object> out = new HashMap<>();
        while (more()) {
            int item = u8();
            if (item == 127) break;
            int index = item & 31;
            Object v;
            switch (item >> 5) {
                case 0: v = (byte) i8(); break;
                case 1: v = (short) i16(); break;
                case 2: v = i32(); break;
                case 3: v = f32(); break;
                case 4: v = str(); break;
                case 5: v = slot(); break;
                case 6: v = new int[] {i32(), i32(), i32()}; break;
                case 7: v = new float[] {f32(), f32(), f32()}; break;
                default: throw new IllegalStateException("bad metadata type");
            }
            out.put(index, v);
        }
        return out;
    }
}
