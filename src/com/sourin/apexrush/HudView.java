package com.sourin.apexrush;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.view.MotionEvent;
import android.view.View;

import java.util.ArrayList;

/** Touch controls, HUD, minimap, map and pause menu, drawn with Canvas on top of the GL view. */
public final class HudView extends View {
    public interface Host {
        void toggleRadio();
        String radioName();
        void setMenuMusic(boolean on);
        void editPlayerName();
        void quit();
        void setSound(boolean on);
        void onFrame();
    }

    private static final int ACCENT = 0xFFFF7A1A;
    private static final class Item { String label; Runnable act; final RectF r = new RectF(); }

    private final Host host;
    private final GameRenderer rend;
    private final SharedPreferences sp;
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG), stroke = new Paint(Paint.ANTI_ALIAS_FLAG), txt = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float density;

    private volatile Sim sim;
    private volatile WorldData world;
    private volatile Bitmap map;
    private volatile Bitmap settingsBg;
    public void setSettingsBg(Bitmap b) { settingsBg = b; }

    // settings
    private boolean showMini, mph, sound, showFps;
    private int scaleIdx;                       // 0.85 / 1.0 / 1.2
    private static final float[] SCALES = {0.85f, 1.0f, 1.2f};

    // touch state
    private int joyId = -1, gasId = -1, brkId = -1, drfId = -1, upId = -1, dnId = -1, runId = -1, nosId = -1, camId = -1;
    private float camLastX = 0f;
    private final java.util.HashMap<Integer, Integer> dpadPointers = new java.util.HashMap<>();
    private float dpadCx, dpadCy, dpadArm, dpadW, runX, runY, runR;
    private float joyCx, joyCy, joyX, joyY;

    // menu
    private int page = 5;                       // 0 none, 1 main, 2 travel, 3 settings, 4 map
    private boolean mapFromGame, settingsFromMain;
    private int racePage = 0;
    private final ArrayList<Item> items = new ArrayList<>();
    private String toast = "";
    private float toastT = 0f;
    private long lastDraw = 0;

    // top button circles (computed in onDraw)
    private final float[] bx = new float[7], by = new float[7];
    private float br;
    private float gasX, gasY, gasR, brkX, brkY, brkR, drfX, drfY, drfR, nosX, nosY, nosR, upX, upY, upR, dnX, dnY, dnR, joyR;
    private final Rect src = new Rect();
    private final RectF dst = new RectF();

    public HudView(Context c, SharedPreferences sp, Host host, GameRenderer rend) {
        super(c);
        this.sp = sp; this.host = host; this.rend = rend;
        density = c.getResources().getDisplayMetrics().density;
        showMini = sp.getBoolean("mini", true);
        mph = sp.getBoolean("mph", false);
        sound = sp.getBoolean("sound", true);
        showFps = sp.getBoolean("fps", false);
        scaleIdx = sp.getInt("scale", 1);
        txt.setTypeface(Typeface.DEFAULT_BOLD);
        stroke.setStyle(Paint.Style.STROKE);
    }

    public void setGame(WorldData w, Sim s) {
        buildItems(); world = w; sim = s; }
    public void setMap(Bitmap b) { map = b; }
    public boolean isMenuOpen() { return page != 0; }

    public void openMenuIfPlaying() { if (page == 0 && sim != null) openPage(1); }

    public boolean onBack() {
        if (sim == null) return false;
        if (page == 0) openPage(1);
        else if (page == 5) return false;
        else if (page == 6 || page == 7) openPage(5);
        else if (page == 3 && settingsFromMain) openPage(5);
        else if (page == 4 && mapFromGame) openPage(0);
        else if (page == 1) openPage(0);
        else openPage(1);
        return true;
    }

    private void openPage(int p) {
        page = p;
        boolean isMenu = (p == 5 || p == 6 || p == 7);
        rend.paused = (p != 0);
        if (sim != null) sim.menuMode = isMenu;
        host.setMenuMusic(isMenu);
        Sim s = sim;
        if (p != 0 && s != null) { s.inGas = 0; s.inBrake = 0; s.inSteer = 0; s.inHand = false; s.inUp = false; s.inDown = false; s.inRun = false; s.inBoost = false; s.inDpadX = 0f; s.inDpadY = 0f; }
        joyId = gasId = brkId = drfId = upId = dnId = runId = nosId = camId = -1;
        dpadPointers.clear();
        buildItems();
        invalidate();
    }

    private void say(String t) { toast = t; toastT = 1.8f; }

    private Item add(String label, Runnable act) {
        Item it = new Item(); it.label = label; it.act = act; items.add(it); return it;
    }

    private void buildItems() {
        items.clear();
        final Sim s = sim; final WorldData w = world;
        if (page == 5) {
            add("PLAY FREE ROAM", new Runnable() { public void run() { if (s != null) s.cancelRace(); openPage(0); } });
            add("100 MISSIONS", new Runnable() { public void run() { openPage(6); } });
            add("GARAGE & CHARACTER", new Runnable() { public void run() { openPage(7); } });
            add("SETTINGS", new Runnable() { public void run() { settingsFromMain = true; openPage(3); } });
            add("QUIT", new Runnable() { public void run() { host.quit(); } });
        } else if (page == 6) {
            int per = 6;
            int totalPages = (Sim.MISSION_COUNT + per - 1) / per;
            if (racePage < 0) racePage = 0;
            if (racePage >= totalPages) racePage = totalPages - 1;
            int start = racePage * per, end = Math.min(Sim.MISSION_COUNT, start + per);
            for (int ri = start; ri < end; ri++) {
                final int idx = ri;
                String mark = (s != null && s.missionDone[ri]) ? "✓ " : "";
                add(mark + Sim.RACE_NAMES[ri] + "  (" + Sim.RACE_TYPES[ri] + ")", new Runnable() {
                    public void run() { if (s != null) s.startRace(idx); openPage(0); }
                });
            }
            if (racePage > 0) add("◄ Prev (" + (start - per + 1) + "-" + start + ")", new Runnable() { public void run() { racePage--; buildItems(); } });
            if (end < Sim.MISSION_COUNT) add("Next (" + (end + 1) + "-" + Math.min(Sim.MISSION_COUNT, end + per) + ") ►", new Runnable() { public void run() { racePage++; buildItems(); } });
            add("Back", new Runnable() { public void run() { openPage(5); } });
        } else if (page == 7) {
            add("Vehicle: " + (s != null ? Sim.VEHICLE_NAMES[s.carSpec] : "GT Coupe"), new Runnable() { public void run() {
                if (s != null) { s.onFoot = false; s.carSpec = (s.carSpec + 1) % Sim.VEHICLE_COUNT; sp.edit().putInt("car", s.carSpec).apply(); } buildItems(); } });
            add("Paint Color: #" + ((s != null ? s.carColor : 0) + 1) + "/8", new Runnable() { public void run() {
                if (s != null) { s.carColor = (s.carColor + 1) % 8; sp.edit().putInt("col", s.carColor).apply(); } buildItems(); } });
            add("Character: Style " + ((s != null ? s.charPreset : 0) + 1) + "/8", new Runnable() { public void run() {
                if (s != null) { s.charPreset = (s.charPreset + 1) % 8; sp.edit().putInt("char", s.charPreset).apply(); } buildItems(); } });
            add("Name: " + (s != null ? s.playerName : "Driver"), new Runnable() { public void run() { host.editPlayerName(); } });
            add("Back", new Runnable() { public void run() { openPage(5); } });
        } else if (page == 1) {
            add("Resume", new Runnable() { public void run() { openPage(0); } });
            add("Races & Missions", new Runnable() { public void run() { openPage(6); } });
            if (s != null && s.raceIdx >= 0)
                add("Cancel Race", new Runnable() { public void run() { s.cancelRace(); openPage(0); } });
            add("Main Menu", new Runnable() { public void run() { openPage(5); } });
            add("City map", new Runnable() { public void run() { mapFromGame = false; openPage(4); } });
            add("Travel to a city", new Runnable() { public void run() { openPage(2); } });
            add("Settings", new Runnable() { public void run() { settingsFromMain = false; openPage(3); } });
            add((s != null && s.onFoot) ? "Enter vehicle" : "Exit vehicle (Walk)", new Runnable() { public void run() { if (s != null) { s.toggleFoot(); say(s.onFoot ? "On foot: " + s.playerName : Sim.VEHICLE_NAMES[s.carSpec]); } openPage(0); } });
            add("Name: " + (s != null ? s.playerName : "Driver"), new Runnable() { public void run() { host.editPlayerName(); } });
            add("Character: Style " + ((s != null ? s.charPreset : 0) + 1) + "/8", new Runnable() { public void run() {
                if (s != null) { s.charPreset = (s.charPreset + 1) % 8; sp.edit().putInt("char", s.charPreset).apply(); } buildItems(); } });
            add("Respawn", new Runnable() { public void run() { if (s != null) s.respawn(); openPage(0); } });
            add("Quit game", new Runnable() { public void run() { host.quit(); } });
        } else if (page == 2 && w != null) {
            for (final WorldData.City c : w.cities)
                add(c.name, new Runnable() { public void run() { if (s != null) s.teleport(c.cx + 4f, c.cz - 30f); openPage(0); } });
            add("Back", new Runnable() { public void run() { openPage(1); } });
        } else if (page == 3) {
            add("Look: " + GameRenderer.LOOK_NAMES[rend.look], new Runnable() { public void run() {
                rend.look = (rend.look + 1) % 9; sp.edit().putInt("look", rend.look).apply(); buildItems(); } });
            add("Time of day: " + GameRenderer.TOD_NAMES[rend.todMode], new Runnable() { public void run() {
                rend.todMode = (rend.todMode + 1) % 5; sp.edit().putInt("tod", rend.todMode).apply(); buildItems(); } });
            add("Graphics: " + GameRenderer.QUALITY_NAMES[rend.qualitySetting], new Runnable() { public void run() {
                rend.qualitySetting = (rend.qualitySetting + 1) % 5; sp.edit().putInt("quality", rend.qualitySetting).apply(); buildItems(); } });
            add("FPS counter: " + (showFps ? "on" : "off"), new Runnable() { public void run() {
                showFps = !showFps; sp.edit().putBoolean("fps", showFps).apply(); buildItems(); } });
            add("Minimap: " + (showMini ? "on" : "off"), new Runnable() { public void run() {
                showMini = !showMini; sp.edit().putBoolean("mini", showMini).apply(); buildItems(); } });
            add("Speed unit: " + (mph ? "mph" : "km/h"), new Runnable() { public void run() {
                mph = !mph; sp.edit().putBoolean("mph", mph).apply(); buildItems(); } });
            add("Sound: " + (sound ? "on" : "off"), new Runnable() { public void run() {
                sound = !sound; sp.edit().putBoolean("sound", sound).apply(); host.setSound(sound); buildItems(); } });
            add("Control size: " + new String[]{"small", "normal", "large"}[scaleIdx], new Runnable() { public void run() {
                scaleIdx = (scaleIdx + 1) % 3; sp.edit().putInt("scale", scaleIdx).apply(); buildItems(); } });
            add("Back", new Runnable() { public void run() { openPage(settingsFromMain ? 5 : 1); } });
        }
    }

    // ------------------------------------------------------------------ touch
    @Override public boolean onTouchEvent(MotionEvent e) {
        final Sim s = sim;
        if (s == null) return true;
        int a = e.getActionMasked();
        if (page != 0) {
            if (a == MotionEvent.ACTION_UP) tapMenu(e.getX(), e.getY());
            return true;
        }
        int idx = e.getActionIndex();
        switch (a) {
            case MotionEvent.ACTION_DOWN:
            case MotionEvent.ACTION_POINTER_DOWN:
                down(e.getPointerId(idx), e.getX(idx), e.getY(idx));
                break;
            case MotionEvent.ACTION_MOVE:
                for (int i = 0; i < e.getPointerCount(); i++) move(e.getPointerId(i), e.getX(i), e.getY(i));
                break;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_POINTER_UP:
                up(e.getPointerId(idx));
                break;
            case MotionEvent.ACTION_CANCEL:
                joyId = gasId = brkId = drfId = upId = dnId = runId = nosId = camId = -1;
        dpadPointers.clear();
                break;
        }
        if (s.onFoot) {
            s.inGas = 0f; s.inBrake = 0f; s.inHand = false; s.inUp = false; s.inDown = false; s.inBoost = false; s.inSteer = 0f;
            float dpx = 0f, dpy = 0f;
            for (int dir : dpadPointers.values()) {
                if ((dir & 1) != 0) dpy += 1f;
                if ((dir & 2) != 0) dpy -= 1f;
                if ((dir & 4) != 0) dpx -= 1f;
                if ((dir & 8) != 0) dpx += 1f;
            }
            s.inDpadX = Math.max(-1f, Math.min(1f, dpx));
            s.inDpadY = Math.max(-1f, Math.min(1f, dpy));
            s.inRun = runId >= 0;
        } else {
            s.inDpadX = 0f; s.inDpadY = 0f; s.inRun = false;
            s.inGas = gasId >= 0 ? 1f : 0f;
            s.inBrake = brkId >= 0 ? 1f : 0f;
            s.inHand = drfId >= 0;
            s.inUp = upId >= 0;
            s.inDown = dnId >= 0;
            s.inBoost = nosId >= 0;
            float dx = joyId >= 0 ? (joyX - joyCx) / joyR : 0f;
            if (Math.abs(dx) < 0.12f) dx = 0f;
            s.inSteer = Math.max(-1f, Math.min(1f, dx));
        }
        return true;
    }

    private boolean in(float x, float y, float cx, float cy, float r) {
        float dx = x - cx, dy = y - cy;
        return dx * dx + dy * dy <= r * r;
    }

    private void down(int id, float x, float y) {
        final Sim s = sim;
        for (int i = 0; i < 7; i++) {
            if (in(x, y, bx[i], by[i], br * 1.2f)) { topButton(i); return; }
        }
        if (s.onFoot) {
            if (runId < 0 && in(x, y, runX, runY, runR * 1.2f)) { runId = id; return; }
            int dir = dpadDir(x, y);
            if (dir != 0) { dpadPointers.put(id, dir); return; }
            if (camId < 0) { camId = id; camLastX = x; }
            return;
        }
        if (gasId < 0 && in(x, y, gasX, gasY, gasR * 1.15f)) { gasId = id; return; }
        if (brkId < 0 && in(x, y, brkX, brkY, brkR * 1.2f)) { brkId = id; return; }
        if (drfId < 0 && in(x, y, drfX, drfY, drfR * 1.2f)) { drfId = id; return; }
        if (nosId < 0 && in(x, y, nosX, nosY, nosR * 1.2f)) { nosId = id; return; }
        if (s.isPlane() && upId < 0 && in(x, y, upX, upY, upR * 1.2f)) { upId = id; return; }
        if (s.isPlane() && dnId < 0 && in(x, y, dnX, dnY, dnR * 1.2f)) { dnId = id; return; }
        if (joyId < 0 && x < getWidth() * 0.5f && y > getHeight() * 0.2f) {
            joyId = id;
            joyCx = Math.max(joyR, Math.min(getWidth() * 0.5f - joyR, x));
            joyCy = Math.max(getHeight() * 0.25f + joyR, Math.min(getHeight() - joyR * 0.6f, y));
            joyX = x; joyY = y;
        }
    }

    private int dpadDir(float x, float y) {
        float dx = x - dpadCx, dy = y - dpadCy;
        float lim = dpadArm * 1.28f;
        if (Math.abs(dx) > lim || Math.abs(dy) > lim) return 0;
        if (dx * dx + dy * dy < (dpadW * 0.34f) * (dpadW * 0.34f)) return 0;
        // Strict dominant-axis 4-way snap (no accidental left/right turns when pressing UP/DOWN)
        if (Math.abs(dy) >= Math.abs(dx) * 1.15f) return dy < 0f ? 1 : 2;
        if (Math.abs(dx) >= Math.abs(dy) * 1.15f) return dx < 0f ? 4 : 8;
        return 0;
    }

    private void move(int id, float x, float y) {
        if (dpadPointers.containsKey(id)) {
            int dir = dpadDir(x, y);
            if (dir != 0) dpadPointers.put(id, dir);
            else dpadPointers.remove(id);
            return;
        }
        if (id == camId) {
            Sim s = sim;
            if (s != null && s.onFoot) s.heading += (x - camLastX) * 0.28f;
            camLastX = x;
            return;
        }
        if (id == joyId) {
            float dx = x - joyCx, dy = y - joyCy;
            float d = (float) Math.sqrt(dx * dx + dy * dy);
            if (d > joyR) { dx = dx / d * joyR; dy = dy / d * joyR; }
            joyX = joyCx + dx; joyY = joyCy + dy;
        }
    }

    private void up(int id) {
        if (id == joyId) joyId = -1;
        if (id == gasId) gasId = -1;
        if (id == brkId) brkId = -1;
        if (id == drfId) drfId = -1;
        if (id == upId) upId = -1;
        if (id == dnId) dnId = -1;
        if (id == runId) runId = -1;
        if (id == nosId) nosId = -1;
        if (id == camId) camId = -1;
        dpadPointers.remove(id);
    }

    private void topButton(int i) {
        final Sim s = sim;
        switch (i) {
            case 0: openPage(1); break;
            case 1: mapFromGame = true; openPage(4); break;
            case 2: rend.look = (rend.look + 1) % 9; sp.edit().putInt("look", rend.look).apply(); say("Look: " + GameRenderer.LOOK_NAMES[rend.look]); break;
            case 3: s.onFoot = false; s.carSpec = (s.carSpec + 1) % Sim.VEHICLE_COUNT; sp.edit().putInt("car", s.carSpec).apply(); say(Sim.VEHICLE_NAMES[s.carSpec]); break;
            case 4: s.carColor = (s.carColor + 1) % 8; sp.edit().putInt("col", s.carColor).apply(); break;
            case 5: host.toggleRadio(); say("Radio: " + host.radioName()); break;
            case 6: rend.todMode = (rend.todMode + 1) % 5; sp.edit().putInt("tod", rend.todMode).apply(); say("Time: " + GameRenderer.TOD_NAMES[rend.todMode]); break;
        }
    }

    private void tapMenu(float x, float y) {
        if (page == 4) { if (mapFromGame) openPage(0); else openPage(1); return; }
        for (Item it : new ArrayList<Item>(items)) {
            if (it.r.contains(x, y)) { it.act.run(); return; }
        }
    }

    // ------------------------------------------------------------------ drawing
    private void text(Canvas c, String t, float x, float y, float size, Paint.Align al, int col) {
        txt.setTextSize(size); txt.setTextAlign(al);
        txt.setStyle(Paint.Style.STROKE); txt.setStrokeWidth(size * 0.16f); txt.setColor(0xCC000000);
        c.drawText(t, x, y, txt);
        txt.setStyle(Paint.Style.FILL); txt.setColor(col);
        c.drawText(t, x, y, txt);
    }

    private void drawHorizonDial(Canvas c, Sim s, float cx, float cy, float r, int spd, String unit, float d) {
        RectF arc = new RectF(cx - r, cy - r, cx + r, cy + r);
        fill.setStyle(Paint.Style.FILL); fill.setColor(0x990C1018);
        c.drawCircle(cx, cy, r * 1.05f, fill);
        stroke.setStyle(Paint.Style.STROKE); stroke.setStrokeWidth(7 * d); stroke.setStrokeCap(Paint.Cap.ROUND);
        stroke.setColor(0x44FFFFFF);
        c.drawArc(arc, 135f, 270f, false, stroke);
        float rpm = Math.max(0f, Math.min(1f, s.rpm));
        stroke.setColor(rpm > 0.85f ? 0xFFFF2E93 : (rpm > 0.65f ? 0xFFFFB703 : 0xFF00F5D4));
        c.drawArc(arc, 135f, 270f * rpm, false, stroke);
        stroke.setStrokeCap(Paint.Cap.BUTT);
        // speed
        text(c, String.valueOf(spd), cx, cy + 8 * d, 27 * d, Paint.Align.CENTER, Color.WHITE);
        text(c, unit, cx, cy + 23 * d, 9 * d, Paint.Align.CENTER, 0xFF00F5D4);
        // gear badge
        String gStr = s.gear < 0 ? "R" : (s.gear == 0 ? "N" : String.valueOf(s.gear));
        fill.setStyle(Paint.Style.FILL); fill.setColor(s.boosting ? 0xFFFF2E93 : 0xFF00F5D4);
        c.drawCircle(cx, cy - r * 0.56f, 11 * d, fill);
        text(c, gStr, cx, cy - r * 0.56f + 5 * d, 12 * d, Paint.Align.CENTER, 0xFF0A0D14);
        // nitro boost bar under dial
        float bw = r * 1.65f, bh = 7 * d, bx0 = cx - bw / 2f, by0 = cy + r * 0.88f;
        fill.setColor(0x66000000);
        c.drawRoundRect(new RectF(bx0, by0, bx0 + bw, by0 + bh), 4 * d, 4 * d, fill);
        fill.setColor(s.boosting ? 0xFFFF2E93 : 0xFF00F5D4);
        c.drawRoundRect(new RectF(bx0, by0, bx0 + bw * s.boost, by0 + bh), 4 * d, 4 * d, fill);
    }

    private void drawDpadBtn(Canvas c, float cx, float cy, float bw, float bh, String label, boolean on, float ts) {
        float hw = bw * 0.5f, hh = bh * 0.5f;
        RectF r = new RectF(cx - hw, cy - hh, cx + hw, cy + hh);
        fill.setStyle(Paint.Style.FILL);
        fill.setColor(on ? 0xCCFF7A1A : 0x66202830);
        c.drawRoundRect(r, 10 * density, 10 * density, fill);
        stroke.setStyle(Paint.Style.STROKE); stroke.setStrokeWidth(2 * density);
        stroke.setColor(on ? Color.WHITE : 0x88FFFFFF);
        c.drawRoundRect(r, 10 * density, 10 * density, stroke);
        text(c, label, cx, cy + ts * 0.35f, ts, Paint.Align.CENTER, Color.WHITE);
    }

    private void circleBtn(Canvas c, float x, float y, float r, String label, boolean on, int col, float ts) {
        fill.setStyle(Paint.Style.FILL);
        fill.setColor(on ? (col & 0x00FFFFFF) | 0xCC000000 : (col & 0x00FFFFFF) | 0x66000000);
        c.drawCircle(x, y, r, fill);
        stroke.setColor(0xCCFFFFFF); stroke.setStrokeWidth(2f * density);
        c.drawCircle(x, y, r, stroke);
        text(c, label, x, y + ts * 0.35f, ts, Paint.Align.CENTER, Color.WHITE);
    }

    @Override protected void onDraw(Canvas c) {
        int w = getWidth(), h = getHeight();
        long now = System.nanoTime();
        float dt = lastDraw == 0 ? 0.016f : (now - lastDraw) / 1e9f;
        lastDraw = now;
        host.onFrame();
        Sim s = sim;
        float d = density * SCALES[scaleIdx];
        if (s == null) {
            text(c, "Loading city...", w / 2f, h / 2f, 26 * density, Paint.Align.CENTER, Color.WHITE);
            postInvalidateOnAnimation();
            return;
        }
        // layout
        // Clean non-overlapping 2-row right-side control grid
        gasR = 50 * d; gasX = w - 66 * d; gasY = h - 66 * d;
        brkR = 38 * d; brkX = gasX - 108 * d; brkY = h - 54 * d;
        nosR = 32 * d; nosX = brkX - 88 * d; nosY = h - 54 * d;
        drfR = 32 * d; drfX = gasX; drfY = gasY - 98 * d;
        upR  = 30 * d; upX  = gasX - 88 * d; upY  = gasY - 98 * d;
        dnR  = 30 * d; dnX  = gasX - 166 * d; dnY = gasY - 98 * d;
        joyR = 58 * d;
        dpadArm = 74 * d; dpadW = 46 * d; dpadCx = 26 * d + dpadArm; dpadCy = h - 26 * d - dpadArm;
        runR = 54 * d; runX = w - 84 * d; runY = h - 84 * d;
        br = 21 * d;
        for (int i = 0; i < 7; i++) { bx[i] = w / 2f + (i - 3f) * 52 * d; by[i] = 30 * d; }

        if (page == 5 || page == 6 || page == 7) {
            text(c, "HORIZON  ×  VICE", w / 2f, 30 * d, 13 * d, Paint.Align.CENTER, 0xFFFF2E93);
        } else if (page != 4) {
            // top buttons
            String[] tl = {"II", "MAP", "LOOK", "VEH", "COL", "FM", "TIME"};
            for (int i = 0; i < 7; i++) circleBtn(c, bx[i], by[i], br, tl[i], false, 0xFF202830, 10 * d);
            // look + radio label
            text(c, "Look: " + GameRenderer.LOOK_NAMES[rend.look], 14 * d, 24 * d, 12 * d, Paint.Align.LEFT, 0xFFFFD2A8);
            text(c, s.playerName + " • " + (s.onFoot ? "On Foot" : Sim.VEHICLE_NAMES[s.carSpec]) + "  |  " + String.format("%,d CR", s.credits), 14 * d, 60 * d, 11 * d, Paint.Align.LEFT, 0xFF00F5D4);
            if (showFps) text(c, String.format("%d fps  %s", (int) rend.fps, rend.info), 14 * d, 76 * d, 10 * d, Paint.Align.LEFT, 0xFFB6FFB0);
            String rn = host.radioName();
            if (!rn.isEmpty()) text(c, "Radio: " + rn, 14 * d, 42 * d, 12 * d, Paint.Align.LEFT, 0xFFFFD2A8);
            // FH6-style speed + gear + RPM arc + nitro bar
            float kmh = s.speedKmh() * (mph ? 0.621f : 1f);
            float sy = (showMini ? 8 + 124 + 46 : 56) * d;
            if (!s.onFoot) {
                float dcx = w * 0.50f, dcy = h - 54 * d, dr = 42 * d;
                drawHorizonDial(c, s, dcx, dcy, dr, (int) kmh, mph ? "MPH" : "KM/H", d);
                if (s.isPlane()) text(c, String.format("ALT %dm", Math.max(0, (int) s.y)), dcx, dcy - dr - 10 * d, 12 * d, Paint.Align.CENTER, 0xFF8BE9FD);
            } else {
                text(c, String.valueOf((int) kmh), w - 14 * d, sy - 6 * d, 28 * d, Paint.Align.RIGHT, Color.WHITE);
                text(c, mph ? "MPH" : "KM/H", w - 14 * d, sy + 10 * d, 11 * d, Paint.Align.RIGHT, 0xFF00F5D4);
            }
            // FH6 Skill Chain & Festival banner
            if (s.skillPts > 0) {
                String sk = String.format("%s  %,d  ×%d", s.skillLabel, s.skillPts, s.skillMult);
                float pw = Math.max(190 * d, sk.length() * 11 * d);
                RectF sr = new RectF(w / 2f - pw / 2f, 64 * d, w / 2f + pw / 2f, 94 * d);
                fill.setStyle(Paint.Style.FILL); fill.setColor(0xCC0D1020);
                c.drawRoundRect(sr, 12 * d, 12 * d, fill);
                stroke.setStyle(Paint.Style.STROKE); stroke.setStrokeWidth(2 * d);
                stroke.setColor(s.skillMult >= 4 ? 0xFFFF2E93 : 0xFF00F5D4);
                c.drawRoundRect(sr, 12 * d, 12 * d, stroke);
                text(c, sk, w / 2f, 84 * d, 15 * d, Paint.Align.CENTER, 0xFFFFFFFF);
            }
            if (s.raceIdx >= 0) {
                float dist = s.raceDist();
                String rTxt = String.format("CP %d/%d  •  %dm  •  %.1fs", s.raceCp, s.raceTotal(), (int) dist, s.raceTime);
                float rw = Math.max(210 * d, rTxt.length() * 9.5f * d);
                RectF rr = new RectF(w / 2f - rw / 2f, 64 * d, w / 2f + rw / 2f, 92 * d);
                fill.setStyle(Paint.Style.FILL); fill.setColor(0xDD0A0D18);
                c.drawRoundRect(rr, 12 * d, 12 * d, fill);
                stroke.setStyle(Paint.Style.STROKE); stroke.setStrokeWidth(2 * d);
                stroke.setColor(0xFFFF2E93);
                c.drawRoundRect(rr, 12 * d, 12 * d, stroke);
                text(c, rTxt, w / 2f, 83 * d, 13 * d, Paint.Align.CENTER, 0xFFFFFFFF);
                // Directional compass arrow below pill
                float ang = s.raceAngleDeg();
                c.save();
                c.translate(w / 2f, 110 * d);
                c.rotate(ang);
                text(c, "▲", 0f, 6 * d, 18 * d, Paint.Align.CENTER, 0xFF00F5D4);
                c.restore();
            }
            if (s.festivalT > 0f && !s.festivalBanner.isEmpty()) {
                int al = (int) (255 * Math.min(1f, s.festivalT * 1.6f));
                text(c, s.festivalBanner, w / 2f, 116 * d, 17 * d, Paint.Align.CENTER, (al << 24) | 0x00FF2E93);
            }
            if (showMini) drawMini(c, s, w - 114 * d, 8 * d, 104 * d);
            // GTA VI Health & Armor bars + Wanted Stars cleanly tucked under minimap
            float bx0 = w - 114 * d, bw0 = 104 * d, by0 = (showMini ? 117 : 14) * d;
            fill.setStyle(Paint.Style.FILL); fill.setColor(0x88000000);
            c.drawRoundRect(new RectF(bx0, by0, bx0 + bw0, by0 + 5 * d), 3 * d, 3 * d, fill);
            fill.setColor(0xFF00F5D4);
            c.drawRoundRect(new RectF(bx0, by0, bx0 + bw0 * s.health, by0 + 5 * d), 3 * d, 3 * d, fill);
            fill.setColor(0x88000000);
            c.drawRoundRect(new RectF(bx0, by0 + 7 * d, bx0 + bw0, by0 + 12 * d), 3 * d, 3 * d, fill);
            fill.setColor(0xFF38BDF8);
            c.drawRoundRect(new RectF(bx0, by0 + 7 * d, bx0 + bw0 * s.armor, by0 + 12 * d), 3 * d, 3 * d, fill);
            if (s.wanted > 0) {
                StringBuilder st = new StringBuilder();
                for (int k = 0; k < 5; k++) st.append(k < s.wanted ? "★" : "☆");
                boolean blink = ((System.currentTimeMillis() / 320L) & 1L) == 0L;
                text(c, st.toString(), w - 12 * d, by0 + 30 * d, 16 * d, Paint.Align.RIGHT, blink ? 0xFFFF2E93 : 0xFFFFB703);
            }
            // zone banner
            if (s.zoneT > 0f && !s.zone.isEmpty()) {
                int al = (int) (255 * Math.min(1f, s.zoneT * 1.5f));
                text(c, s.zone, w / 2f, 92 * d, 28 * d, Paint.Align.CENTER, (al << 24) | 0x00FFFFFF);
            }
            if (toastT > 0f) {
                toastT -= dt;
                text(c, toast, w / 2f, 124 * d, 16 * d, Paint.Align.CENTER, 0xFFFFC890);
            }
            if (s.onFoot) {
                int mask = 0;
                for (int dir : dpadPointers.values()) mask |= dir;
                drawDpadBtn(c, dpadCx, dpadCy - dpadArm * 0.62f, dpadW, dpadW, "▲", (mask & 1) != 0, 18 * d);
                drawDpadBtn(c, dpadCx, dpadCy + dpadArm * 0.62f, dpadW, dpadW, "▼", (mask & 2) != 0, 18 * d);
                drawDpadBtn(c, dpadCx - dpadArm * 0.62f, dpadCy, dpadW, dpadW, "◄", (mask & 4) != 0, 18 * d);
                drawDpadBtn(c, dpadCx + dpadArm * 0.62f, dpadCy, dpadW, dpadW, "►", (mask & 8) != 0, 18 * d);
                fill.setStyle(Paint.Style.FILL); fill.setColor(0x44202830);
                c.drawCircle(dpadCx, dpadCy, dpadW * 0.28f, fill);
                circleBtn(c, runX, runY, runR, "RUN", runId >= 0, 0xFF22C55E, 18 * d);
            } else {
                // joystick
                float jx, jy, kx, ky;
                if (joyId >= 0) { jx = joyCx; jy = joyCy; kx = joyX; ky = joyY; }
                else { jx = 28 * d + joyR; jy = h - 28 * d - joyR; kx = jx; ky = jy; }
                fill.setStyle(Paint.Style.FILL); fill.setColor(joyId >= 0 ? 0x44FFFFFF : 0x22FFFFFF);
                c.drawCircle(jx, jy, joyR, fill);
                stroke.setColor(0x88FFFFFF); stroke.setStrokeWidth(2 * density); c.drawCircle(jx, jy, joyR, stroke);
                fill.setColor(joyId >= 0 ? 0xDDFF7A1A : 0x88FF7A1A);
                c.drawCircle(kx, ky, joyR * 0.42f, fill);
                if (joyId < 0) text(c, "STEER", jx, jy + joyR + 16 * d, 11 * d, Paint.Align.CENTER, 0xAAFFFFFF);
                // pedals (driving / bike / plane controls kept unchanged)
                circleBtn(c, gasX, gasY, gasR, "GAS", gasId >= 0, 0xFFFF7A1A, 18 * d);
                circleBtn(c, brkX, brkY, brkR, "BRAKE", brkId >= 0, 0xFFE02828, 13 * d);
                circleBtn(c, drfX, drfY, drfR, s.isPlane() ? "AIRBRK" : "DRIFT", drfId >= 0, 0xFF2A8CFF, 11 * d);
                circleBtn(c, nosX, nosY, nosR, "NOS", nosId >= 0, 0xFFFF2E93, 12 * d);
                if (s.isPlane()) {
                    circleBtn(c, upX, upY, upR, "CLIMB", upId >= 0, 0xFF22C55E, 10 * d);
                    circleBtn(c, dnX, dnY, dnR, "DIVE", dnId >= 0, 0xFFF59E0B, 10 * d);
                }
            }
        } else {
            drawFullMap(c, s, w, h, d);
        }

        String inf = rend.info;
        if (inf != null && (inf.startsWith("Shader") || inf.startsWith("Target")))
            text(c, inf.length() > 140 ? inf.substring(0, 140) : inf, w / 2f, h / 2f, 12 * d, Paint.Align.CENTER, 0xFFFF6060);
        if (page != 0 && page != 4) drawMenu(c, w, h, d);
        postInvalidateOnAnimation();
    }

    private void drawMini(Canvas c, Sim s, float x, float y, float size) {
        Bitmap m = map; WorldData wd = world;
        fill.setStyle(Paint.Style.FILL); fill.setColor(0xFF000000);
        c.drawRect(x - 2, y - 2, x + size + 2, y + size + 2, fill);
        if (m == null || wd == null) return;
        float R = wd.bound + 20f;
        float sc = m.getWidth() / (2f * R);
        float half = 150f * sc;
        float cx = (s.x + R) * sc, cy = (R - s.z) * sc;
        cx = Math.max(half, Math.min(m.getWidth() - half, cx));
        cy = Math.max(half, Math.min(m.getHeight() - half, cy));
        src.set((int) (cx - half), (int) (cy - half), (int) (cx + half), (int) (cy + half));
        dst.set(x, y, x + size, y + size);
        c.drawBitmap(m, src, dst, null);
        float px = x + ((s.x + R) * sc - (cx - half)) / (2 * half) * size;
        float py = y + ((R - s.z) * sc - (cy - half)) / (2 * half) * size;
        px = Math.max(x + 4, Math.min(x + size - 4, px)); py = Math.max(y + 4, Math.min(y + size - 4, py));
        float[] rcp = s.nextCp();
        if (rcp != null && wd != null) {
            float rx = x + ((rcp[0] + R) * sc - (cx - half)) / (2 * half) * size;
            float ry = y + ((R - rcp[2]) * sc - (cy - half)) / (2 * half) * size;
            rx = Math.max(x + 5, Math.min(x + size - 5, rx)); ry = Math.max(y + 5, Math.min(y + size - 5, ry));
            fill.setColor(0xFFFF2E93); c.drawCircle(rx, ry, size * 0.065f, fill);
            stroke.setColor(Color.WHITE); stroke.setStrokeWidth(1.5f * density); c.drawCircle(rx, ry, size * 0.065f, stroke);
        }
        fill.setColor(Color.WHITE); c.drawCircle(px, py, size * 0.04f, fill);
        double hr = Math.toRadians(s.heading);
        fill.setColor(0xFFFF4A1A);
        c.drawCircle(px + (float) Math.sin(hr) * size * 0.07f, py - (float) Math.cos(hr) * size * 0.07f, size * 0.025f, fill);
        stroke.setColor(ACCENT); stroke.setStrokeWidth(2 * density);
        c.drawRect(x, y, x + size, y + size, stroke);
    }

    private void drawFullMap(Canvas c, Sim s, int w, int h, float d) {
        fill.setStyle(Paint.Style.FILL); fill.setColor(0xFF0B0E12); c.drawRect(0, 0, w, h, fill);
        Bitmap m = map; WorldData wd = world;
        float side = Math.min(w, h) - 24 * d;
        float x0 = (w - side) / 2f, y0 = (h - side) / 2f;
        if (m != null && wd != null) {
            dst.set(x0, y0, x0 + side, y0 + side);
            c.drawBitmap(m, null, dst, null);
            float R = wd.bound + 20f;
            for (WorldData.City ct : wd.cities)
                text(c, ct.name, x0 + (ct.cx + R) / (2 * R) * side, y0 + (R - ct.cz - ct.half - 40f) / (2 * R) * side, 12 * d, Paint.Align.CENTER, Color.WHITE);
            for (WorldData.Bridge b : wd.bridges) {
                float bxm = b.axisX ? (b.a0 + b.a1) / 2 : b.c + 110f, bzm = b.axisX ? b.c + 40f : (b.a0 + b.a1) / 2;
                text(c, b.name, x0 + (bxm + R) / (2 * R) * side, y0 + (R - bzm) / (2 * R) * side, 11 * d, Paint.Align.CENTER, 0xFFFFC090);
            }
            float px = x0 + (s.x + R) / (2 * R) * side, py = y0 + (R - s.z) / (2 * R) * side;
            fill.setColor(Color.WHITE); c.drawCircle(px, py, 6 * d, fill);
            double hr = Math.toRadians(s.heading);
            fill.setColor(0xFFFF4A1A); c.drawCircle(px + (float) Math.sin(hr) * 11 * d, py - (float) Math.cos(hr) * 11 * d, 3.5f * d, fill);
        }
        text(c, "Tap anywhere to close", w / 2f, h - 8 * d, 12 * d, Paint.Align.CENTER, 0xAAFFFFFF);
    }

    private void drawMenu(Canvas c, int w, int h, float d) {
        if ((page == 1 || page == 2 || page == 3 || page == 5 || page == 6 || page == 7) && settingsBg != null) { c.drawBitmap(settingsBg, null, new RectF(0, 0, w, h), null); fill.setStyle(Paint.Style.FILL); fill.setColor(0x55060814); c.drawRect(0, 0, w, h, fill); } else { fill.setStyle(Paint.Style.FILL); fill.setColor((page == 5 || page == 6 || page == 7) ? 0x66060812 : 0xB0000000); c.drawRect(0, 0, w, h, fill); }
        String title = page == 5 ? "APEX RUSH" : page == 6 ? ("MISSIONS  " + (sim != null ? sim.missionDoneCount() : 0) + "/100  (P" + (racePage + 1) + "/17)") : page == 7 ? "GARAGE" : page == 1 ? "PAUSED" : page == 2 ? "Travel" : "Settings";
        float iw = Math.min(w * 0.6f, 380 * d), ih = Math.min(44 * d, (h - 120 * d) / Math.max(items.size(), 1) - 7 * d), gap = 7 * d;
        float total = items.size() * (ih + gap) - gap;
        float top = Math.max(60 * d, (h - total) / 2f + 18 * d);
        text(c, title, w / 2f, top - 18 * d, 28 * d, Paint.Align.CENTER, 0xFF00F5D4);
        float y = top;
        for (int i = 0; i < items.size(); i++) {
            Item it = items.get(i);
            it.r.set((w - iw) / 2f, y, (w + iw) / 2f, y + ih);
            fill.setColor((i == 0 && (page == 1 || page == 5)) ? 0xFFFF2E93 : 0xDD141A24);
            c.drawRoundRect(it.r, 10 * d, 10 * d, fill);
            stroke.setColor(0x66FFFFFF); stroke.setStrokeWidth(1.5f * density);
            c.drawRoundRect(it.r, 10 * d, 10 * d, stroke);
            text(c, it.label, w / 2f, y + ih / 2f + 6 * d, 17 * d, Paint.Align.CENTER, Color.WHITE);
            y += ih + gap;
        }
    }
}
