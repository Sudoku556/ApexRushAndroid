package com.sourin.apexrush;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.widget.EditText;
import android.app.ActivityManager;
import android.content.SharedPreferences;
import android.content.res.AssetFileDescriptor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.media.SoundPool;
import android.opengl.GLSurfaceView;
import android.os.Build;
import android.os.Bundle;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.Toast;

import java.io.InputStream;

public final class MainActivity extends Activity implements HudView.Host {
    private GLSurfaceView gl;
    private GameRenderer rend;
    private HudView hud;
    private SharedPreferences sp;
    private SoundPool pool;
    private int engSound = -1, crashSound = -1, engStream = 0;
    private boolean engReady = false, soundOn = true;
    private MediaPlayer radio, menuTheme;
    private boolean menuThemeOn = true;
    private int radioIdx = -1;
    private int lastCrash = 0, lastSavedCr = 0;
    private long lastCrSave = 0L;
    private volatile Sim sim;
    private static final String[] RADIO = {"Apex FM", "Nova Beat", "Chill Lane"};

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if (Build.VERSION.SDK_INT >= 28) {
            WindowManager.LayoutParams lp = getWindow().getAttributes();
            lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            getWindow().setAttributes(lp);
        }
        WindowManager.LayoutParams rl = getWindow().getAttributes();
        rl.preferredRefreshRate = 120f;
        getWindow().setAttributes(rl);
        sp = getSharedPreferences("apx", MODE_PRIVATE);
        soundOn = sp.getBoolean("sound", true);
        ActivityManager am = (ActivityManager) getSystemService(ACTIVITY_SERVICE);
        if (am != null && am.getDeviceConfigurationInfo().reqGlEsVersion < 0x30000) {
            Toast.makeText(this, "This game needs OpenGL ES 3.0", Toast.LENGTH_LONG).show();
            finish();
            return;
        }
        rend = new GameRenderer(getAssets());
        rend.look = 2; sp.edit().putInt("look", 2).apply();
        rend.todMode = 3; sp.edit().putInt("tod", 3).apply();
        rend.qualitySetting = 4; sp.edit().putInt("quality", 4).apply();
        gl = new GLSurfaceView(this);
        gl.setEGLContextClientVersion(3);
        gl.setEGLConfigChooser(8, 8, 8, 8, 0, 0);
        gl.setPreserveEGLContextOnPause(true);
        gl.setRenderer(rend);
        gl.setRenderMode(GLSurfaceView.RENDERMODE_CONTINUOUSLY);
        hud = new HudView(this, sp, this, rend);
        FrameLayout root = new FrameLayout(this);
        root.addView(gl);
        root.addView(hud);
        setContentView(root);
        initSound();
        startMenuTheme();
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    InputStream in = getAssets().open("world.bin");
                    WorldData w = WorldData.load(in);
                    Sim s = new Sim(w, 85, 280);
                    s.carSpec = sp.getInt("car", 0) % Sim.VEHICLE_COUNT;
                    s.carColor = sp.getInt("col", 0) % 8;
                    s.charPreset = sp.getInt("char", 0) % 8;
                    s.playerName = sp.getString("pname", "Driver");
                    s.credits = sp.getInt("credits", 0);
                    s.loadDone(sp.getString("mdone", ""));
                    Bitmap map = null;
                    try {
                        InputStream mi = getAssets().open("map.png");
                        map = BitmapFactory.decodeStream(mi);
                        mi.close();
                    } catch (Exception ignored) { }
                    sim = s;
                    hud.setMap(map);
                    try { InputStream si = getAssets().open("settings_bg.png"); hud.setSettingsBg(BitmapFactory.decodeStream(si)); si.close(); } catch (Exception ignored) { }
                    hud.setGame(w, s);
                    rend.setGame(w, s);
                } catch (final Throwable t) {
                    runOnUiThread(new Runnable() { @Override public void run() {
                        Toast.makeText(MainActivity.this, "Load failed: " + t, Toast.LENGTH_LONG).show(); } });
                }
            }
        }, "world-loader").start();
    }

    private void initSound() {
        try {
            AudioAttributes aa = new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_GAME)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build();
            pool = new SoundPool.Builder().setMaxStreams(4).setAudioAttributes(aa).build();
            pool.setOnLoadCompleteListener(new SoundPool.OnLoadCompleteListener() {
                @Override public void onLoadComplete(SoundPool p, int id, int status) {
                    if (id == engSound && status == 0) {
                        engStream = p.play(engSound, 0f, 0f, 1, -1, 1f);
                        engReady = true;
                    }
                }
            });
            engSound = pool.load(getAssets().openFd("engine.wav"), 1);
            crashSound = pool.load(getAssets().openFd("crash.wav"), 1);
        } catch (Throwable t) {
            pool = null;
        }
    }

    // ---------------------------------------------------------------- HudView.Host
    @Override public void onFrame() {
        Sim s = sim;
        if (s == null) return;
        if (pool != null && engReady) {
            float v = (soundOn && !hud.isMenuOpen()) ? 0.15f + 0.55f * Math.min(1f, Math.abs(s.speed) / 60f) : 0f;
            float rate = Math.max(0.5f, Math.min(2.0f, 0.6f + Math.min(Math.abs(s.speed), 80f) / 80f * 1.4f));
            pool.setVolume(engStream, v, v);
            pool.setRate(engStream, rate);
        }
        int cc = s.crashCount;
        if (cc != lastCrash) {
            lastCrash = cc;
            if (pool != null && soundOn && crashSound >= 0) pool.play(crashSound, 0.8f, 0.8f, 1, 0, 1f);
        }
        if (s.credits != lastSavedCr && (System.currentTimeMillis() - lastCrSave > 3000L)) {
            lastSavedCr = s.credits; lastCrSave = System.currentTimeMillis();
            sp.edit().putInt("credits", lastSavedCr).putString("mdone", s.saveDone()).apply();
        }
    }

    @Override public void setSound(boolean on) {
        soundOn = on;
        try { if (radio != null) { float v = on ? 0.6f : 0f; radio.setVolume(v, v); } } catch (Exception ignored) { }
        try { if (menuTheme != null) { float v = (on && menuThemeOn) ? 0.65f : 0f; menuTheme.setVolume(v, v); } } catch (Exception ignored) { }
    }

    @Override public void toggleRadio() {
        stopRadio();
        radioIdx++;
        if (radioIdx > 2) radioIdx = -1;
        if (radioIdx >= 0) startRadio(radioIdx);
    }

    @Override public String radioName() { return radioIdx < 0 ? "" : RADIO[radioIdx]; }

    private void startRadio(int i) {
        try {
            AssetFileDescriptor afd = getAssets().openFd("radio_" + i + ".wav");
            radio = new MediaPlayer();
            radio.setDataSource(afd.getFileDescriptor(), afd.getStartOffset(), afd.getLength());
            afd.close();
            radio.setLooping(true);
            float v = soundOn ? 0.6f : 0f;
            radio.setVolume(v, v);
            radio.prepare();
            radio.start();
        } catch (Throwable t) {
            radio = null; radioIdx = -1;
            Toast.makeText(this, "Radio unavailable: " + t, Toast.LENGTH_SHORT).show();
        }
    }

    private void stopRadio() {
        try { if (radio != null) { radio.stop(); radio.release(); } } catch (Exception ignored) { }
        radio = null;
    }

    @Override public void setMenuMusic(boolean on) {
        menuThemeOn = on;
        try {
            if (on) {
                if (menuTheme == null) startMenuTheme();
                else if (soundOn) { menuTheme.setVolume(0.65f, 0.65f); if (!menuTheme.isPlaying()) menuTheme.start(); }
            } else if (menuTheme != null) {
                menuTheme.setVolume(0f, 0f);
                if (menuTheme.isPlaying()) menuTheme.pause();
            }
        } catch (Exception ignored) { }
    }

    private void startMenuTheme() {
        String[] names = {"menu_theme.mp3", "menu_theme.wav", "menu_theme.ogg", "menu_theme.m4a"};
        for (String nm : names) {
            try {
                AssetFileDescriptor afd = getAssets().openFd(nm);
                menuTheme = new MediaPlayer();
                menuTheme.setDataSource(afd.getFileDescriptor(), afd.getStartOffset(), afd.getLength());
                afd.close();
                menuTheme.setLooping(true);
                float v = (soundOn && menuThemeOn) ? 0.70f : 0f;
                menuTheme.setVolume(v, v);
                menuTheme.prepare();
                if (menuThemeOn && soundOn) menuTheme.start();
                return;
            } catch (Throwable ignored) { menuTheme = null; }
        }
    }

    @Override public void editPlayerName() {
        runOnUiThread(new Runnable() {
            @Override public void run() {
                final Sim s = sim;
                if (s == null) return;
                final EditText et = new EditText(MainActivity.this);
                et.setSingleLine(true);
                et.setText(s.playerName);
                et.setSelection(et.getText().length());
                new AlertDialog.Builder(MainActivity.this)
                    .setTitle("Character Name")
                    .setView(et)
                    .setPositiveButton("Save", new DialogInterface.OnClickListener() {
                        @Override public void onClick(DialogInterface d, int w) {
                            String n = et.getText().toString().trim();
                            if (n.isEmpty()) n = "Driver";
                            if (n.length() > 16) n = n.substring(0, 16);
                            s.playerName = n;
                            sp.edit().putString("pname", n).apply();
                        }
                    })
                    .setNegativeButton("Cancel", null)
                    .show();
            }
        });
    }

    @Override public void quit() { finish(); }

    // ---------------------------------------------------------------- lifecycle
    private void immersive() {
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE
            | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
            | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
    }

    @Override public void onWindowFocusChanged(boolean f) { super.onWindowFocusChanged(f); if (f) immersive(); }

    @Override protected void onResume() { super.onResume(); if (gl == null) return; gl.onResume(); immersive(); try { if (radio != null) radio.start(); } catch (Exception ignored) { }
        try { if (menuTheme != null && menuThemeOn && soundOn) menuTheme.start(); } catch (Exception ignored) { } }

    @Override protected void onPause() {
        super.onPause();
        if (gl == null) return;
        hud.openMenuIfPlaying();
        gl.onPause();
        try { if (radio != null) radio.pause(); } catch (Exception ignored) { }
        try { if (menuTheme != null && menuTheme.isPlaying()) menuTheme.pause(); } catch (Exception ignored) { }
        try { if (pool != null && engReady) pool.setVolume(engStream, 0f, 0f); } catch (Exception ignored) { }
    }

    @Override protected void onDestroy() {
        super.onDestroy();
        stopRadio();
        try { if (menuTheme != null) { menuTheme.stop(); menuTheme.release(); menuTheme = null; } } catch (Exception ignored) { }
        if (pool != null) pool.release();
    }

    @Override public void onBackPressed() {
        if (hud == null || !hud.onBack()) super.onBackPressed();
    }
}
