# TODO — Auto sensitivity / session peak

Goal: avoid “still at max” after moving away from a stronger dazzle, by measuring headroom and tuning bar/beeps to the session peak.

## Open

- [x] Reduce camera saturation during detect: exposure is now a manual 3-level button (Normal / Low / Very low) on the detect screen (default Very low); no automatic dimming
- [ ] End discovery session after ~10 seconds with no detection (today: 30s)

## Notes

- Raising the numeric 0..1 ceiling alone does not help once the sensor/score is already clipped.
- Session-gap change alone does not fix saturation at the top of the scale.

# TODO — Idle sleep on Detect (battery)

Goal: when the phone rests (or sits in a pocket) for a while, keep the app running but save battery: dim the screen, release the camera, stop analysis, beeps and haptics. Resume on a lift/movement, a pocket exit, or a double-tap.

Decisions:
- Still = low sensor noise for `idleSleepSeconds` (default 10, options Off / 10 / 20 / 30 / 60). Works in any orientation (flat, upright, tilted).
- Wake = deviation from the rest reading held for ~400 ms (ignores single spikes). Double-tap always wakes.
- Pocket = proximity near + ambient light at or below ~5 lux for ~3 s. Motion does not wake a pocket sleep; the phone leaving the pocket (proximity far) does.
- Never sleep while a beam is detected, a beep/tone plays, or calibration runs.
- Manual dim (pocket mode) and idle sleep combine: waking from idle restores the manual dim state as it was.
- Motion sensitivity: one 0..100 slider (default 50) that tunes both the still and wake thresholds.

## Done (code; thresholds are initial estimates)

- [x] `:detection`: pure `IdleStateMachine` with injected `Clock` and unit tests, `IdleModel` maps settings to thresholds (SSOT), same pattern as `BeepStateMachine`
- [x] Gyroscope counts as motion (rotation barely changes linear acceleration)
- [x] `app`: `MotionMonitor` wraps `SensorManager` (accelerometer, gyroscope, proximity, light), registered only while Detect is active
- [x] `DetectViewModel`: `idle` flag in `DetectSessionState`; idle = `beepEngine.stop()` + `analyzer.clear()`; wake = `recalibrate()` + `beepEngine.start()`; idle is blocked while a beam is detected, a beep plays, or calibration runs
- [x] `DetectScreen`: camera unbound while idle and rebound on wake; idle reuses `PocketOverlay` for the dim layer (back stays usable unless manual pocket dim is on)
- [x] Settings: `idleSleepSeconds` (default 10), `motionSensitivity` (default 50), `pocketSleep` (default on); strings in `values` and `values-iw`; Help entries added
- [x] Do not switch the system screen off: the screen dims with the existing overlay and `KeepScreenOn` stays

## Open

- [ ] Measure battery A/B (30 min resting, with and without the mode) before tuning defaults; the savings figures so far are estimates
- [ ] Tune the motion thresholds and the sensitivity default (50) on a real device, including a hand-held steady aim (must not sleep while searching)
- [ ] Tune the pocket thresholds (lux 5, hold 3 s) on a real device; check that the proximity sensor reports only near/far on that phone
- [ ] Phones without a proximity or light sensor: pocket sleep is inactive, still sleep still works (verify on one such device if available)
