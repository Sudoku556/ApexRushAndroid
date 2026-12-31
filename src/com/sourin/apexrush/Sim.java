package com.sourin.apexrush;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Random;

/** Driving, motorcycle, plane, and on-foot physics, collisions, traffic, pedestrians, zones. */
public final class Sim {
    public static final String[] VEHICLE_NAMES = {
        "GT Coupe", "Muscle V8", "Hyper S", "Drift RS", "Rally X", "Tourer", "Sport Bike", "Stunt Plane"
    };
    public static final int VEHICLE_COUNT = 8;
    public static final int MOTO_IDX = 6;
    public static final int PLANE_IDX = 7;

    public static final class Traffic {
        public float x, z, rot, spd, hold, a0, a1;
        public int dir, spec, color;
        public boolean alongZ;
    }
    public static final class Person {
        public float x, z, rot, offx, offz, ph, s, spd, per, rx0, rz0, rx1, rz1, bob;
        public int variant;
    }

    // ---- input (written by the UI thread)
    public volatile float inGas, inBrake, inSteer;
    public volatile boolean inHand, inUp, inDown;
    public volatile float inDpadX, inDpadY;
    public volatile boolean inRun, inBoost;

    // ---- state (read by renderer / HUD)
    public float x = 4f, y = 0f, z = -30f, heading = 0f, pitch = 0f, roll = 0f, speed = 0f, shake = 0f;
    public float walkBob = 0f;
    public int carSpec = 0, carColor = 0, charPreset = 0;
    public boolean onFoot = false;
    public String playerName = "Driver";
    // ---- FH6-style festival mechanics
    public float boost = 1f;            // 0..1 nitro gauge
    public boolean boosting = false;
    public float rpm = 0.15f;           // 0..1
    public int gear = 1;                // 1..7 (0 = N, -1 = R)
    public int credits = 0;             // banked CR
    public int skillPts = 0;            // current unbanked chain
    public int skillMult = 1;           // 1..5x multiplier
    public float skillTimer = 0f;       // seconds left before chain banks
    public String skillLabel = "";
    public String festivalBanner = "";
    public float festivalT = 0f;
    public int trapsHit = 0;
    // ---- GTA VI Wanted Level & Health/Armor
    public int wanted = 0;              // 0..5 stars
    public float heatTimer = 0f;        // seconds clean before star drops
    public float health = 1f;           // 0..1
    public float armor = 1f;            // 0..1
    private float driftAcc = 0f, airAcc = 0f, speedAcc = 0f, nearMissCd = 0f, trapCd = 0f;
    private final java.util.HashSet<Integer> passedNear = new java.util.HashSet<>();
    public String zone = "";
    public float zoneT = 0f;
    public float crashEvent = 0f;        // >0 for one frame when a crash happened (strength)
    public volatile int crashCount = 0;  // total crashes (UI thread compares with its last seen value)
    public volatile float crashStrength = 0f;
    public final ArrayList<Traffic> traffic = new ArrayList<>();
    public final ArrayList<Person> people = new ArrayList<>();

    private final WorldData w;
    private final float[] boxes;
    private final HashMap<Long, int[]> grid = new HashMap<>();
    private final Random rnd = new Random(42);
    private float time = 0f, hitCd = 0f;
    private float pnx, pnz, ppen;
    private static final float CELL = 32f;

    public Sim(WorldData w, int trafficCount, int peopleCount) {
        this.w = w;
        this.boxes = w.boxes;
        buildGrid();
        spawnTraffic(trafficCount);
        spawnPeople(peopleCount);
    }

    private static final float[][] WATERS = {
        {-1100f, -400f, 300f, -300f}, {-1100f, 300f, 300f, 400f},
        {300f, -1100f, 400f, -400f},  {300f, -400f, 400f, -300f},
        {300f, -300f, 400f, 300f},    {300f, 300f, 400f, 400f},
        {300f, 400f, 400f, 1100f},    {400f, -400f, 1100f, -300f},
        {400f, 300f, 1100f, 400f}
    };
    public boolean sinking = false;
    private float sinkTimer = 0f;

    private boolean isOnDeck(float px, float pz) {
        for (WorldData.Bridge b : w.bridges) {
            if (b.axisX && px >= b.a0 - 4f && px <= b.a1 + 4f && Math.abs(pz - b.c) <= 13.5f) return true;
            if (!b.axisX && pz >= b.a0 - 4f && pz <= b.a1 + 4f && Math.abs(px - b.c) <= 13.5f) return true;
        }
        return false;
    }

