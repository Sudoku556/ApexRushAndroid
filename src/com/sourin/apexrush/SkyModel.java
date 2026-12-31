package com.sourin.apexrush;

/** Time-of-day lighting model: sun/moon direction, sky colours, ambient, fog, exposure. Pure Java. */
public final class SkyModel {
    public final float[] sunDir = new float[3], moonDir = new float[3], lightDir = new float[3], lightCol = new float[3];
    public final float[] zenith = new float[3], horizon = new float[3], ambSky = new float[3], ambGnd = new float[3];
    public float fogDensity, exposure, night, litWindows, wet, elevation, bloom, bloomThresh;

    // keyframes by sun elevation (sin of angle above the horizon)
    private static final float[] K = {-0.30f, -0.08f, 0.0f, 0.12f, 0.45f, 1.0f};
    private static final float[][] ZEN = {{0.002f, 0.004f, 0.015f}, {0.02f, 0.03f, 0.09f}, {0.10f, 0.14f, 0.30f}, {0.14f, 0.24f, 0.50f}, {0.12f, 0.28f, 0.62f}, {0.10f, 0.26f, 0.62f}};
    private static final float[][] HOR = {{0.006f, 0.008f, 0.02f}, {0.10f, 0.06f, 0.10f}, {0.90f, 0.38f, 0.18f}, {0.85f, 0.62f, 0.45f}, {0.62f, 0.76f, 0.95f}, {0.58f, 0.72f, 0.92f}};
    private static final float[][] SUN = {{0f, 0f, 0f}, {0.15f, 0.10f, 0.15f}, {2.2f, 0.9f, 0.4f}, {3.0f, 1.9f, 1.0f}, {3.0f, 2.7f, 2.3f}, {3.4f, 3.2f, 2.9f}};
    private static final float[][] AMB = {{0.014f, 0.020f, 0.045f}, {0.05f, 0.05f, 0.09f}, {0.20f, 0.17f, 0.22f}, {0.30f, 0.26f, 0.28f}, {0.28f, 0.36f, 0.52f}, {0.28f, 0.37f, 0.54f}};
    private static final float[][] GND = {{0.010f, 0.010f, 0.012f}, {0.03f, 0.03f, 0.035f}, {0.12f, 0.09f, 0.08f}, {0.16f, 0.13f, 0.10f}, {0.16f, 0.15f, 0.12f}, {0.17f, 0.16f, 0.13f}};
    private static final float[] FOG = {0.0011f, 0.0013f, 0.0020f, 0.0019f, 0.0016f, 0.0014f};
    private static final float[] EXP = {2.4f, 1.8f, 1.2f, 1.0f, 0.95f, 0.9f};

    private static float clamp(float v, float a, float b) { return v < a ? a : v > b ? b : v; }
    private static float smooth(float a, float b, float x) { float t = clamp((x - a) / (b - a), 0f, 1f); return t * t * (3f - 2f * t); }

    private static void lerpKey(float e, float[][] arr, float[] out) {
        int i = 0;
        while (i < K.length - 2 && e > K[i + 1]) i++;
        float t = clamp((e - K[i]) / (K[i + 1] - K[i]), 0f, 1f);
        for (int c = 0; c < 3; c++) out[c] = arr[i][c] + (arr[i + 1][c] - arr[i][c]) * t;
    }
    private static float lerpKey1(float e, float[] arr) {
        int i = 0;
        while (i < K.length - 2 && e > K[i + 1]) i++;
        float t = clamp((e - K[i]) / (K[i + 1] - K[i]), 0f, 1f);
        return arr[i] + (arr[i + 1] - arr[i]) * t;
    }
    private static void norm(float[] v) {
        float l = (float) Math.sqrt(v[0] * v[0] + v[1] * v[1] + v[2] * v[2]);
        if (l > 0) { v[0] /= l; v[1] /= l; v[2] /= l; }
    }

    /** hour: 0..24 (6 = sunrise, 12 = noon, 18 = sunset) */
    public void compute(float hour) {
        float ang = (hour - 6f) / 12f * (float) Math.PI;
        sunDir[0] = (float) Math.cos(ang) * 0.9f; sunDir[1] = (float) Math.sin(ang); sunDir[2] = 0.42f;
        norm(sunDir);
        elevation = sunDir[1];
        moonDir[0] = -sunDir[0]; moonDir[1] = -sunDir[1]; moonDir[2] = 0.42f;
        if (moonDir[1] < 0.05f) moonDir[1] = 0.05f + (0.05f - moonDir[1]) * 0.0f;
        norm(moonDir);
        float e = elevation;
        float sunF = smooth(-0.06f, 0.06f, e);
        night = smooth(0.05f, -0.12f, e);
        float[] sc = new float[3];
        lerpKey(e, SUN, sc);
        for (int i = 0; i < 3; i++) {
            lightDir[i] = moonDir[i] + (sunDir[i] - moonDir[i]) * sunF;
            float moon = (new float[]{0.20f, 0.27f, 0.46f})[i] * night * (1f - sunF);
            lightCol[i] = sc[i] * sunF + moon;
        }
        norm(lightDir);
        lerpKey(e, ZEN, zenith); lerpKey(e, HOR, horizon); lerpKey(e, AMB, ambSky); lerpKey(e, GND, ambGnd);
        for (int i = 0; i < 3; i++) ambSky[i] += (new float[]{0.010f, 0.014f, 0.028f})[i] * night;   // moon-lit sky fill
        fogDensity = lerpKey1(e, FOG);
        exposure = lerpKey1(e, EXP);
        litWindows = 0.04f + 0.46f * night;
        wet = 0.35f * night;
        bloom = 0.30f + 0.35f * night;
        bloomThresh = 2.4f - 1.5f * night;
    }

    public static void main(String[] a) {
        SkyModel s = new SkyModel();
        StringBuilder sb = new StringBuilder("{");
        float[] hours = {3f, 6.5f, 8f, 12.5f, 17f, 17.7f, 19.2f, 23f};
        if (a.length > 0) { hours = new float[a.length]; for (int i = 0; i < a.length; i++) hours[i] = Float.parseFloat(a[i]); }
        for (int h = 0; h < hours.length; h++) {
            s.compute(hours[h]);
            if (h > 0) sb.append(',');
            sb.append('"').append(hours[h]).append("\":{");
            put(sb, "sunDir", s.sunDir); put(sb, "moonDir", s.moonDir); put(sb, "lightDir", s.lightDir); put(sb, "lightCol", s.lightCol);
            put(sb, "zenith", s.zenith); put(sb, "horizon", s.horizon); put(sb, "ambSky", s.ambSky); put(sb, "ambGnd", s.ambGnd);
            sb.append("\"fogDensity\":").append(s.fogDensity).append(",\"exposure\":").append(s.exposure)
              .append(",\"night\":").append(s.night).append(",\"lit\":").append(s.litWindows).append(",\"wet\":").append(s.wet)
              .append(",\"bloom\":").append(s.bloom).append(",\"bthresh\":").append(s.bloomThresh).append("}");
        }
        System.out.println(sb.append('}'));
    }
    private static void put(StringBuilder sb, String n, float[] v) {
        sb.append('"').append(n).append("\":[").append(v[0]).append(',').append(v[1]).append(',').append(v[2]).append("],");
    }
}
