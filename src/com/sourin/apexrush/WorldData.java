package com.sourin.apexrush;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.HashMap;

/** Loads assets/world.bin (baked by tools/export_assets.py). Pure Java, no Android classes. */
public final class WorldData {
    public static final class Chunk {
        public int type, nv, ni;
        public float[] bb = new float[6];
        public ByteBuffer verts, idx;
    }
    public static final class Model {
        public String name;
        public int nv, ni;
        public ByteBuffer verts, idx;
    }
    public static final class City { public String name; public float cx, cz, half; }
    public static final class Bridge { public String name; public boolean axisX; public float c, a0, a1; }
    public static final class Road { public boolean alongZ; public float c, a0, a1; }

    public float bound;
    public final ArrayList<Chunk> chunks = new ArrayList<>();
    public float[] boxes;
    public final ArrayList<City> cities = new ArrayList<>();
    public final ArrayList<Bridge> bridges = new ArrayList<>();
    public final ArrayList<Road> roads = new ArrayList<>();
    public float[] paths;
    public float[] trees;
    public float[] lamps;
    public final HashMap<String, Model> models = new HashMap<>();

    public static WorldData load(InputStream in) throws IOException {
        ByteArrayOutputStream bo = new ByteArrayOutputStream(24 << 20);
        byte[] buf = new byte[1 << 16];
        int n;
        while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
        in.close();
        return parse(bo.toByteArray());
    }

    private static ByteBuffer copy(byte[] src, int off, int len) {
        ByteBuffer b = ByteBuffer.allocateDirect(len).order(ByteOrder.nativeOrder());
        b.put(src, off, len);
        b.position(0);
        return b;
    }

    public static WorldData parse(byte[] data) throws IOException {
        ByteBuffer b = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);
        if (b.get() != 'A' || b.get() != 'P' || b.get() != 'X' || b.get() != '2') throw new IOException("bad world.bin");
        int version = b.getInt();
        if (version != 2) throw new IOException("bad version " + version);
        WorldData w = new WorldData();
        w.bound = b.getFloat();
        int nc = b.getInt();
        for (int i = 0; i < nc; i++) {
            Chunk c = new Chunk();
            c.type = b.getInt(); c.nv = b.getInt(); c.ni = b.getInt();
            for (int k = 0; k < 6; k++) c.bb[k] = b.getFloat();
            int stride = c.type == 1 ? 28 : 20;
            c.verts = copy(data, b.position(), c.nv * stride); b.position(b.position() + c.nv * stride);
            c.idx = copy(data, b.position(), c.ni * 2); b.position(b.position() + c.ni * 2);
            w.chunks.add(c);
        }
        int nb = b.getInt();
        w.boxes = new float[nb * 4];
        for (int i = 0; i < nb * 4; i++) w.boxes[i] = b.getFloat();
        int ncity = b.getInt();
        for (int i = 0; i < ncity; i++) {
            City c = new City(); c.name = str(b); c.cx = b.getFloat(); c.cz = b.getFloat(); c.half = b.getFloat();
            w.cities.add(c);
        }
        int nbr = b.getInt();
        for (int i = 0; i < nbr; i++) {
            Bridge br = new Bridge(); br.name = str(b); br.axisX = b.getInt() == 0;
            br.c = b.getFloat(); br.a0 = b.getFloat(); br.a1 = b.getFloat();
            w.bridges.add(br);
        }
        int nr = b.getInt();
        for (int i = 0; i < nr; i++) {
            Road r = new Road(); r.alongZ = b.getInt() == 1; r.c = b.getFloat(); r.a0 = b.getFloat(); r.a1 = b.getFloat();
            w.roads.add(r);
        }
        int np = b.getInt();
        w.paths = new float[np * 4];
        for (int i = 0; i < np * 4; i++) w.paths[i] = b.getFloat();
        int nt = b.getInt();
        w.trees = new float[nt * 2];
        for (int i = 0; i < nt * 2; i++) w.trees[i] = b.getFloat();
        int nl = b.getInt();
        w.lamps = new float[nl * 2];
        for (int i = 0; i < nl * 2; i++) w.lamps[i] = b.getFloat();
        int nm = b.getInt();
        for (int i = 0; i < nm; i++) {
            Model m = new Model(); m.name = str(b); m.nv = b.getInt(); m.ni = b.getInt();
            m.verts = copy(data, b.position(), m.nv * 20); b.position(b.position() + m.nv * 20);
            m.idx = copy(data, b.position(), m.ni * 2); b.position(b.position() + m.ni * 2);
            w.models.put(m.name, m);
        }
        return w;
    }

    private static String str(ByteBuffer b) {
        int n = b.getInt();
        byte[] s = new byte[n];
        b.get(s);
        try { return new String(s, "UTF-8"); } catch (Exception e) { return new String(s); }
    }
}