    public boolean isInWater(float px, float pz) {
        if (isOnDeck(px, pz)) return false;
        for (float[] wt : WATERS) {
            if (px > wt[0] && px < wt[2] && pz > wt[1] && pz < wt[3]) return true;
        }
        return false;
    }

    private void respawnNearestCity() {
        WorldData.City best = w.cities.isEmpty() ? null : w.cities.get(0);
        float bd = Float.MAX_VALUE;
        for (WorldData.City c : w.cities) {
            float dx = x - c.cx, dz = z - c.cz, d2 = dx * dx + dz * dz;
            if (d2 < bd) { bd = d2; best = c; }
        }
        sinking = false; sinkTimer = 0f;
        if (best != null) teleport(best.cx + 4f, best.cz - 30f);
        else respawn();
    }

    // ---- 100 Procedural FH6 / The Crew 2 / GTA VI Missions
    public static final int MISSION_COUNT = 100;
    public static final String[] RACE_NAMES = new String[MISSION_COUNT];
    public static final String[] RACE_TYPES = new String[MISSION_COUNT];
    public static final int[] RACE_REWARDS = new int[MISSION_COUNT];
    private static final int[] RACE_KIND = new int[MISSION_COUNT]; // 0=car, 1=bike, 2=plane
    private static final float[][][] RACE_CPS = new float[MISSION_COUNT][][];

    static {
        String[] pref = {"Harbor", "Sunset", "Neon", "Coastal", "Skyline", "Midnight", "Bridge", "Express", "Apex", "Festival"};
        String[] suff = {"Sprint", "Circuit", "Rush", "Dash", "Run", "Trial", "GP", "Showdown", "Tour", "Blitz"};
        // Anchor hubs inside/around the 4 cities so ground routes stay cleanly playable
        float[][] anchors = {
            {0f, -180f}, {160f, 0f}, {0f, 180f}, {-160f, 0f},
            {520f, 0f}, {700f, 220f}, {520f, 520f}, {180f, 520f},
            {0f, 680f}, {-180f, 520f}, {350f, 0f}, {0f, -350f}
        };
        for (int i = 0; i < MISSION_COUNT; i++) {
            int kind = (i % 5 == 4) ? 2 : ((i % 3 == 2) ? 1 : 0); // ~60 cars, ~20 bikes, ~20 planes
            RACE_KIND[i] = kind;
            int nCp = 4 + (i % 4); // 4..7 checkpoints (+1 start point)
            int reward = 1500 + (i / 5) * 450 + kind * 500 + (nCp - 4) * 250;
            RACE_REWARDS[i] = reward;
            RACE_NAMES[i] = "#" + (i + 1) + " " + pref[i % 10] + " " + suff[(i / 10) % 10];
            String tag = kind == 2 ? "PLANE" : (kind == 1 ? "BIKE" : "CAR");
            RACE_TYPES[i] = tag + " • " + nCp + " CP • +" + reward + " CR";
            float[][] cps = new float[nCp + 1][3];
            Random mr = new Random(1000L + i * 7919L);
            int cur = i % anchors.length;
            for (int k = 0; k <= nCp; k++) {
                float[] a = anchors[(cur + k * (1 + (i % 3))) % anchors.length];
                float ox = (mr.nextFloat() - 0.5f) * (kind == 2 ? 180f : 36f);
                float oz = (mr.nextFloat() - 0.5f) * (kind == 2 ? 180f : 36f);
                float y = kind == 2 ? (32f + mr.nextFloat() * 48f) : 0f;
                cps[k][0] = Math.max(-880f, Math.min(880f, a[0] + ox));
                cps[k][1] = y;
                cps[k][2] = Math.max(-880f, Math.min(880f, a[1] + oz));
            }
            RACE_CPS[i] = cps;
        }
    }

    public final boolean[] missionDone = new boolean[MISSION_COUNT];
    public int missionDoneCount() { int c = 0; for (boolean b : missionDone) if (b) c++; return c; }
    public String saveDone() {
        StringBuilder sb = new StringBuilder(MISSION_COUNT);
        for (boolean b : missionDone) sb.append(b ? '1' : '0');
        return sb.toString();
    }
    public void loadDone(String s) {
        if (s == null) return;
        for (int i = 0; i < Math.min(s.length(), MISSION_COUNT); i++) missionDone[i] = (s.charAt(i) == '1');
    }

    public volatile boolean menuMode = true;
    public int raceIdx = -1;       // -1 = free roam
    public int raceCp = 0;
    public float raceTime = 0f;

