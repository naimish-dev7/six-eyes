# SIX-EYES // VISION OS

Project #15 — Real-Time Spatial Vision & Touchless Phone Control.

## Modules

- `/web` — Self-contained single-file `index.html` Spatial Vision Cam (MediaPipe SelfieSegmentation + Hands + Web Audio API, `CALIBRATE` room plate, `FLOCK` obsidian geometric birds burst, `DISSOLVE` curl-noise ash/gold embers, `TELEMETRY` 1px skeleton HUD, `REC` shutter via `MediaRecorder`).
- `/android-bridge` — `SixEyesBridge` Kotlin Android app (`minSdk 26`, `targetSdk 34`, CameraX + MediaPipe `hand_landmarker.task` + `SixEyesAccessibilityService`) for system-wide touchless phone control via a floating camera bubble.
