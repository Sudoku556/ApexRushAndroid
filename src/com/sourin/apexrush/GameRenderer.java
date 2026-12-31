package com.sourin.apexrush;

import android.content.res.AssetManager;
import android.opengl.GLES20;
import android.opengl.GLES30;
import android.opengl.GLSurfaceView;
import android.opengl.Matrix;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.util.ArrayList;
import java.util.HashMap;

import javax.microedition.khronos.egl.EGLConfig;
import javax.microedition.khronos.opengles.GL10;

/**
 * OpenGL ES 3.0 renderer: dynamic sun/moon with shadow map, procedural sky, PBR-lite materials,
 * water, instanced trees, lamp pools, HDR bloom, ACES tonemap, colour looks and FXAA.
 * Every optional stage can fail safely and switches itself off.
 */
public final class GameRenderer implements GLSurfaceView.Renderer {
    public static final String[] LOOK_NAMES = {"Classic", "Golden", "Vivid", "Cinema", "Blaze", "Fresh", "Clean", "Haze", "Neon"};
    public static final String[] QUALITY_NAMES = {"Auto", "Low", "Medium", "High", "Ultra"};
    public static final String[] TOD_NAMES = {"Auto cycle", "Morning", "Noon", "Sunset", "Night"};
    static final float[] TOD_HOUR = {0f, 8f, 12.5f, 17.7f, 23f};
    static final float[][] LOOKS = {
        {1.00f, 1.05f, 0.85f, 1.05f, 1.00f, 0.92f}, {1.05f, 1.10f, 1.00f, 1.08f, 1.00f, 0.90f},
        {1.12f, 1.16f, 1.30f, 1.05f, 0.99f, 1.04f}, {1.00f, 1.20f, 1.05f, 0.95f, 1.00f, 1.08f},
        {1.10f, 1.15f, 1.30f, 1.05f, 1.00f, 0.95f}, {1.10f, 1.15f, 1.25f, 1.02f, 1.00f, 1.00f},
        {1.05f, 1.05f, 0.95f, 1.00f, 1.02f, 1.04f}, {1.00f, 0.95f, 1.00f, 1.15f, 1.00f, 0.80f},
        {0.85f, 1.30f, 1.10f, 0.80f, 0.95f, 1.20f}};
    public static final float[][] PAINTS = {
        {0.85f, 0.05f, 0.05f}, {0.05f, 0.25f, 0.90f}, {0.95f, 0.75f, 0.05f}, {0.92f, 0.92f, 0.95f},
        {0.04f, 0.04f, 0.05f}, {1.00f, 0.40f, 0.00f}, {0.05f, 0.60f, 0.25f}, {0.50f, 0.10f, 0.80f}};

    // per quality tier (0 low .. 3 ultra)
    private static final int[] SHADOW_SIZE = {0, 1024, 2048, 4096};
    private static final float[] SCALE = {0.75f, 0.85f, 1.0f, 1.0f};
    private static final boolean[] BLOOM = {false, true, true, true};
    private static final boolean[] FXAA = {false, false, true, true};
    private static final float[] TREE_HI = {0f, 70f, 120f, 220f};
    private static final float[] DRAW = {380f, 460f, 520f, 720f};
    private static final boolean[] GLOW = {false, true, true, true};
    private static final float SHADOW_R = 95f;

    public volatile int look = 2, qualitySetting = 0, todMode = 0;
    public volatile boolean paused = false;
    public volatile float fps = 0f, hour = 9f;
    public volatile String info = "";

    private final AssetManager assets;
    private volatile WorldData pendingWorld;
    private volatile Sim sim;
    private WorldData world;
    private int appliedQuality = -1;
    private int tier = 2;
    private boolean hdrOk = true;
    private String gpu = "";

    private static final class Prog {
        int id;
        final HashMap<String, Integer> locs = new HashMap<>();
        int loc(String n) {
            Integer v = locs.get(n);
            if (v == null) { v = GLES30.glGetUniformLocation(id, n); locs.put(n, v); }
            return v;
        }
        void f1(String n, float a) { int l = loc(n); if (l >= 0) GLES30.glUniform1f(l, a); }
        void f2(String n, float a, float b) { int l = loc(n); if (l >= 0) GLES30.glUniform2f(l, a, b); }
        void f3(String n, float[] v) { int l = loc(n); if (l >= 0) GLES30.glUniform3f(l, v[0], v[1], v[2]); }
        void f3(String n, float a, float b, float c) { int l = loc(n); if (l >= 0) GLES30.glUniform3f(l, a, b, c); }
        void i1(String n, int a) { int l = loc(n); if (l >= 0) GLES30.glUniform1i(l, a); }
        void m4(String n, float[] m) { int l = loc(n); if (l >= 0) GLES30.glUniformMatrix4fv(l, 1, false, m, 0); }
    }
    private static final class GLChunk { int vbo, ibo, ni, type; float cx, cy, cz, r; }

    private Prog scene, sceneB, sceneI, shadowP, shadowI, skyP, glowP, brightP, blurP, compP, fxaaP;
    private final ArrayList<GLChunk> chunks = new ArrayList<>();
    private final HashMap<String, GLChunk> models = new HashMap<>();
    private float[] treeScale, treeRot;
    private int instVbo, glowVbo;
    private FloatBuffer instBuf, glowBuf;

