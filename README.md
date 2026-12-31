APEX RUSH - native Android build (no Godot, no Gradle)  -  "flagship" renderer
Built in Termux on the Redmi Note 7 with the toolchain you already have:
openjdk-17, ~/android-sdk (android-34 + build-tools 36.0.0), native aapt2, python3.

Build:   sh build.sh
Install: termux-open ApexRush.apk

Needs OpenGL ES 3.0 (Note 7, POCO M3, S-series: all fine).

Graphics (pause menu > Settings > Graphics, or top-row TIME button for the time of day)
  Auto picks a tier from the GPU:  Adreno 700+/Xclipse/Immortalis = Ultra,  640+ = High,  600+ = Medium,  older = Low
  Low     no shadows, no bloom, 75% resolution
  Medium  1024 shadows, bloom, 85% resolution
  High    2048 shadows, bloom, FXAA
  Ultra   3072 shadows, bloom, FXAA, 18k-vertex cars, wide draw distance
Time of day: Auto cycle (a full day takes about 12 minutes), Morning, Noon, Sunset, Night.
Turn on "FPS counter" in Settings to see fps + which tier is active. A red message in the middle
of the screen means a shader failed on your GPU - send me that text.

Controls (landscape, phones and tablets)
  left half of the screen  floating steering stick
  GAS / BRAKE / DRIFT      bottom right
  top row                  II pause | MAP | LOOK (9 looks) | CAR | COL (8 paints) | FM radio | TIME
  Back button              pause menu

Layout
  src/com/sourin/apexrush/  WorldData, Sim (physics/traffic/people), SkyModel (sun/moon/sky), GameRenderer (GLES 3.0), HudView, MainActivity
  assets/shaders/           the GLSL files (edit them freely, no rebuild of the world needed)
  assets/world.bin          baked 4-city world (python3 tools/export_assets.py re-bakes it)
Package id com.sourin.apexrush, minSdk 24, targetSdk 34, debug-signed.
