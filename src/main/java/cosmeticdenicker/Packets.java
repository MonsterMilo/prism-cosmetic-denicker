package cosmeticdenicker;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import prism.api.Game;

/**
 * The game's packet objects as wire bytes: each packet writes itself into a buffer (its own
 * writePacketData), the same bytes the server sent. A mob spawn can't write its entity data back
 * on the client (it only kept the list it read), so that list is written after it. Network thread only.
 */
final class Packets {
    private final Game game;
    private Constructor<?> bufferNew;
    private Method unpooled, readable, readBytes, release, clear;
    private Object buf;
    private Class<?> bufferClass;
    private final Map<Class<?>, Method> writers = new ConcurrentHashMap<>();
    /** The mob spawn's list of entity data and the game's method writing such a list (per class). */
    private final Map<Class<?>, Object[]> lists = new ConcurrentHashMap<>();
    private static final Object[] NONE = new Object[0];
    private volatile boolean broken;

    Packets(Game game) { this.game = game; }

    /** Finds the buffer classes once; false when this client doesn't have them. */
    synchronized boolean ready() {
        if (bufferNew != null) return true;
        if (broken) return false;
        try {
            ClassLoader l = game.classLoader();
            Class<?> byteBuf = Class.forName("io.netty.buffer.ByteBuf", false, l);
            unpooled = Class.forName("io.netty.buffer.Unpooled", false, l).getMethod("buffer");
            readable = byteBuf.getMethod("readableBytes");
            readBytes = byteBuf.getMethod("readBytes", byte[].class);
            release = byteBuf.getMethod("release");
            clear = byteBuf.getMethod("clear");
            bufferClass = game.gameClass("net.minecraft.network.PacketBuffer", "em");
            for (Constructor<?> c : bufferClass.getDeclaredConstructors()) {
                Class<?>[] p = c.getParameterTypes();
                if (p.length == 1 && p[0] == byteBuf) bufferNew = c;
            }
            if (bufferNew == null) throw new NoSuchMethodException("PacketBuffer(ByteBuf)");
            bufferNew.setAccessible(true);
            return true;
        } catch (Throwable t) {
            broken = true;
            return false;
        }
    }

    /** The packet's bytes (without its id). A packet that fails part way gives what it wrote first. */
    byte[] bytes(Object packet, boolean mobSpawn) throws Exception {
        Method w = writers.get(packet.getClass());
        if (w == null) {
            w = game.method(packet.getClass(), "writePacketData", "func_148840_b", "b", bufferClass);
            writers.put(packet.getClass(), w);
        }
        if (buf == null) buf = bufferNew.newInstance(unpooled.invoke(null));
        clear.invoke(buf);
        boolean whole = true;
        try {
            w.invoke(packet, buf);
        } catch (InvocationTargetException partial) {
            if (!(partial.getCause() instanceof RuntimeException)) throw partial;
            whole = false;
        }
        if (mobSpawn && !whole) appendList(packet);
        byte[] out = new byte[(Integer) readable.invoke(buf)];
        readBytes.invoke(buf, (Object) out);
        return out;
    }

    private void appendList(Object packet) {
        Object[] how = lists.computeIfAbsent(packet.getClass(), this::listOf);
        if (how == NONE) return;
        try {
            Object list = ((Field) how[0]).get(packet);
            if (list != null) ((Method) how[1]).invoke(null, list, buf);
        } catch (ReflectiveOperationException | RuntimeException e) {
            // the spawn is still read, without its entity data
        }
    }

    /**
     * The mob spawn's list field, and the entity data class's static method that writes a list to a
     * buffer (the one taking a List and a PacketBuffer), found by their types on any client.
     */
    private Object[] listOf(Class<?> c) {
        Field list = null;
        Class<?> watcher = null;
        for (Field f : c.getDeclaredFields()) {
            if (Modifier.isStatic(f.getModifiers())) continue;
            Class<?> t = f.getType();
            if (List.class.isAssignableFrom(t)) list = f;
            else if (!t.isPrimitive() && !t.isArray() && t != String.class && !t.getName().startsWith("java.")) watcher = t;
        }
        if (list == null || watcher == null) return NONE;
        for (Method m : watcher.getDeclaredMethods()) {
            Class<?>[] p = m.getParameterTypes();
            if (Modifier.isStatic(m.getModifiers()) && p.length == 2 && p[0] == List.class && p[1] == bufferClass) {
                list.setAccessible(true);
                m.setAccessible(true);
                return new Object[] {list, m};
            }
        }
        return NONE;
    }

    /** Lets the buffer go (the plugin is turning off). */
    void close() {
        Object b = buf;
        buf = null;
        if (b != null) try { release.invoke(b); } catch (Exception ignored) { /* garbage collected anyway */ }
    }
}
