# TODO — Auto sensitivity / session peak

Goal: avoid “still at max” after moving away from a stronger dazzle, by measuring headroom and tuning bar/beeps to the session peak.

## Open

- [ ] Reduce camera saturation during detect (use/enforce low exposure) so a stronger dazzle can still measure higher than a weaker one
- [ ] Calibrate bar + beeps to the session peak (`full` = strongest measured intensity in the session); weaker positions fall below max automatically
- [ ] End discovery session after ~10 seconds with no detection (today: 30s)

## Notes

- Raising the numeric 0..1 ceiling alone does not help once the sensor/score is already clipped.
- Session-gap change alone does not fix saturation at the top of the scale.
