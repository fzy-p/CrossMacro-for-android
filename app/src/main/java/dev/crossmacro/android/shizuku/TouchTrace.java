package dev.crossmacro.android.shizuku;

import java.io.*;
import java.util.*;
import java.util.regex.*;

/** Type-B direct touchscreen frames. Times come from the kernel's SYN_REPORT clock. */
public final class TouchTrace {
    static final int MAGIC = 0x434d5431, SLOTS = 32;
    static final long LIMIT_MS = 15 * 60_000L;
    static final Pattern DEVICE = Pattern.compile("(?m)^add device \\d+: (/dev/input/event\\d+)\\s*$");
    static final Pattern EVENT = Pattern.compile("\\[\\s*(\\d+)\\.(\\d{6})]\\s+([0-9a-fA-F]{4})\\s+([0-9a-fA-F]{4})\\s+([0-9a-fA-F]{8})");
    final int[] id = new int[SLOTS], x = new int[SLOTS], y = new int[SLOTS];
    final boolean[] haveX = new boolean[SLOTS], haveY = new boolean[SLOTS];
    final int[] range;
    private int width, height, rotation;
    private int[] stopArea;
    private final boolean[] newContact = new boolean[SLOTS];
    private boolean stopped;
    void setStopArea(int width, int height, int rotation, int[] bounds) {
        this.width = width;
        this.height = height;
        this.rotation = rotation;
        this.stopArea = bounds.clone();
    }
    private boolean hitsStop(int i) {
        if (stopArea == null || !newContact[i] || id[i] < 0 || !haveX[i] || !haveY[i]) return false;
        float u = unit(x[i], range[0], range[1]), v = unit(y[i], range[2], range[3]);
        float px = (rotation == 1 ? v : rotation == 2 ? 1-u : rotation == 3 ? 1-v : u) * (width-1);
        float py = (rotation == 1 ? 1-u : rotation == 2 ? 1-v : rotation == 3 ? u : v) * (height-1);
        return px >= stopArea[0] && px < stopArea[2] && py >= stopArea[1] && py < stopArea[3];
    }
    int slot, frames;
    boolean changed, started, complete;
    long origin;
    TouchTrace(int[] range) {
        this.range = range;
        Arrays.fill(id, -1);
    }
    static int[] axis(String block, String name) throws IOException {
        Matcher m = Pattern.compile(name + "[^\\n]*?min\\s+(-?\\d+), max\\s+(-?\\d+)").matcher(block);
        if (!m.find()) throw new IOException("Rentang koordinat layar tidak tersedia");
        int min = Integer.parseInt(m.group(1)), max = Integer.parseInt(m.group(2));
        if (max <= min) throw new IOException("Rentang koordinat layar tidak valid");
        return new int[]{min, max};
    }
    static Map<String,int[]> devices(String listing) throws IOException {
        Map<String,int[]> found = new LinkedHashMap<>();
        for (String block : listing.split("(?m)(?=^add device )")) {
            Matcher m = DEVICE.matcher(block);
            if (!m.find() || !block.contains("INPUT_PROP_DIRECT") || !block.contains("ABS_MT_SLOT")
                    || !block.contains("ABS_MT_TRACKING_ID") || !block.contains("ABS_MT_POSITION_X")
                    || !block.contains("ABS_MT_POSITION_Y")) continue;
            int[] a = axis(block, "ABS_MT_POSITION_X"), b = axis(block, "ABS_MT_POSITION_Y");
            found.put(m.group(1), new int[]{a[0], a[1], b[0], b[1]});
        }
        return found;
    }
    void accept(String line, DataOutputStream out) throws IOException {
        if (stopped) return;
        Matcher m = EVENT.matcher(line.trim());
        if (!m.matches()) return;
        int type = Integer.parseInt(m.group(3), 16), code = Integer.parseInt(m.group(4), 16);
        int v = (int)Long.parseLong(m.group(5), 16);
        if (type == 0 && code == 3) throw new IOException("Frame sentuhan hilang. Rekam ulang.");
        if (type == 3) {
            switch (code) {
                case 0x2f:
                    if (v < 0 || v >= SLOTS) throw new IOException("Slot sentuhan tidak didukung");
                    slot = v; break;
                case 0x39: newContact[slot] = v >= 0; id[slot] = v; changed = true; break;
                case 0x35: x[slot] = v; haveX[slot] = true; changed = true; break;
                case 0x36: y[slot] = v; haveY[slot] = true; changed = true; break;
                default: break;
            }
        }
        if (type != 0 || code != 0 || !changed) return;
        changed = false;
        int count = 0;
        for (int i : id) if (i >= 0) count++;
        for (int i = 0; i < SLOTS; i++) {
            if (hitsStop(i)) {
                stopped = true;
                if (!started || complete) return;
                count = 0;
                Arrays.fill(id, -1);
                break;
            }
        }
        Arrays.fill(newContact, false);
        if (!started && count == 0) return;
        long us = Long.parseLong(m.group(1)) * 1_000_000L + Long.parseLong(m.group(2));
        if (!started) { origin = us; started = true; }
        long ms = (us - origin) / 1000;
        if (ms > LIMIT_MS || ++frames > 200_000) throw new IOException("Rekaman terlalu panjang");
        out.writeInt((int)ms);
        out.writeByte(count);
        for (int i = 0; i < SLOTS; i++) if (id[i] >= 0) {
            if (!haveX[i] || !haveY[i]) throw new IOException("Koordinat awal belum tersedia. Rekam ulang.");
            out.writeByte(i);
            out.writeInt(id[i]);
            out.writeFloat(unit(x[i], range[0], range[1]));
            out.writeFloat(unit(y[i], range[2], range[3]));
        }
        complete = count == 0;
    }
    private static float unit(int v, int min, int max) {
        return Math.max(0f, Math.min(1f, (v - (float)min) / (max - (float)min)));
    }
}