    public void startRace(int idx) {
        if (idx < 0 || idx >= RACE_CPS.length) return;
        raceIdx = idx;
        raceCp = 1;
        raceTime = 0f;
        onFoot = false; sinking = false; sinkTimer = 0f;
        int kind = RACE_KIND[idx];
        if (kind == 1) carSpec = MOTO_IDX;
        else if (kind == 2) carSpec = PLANE_IDX;
        else if (carSpec >= MOTO_IDX) carSpec = idx % 6;
        float[] s0 = RACE_CPS[idx][0], s1 = RACE_CPS[idx][1];
        x = s0[0]; y = s0[1]; z = s0[2];
        heading = (float) Math.toDegrees(Math.atan2(s1[0] - s0[0], s1[2] - s0[2]));
        pitch = 0f; roll = 0f;
        speed = kind == 2 ? 36f : 0f;
        boost = 1f;
        festivalBanner = RACE_NAMES[idx].toUpperCase() + " — GO!";
        festivalT = 2.2f;
    }

    public void cancelRace() {
        raceIdx = -1; raceCp = 0; raceTime = 0f;
    }

    public int raceTotal() { return raceIdx < 0 ? 0 : RACE_CPS[raceIdx].length - 1; }
    public float[] nextCp() {
        if (raceIdx < 0) return null;
        int i = Math.min(raceCp, RACE_CPS[raceIdx].length - 1);
        return RACE_CPS[raceIdx][i];
    }
    public float raceDist() {
        float[] cp = nextCp();
        if (cp == null) return 0f;
        float dx = cp[0] - x, dz = cp[2] - z;
        return (float) Math.sqrt(dx * dx + dz * dz);
    }
    public float raceAngleDeg() {
        float[] cp = nextCp();
        if (cp == null) return 0f;
        float target = (float) Math.toDegrees(Math.atan2(cp[0] - x, cp[2] - z));
        return target - heading;
    }

    public boolean isMoto() { return !onFoot && carSpec == MOTO_IDX; }
    public boolean isPlane() { return !onFoot && carSpec == PLANE_IDX; }

    private static long key(int cx, int cz) { return ((long) cx << 32) ^ (cz & 0xffffffffL); }

    private void buildGrid() {
        HashMap<Long, ArrayList<Integer>> tmp = new HashMap<>();
        int n = boxes.length / 4;
        for (int i = 0; i < n; i++) {
            int cx0 = (int) Math.floor(boxes[i * 4] / CELL), cx1 = (int) Math.floor(boxes[i * 4 + 2] / CELL);
            int cz0 = (int) Math.floor(boxes[i * 4 + 1] / CELL), cz1 = (int) Math.floor(boxes[i * 4 + 3] / CELL);
            for (int cx = cx0; cx <= cx1; cx++)
                for (int cz = cz0; cz <= cz1; cz++) {
                    Long kk = key(cx, cz);
                    ArrayList<Integer> l0 = tmp.get(kk);
                    if (l0 == null) { l0 = new ArrayList<>(); tmp.put(kk, l0); }
                    l0.add(i);
                }
        }
        for (java.util.Map.Entry<Long, ArrayList<Integer>> e : tmp.entrySet()) {
            ArrayList<Integer> l = e.getValue();
            int[] a = new int[l.size()];
            for (int i = 0; i < a.length; i++) a[i] = l.get(i);
            grid.put(e.getKey(), a);
        }
    }

    private boolean push(float px, float pz, float r, int bi) {
        float x0 = boxes[bi * 4], z0 = boxes[bi * 4 + 1], x1 = boxes[bi * 4 + 2], z1 = boxes[bi * 4 + 3];
        float cx = Math.min(Math.max(px, x0), x1), cz = Math.min(Math.max(pz, z0), z1);
        float dx = px - cx, dz = pz - cz, d2 = dx * dx + dz * dz;
        if (d2 >= r * r) return false;
        if (d2 > 1e-9f) {
            float d = (float) Math.sqrt(d2);
            pnx = dx / d; pnz = dz / d; ppen = r - d;
            return true;
        }
        float a = px - x0, b = x1 - px, c = pz - z0, e = z1 - pz;
        float m = Math.min(Math.min(a, b), Math.min(c, e));
        if (m == a)      { pnx = -1; pnz = 0; ppen = a + r; }
        else if (m == b) { pnx = 1;  pnz = 0; ppen = b + r; }
        else if (m == c) { pnx = 0;  pnz = -1; ppen = c + r; }
        else             { pnx = 0;  pnz = 1;  ppen = e + r; }
        return true;
    }

