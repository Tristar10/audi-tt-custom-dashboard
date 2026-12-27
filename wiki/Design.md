# Design ideas and philosophy

What the dashboard tries to be, and the rules that came out of building it. The
[Telemetry](Telemetry.md) page has each decision with its date and car test.

## 1. Read it in a glance

When driving hard there is no time to read numbers. The three things needed mid-corner are the
biggest and in the middle: **gear, rpm and the shift point**.

- Everything sits on the cockpit's centre line. The rev strip runs across the whole view.
- Colour carries the meaning: the strip fills white, then amber, then red past the shift point.
  The strip and the shift lights flash together at the limiter ([tele10](Telemetry.md#earlier-tele10)).
- Shift lights and colour build-up start at 5000 rpm in both views
  ([tele40](Telemetry.md#tele40-lights-from-5000-shift-sound-at-6200-drive-select-2026-12-03)).
- Red is an accent, not a background. The look was made thinner and lighter after comparing it with
  the stock cockpit ([tele9](Telemetry.md#earlier-tele9)).

## 2. Hear it, don't look

The **shift buzzer** says "shift now" without taking the eyes off the road
([tele39](Telemetry.md#tele39-shift-sound-2026-12-02)).

- It plays straight into the head unit's audio channel whenever the boards are linked, in any drive
  mode. (The first version, through the ringtone player, was armed only in Dynamic with Tiptronic,
  because it had to hold an audio connection open.)
- It starts early by the measured delay of the sound path, so it is heard at the shift point, not at
  the limiter ([tele55](Telemetry.md#tele55-lead-time-and-the-direct-ann2-sound-2026-12-05)).

## 3. Control without a phone

Haldex presets, mode and lock come from the steering-wheel scroll wheel
([tele17](Telemetry.md#earlier-tele17)):

- double press (wheel or mute button) switches the view, rolling changes pages;
- the Haldex control is a pop-up over an unchanged screen ([tele18](Telemetry.md#earlier-tele18)),
  and each command is answered by the board, so the screen shows what the Haldex really does.

## 4. Respect the stock cockpit

- **Stay clear of the stock dials.** The layout is fitted to what the cluster leaves visible, from my
  own clip guides ([tele25](Telemetry.md#tele25)). In the Sport view only the left panel is ours.
- **The car's own warnings stay on top.** Oil pressure, traction and drive-select pop-ups and the tab
  bar are drawn above the dashboard.
- **Hide, don't kill.** The stock map rests behind the view and comes back at once
  ([tele62](Telemetry.md#tele62-the-stock-map-rests-behind-the-view-2026-12-16-car-tested-this-was-the-lost-frames)).
- **New things float on top.** A banner or pop-up goes over the approved layout; the layout is not
  rearranged for it ([tele26](Telemetry.md#tele26)).

## 5. Change as little as possible

- The jar changes two stock methods, and only to watch: when the MMI has started, and which view is up
  ([Build and test](Build-and-test.md)). No stock class is replaced.
- Stock libraries and programs are never moved or replaced.
- The engine board only listens on the powertrain CAN (its default); it does not send there.
- Each value has one sending board ([tele47](Telemetry.md#tele47-one-owner-board-per-channel-2026-12-04)).

## 6. Real values, shown fast

- What arrives is what is shown: no smoothing that would lag behind the engine (a glide and a
  catch-up were tried and switched off,
  [tele51](Telemetry.md#tele51-catch-up-instead-of-the-glide-2026-12-04-off-by-default)).
- The picture is drawn natively with GLES2; the Java side only lays it out
  ([ttvlive](Telemetry.md#ttvlive--tele60-the-whole-view-native-2026-12-16)).
- Speed is measured on the road, not guessed: about 47 pictures a second, 11-13 ms from arrival to
  screen ([drive 2](Telemetry.md#drive-2-on-2026-12-17-tele64-openhaldex-v1165-engine-board-v0136)).

## 7. Made for my car, and fun

- Inspirations: the FL5 Civic Type R's +R screen (the autocross view and the flat boost bar), Audi's
  RS performance layout (thin and delicate), the OpenHaldex app's drivetrain card (the Haldex page)
  and the launch screens of performance cars (the launch banner).
- Personal theme: character art at the sides, and the Haldex page drawn on my car's own livery from
  above.

## 8. How it was built

- **Render first.** Every look is rendered in the simulator with the car's own layout, checked, and
  approved before a build ([tele25](Telemetry.md#tele25)).
- **Animate only when it can't distract.** The long start animation plays in P or N; in gear only a short outline does, and
  the moving background stops when the car moves off ([tele68](Telemetry.md#tele68-the-cut-off-found-livery-scene-still-background-while-driving-rev-strip-clear-of-the-dials-2026-12-23-on-the-car)).
- **One considered build per change**, tested on the car with a kit and its log.
- **Safe tests.** Parked tests and demo rev sweeps instead of redline pulls on the street
  ([tele54](Telemetry.md#tele54-demo-sweep-through-the-shift-sound-path-quiet-shift-sound-flash-on-its-switch-moments-2026-12-05)).
- **Everything is written down**, dead ends included, in the [Telemetry](Telemetry.md) page.