    // targets
    private int width = 1, height = 1, sw = 1, sh = 1, bw = 1, bh = 1;
    private int hdrTex, hdrFbo, hdrDepth, ldrTex, ldrFbo, shTex, shFbo, dummyShadow;
    private final int[] lvTex = new int[3], lvFbo = new int[3], pingTex = new int[2], pingFbo = new int[2];
    private boolean targetsBuilt = false, targetsExist = false, shadowOn = false, bloomOn = false, fxaaOn = false;
    private int shadowSize = 0;

    private final SkyModel sky = new SkyModel();
    private final float[] proj = new float[16], view = new float[16], vp = new float[16], invVp = new float[16];
    private final float[] lview = new float[16], lproj = new float[16], lvp = new float[16], tmp = new float[16];
    private final float[] model = new float[16], ident = new float[16];
    private final float[][] planes = new float[6][4];
    private final float[] eye = new float[3], ld = new float[3], white = {1f, 1f, 1f};
    private long last = 0;
    private float fpsAcc = 0f, time = 0f;
    private int fpsN = 0;

    public GameRenderer(AssetManager am) {
        assets = am;
        Matrix.setIdentityM(ident, 0);
    }

    public void setGame(WorldData w, Sim s) { this.sim = s; this.pendingWorld = w; }

    // ------------------------------------------------------------------ setup
    private String readAsset(String name) throws Exception {
        InputStream in = assets.open("shaders/" + name);
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        byte[] b = new byte[4096];
        int n;
        while ((n = in.read(b)) > 0) bo.write(b, 0, n);
        in.close();
        return bo.toString("UTF-8");
    }

    private int compile(int type, String name, String defines) throws Exception {
        String src = "#version 300 es\nprecision highp float;\nprecision highp int;\nprecision highp sampler2DShadow;\n" + defines + readAsset(name);
        int s = GLES30.glCreateShader(type);
        GLES30.glShaderSource(s, src);
        GLES30.glCompileShader(s);
        int[] ok = new int[1];
        GLES30.glGetShaderiv(s, GLES30.GL_COMPILE_STATUS, ok, 0);
        if (ok[0] == 0) {
            String log = GLES30.glGetShaderInfoLog(s);
            GLES30.glDeleteShader(s);
            throw new RuntimeException(name + ": " + log);
        }
        return s;
    }

    private Prog program(String vs, String fs, String defines) throws Exception {
        Prog p = new Prog();
        p.id = GLES30.glCreateProgram();
        GLES30.glAttachShader(p.id, compile(GLES30.GL_VERTEX_SHADER, vs, defines));
        GLES30.glAttachShader(p.id, compile(GLES30.GL_FRAGMENT_SHADER, fs, defines));
        GLES30.glLinkProgram(p.id);
        int[] ok = new int[1];
        GLES30.glGetProgramiv(p.id, GLES30.GL_LINK_STATUS, ok, 0);
        if (ok[0] == 0) throw new RuntimeException("link " + vs + "/" + fs + ": " + GLES30.glGetProgramInfoLog(p.id));
        return p;
    }

    @Override public void onSurfaceCreated(GL10 gl, EGLConfig config) {
        gpu = GLES30.glGetString(GLES30.GL_RENDERER);
        if (gpu == null) gpu = "";
        try {
            scene = program("scene.vert", "scene.frag", "");
            sceneB = program("scene.vert", "scene.frag", "#define BUILDING 1\n");
            sceneI = program("scene.vert", "scene.frag", "#define INSTANCED 1\n");
            shadowP = program("shadow.vert", "shadow.frag", "");
            shadowI = program("shadow.vert", "shadow.frag", "#define INSTANCED 1\n");
            skyP = program("sky.vert", "sky.frag", "");
            glowP = program("glow.vert", "glow.frag", "");
            brightP = program("quad.vert", "bright.frag", "");
            blurP = program("quad.vert", "blur.frag", "");
            compP = program("quad.vert", "composite.frag", "");
            fxaaP = program("quad.vert", "fxaa.frag", "");
        } catch (Throwable t) {
            info = "Shader error: " + t.getMessage();
            scene = null;
        }
        int[] b = new int[2];
        GLES30.glGenBuffers(2, b, 0);
        instVbo = b[0]; glowVbo = b[1];
        instBuf = ByteBuffer.allocateDirect(4096 * 16).order(ByteOrder.nativeOrder()).asFloatBuffer();
        glowBuf = ByteBuffer.allocateDirect(2048 * 32).order(ByteOrder.nativeOrder()).asFloatBuffer();
        chunks.clear(); models.clear();
        targetsBuilt = false; targetsExist = false; appliedQuality = -1;
        if (world != null) pendingWorld = world;
        last = 0;
    }

    private int autoTier() {
        String g = gpu.toLowerCase();
        int n = 0;
        int i = g.indexOf("adreno");
        if (i >= 0) {
            StringBuilder sb = new StringBuilder();
            for (int k = i; k < g.length() && sb.length() < 4; k++) if (Character.isDigit(g.charAt(k))) sb.append(g.charAt(k));
            try { n = Integer.parseInt(sb.toString()); } catch (Exception ignored) { }
            return n >= 700 ? 3 : n >= 640 ? 2 : n >= 600 ? 1 : 0;
        }
        if (g.contains("immortalis") || g.contains("xclipse")) return 3;
        i = g.indexOf("-g");
        if (g.contains("mali") && i >= 0) {
            StringBuilder sb = new StringBuilder();
            for (int k = i + 2; k < g.length() && Character.isDigit(g.charAt(k)); k++) sb.append(g.charAt(k));
            try { n = Integer.parseInt(sb.toString()); } catch (Exception ignored) { }
            return n >= 715 ? 3 : n >= 77 ? 2 : 1;
        }
        return 2;
    }