    private void spawnTraffic(int n) {
        if (w.roads.isEmpty()) return;
        float total = 0;
        for (WorldData.Road r : w.roads) total += r.a1 - r.a0;
        for (int i = 0; i < n; i++) {
            float pick = rnd.nextFloat() * total;
            WorldData.Road r = w.roads.get(0);
            for (WorldData.Road q : w.roads) { pick -= q.a1 - q.a0; if (pick <= 0) { r = q; break; } }
            Traffic t = new Traffic();
            int sgn = rnd.nextBoolean() ? 1 : -1;
            float along = r.a0 + rnd.nextFloat() * (r.a1 - r.a0);
            t.alongZ = r.alongZ; t.dir = sgn; t.a0 = r.a0; t.a1 = r.a1;
            t.spd = 8f + rnd.nextFloat() * 7f;
            t.spec = rnd.nextInt(6); t.color = rnd.nextInt(8);
            if (r.alongZ) { t.x = r.c + sgn * 4.2f; t.z = along; t.rot = sgn > 0 ? 0f : 180f; }
            else          { t.x = along; t.z = r.c - sgn * 4.2f; t.rot = sgn > 0 ? 90f : 270f; }
            traffic.add(t);
        }
    }

    private void spawnPeople(int n) {
        int np = w.paths.length / 4;
        if (np == 0) return;
        for (int i = 0; i < n; i++) {
            int k = rnd.nextInt(np);
            Person p = new Person();
            p.rx0 = w.paths[k * 4]; p.rz0 = w.paths[k * 4 + 1]; p.rx1 = w.paths[k * 4 + 2]; p.rz1 = w.paths[k * 4 + 3];
            float ww = p.rx1 - p.rx0, hh = p.rz1 - p.rz0;
            p.per = 2 * (ww + hh);
            p.s = rnd.nextFloat() * p.per;
            p.spd = (1.1f + rnd.nextFloat() * 1.1f) * (rnd.nextBoolean() ? 1 : -1);
            p.ph = rnd.nextFloat() * 6.28f;
            p.variant = rnd.nextInt(8);
            people.add(p);
        }
    }

    // writes x/z/rot of a person into out[0..2]
    private void personPos(Person p, float[] out) {
        float ww = p.rx1 - p.rx0, hh = p.rz1 - p.rz0;
        float s = ((p.s % p.per) + p.per) % p.per;
        if (s < ww)               { out[0] = p.rx0 + s;              out[1] = p.rz0;                 out[2] = 0; }
        else if (s < ww + hh)     { out[0] = p.rx1;                  out[1] = p.rz0 + (s - ww);      out[2] = 90; }
        else if (s < 2 * ww + hh) { out[0] = p.rx1 - (s - ww - hh);  out[1] = p.rz1;                 out[2] = 180; }
        else                      { out[0] = p.rx0;                  out[1] = p.rz1 - (s - 2 * ww - hh); out[2] = 270; }
    }

    public void teleport(float cx, float cz) { x = cx; y = 0f; z = cz; heading = 0f; pitch = 0f; roll = 0f; speed = 0f; sinking = false; sinkTimer = 0f; }
    public void respawn() { teleport(4f, -30f); }
    public void toggleFoot() {
        onFoot = !onFoot;
        speed = 0f; pitch = 0f; roll = 0f;
        if (onFoot) { y = 0f; }
    }

    private final float[] tmpPos = new float[3];

