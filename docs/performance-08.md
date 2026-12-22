# Painting performance checks

Baseline is v0.7.0 (8d79390). Android scenarios use the isolated Android 14 emulator.

## 1. add opt-in paint diagnostics

Long-press the version in studio Settings to toggle the overlay. It samples draw callbacks, CPU frame submission, pen move and brush calls, the last input queue depth (points or wet batches), visible tile count, upload bytes per half-second window and JVM heap. GPU completion and physical stylus latency are outside these counters. Verified 952 JVM tests and 24 Android GL and editor tests using host graphics after the software emulator disconnected.