    @Override public void onSurfaceChanged(GL10 gl, int w, int h) {
        width = Math.max(1, w); height = Math.max(1, h);
        targetsBuilt = false;
    }

    // ------------------------------------------------------------------ render targets
    private int makeTex(int w, int h, int internal, int fmt, int type, int filter) {
        int[] t = new int[1];
        GLES30.glGenTextures(1, t, 0);
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, t[0]);
        GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, internal, w, h, 0, fmt, type, null);
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, filter);
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, filter);
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE);
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE);
        return t[0];
    }

    private int makeFbo(int colorTex, int depthTex, int depthRb) {
        int[] f = new int[1];
        GLES30.glGenFramebuffers(1, f, 0);
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, f[0]);
        if (colorTex != 0) GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_TEXTURE_2D, colorTex, 0);
        if (depthTex != 0) GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, GLES30.GL_DEPTH_ATTACHMENT, GLES30.GL_TEXTURE_2D, depthTex, 0);
        if (depthRb != 0) GLES30.glFramebufferRenderbuffer(GLES30.GL_FRAMEBUFFER, GLES30.GL_DEPTH_ATTACHMENT, GLES30.GL_RENDERBUFFER, depthRb);
        if (colorTex == 0) {
            GLES30.glDrawBuffers(1, new int[]{GLES30.GL_NONE}, 0);
            GLES30.glReadBuffer(GLES30.GL_NONE);
        }
        return f[0];
    }

    private boolean fboOk() {
        return GLES30.glCheckFramebufferStatus(GLES30.GL_FRAMEBUFFER) == GLES30.GL_FRAMEBUFFER_COMPLETE;
    }

    private void freeTargets() {
        if (!targetsExist) return;
        int[] t = {hdrTex, ldrTex, shTex, dummyShadow, lvTex[0], lvTex[1], lvTex[2], pingTex[0], pingTex[1]};
        GLES30.glDeleteTextures(t.length, t, 0);
        int[] f = {hdrFbo, ldrFbo, shFbo, lvFbo[0], lvFbo[1], lvFbo[2], pingFbo[0], pingFbo[1]};
        GLES30.glDeleteFramebuffers(f.length, f, 0);
        GLES30.glDeleteRenderbuffers(1, new int[]{hdrDepth}, 0);
        targetsBuilt = false; targetsExist = false;
    }

    private void buildTargets() {
        freeTargets();
        int q = qualitySetting;
        tier = q == 0 ? autoTier() : q - 1;
        appliedQuality = q;
        sw = Math.max(2, (int) (width * SCALE[tier])); sh = Math.max(2, (int) (height * SCALE[tier]));
        bw = Math.max(2, sw / 8); bh = Math.max(2, sh / 8);
        // HDR scene target (RGBA16F, fall back to RGBA8)
        hdrOk = true;
        hdrTex = makeTex(sw, sh, GLES30.GL_RGBA16F, GLES30.GL_RGBA, GLES30.GL_HALF_FLOAT, GLES30.GL_LINEAR);
        int[] rb = new int[1];
        GLES30.glGenRenderbuffers(1, rb, 0);
        GLES30.glBindRenderbuffer(GLES30.GL_RENDERBUFFER, rb[0]);
        GLES30.glRenderbufferStorage(GLES30.GL_RENDERBUFFER, GLES30.GL_DEPTH_COMPONENT24, sw, sh);
        hdrDepth = rb[0];
        hdrFbo = makeFbo(hdrTex, 0, hdrDepth);
        if (!fboOk()) {
            hdrOk = false;
            GLES30.glDeleteTextures(1, new int[]{hdrTex}, 0);
            GLES30.glDeleteFramebuffers(1, new int[]{hdrFbo}, 0);
            hdrTex = makeTex(sw, sh, GLES30.GL_RGBA8, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, GLES30.GL_LINEAR);
            hdrFbo = makeFbo(hdrTex, 0, hdrDepth);
        }
        // bloom chain
        bloomOn = BLOOM[tier];
        int fmtI = hdrOk ? GLES30.GL_RGBA16F : GLES30.GL_RGBA8, fmtT = hdrOk ? GLES30.GL_HALF_FLOAT : GLES30.GL_UNSIGNED_BYTE;
        int[] lw = {Math.max(2, sw / 2), Math.max(2, sw / 4), bw}, lh = {Math.max(2, sh / 2), Math.max(2, sh / 4), bh};
        for (int i = 0; i < 3; i++) { lvTex[i] = makeTex(lw[i], lh[i], fmtI, GLES30.GL_RGBA, fmtT, GLES30.GL_LINEAR); lvFbo[i] = makeFbo(lvTex[i], 0, 0); }
        for (int i = 0; i < 2; i++) { pingTex[i] = makeTex(bw, bh, fmtI, GLES30.GL_RGBA, fmtT, GLES30.GL_LINEAR); pingFbo[i] = makeFbo(pingTex[i], 0, 0); }
        // LDR target for FXAA
        fxaaOn = FXAA[tier];
        ldrTex = makeTex(width, height, GLES30.GL_RGBA8, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, GLES30.GL_LINEAR);
        ldrFbo = makeFbo(ldrTex, 0, 0);
        if (!fboOk()) fxaaOn = false;
        // shadow map
        shadowSize = SHADOW_SIZE[tier];
        shadowOn = shadowSize > 0;
        shTex = 0; shFbo = 0;
        if (shadowOn) {
            shTex = makeTex(shadowSize, shadowSize, GLES30.GL_DEPTH_COMPONENT24, GLES30.GL_DEPTH_COMPONENT, GLES30.GL_UNSIGNED_INT, GLES30.GL_LINEAR);
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_COMPARE_MODE, GLES30.GL_COMPARE_REF_TO_TEXTURE);
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_COMPARE_FUNC, GLES30.GL_LEQUAL);
            shFbo = makeFbo(0, shTex, 0);
            if (!fboOk()) shadowOn = false;
        }
        // 1x1 shadow sampler stand-in (used when shadows are off)
        dummyShadow = makeTex(1, 1, GLES30.GL_DEPTH_COMPONENT24, GLES30.GL_DEPTH_COMPONENT, GLES30.GL_UNSIGNED_INT, GLES30.GL_NEAREST);
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_COMPARE_MODE, GLES30.GL_COMPARE_REF_TO_TEXTURE);
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_COMPARE_FUNC, GLES30.GL_LEQUAL);
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0);
        targetsBuilt = true; targetsExist = true;
        info = QUALITY_NAMES[tier + 1] + (qualitySetting == 0 ? " (auto)" : "") + "  " + gpu + (hdrOk ? "" : "  [8-bit HDR]");
    }

    // ------------------------------------------------------------------ world upload
    private GLChunk upload(ByteBuffer verts, ByteBuffer idx, int ni, int type, float[] bb) {
        GLChunk c = new GLChunk();
        int[] ids = new int[2];
        GLES30.glGenBuffers(2, ids, 0);
        c.vbo = ids[0]; c.ibo = ids[1]; c.ni = ni; c.type = type;
        verts.position(0); idx.position(0);
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, c.vbo);
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, verts.capacity(), verts, GLES30.GL_STATIC_DRAW);
        GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, c.ibo);
        GLES30.glBufferData(GLES30.GL_ELEMENT_ARRAY_BUFFER, idx.capacity(), idx, GLES30.GL_STATIC_DRAW);
        if (bb != null) {
            c.cx = (bb[0] + bb[3]) / 2; c.cy = (bb[1] + bb[4]) / 2; c.cz = (bb[2] + bb[5]) / 2;
            float dx = bb[3] - bb[0], dy = bb[4] - bb[1], dz = bb[5] - bb[2];
            c.r = 0.5f * (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
        }
        return c;
    }

    private void uploadWorld(WorldData w) {
        chunks.clear(); models.clear();
        for (WorldData.Chunk c : w.chunks) chunks.add(upload(c.verts, c.idx, c.ni, c.type, c.bb));
        for (WorldData.Model m : w.models.values()) models.put(m.name, upload(m.verts, m.idx, m.ni, 0, null));
        int nt = w.trees.length / 2;
        treeScale = new float[nt]; treeRot = new float[nt];
        for (int i = 0; i < nt; i++) {
            treeScale[i] = 0.85f + 0.45f * hash(w.trees[i * 2], w.trees[i * 2 + 1]);
            treeRot[i] = hash(w.trees[i * 2 + 1], w.trees[i * 2]) * 6.2831853f;
        }
        world = w;
    }

    private static float hash(float x, float z) {
        double v = Math.sin(x * 12.9898 + z * 78.233) * 43758.5453;
        return (float) (v - Math.floor(v));
    }

    // ------------------------------------------------------------------ helpers
    private void extractPlanes(float[] m) {
        for (int i = 0; i < 3; i++) {
            for (int s = 0; s < 2; s++) {
                float sg = s == 0 ? 1f : -1f;
                float[] p = planes[i * 2 + s];
                p[0] = m[3] + sg * m[i]; p[1] = m[7] + sg * m[4 + i]; p[2] = m[11] + sg * m[8 + i]; p[3] = m[15] + sg * m[12 + i];
                float len = (float) Math.sqrt(p[0] * p[0] + p[1] * p[1] + p[2] * p[2]);
                if (len > 0f) { p[0] /= len; p[1] /= len; p[2] /= len; p[3] /= len; }
            }
        }
    }

    private boolean inFrustum(float cx, float cy, float cz, float r) {
        for (int i = 0; i < 6; i++) {
            float[] p = planes[i];
            if (p[0] * cx + p[1] * cy + p[2] * cz + p[3] < -r) return false;
        }
        return true;
    }

    private void bindChunk(GLChunk c, boolean uv, boolean full) {
        int stride = uv ? 28 : 20;
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, c.vbo);
        GLES30.glEnableVertexAttribArray(0);
        GLES30.glVertexAttribPointer(0, 3, GLES30.GL_FLOAT, false, stride, 0);
        if (full) {
            GLES30.glEnableVertexAttribArray(1);
            GLES30.glVertexAttribPointer(1, 4, GLES30.GL_BYTE, true, stride, 12);
            GLES30.glEnableVertexAttribArray(2);
            GLES30.glVertexAttribPointer(2, 4, GLES30.GL_UNSIGNED_BYTE, true, stride, 16);
            if (uv) { GLES30.glEnableVertexAttribArray(3); GLES30.glVertexAttribPointer(3, 2, GLES30.GL_FLOAT, false, stride, 20); }
            else GLES30.glDisableVertexAttribArray(3);
        }
        GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, c.ibo);
    }

    private void drawChunk(GLChunk c, boolean uv, boolean full) {
        bindChunk(c, uv, full);
        GLES30.glDrawElements(GLES30.GL_TRIANGLES, c.ni, GLES30.GL_UNSIGNED_SHORT, 0);
    }

    private void modelMatrix(float x, float y, float z, float rot) {
        Matrix.setIdentityM(model, 0);
        Matrix.translateM(model, 0, x, y, z);
        Matrix.rotateM(model, 0, rot, 0f, 1f, 0f);
    }
    private void modelMatrixPR(float x, float y, float z, float yaw, float pitch, float roll) {
        Matrix.setIdentityM(model, 0);
        Matrix.translateM(model, 0, x, y, z);
        Matrix.rotateM(model, 0, yaw, 0f, 1f, 0f);
        Matrix.rotateM(model, 0, -pitch, 1f, 0f, 0f);
        Matrix.rotateM(model, 0, roll, 0f, 0f, 1f);
    }
    private GLChunk playerModel(Sim s) {
        if (s.onFoot) { GLChunk pm = models.get("player_" + (s.charPreset & 7)); return pm != null ? pm : models.get("person_" + (s.charPreset & 7)); }
        if (s.isMoto()) return models.get("moto_0");
        if (s.isPlane()) return models.get("plane_0");
        return models.get("car_" + s.carSpec);
    }

    private void drawInstanced(GLChunk g, int count, boolean full) {
        if (count <= 0) return;
        instBuf.position(0);
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, instVbo);
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, count * 16, instBuf, GLES30.GL_DYNAMIC_DRAW);
        bindChunk(g, false, full);
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, instVbo);
        GLES30.glEnableVertexAttribArray(4);
        GLES30.glVertexAttribPointer(4, 4, GLES30.GL_FLOAT, false, 16, 0);
        GLES30.glVertexAttribDivisor(4, 1);
        GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, g.ibo);
        GLES30.glDrawElementsInstanced(GLES30.GL_TRIANGLES, g.ni, GLES30.GL_UNSIGNED_SHORT, 0, count);
        GLES30.glVertexAttribDivisor(4, 0);
        GLES30.glDisableVertexAttribArray(4);
    }

    /** fills instBuf with the trees in [d0,d1) of the camera; returns the count */
    private int collectTrees(float cx, float cz, float d0, float d1, boolean frustum) {
        instBuf.clear();
        float[] t = world.trees;
        int n = 0;
        float a = d0 * d0, b = d1 * d1;
        for (int i = 0; i < t.length / 2 && n < 4000; i++) {
            float dx = t[i * 2] - cx, dz = t[i * 2 + 1] - cz;
            float d2 = dx * dx + dz * dz;
            if (d2 < a || d2 >= b) continue;
            if (frustum && !inFrustum(t[i * 2], 3f, t[i * 2 + 1], 7f)) continue;
            instBuf.put(t[i * 2]).put(t[i * 2 + 1]).put(treeScale[i]).put(treeRot[i]);
            n++;
        }
        return n;
    }

    private void common(Prog p, float[] paint, Sim s, boolean shadows) {
        GLES30.glUseProgram(p.id);
        p.m4("uVP", vp); p.m4("uLightVP", lvp); p.f1("uTime", time);
        p.f3("uCam", eye); p.f3("uLightDir", ld); p.f3("uLightCol", sky.lightCol);
        p.f3("uAmbSky", sky.ambSky); p.f3("uAmbGnd", sky.ambGnd); p.f3("uZenith", sky.zenith); p.f3("uHorizon", sky.horizon);
        p.f3("uPaint", paint); p.f1("uFogDen", sky.fogDensity); p.f1("uNight", sky.night); p.f1("uLit", sky.litWindows); p.f1("uWet", sky.wet);
        p.f1("uShadowOn", shadows ? 1f : 0f); p.f1("uShadowRadius", SHADOW_R);
        p.f2("uShadowTexel", 1f / Math.max(shadowSize, 1), 1f / Math.max(shadowSize, 1)); p.f3("uShadowCenter", s.x, 0f, s.z);
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0);
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, shadows ? shTex : dummyShadow);
        p.i1("uShadow", 0);
    }

    private void fullscreen() { GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, 3); }

    // ------------------------------------------------------------------ frame
    @Override public void onDrawFrame(GL10 gl10) {
        WorldData pw = pendingWorld;
        if (pw != null && scene != null) { pendingWorld = null; uploadWorld(pw); }
        if (scene == null) { GLES30.glClearColor(0.15f, 0.05f, 0.05f, 1f); GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT); return; }
        if (!targetsBuilt || appliedQuality != qualitySetting) {
            try { buildTargets(); } catch (Throwable t) { info = "Target error: " + t; qualitySetting = 1; targetsBuilt = false; return; }
        }
        Sim s = sim;
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0);
        if (s == null || world == null) { GLES30.glClearColor(0f, 0f, 0f, 1f); GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT); return; }

        long now = System.nanoTime();
        float dt = last == 0 ? 0.016f : Math.min(0.1f, (now - last) / 1e9f);
        last = now;
        fpsAcc += dt; fpsN++;
        if (fpsAcc > 0.5f) { fps = fpsN / fpsAcc; fpsAcc = 0f; fpsN = 0; }
        time += dt;
        if (!paused) s.update(dt);
        int tm = todMode;
        if (tm == 0) { if (!paused) { float h = hour + dt * 0.032f; hour = h >= 24f ? h - 24f : h; } }
        else hour = TOD_HOUR[tm];
        sky.compute(hour);
        ld[0] = sky.lightDir[0]; ld[1] = sky.lightDir[1]; ld[2] = sky.lightDir[2];

        // camera
        float hd = (float) Math.toRadians(s.heading);
        float fx = (float) Math.sin(hd), fz = (float) Math.cos(hd);
        float dist = s.onFoot ? 5.2f : (s.isPlane() ? 15.5f : (s.isMoto() ? 6.8f : 9.5f)) + Math.min(Math.abs(s.speed), 85f) * 0.012f;
        float camH = s.onFoot ? 2.4f : (s.isPlane() ? 5.2f : (s.isMoto() ? 2.6f : 3.6f));
        float shx = (float) (Math.random() - 0.5) * s.shake * 0.5f, shy = (float) (Math.random() - 0.5) * s.shake * 0.4f;
        float lookY = s.y + (s.onFoot ? 1.25f : (s.isPlane() ? 1.4f : 1.0f));
        if (s.menuMode) {
            float ang = time * 0.28f;
            float mDist = s.isPlane() ? 12.5f : (s.isMoto() ? 5.6f : 7.2f);
            eye[0] = s.x + (float) Math.sin(ang) * mDist;
            eye[1] = s.y + (s.isPlane() ? 3.8f : 2.5f);
            eye[2] = s.z + (float) Math.cos(ang) * mDist;
            Matrix.setLookAtM(view, 0, eye[0], eye[1], eye[2], s.x, lookY + 0.2f, s.z, 0f, 1f, 0f);
        } else {
            eye[0] = s.x - fx * dist + shx; eye[1] = s.y + camH + shy; eye[2] = s.z - fz * dist;
            Matrix.setLookAtM(view, 0, eye[0], eye[1], eye[2], s.x + fx * 8f, lookY, s.z + fz * 8f, 0f, 1f, 0f);
        }
        float fov = 76f + Math.min(Math.abs(s.speed), 110f) * 0.18f + (s.boosting ? 9f : 0f);
        Matrix.perspectiveM(proj, 0, fov, (float) width / height, 0.5f, 700f);
        Matrix.scaleM(proj, 0, -1f, 1f, 1f);
        Matrix.multiplyMM(vp, 0, proj, 0, view, 0);
        Matrix.invertM(invVp, 0, vp, 0);
        extractPlanes(vp);

        // shadow matrices (texel-snapped)
        boolean shadows = shadowOn && ld[1] > 0.02f;
        if (shadows) {
            float ux = 0f, uy = 1f, uz = 0f;
            if (Math.abs(ld[1]) > 0.95f) { uy = 0f; uz = 1f; }
            Matrix.setLookAtM(lview, 0, s.x + ld[0] * 250f, ld[1] * 250f, s.z + ld[2] * 250f, s.x, 0f, s.z, ux, uy, uz);
            float cx = lview[0] * s.x + lview[8] * s.z + lview[12], cy = lview[1] * s.x + lview[9] * s.z + lview[13];
            float texel = 2f * SHADOW_R / shadowSize;
            float snx = Math.round(cx / texel) * texel - cx, sny = Math.round(cy / texel) * texel - cy;
            Matrix.orthoM(lproj, 0, -SHADOW_R, SHADOW_R, -SHADOW_R, SHADOW_R, 1f, 520f);
            Matrix.translateM(lproj, 0, snx, sny, 0f);
            Matrix.multiplyMM(lvp, 0, lproj, 0, lview, 0);
        } else {
            Matrix.setIdentityM(lvp, 0);
        }
        float drawDist = DRAW[tier];

        // ---- shadow pass
        if (shadows) {
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, shFbo);
            GLES30.glViewport(0, 0, shadowSize, shadowSize);
            GLES30.glClear(GLES30.GL_DEPTH_BUFFER_BIT);
            GLES30.glEnable(GLES30.GL_DEPTH_TEST); GLES30.glDisable(GLES30.GL_BLEND);
            GLES30.glEnable(GLES30.GL_POLYGON_OFFSET_FILL); GLES30.glPolygonOffset(2f, 4f);
            GLES30.glUseProgram(shadowP.id); shadowP.m4("uLightVP", lvp); shadowP.m4("uModel", ident);
            for (GLChunk c : chunks) {
                float dx = c.cx - s.x, dz = c.cz - s.z;
                float lim = SHADOW_R * 1.5f + c.r;
                if (dx * dx + dz * dz < lim * lim) drawChunk(c, c.type == 1, false);
            }
            GLChunk pc = playerModel(s);
            if (pc != null) {
                float py = s.onFoot ? s.walkBob : s.y;
                modelMatrixPR(s.x, py, s.z, s.heading, s.pitch, s.roll);
                shadowP.m4("uModel", model); drawChunk(pc, false, false);
            }
            for (Sim.Traffic t : s.traffic) {
                float dx = t.x - s.x, dz = t.z - s.z;
                if (dx * dx + dz * dz > SHADOW_R * SHADOW_R * 1.4f) continue;
                GLChunk tc = models.get("traffic_" + t.spec);
                if (tc != null) { modelMatrix(t.x, 0f, t.z, t.rot); shadowP.m4("uModel", model); drawChunk(tc, false, false); }
            }
            if (TREE_HI[tier] > 0f) {
                GLES30.glUseProgram(shadowI.id); shadowI.m4("uLightVP", lvp); shadowI.f1("uTime", time);
                int n = collectTrees(s.x, s.z, 0f, SHADOW_R * 1.4f, false);
                GLChunk th = models.get("tree_hi");
                if (th != null) drawInstanced(th, n, false);
            }
            GLES30.glDisable(GLES30.GL_POLYGON_OFFSET_FILL);
        }

        // ---- scene pass (HDR)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, hdrFbo);
        GLES30.glViewport(0, 0, sw, sh);
        GLES30.glClearColor(0f, 0f, 0f, 1f);
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT | GLES30.GL_DEPTH_BUFFER_BIT);
        GLES30.glDisable(GLES30.GL_DEPTH_TEST); GLES30.glDepthMask(false);
        GLES30.glUseProgram(skyP.id);
        skyP.m4("uInvVP", invVp); skyP.f3("uCam", eye); skyP.f3("uSunDir", sky.sunDir); skyP.f3("uMoonDir", sky.moonDir);
        skyP.f3("uLightCol", sky.lightCol); skyP.f3("uZenith", sky.zenith); skyP.f3("uHorizon", sky.horizon); skyP.f3("uAmbSky", sky.ambSky);
        skyP.f1("uNight", sky.night); skyP.f1("uTime", time);
        GLES30.glDisableVertexAttribArray(0);
        fullscreen();
        GLES30.glEnable(GLES30.GL_DEPTH_TEST); GLES30.glDepthMask(true);

        common(scene, white, s, shadows); scene.m4("uModel", ident);
        for (GLChunk c : chunks) {
            if (c.type != 0) continue;
            float dx = c.cx - eye[0], dz = c.cz - eye[2];
            float lim = drawDist + c.r;
            if (dx * dx + dz * dz < lim * lim && inFrustum(c.cx, c.cy, c.cz, c.r)) drawChunk(c, false, true);
        }
        common(sceneB, white, s, shadows); sceneB.m4("uModel", ident);
        for (GLChunk c : chunks) {
            if (c.type != 1) continue;
            float dx = c.cx - eye[0], dz = c.cz - eye[2];
            float lim = drawDist + c.r;
            if (dx * dx + dz * dz < lim * lim && inFrustum(c.cx, c.cy, c.cz, c.r)) drawChunk(c, true, true);
        }
        // cars + people
        GLChunk pc = playerModel(s);
        if (pc != null) {
            common(scene, s.onFoot ? white : PAINTS[s.carColor & 7], s, shadows);
            float py = s.onFoot ? s.walkBob : s.y;
            modelMatrixPR(s.x, py, s.z, s.heading, s.pitch, s.roll); scene.m4("uModel", model); drawChunk(pc, false, true);
        }
        for (Sim.Traffic t : s.traffic) {
            float dx = t.x - eye[0], dz = t.z - eye[2];
            if (dx * dx + dz * dz > 420f * 420f || !inFrustum(t.x, 1f, t.z, 4f)) continue;
            GLChunk tc = models.get("traffic_" + t.spec);
            if (tc == null) continue;
            common(scene, PAINTS[t.color & 7], s, shadows);
            modelMatrix(t.x, 0f, t.z, t.rot); scene.m4("uModel", model); drawChunk(tc, false, true);
        }
        common(scene, white, s, shadows);
        for (Sim.Person p : s.people) {
            float dx = p.x - eye[0], dz = p.z - eye[2];
            if (dx * dx + dz * dz > 210f * 210f) continue;
            GLChunk pm = models.get("person_" + p.variant);
            if (pm == null) continue;
            modelMatrix(p.x, p.bob + 0.2f, p.z, p.rot); scene.m4("uModel", model); drawChunk(pm, false, true);
        }
        // trees (instanced): detailed near, simple far
        common(sceneI, white, s, shadows);
        GLChunk th = models.get("tree_hi"), tl = models.get("tree_lo");
        float hiD = TREE_HI[tier];
        if (hiD > 0f && th != null) drawInstanced(th, collectTrees(eye[0], eye[2], 0f, hiD, true), true);
        if (tl != null) drawInstanced(tl, collectTrees(eye[0], eye[2], hiD, Math.min(drawDist - 40f, 320f), true), true);

        // lamp pools + headlight pools (night only)
        if (GLOW[tier] && sky.night > 0.02f) drawGlow(s);
        GLES30.glDisable(GLES30.GL_DEPTH_TEST);

        // ---- bloom
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0);
        if (bloomOn) {
            GLES30.glUseProgram(brightP.id); brightP.i1("uTex", 0);
            int srcTex = hdrTex, srcW = sw, srcH = sh;
            int[] lw = {Math.max(2, sw / 2), Math.max(2, sw / 4), bw}, lh = {Math.max(2, sh / 2), Math.max(2, sh / 4), bh};
            for (int i = 0; i < 3; i++) {
                GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, lvFbo[i]); GLES30.glViewport(0, 0, lw[i], lh[i]);
                GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, srcTex);
                brightP.f2("uTexel", 1f / srcW, 1f / srcH);
                brightP.f1("uThresh", i == 0 ? sky.bloomThresh : 0f); brightP.f1("uExposure", i == 0 ? sky.exposure : 1f);
                fullscreen();
                srcTex = lvTex[i]; srcW = lw[i]; srcH = lh[i];
            }
            GLES30.glUseProgram(blurP.id); blurP.i1("uTex", 0);
            blurPass(lvTex[2], pingFbo[1], 1.6f / bw, 0f);
            blurPass(pingTex[1], pingFbo[0], 0f, 1.6f / bh);
            for (int it = 0; it < 2; it++) {
                blurPass(pingTex[0], pingFbo[1], 2.4f / bw, 0f);
                blurPass(pingTex[1], pingFbo[0], 0f, 2.4f / bh);
            }
        }

        // ---- composite (+ FXAA)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fxaaOn ? ldrFbo : 0);
        GLES30.glViewport(0, 0, width, height);
        GLES30.glUseProgram(compP.id);
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0); GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, hdrTex); compP.i1("uScene", 0);
        GLES30.glActiveTexture(GLES30.GL_TEXTURE1); GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, bloomOn ? pingTex[0] : hdrTex); compP.i1("uBloom", 1);
        float[] lk = LOOKS[Math.max(0, Math.min(8, look))];
        compP.f1("uBloomAmt", bloomOn ? sky.bloom : 0f); compP.f1("uExposure", sky.exposure);
        compP.f3("uLook", lk[0], lk[1], lk[2]); compP.f3("uTint", lk[3], lk[4], lk[5]); compP.f1("uVignette", 0.28f); compP.f1("uTime", time);
        fullscreen();
        if (fxaaOn) {
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0);
            GLES30.glUseProgram(fxaaP.id);
            GLES30.glActiveTexture(GLES30.GL_TEXTURE0); GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, ldrTex);
            fxaaP.i1("uTex", 0); fxaaP.f2("uTexel", 1f / width, 1f / height);
            fullscreen();
        }
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0);
    }

    private void blurPass(int srcTex, int dstFbo, float dx, float dy) {
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, dstFbo);
        GLES30.glViewport(0, 0, bw, bh);
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, srcTex);
        blurP.f2("uDir", dx, dy);
        fullscreen();
    }

    private void drawGlow(Sim s) {
        GLES30.glEnable(GLES30.GL_BLEND);
        GLES30.glBlendFunc(GLES30.GL_ONE, GLES30.GL_ONE);
        GLES30.glDepthMask(false);
        GLES30.glUseProgram(glowP.id);
        glowP.m4("uVP", vp);
        // lamps
        glowBuf.clear();
        float[] l = world.lamps;
        int n = 0;
        for (int i = 0; i < l.length / 2 && n < 1500; i++) {
            float dx = l[i * 2] - eye[0], dz = l[i * 2 + 1] - eye[2];
            if (dx * dx + dz * dz > 150f * 150f || !inFrustum(l[i * 2], 0f, l[i * 2 + 1], 10f)) continue;
            glowBuf.put(l[i * 2]).put(l[i * 2 + 1]).put(9f).put(1f).put(0f).put(1f).put(1f).put(0f);
            n++;
        }
        glowP.f3("uColor", 1.0f, 0.72f, 0.38f); glowP.f1("uStrength", 0.9f * sky.night);
        drawGlowBatch(n);
        // headlights: player + nearby traffic
        glowBuf.clear();
        n = 0;
        n += putHead(s.x, s.z, s.heading);
        for (Sim.Traffic t : s.traffic) {
            float dx = t.x - eye[0], dz = t.z - eye[2];
            if (dx * dx + dz * dz < 160f * 160f && n < 100) n += putHead(t.x, t.z, t.rot);
        }
        glowP.f3("uColor", 1.0f, 0.92f, 0.75f); glowP.f1("uStrength", 0.42f * sky.night);
        drawGlowBatch(n);
        GLES30.glDisable(GLES30.GL_BLEND);
        GLES30.glDepthMask(true);
    }

    private int putHead(float x, float z, float rotDeg) {
        double r = Math.toRadians(rotDeg);
        float sx = (float) Math.sin(r), cz = (float) Math.cos(r);
        glowBuf.put(x + sx * 12f).put(z + cz * 12f).put(7f).put(1f).put(sx).put(cz).put(1.8f).put(0f);
        return 1;
    }

    private void drawGlowBatch(int n) {
        if (n <= 0) return;
        glowBuf.position(0);
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, glowVbo);
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, n * 32, glowBuf, GLES30.GL_DYNAMIC_DRAW);
        GLES30.glEnableVertexAttribArray(0);
        GLES30.glVertexAttribPointer(0, 4, GLES30.GL_FLOAT, false, 32, 0);
        GLES30.glVertexAttribDivisor(0, 1);
        GLES30.glEnableVertexAttribArray(1);
        GLES30.glVertexAttribPointer(1, 4, GLES30.GL_FLOAT, false, 32, 16);
        GLES30.glVertexAttribDivisor(1, 1);
        GLES30.glDrawArraysInstanced(GLES30.GL_TRIANGLE_STRIP, 0, 4, n);
        GLES30.glVertexAttribDivisor(0, 0); GLES30.glVertexAttribDivisor(1, 0);
        GLES30.glDisableVertexAttribArray(1);
    }
}