    public void update(float dt) {
        if (dt > 0.05f) dt = 0.05f;
        if (dt <= 0f) return;
        time += dt;
        crashEvent = 0f;
        if (sinking) {
            sinkTimer += dt;
            y = Math.max(-4.5f, y - (onFoot ? 2.4f : 3.2f) * dt);
            speed *= Math.max(0f, 1f - 3.5f * dt);
            double shr = Math.toRadians(heading);
            x += (float) Math.sin(shr) * speed * dt;
            z += (float) Math.cos(shr) * speed * dt;
            pitch += (onFoot ? 0f : -12f - pitch) * Math.min(1f, 3f * dt);
            festivalBanner = "SPLASH! RESPAWNING...";
            festivalT = 1.2f;
            if (sinkTimer >= 1.5f) respawnNearestCity();
            return;
        }
        float g = inGas - inBrake;
        float sp = speed;
        boolean hand = inHand;

        float nx, nz, hit = 0f;
        double hr;
        float fx, fz;

        if (onFoot) {
            boolean run = inRun || hand;
            float maxSpd = run ? 11.5f : 5.8f;
            float moveY = inDpadY;
            float moveX = inDpadX;
            if (moveY > 0.1f)       sp = Math.min(maxSpd, sp + 28f * dt * moveY);
            else if (moveY < -0.1f) sp = Math.max(-4.2f, sp + 24f * dt * moveY);
            else                    sp -= Math.copySign(Math.min(Math.abs(sp), 22f * dt), sp);
            heading += moveX * 105f * dt;
            hr = Math.toRadians(heading);
            fx = (float) Math.sin(hr); fz = (float) Math.cos(hr);
            nx = x + fx * sp * dt; nz = z + fz * sp * dt;
            y = 0f; pitch = 0f; roll = 0f;
            walkBob = Math.abs(sp) > 0.3f ? Math.abs((float) Math.sin(time * (run ? 13f : 8.5f))) * 0.07f : 0f;
        } else if (isPlane()) {
            // Plane flight physics: thrust, climb/dive, banking turn, ground takeoff
            boolean useBoostP = inBoost && boost > 0.04f && g >= 0f;
            if (g > 0 || useBoostP) sp += (useBoostP ? 66f : 40f) * dt * (useBoostP ? 1f : g) * (1f - Math.min(1f, Math.abs(sp) / (useBoostP ? 142f : 115f)));
            else if (g < 0) sp -= (sp > 1f ? 32f : 6f) * dt * (-g);
            else            sp -= Math.copySign(Math.min(Math.abs(sp), 4f * dt), sp);
            if (hand) sp -= Math.copySign(Math.min(Math.abs(sp), 36f * dt), sp);
            sp = Math.max(-8f, Math.min(115f, sp));

            float targetPitch = 0f;
            if (inUp && sp > 14f) targetPitch = 22f;
            else if (inDown && y > 0.1f) targetPitch = -22f;
            pitch += (targetPitch - pitch) * Math.min(1f, 5f * dt);

            float targetRoll = inSteer * (y > 0.5f ? -36f : -4f);
            roll += (targetRoll - roll) * Math.min(1f, 6f * dt);

            float turnRate = y > 0.5f ? 58f : 72f;
            heading += inSteer * turnRate * dt * Math.min(1f, Math.abs(sp) / 12f) * (sp >= 0 ? 1f : -1f);
            hr = Math.toRadians(heading);
            fx = (float) Math.sin(hr); fz = (float) Math.cos(hr);
            nx = x + fx * sp * dt; nz = z + fz * sp * dt;

            // Climb / descend
            if (sp > 20f && inUp) {
                y += Math.max(0f, sp * 0.30f) * dt;
            } else if (inDown && y > 0f) {
                y -= Math.max(8f, sp * 0.28f) * dt;
            } else if (y > 0f && sp < 18f) {
                y -= 6.5f * dt; // gentle stall descent
            }
            y = Math.max(0f, Math.min(220f, y));
            if (y <= 0.05f) { y = 0f; if (pitch < 0f) pitch = 0f; }
            walkBob = 0f;
        } else if (isMoto()) {
            // Sport motorcycle: rapid acceleration, agile cornering, leaning
            boolean useBoostM = inBoost && boost > 0.04f && g >= 0f;
            if (g > 0 || useBoostM) sp += (useBoostM ? 78f : 48f) * dt * (useBoostM ? 1f : g) * (1f - Math.min(1f, Math.abs(sp) / (useBoostM ? 124f : 96f)));
            else if (g < 0) sp -= (sp > 1f ? 60f : 14f) * dt * (-g);
            else            sp -= Math.copySign(Math.min(Math.abs(sp), 10f * dt), sp);
            if (hand) sp -= Math.copySign(Math.min(Math.abs(sp), 52f * dt), sp);
            sp *= 1f - 0.04f * dt;
            float grip = 1f - 0.22f * Math.min(1f, Math.abs(sp) / 60f);
            heading += inSteer * 118f * dt * Math.min(1f, Math.abs(sp) / 7f) * grip * (sp >= 0 ? 1f : -1f) * (hand ? 1.45f : 1f);
            float targetRoll = -inSteer * Math.min(1f, Math.abs(sp) / 22f) * 28f;
            roll += (targetRoll - roll) * Math.min(1f, 9f * dt);
            pitch += (Math.max(-6f, Math.min(8f, g * 4.5f * (1f - Math.min(1f, Math.abs(sp) / 50f)))) - pitch) * Math.min(1f, 7f * dt);
            hr = Math.toRadians(heading);
            fx = (float) Math.sin(hr); fz = (float) Math.cos(hr);
            nx = x + fx * sp * dt; nz = z + fz * sp * dt;
            y = 0f; walkBob = 0f;
        } else {
            // Cars (0..5) with FH6-style Nitrous Boost
            boolean useBoost = inBoost && boost > 0.04f && g >= 0f;
            float topSpd = useBoost ? 104f : 78f;
            float accel = useBoost ? 62f : 34f;
            if (g > 0 || useBoost) sp += accel * dt * (useBoost ? 1f : g) * (1f - Math.min(1f, Math.abs(sp) / topSpd));
            else if (g < 0) sp -= (sp > 1f ? 52f : 18f) * dt * (-g);
            else            sp -= Math.copySign(Math.min(Math.abs(sp), 9f * dt), sp);
            if (hand) sp -= Math.copySign(Math.min(Math.abs(sp), 45f * dt), sp);
            sp *= 1f - 0.05f * dt;
            float grip = 1f - 0.35f * Math.min(1f, Math.abs(sp) / 45f);
            heading += inSteer * 95f * dt * Math.min(1f, Math.abs(sp) / 9f) * grip * (sp >= 0 ? 1f : -1f) * (hand ? 1.5f : 1f);
            roll += (-inSteer * Math.min(1f, Math.abs(sp) / 35f) * 3.8f - roll) * Math.min(1f, 8f * dt);
            pitch = useBoost ? 2.2f : 0f;
            hr = Math.toRadians(heading);
            fx = (float) Math.sin(hr); fz = (float) Math.cos(hr);
            nx = x + fx * sp * dt; nz = z + fz * sp * dt;
            y = 0f; walkBob = 0f;
        }

        // Building collisions (planes fly over buildings once above 8m)
        if (!isPlane() || y < 8f) {
            float sx = -fz, sz = fx;
            float R = onFoot ? 0.45f : (isMoto() ? 0.55f : 0.95f);
            int pCount = (onFoot || isMoto()) ? 1 : 5;
            final float[] po = {0f, 1.4f, -1.4f, 0f, 0f};
            final float[] so = {0f, 0f, 0f, 1.0f, -1.0f};
            for (int pi = 0; pi < pCount; pi++) {
                float px = nx + fx * po[pi] + sx * so[pi];
                float pz = nz + fz * po[pi] + sz * so[pi];
                int cx0 = (int) Math.floor((px - R - 1f) / CELL), cx1 = (int) Math.floor((px + R + 1f) / CELL);
                int cz0 = (int) Math.floor((pz - R - 1f) / CELL), cz1 = (int) Math.floor((pz + R + 1f) / CELL);
                for (int cx = cx0; cx <= cx1; cx++)
                    for (int cz = cz0; cz <= cz1; cz++) {
                        int[] list = grid.get(key(cx, cz));
                        if (list == null) continue;
                        for (int bi : list) {
                            if (push(px, pz, R, bi)) {
                                nx += pnx * ppen; nz += pnz * ppen;
                                px += pnx * ppen; pz += pnz * ppen;
                                float vn = -(fx * pnx + fz * pnz) * sp;
                                if (vn > hit) hit = vn;
                            }
                        }
                    }
            }
            if (hit > 0f && !onFoot) { sp *= hit > 12f ? 0.45f : 0.75f; shake = Math.min(1f, hit / 30f); }
        }
        nx = Math.max(-w.bound, Math.min(w.bound, nx));
        nz = Math.max(-w.bound, Math.min(w.bound, nz));

        // Traffic update & collisions
        float collDist = onFoot ? 1.8f : (isMoto() ? 2.5f : 3.4f);
        for (Traffic t : traffic) {
            if (t.hold > 0f) t.hold -= dt;
            else if (t.alongZ) t.z += t.dir * t.spd * dt;
            else               t.x += t.dir * t.spd * dt;
            float pos = t.alongZ ? t.z : t.x;
            if (pos > t.a1 + 6f || pos < t.a0 - 6f) {
                float np = t.dir > 0 ? t.a0 - 5f : t.a1 + 5f;
                if (t.alongZ) t.z = np; else t.x = np;
            }
            if (y < 3.5f && Math.abs(t.x - nx) < 8f && Math.abs(t.z - nz) < 8f) {
                float dx = nx - t.x, dz = nz - t.z;
                float d = (float) Math.sqrt(dx * dx + dz * dz);
                if (d < collDist) {
                    float ux = d > 1e-6f ? dx / d : 1f, uz = d > 1e-6f ? dz / d : 0f;
                    nx += ux * (collDist - d); nz += uz * (collDist - d);
                    if (!onFoot) {
                        sp *= 0.6f; shake = Math.max(shake, 0.6f); t.hold = 1.2f;
                        hit = Math.max(hit, 8f);
                    }
                }
            }
        }
        x = nx; z = nz; speed = sp;
        if (isInWater(x, z) && (!isPlane() || y <= 0.45f)) {
            sinking = true; sinkTimer = 0f;
            skillPts = 0; skillMult = 1; skillTimer = 0f; skillLabel = "";
            festivalBanner = "SPLASH! RESPAWNING...";
            festivalT = 1.5f;
        }

        hitCd = Math.max(0f, hitCd - dt);
        if (hit > 4f && hitCd <= 0f) { hitCd = 0.6f; crashEvent = hit; crashStrength = hit; crashCount++; }

        for (Person p : people) {
            p.s += p.spd * dt;
            personPos(p, tmpPos);
            float px = tmpPos[0], pz = tmpPos[1];
            float dx = px - x, dz = pz - z;
            float d = (float) Math.sqrt(dx * dx + dz * dz);
            float tx = 0f, tz = 0f;
            if (y < 3f && d < 5f && Math.abs(sp) > 3f) {
                float k = (5f - d) / 5f * 3f;
                tx = dx / Math.max(d, 0.01f) * k; tz = dz / Math.max(d, 0.01f) * k;
            }
            float a = Math.min(1f, 6f * dt);
            p.offx += (tx - p.offx) * a; p.offz += (tz - p.offz) * a;
            p.x = px + p.offx; p.z = pz + p.offz;
            p.bob = Math.abs((float) Math.sin(time * 7f + p.ph)) * 0.05f;
            p.rot = tmpPos[2] + (p.spd < 0 ? 90f : -90f) + 180f;
        }

        String zn = zoneAt(x, z);
        if (!zn.equals(zone)) { zone = zn; if (!zn.isEmpty()) zoneT = 2.5f; }
        if (zoneT > 0f) zoneT -= dt;
        shake = Math.max(0f, shake - 2.5f * dt);

        // ---- FH6 Nitrous gauge, RPM, gears & Skill Chain
        boosting = !onFoot && inBoost && boost > 0.04f && (inGas > 0f || sp > 4f);
        if (boosting) {
            boost = Math.max(0f, boost - 0.34f * dt);
            shake = Math.max(shake, 0.14f);
        } else {
            boost = Math.min(1f, boost + (hand ? 0.18f : 0.08f) * dt);
        }

        float kmh = speedKmh();
        if (onFoot) {
            gear = 0; rpm = 0f;
        } else if (speed < -0.8f) {
            gear = -1; rpm = Math.min(1f, Math.abs(speed) / 22f);
        } else if (kmh < 2f) {
            gear = 0; rpm = 0.14f + 0.04f * (float) Math.sin(time * 24f);
        } else {
            float maxKmh = isPlane() ? 380f : (isMoto() ? 330f : 275f);
            float frac = Math.min(0.999f, kmh / maxKmh);
            int maxG = isPlane() ? 5 : 7;
            float gFloat = frac * maxG;
            gear = Math.max(1, Math.min(maxG, (int) Math.floor(gFloat) + 1));
            rpm = 0.28f + (gFloat - (float) Math.floor(gFloat)) * 0.72f;
            if (boosting) rpm = Math.min(1f, rpm + 0.18f);
        }

        // GTA VI crash damage & Wanted heat
        if (crashEvent > 6f) {
            float dmg = Math.min(0.28f, crashEvent / 110f);
            if (armor > 0f) { float ab = Math.min(armor, dmg); armor -= ab; dmg -= ab; }
            health = Math.max(0f, health - dmg);
            if (health <= 0f) {
                health = 1f; armor = 0.5f; wanted = 0; heatTimer = 0f;
                festivalBanner = "WASTED! RESPAWNED";
                festivalT = 2.0f;
                respawnNearestCity();
                return;
            }
            if (crashEvent > 9f && wanted < 5) {
                wanted = Math.min(5, wanted + 1);
                heatTimer = 10f + wanted * 2.5f;
                festivalBanner = "WANTED ★" + wanted + "!";
                festivalT = 1.8f;
            }
            if (skillPts > 0) {
                festivalBanner = "SKILL LOST!";
                festivalT = 1.6f;
                skillPts = 0; skillMult = 1; skillTimer = 0f; skillLabel = "";
            }
        }
        // Speeding past city traps also raises heat slightly
        if (wanted > 0) {
            heatTimer -= dt;
            if (heatTimer <= 0f) {
                wanted--;
                if (wanted == 0) {
                    int esc = 500;
                    credits += esc;
                    festivalBanner = "HEAT ESCAPED! +" + esc + " CR";
                    festivalT = 2.2f;
                } else {
                    heatTimer = 9f;
                }
            }
        } else {
            health = Math.min(1f, health + 0.04f * dt);
            armor = Math.min(1f, armor + 0.025f * dt);
        }

        if (!onFoot) {
            nearMissCd = Math.max(0f, nearMissCd - dt);
            trapCd = Math.max(0f, trapCd - dt);
            // Drift skill
            if (!isPlane() && hand && kmh > 35f && Math.abs(inSteer) > 0.2f) {
                driftAcc += dt;
                if (driftAcc > 0.22f) { driftAcc = 0f; addSkill(120, "DRIFT"); boost = Math.min(1f, boost + 0.05f); }
            } else driftAcc = 0f;

            // High-speed skill
            if (kmh > 195f) {
                speedAcc += dt;
                if (speedAcc > 0.75f) { speedAcc = 0f; addSkill(isPlane() ? 180 : 150, isPlane() ? "JET STREAM" : "SPEED"); }
            } else speedAcc = 0f;

            // Air skill (plane altitude)
            if (isPlane() && y > 10f && kmh > 65f) {
                airAcc += dt;
                if (airAcc > 1.0f) { airAcc = 0f; addSkill(200, "AIRTIME"); }
            } else airAcc = 0f;

            // Near miss skill
            if (y < 3.5f && kmh > 75f && nearMissCd <= 0f) {
                for (int ti = 0; ti < traffic.size(); ti++) {
                    Traffic t = traffic.get(ti);
                    float dx = x - t.x, dz = z - t.z;
                    float d2 = dx * dx + dz * dz;
                    if (d2 > 11f && d2 < 36f && !passedNear.contains(ti)) {
                        passedNear.add(ti);
                        nearMissCd = 0.5f;
                        addSkill(250, "NEAR MISS");
                        boost = Math.min(1f, boost + 0.12f);
                        break;
                    }
                }
            }

            // Active Racing Mission checkpoint tracking
            if (raceIdx >= 0) {
                raceTime += dt;
                float[] cp = nextCp();
                if (cp != null) {
                    float dx = x - cp[0], dy = y - cp[1], dz = z - cp[2];
                    float rad = (RACE_KIND[raceIdx] == 2) ? 38f : 24f;
                    float d2 = (RACE_KIND[raceIdx] == 2) ? (dx*dx + dy*dy + dz*dz) : (dx*dx + dz*dz);
                    if (d2 <= rad * rad) {
                        if (raceCp >= RACE_CPS[raceIdx].length - 1) {
                            int rew = RACE_REWARDS[raceIdx];
                            missionDone[raceIdx] = true;
                            credits += rew;
                            String rn = RACE_NAMES[raceIdx];
                            festivalBanner = String.format("%s FINISH! %.1fs  +%,d CR", rn, raceTime, rew);
                            festivalT = 3.2f;
                            raceIdx = -1; raceCp = 0; raceTime = 0f;
                        } else {
                            raceCp++;
                            boost = Math.min(1f, boost + 0.35f);
                            festivalBanner = "CHECKPOINT " + (raceCp - 1) + "/" + (RACE_CPS[raceIdx].length - 1);
                            festivalT = 1.2f;
                        }
                    }
                }
            }

            // Festival Speed Traps at city centers
            if (trapCd <= 0f && kmh > 90f) {
                for (WorldData.City c : w.cities) {
                    float dx = x - c.cx, dz = z - c.cz;
                    if (dx * dx + dz * dz < 28f * 28f) {
                        trapCd = 8f;
                        trapsHit++;
                        int reward = 250 + (int) kmh * 2;
                        credits += reward;
                        festivalBanner = "SPEED TRAP " + (int) kmh + " km/h! +" + reward + " CR";
                        festivalT = 2.6f;
                        break;
                    }
                }
            }
        }

        if (skillTimer > 0f) {
            skillTimer -= dt;
            if (skillTimer <= 0f && skillPts > 0) {
                int banked = skillPts * skillMult;
                credits += banked;
                festivalBanner = "BANKED +" + banked + " CR!";
                festivalT = 2.0f;
                skillPts = 0; skillMult = 1; skillLabel = "";
                passedNear.clear();
            }
        }
        if (festivalT > 0f) festivalT -= dt;
    }

    private void addSkill(int pts, String label) {
        skillPts += pts;
        skillLabel = label;
        skillTimer = 3.2f;
        skillMult = Math.min(5, 1 + skillPts / 600);
    }

    public String zoneAt(float px, float pz) {
        for (WorldData.Bridge b : w.bridges) {
            if (b.axisX && px > b.a0 && px < b.a1 && Math.abs(pz - b.c) < 12f) return b.name;
            if (!b.axisX && pz > b.a0 && pz < b.a1 && Math.abs(px - b.c) < 12f) return b.name;
        }
        for (WorldData.City c : w.cities)
            if (Math.abs(px - c.cx) < c.half + 20f && Math.abs(pz - c.cz) < c.half + 20f) return c.name;
        return "";
    }

    public float speedKmh() { return Math.abs(speed) * 3.4f; }
}
