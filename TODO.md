# TODO — Auto sensitivity / session peak

Goal: avoid “still at max” after moving away from a stronger dazzle, by measuring headroom and tuning bar/beeps to the session peak.

## Open

- [x] Reduce camera saturation during detect: exposure is now a manual 3-level button (Normal / Low / Very low) on the detect screen (default Very low); no automatic dimming
- [ ] Calibrate bar + beeps to the session peak (`full` = strongest measured intensity in the session); weaker positions fall below max automatically
- [ ] End discovery session after ~10 seconds with no detection (today: 30s)

## Notes

- Raising the numeric 0..1 ceiling alone does not help once the sensor/score is already clipped.
- Session-gap change alone does not fix saturation at the top of the scale.

# TODO — Idle sleep on Detect (battery)

Goal: when the phone is still for a while, keep the app running but save battery: dim the screen to minimum, unbind the camera, stop analysis, beeps and haptics. Resume on motion or touch.

## Open

- [ ] Measure battery A/B (30 min sitting, with and without the mode) before tuning defaults; the savings figures so far are estimates
- [ ] `:detection`: pure `IdleStateMachine` (accel + gyro magnitude, beam-present flag, injected `Clock`) with unit tests, same pattern as `BeepStateMachine`
- [ ] Gyroscope is required: rotating the phone barely changes linear acceleration, so pans must count as motion
- [ ] Never enter idle while a beam is detected, the beep/tone is active, or calibration is running
- [ ] `app`: `MotionMonitor` wrapping `SensorManager` (`TYPE_LINEAR_ACCELERATION`, `TYPE_GYROSCOPE`), registered only while Detect is active
- [ ] `DetectViewModel`: `idle` flag in `DetectSessionState`; enter idle = `beepEngine.stop()` + `analyzer.clear()`; leave idle = `recalibrate()` + `beepEngine.start()`
- [ ] `DetectScreen`: bind/unbind the camera on the `idle` flag (today it binds once per camera facing); reuse `PocketOverlay` for the dim layer
- [ ] Wake on motion or on any touch on the screen
- [ ] Setting `AppSettings.idleSleepSeconds` (Off / 10 / 15 / 30 / 60, default 15), strings in `values` and `values-iw`
- [ ] Tune motion thresholds on a real device
- [ ] Do not switch the system screen off: the app cannot wake the screen on motion, and a screen-off Activity stops the camera
