# Painting performance checks

Baseline is v0.7.0 (8d79390). Android scenarios use the isolated Android 14 emulator.

## 1. add opt-in paint diagnostics

Long-press the version in studio Settings to toggle the overlay. It samples draw callbacks, CPU frame submission, pen move and brush calls, the last input queue depth (points or wet batches), visible tile count, upload bytes per half-second window and JVM heap. GPU completion and physical stylus latency are outside these counters. Verified 952 JVM tests and 24 Android GL and editor tests using host graphics after the software emulator disconnected.

## 2. stress sparse canvases and benchmark live blur

The 8192² sparse tests exercise a stroke crossing seams, alternate input grouping and a 512 px brush with two undo/redo cycles. A 2048² eight-layer fixture edits 40 × 40 pixels on one tile. After warm-up, full blur rebuilds took 147.18, 88.29 and 85.17 ms using two threads. Run ./gradlew :core:test --tests '*LargeCanvas*' --rerun and inspect core/build/large-canvas.txt. Timings are diagnostic only. All 955 JVM checks and both debug builds passed.
