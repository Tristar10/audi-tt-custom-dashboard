# OpenHaldex telemetry

[Home](Home.md)

Live car data from the OpenHaldex ESP32, sent over the MMI Wi-Fi hotspot and shown as text on
the cockpit map area, like a second AltScreen page.

## Goal (user, 2026-11-22)

- **Autocross view instead of the map** (user, 2026-11-23): when it is on, no map shows and the
  information fills the cockpit, keeping clear of the stock dials. A **double press** on the scroll
  wheel switches it on and off.
- **Classic (large) view:** the rev counter and shift light big and in the centre.
- **Sport (small) view:** only gear and engine information for now.
- **First milestone: the link.** OpenHaldex connects to the MMI and basic data arrives. The UI
  comes after that.

## State

| Step | State |
|---|---|
| How the MMI's Wi-Fi works | Found in the firmware (below) |
| Head-unit test tool `ttlink` | Built for QNX; tested on the PC against the laptop sender: 81 datagrams, 0 lost, acks back, wrong key rejected. Builds on macOS too |
| Sender in OpenHaldex-S3 (`mmi_link.cpp`) | OpenHaldex branch `one-board-ble`, v1.1.15 (BLE + MMI link on one board, ~86 KB RAM free). Bench-tested on the Mac over a Mac hotspot against OpenHaldex's `mmi_sim.py`: 20 Hz, 0 lost. v1.1.15 fixed a bug where the link never counted as up, so older builds stayed at 1 probe a second |
| Presets from the MMI | Works on the Mac bench (apply preset 2: ok, channel 22 follows). `ttlink -a` tested on the PC against `gauge-send.py --presets`; in the car the wheel pop-up applies presets on the real board |
| MMI hotspot gateway | Without a mobile data connection the hotspot hands out no gateway (below). OpenHaldex v1.1.16 falls back to (own address & netmask) \| 1 = `10.173.189.1` and accepts replies only from there. Builds and runs |
| Link in the car | Works: about 46 frames/s on the road (2026-12-17, [drive 2](#drive-2-on-2026-12-17-tele64-openhaldex-v1165-engine-board-v0136)) |
| Autocross view on the cockpit | Works, drawn natively by `ttvlive` ([tele60](#ttvlive--tele60-the-whole-view-native-2026-12-16)) and switched with a double press on the wheel or the mute button; [tele71](#tele71-the-same-dashboard-on-altscreen-v68-2026-12-24-works-on-the-car) is in the car |

## Where the data comes from

OpenHaldex-S3 already decodes the chassis CAN with its built-in VW DBC tables (the `received_*`
values its RaceChrono feed uses). The MMI link reads those same values, so nothing new is decoded
on the ESP32.

One board does everything (OpenHaldex branch `one-board-ble`, user decision 2026-11-22):

- **BLE:** RaceChrono (DIY BLE) and the OpenHaldex iOS app, which replaces the web page.
- **Wi-Fi:** only the client link to the MMI hotspot. OpenHaldex's own access point, web page and
  RC3 server are compiled out (`OH_ENABLE_WEB=0`). The hotspot SSID and password are set in the
  app; without them Wi-Fi stays off.
- Measured on the T-2CAN: about 96 KB internal RAM free, never below 93 KB over 13 minutes with
  RaceChrono and the app both connected. With the AP and web page still on it fell to 4 KB.

## Which side is the access point

The MMI is the access point and OpenHaldex joins it as a client. The stock firmware is built
for that:

- The Wi-Fi interface is `uap0`, a Marvell **micro-AP**. `uaputl sta_list` on the head unit lists
  connected clients. A DHCP server hands out addresses.
- The stock firewall (`/mnt/system/etc/pf.conf`, WLAN section) already passes from hotspot
  clients to the head unit:
  - ICMP, so ping works;
  - DNS;
  - TCP 49152 and **UDP 49153-49162**;
  - EXLAP TCP 25010 and UDP 28500.

  Everything else to the head unit is blocked (`block in quick on $wlan_if from any to ($wlan_if)`).
  Outbound is open (`pass out quick on $wlan_if all keep state`), so acks and preset commands to
  the ESP32's port go out. `ttlink` uses UDP **49160**, so **no firewall change is needed**.
- The head unit's hotspot address is fixed: `uap0` is **10.173.189.1/24** (`ifconfig uap0
  10.173.189.1` in the startup script). dnsmasq leases 10.173.189.10-99.
- **No gateway without internet.** At boot the startup script writes `3` (DHCP router option,
  empty) to `/tmp/dhcp.opts`, so dnsmasq gives clients **no default gateway**. A script in the app
  image removes that file only when the MMI has an internet connection (or the flag file
  `/eso/hmi/uselocalnet` exists). Without a data plan the ESP32's gateway is `0.0.0.0`.
  OpenHaldex therefore falls back to 10.173.189.1 when it has no gateway (v1.1.16, "No gateway"
  in its `docs/MMI_LINK.md`). Touching `uselocalnet` on the MMI is not the plan: it is persistent and its
  other effects are unknown.
- The reverse (ESP32 as access point, MMI as client) would need the MMI's client mode. The
  firmware contains `wpa_supplicant`, but nothing shows the MMI using a Wi-Fi client mode, so this
  is not the plan.
- The ESP32 sends to its gateway address, which is the MMI, so no IP address is configured. With
  no gateway (no internet, above) it uses 10.173.189.1. It accepts acks and commands only from that
  address; `ttlink` answers from `uap0`, which is that address.
- Until the head unit answers, OpenHaldex sends one probe a second; with acks it streams at
  20 Hz. A home router on the client side never gets the full stream.
- With OpenHaldex's own AP compiled out, the hotspot subnet no longer matters.

**Photos:** The MMI's connection manager (Wi-Fi hotspot settings).

<p>
<a href="images/telemetry/2026-11-24-which-side-is-the-access-poi-1.jpg"><img src="images/telemetry/2026-11-24-which-side-is-the-access-poi-1.jpg" width="32%"></a>
</p>

## Link protocol

All fields big-endian.

**TTG1, ESP32 to head unit, 20 Hz.** Header, then N entries of 6 bytes:

| Offset | Size | Field |
|---|---|---|
| 0 | 4 | `TTG1` |
| 4 | 4 | Key, u32 (`-k` on ttlink) |
| 8 | 2 | Sequence number, u16 |
| 10 | 1 | Flags |
| 11 | 1 | Entry count N |
| 12 + 6i | 2 | Channel id, u16 |
| 14 + 6i | 4 | Value × 1000, s32, SI units |

Only fresh values are sent.

**TTA1, head unit to ESP32, 20 bytes:** `TTA1`, the echoed sequence number, received count, lost
count, head-unit uptime. The ESP32 uses it for round-trip time and loss.

Channels:

| Id | Value | Id | Value |
|---|---|---|---|
| 1 | rpm | 11 | Haldex actual % |
| 2 | speed km/h | 12 | OpenHaldex mode |
| 3 | pedal % | 13 | gear |
| 4 | torque Nm | 14 | lateral g |
| 5 | coolant °C | 15 | longitudinal g |
| 6 | oil °C | 16 | DSG oil °C |
| 7 | intake °C | 17 | battery V |
| 8 | boost kPa | 60 | ESP32 uptime (sent automatically) |
| 9 | lambda | 61 | RSSI dBm (sent automatically) |
| 10 | Haldex request % | 62 | datagrams sent (sent automatically) |

Also 18 oil pressure bar, 19 Haldex clutch °C, 20 steering angle ° (**right positive**, left
negative), 21 brake pressure bar, 22 active preset id (255 = none).
OpenHaldex does not send 9, 14, 15 or 17 (no source on the bus yet). Full source mapping:
`docs/MMI_LINK.md` in OpenHaldex-S3.

They are defined in `ttlink.c`, `gauge-send.py` and OpenHaldex `mmi_link.cpp`; change all three together.

**Gear (from OpenHaldex v1.1.27 / PT board v0.1.5, 2026-11-30).** MO_Istgang was always 0 on this
car (S tronic), so channel 13 read 0 until then and the gear showed N. Now channel 13 is
GE_Zielgang (Getriebe_11, 0x0AD): 0 in P/N, 1-7 forward (1 also at a stop in D/S), 8 = R. New
channel 31 is the selector GE_Fahrstufe: 5 P, 6 R, 7 N, 8 D, 9 S, 0 briefly between positions.
tele33 shows R for ch 31 = 6 or ch 13 = 8, P or N from ch 31 when ch 13 = 0, else the number.
Per-gear shift points use 1-7 only.

**Two senders (tele33).** OpenHaldex sends with the key from `tele-key` (default 0); the
powertrain board (`mqbtelemetryreader`, listen-only on the powertrain CAN) with key + 1. Same
ports, probing and TTA1, acked at each sender's own address and port with its own rx/lost. The
powertrain board sends 1, 3, 5, 6, 7, 8, 13, 18, 31 and **30 = engine actual torque Nm**
(MO_Mom_Ist_Summe; 4 stays DSG input torque), each only while fresh (< 500 ms), and keepalives
with no entries. Per channel the head unit uses the powertrain value while that board carried
that channel in the last 1.5 s, else OpenHaldex's (until tele46; tele47 reads each channel only from
its owner board). TTC1 commands go only to OpenHaldex.

**TTQ1 stats query (tele33).** Any hotspot client sends the 4 bytes `TTQ1` to the receiver's
port and gets one datagram: `TTS1` followed by JSON (meant for OpenHaldex to pass on to its phone
app):

```
{"v":1,"up":ms,"port":49162,"bad":n,
 "senders":[{"slot":0,"key":0,"ip":"10.173.189.x","port":p,"rx":n,"lost":n,"seq":n,"age":ms,"hz":n,"flags":n},...],
 "ch":[[id,slot,value*1000,age ms],...]}
```

Slot 0 = OpenHaldex, 1 = powertrain board. Senders never seen are left out; channels only while
younger than 10 s.

## Presets

The MMI switches OpenHaldex between **presets**, not raw modes. A preset is a named bundle kept on
OpenHaldex: a mode, optionally a map file, and optionally its gates (`docs/PRESETS.md` in
OpenHaldex-S3). The head unit hardcodes none of it; it shows whatever catalog OpenHaldex sends.
Applying is safe while driving: every preset's map is preloaded into PSRAM and swapped in at once,
with no file access. OpenHaldex refuses during calibration or CAN View capture.

Defaults until the user picks: 1 Street (stock), 2 Autocross (aggressive map), 3 Launch (50:50),
4 Wet (conservative map), 5 FWD. At most 8.

Same socket and key as TTG1, big-endian:

| Message | Direction | Content |
|---|---|---|
| `TTP1` | OpenHaldex to MMI, on link-up, on change, every 5 s | catalog version u16, count, then per preset: id, mode, name length, name (≤ 16 bytes) |
| `TTC1` | MMI to OpenHaldex, to the TTG1 source address | command seq u16, command (1 = apply preset), preset id, catalog version u16. Reusing the seq is a retry and is not applied twice |
| `TTR1` | OpenHaldex to MMI, at once | echoed seq, result, active id, catalog version. Results: 0 ok, 1 catalog version mismatch, 2 unknown preset, 3 calibration running, 4 CAN View capture active, 5 preset map missing, 255 unknown command |

Channel 22 in the TTG1 stream is the real confirmation; a lost TTR1 does no harm. On result 1 the
head unit waits for the next catalog (at most 5 s).

`ttlink` speaks this too: it prints the catalog, `-a 2` applies preset 2 once the catalog is in,
and typing a preset id and Enter while it runs applies that one. It sends each command up to
three times, 500 ms apart, with the same seq. Tested on the PC against `gauge-send.py --presets`
(apply ok, unknown preset, refusal "calibration running", no catalog means no command); the retry
path and the real firmware are not tested yet.

## Files

| File | What |
|---|---|
| `gauges/headunit/ttlink.c` | Head-unit tool: listens on UDP 49160 and logs one summary per second, with `-v` one line per datagram. Acks each datagram, prints the preset catalog, `-a` applies a preset. Log in `/tmp/ttlink.log`. No jar and no HMI restart |
| OpenHaldex-S3 `src/functions/telemetry/mmi_link.cpp` | Sender: runs from `loop()`, no task of its own; reads the decoded CAN values, sends, reads acks; stats in the app's Wi-Fi page (`/api/network`, `mmi`) |
| OpenHaldex-S3 `docs/PRESETS.md`, `scripts/mmi_sim.py` | Preset spec; Python fake head unit for bench tests |
| `gauges/scripts/gauge-send.py` | Laptop stand-in for OpenHaldex, with the same output; `--presets` also plays the preset side |
| `hmi/src/local/tt/TeleStrip.java`, `gauges/tools/StripPreview.java` | tele8: the rev strip painted whole (track and lit pictures); PC preview of the clip cut |

Build `ttlink` (WSL, toolchain image from [Build and test](Build-and-test.md)):

```bash
wsl -d Ubuntu-24.04 -u root -- sh -c 'cd /mnt/c/.../gauges/headunit && docker run --rm -v "$PWD:/w" -w /w mhi2-qnx65-armv7-public:4.9 arm-unknown-nto-qnx6.5.0eabi-gcc -O2 -std=gnu99 -mfloat-abi=softfp ttlink.c -lsocket -o out/ttlink'
```

## Version log (newest first)

One entry per version, car test or finding. Labels in the headings say what was proven on the car.

### RaceChrono log of 2026-12-24 (13 min, tele71 in the car)
Question: does the cockpit link take radio time away from RaceChrono, and are the logged values believable?
- **Rate:** every packet arrives 16.2 times a second, flat over the whole drive. By the engine board's code that is its send
  loop (packets rebuilt every 20 ms or more, a 50 ms check, timers restarted from "now"), not lost Bluetooth slots. Read in
  the code, not timed on the board.
- **Pauses:** 14-24 per packet over 150 ms, about 0.5 % of the time. Cause unknown; neither board logged the drive.
- **Values:** speed within about 1 % of GPS, the four wheels agree, rpm fits the gear, no spikes and no growing delay.
- **Brake pressure** was logged in bar where RaceChrono expects kPa, so it reads 100 times too low. The OpenHaldex guide now
  gives `bytesToInt(raw, 2, 2) * 10`; existing sessions keep the wrong scale.
- **Timing:** the channel that stays at 0 is most likely knock retard; the real ignition timing is in the log.
- **Cockpit at 100 Hz** instead of 50 is a setting on the OpenHaldex board. Its effect on RaceChrono is not measured.

### tele71: the same dashboard on AltScreen v68 (2026-12-24, works on the car)
User: build it on the latest AltScreen. AltScreen `main` (jar v68, supervisor v11) merged into the car's combined jar.
- **From AltScreen:** settings page in the map options with saved choices, AltScreen map on/off without a replug, exit
  numbers from the phone's exit field, Classic turn panel follows the stock window.
- **Dashboard:** no `Tele*.java` changed against tele70. Wheel test passes; the 29 animation scenarios give the same output.
- **Keys:** the settings page uses the wheel's codes (17, 20), which the dashboard keeps while it is up. Switch the dashboard
  off before opening the map options.
- **Kit:** also installs supervisor v11 and the merged `tt.sh`; undo puts back what was there.
- **Car, 2026-12-24:** user after installing: "Everything good". No frame rate was measured.

### tele70: the wheel works on the dashboard again (2026-12-24, on the car as part of tele71)
User on tele69: the wheel no longer rolls to the Haldex page, nor in the OpenHaldex menu. Caused by tele69's stray-roll fix.
- **Cause:** `TeleView.showing()` asked for `shownVisible`, which is only true while the jar's own nodes are up. While ttvlive
  draws they are hidden, so every roll was dropped. The same check had let the wheel's roll and press through to the hidden
  map since tele60.
- **Fix:** `showing()` = telemetry on and the map tab up, the two things the tick draws by. The menu is covered by it too.
- **Test:** real `KeyEvent`/`WheelButtonEvent` objects through `TeleKeys.enqueue`: tele69 fails, tele70 passes (pages, menu,
  other cockpit tab, telemetry off). The 29 animation scenarios are the same as tele69.

### tele69: the long animation in P and N on every page (2026-12-23, on the car: broke the wheel, see tele70)
User on tele68: no long animation any more after a menu theme was installed. The theme (pictures only) was not the cause:
the dashboard stood on the Haldex page, and tele68 played the whole animation only on the main page.
- **Every page:** P or N = whole, all else = short, whatever page is up.
- **Stray rolls:** the wheel's roll reached the page switch whenever telemetry was on, also from other MMI menus; the page then
  changed on the way back. Now only while the view is on screen.
- **Late lever:** after the MMI's start the first animation waits up to 8 s for the engine board's lever position (channel 31 or
  13) while the map shows; tele68 took the short one. A rolling car does not wait.

### tele68: the cut-off found, livery scene, still background while driving, rev strip clear of the dials (2026-12-23, on the car)
The user drove tele67: the animations work, but the ending was missing. Two phone videos showed why.
- **The cut-off.** Both views jumped to the finished dashboard 6.0 s after the start (Classic in the middle of the outline, Sport
  still on the card), and the rev sweep never ran. That is the jar's "no answer" limit: it never saw `ttvlive`'s "NUMBER play".
  `ttvlive` wrote `/tmp/tt-view-anim.new` and renamed it; the car's `/tmp` has no `mkdir` either and very likely no `rename`
  (concluded from the videos and the code, no log). Now it writes the file directly. If the answer still does not come within
  1.5 s, the jar goes by its own clock and lets the animation finish.
- **The clock cannot skip.** A picture that takes longer than 60 ms counts as 60 ms: a slow unit plays it slower, not shorter.
  `ttvlive` also answers "dash" and "done", which the jar follows. All pictures are touched once behind the black before the start.
- **Less drawing.** Until the glass breaks the dashboard behind the animation is not drawn (18 -> 5 draw calls in the opening; all
  1585 compared pictures identical). The videos show very roughly 15-25 pictures/s during the animation.
- **Livery scene** instead of the card, the same in both views: slanted slats of picture and colour shoot in along their slant, the
  names drop down the two colour slats, Kamitsubaki Studio, the rings and Audi Sport under them. Measured against the clip guide.
  Sport's animation is no longer 1 s longer.
- **Which one plays:** P or N standing: the whole one. Everything else, at any speed: the short outline, never straight to the
  dashboard. The last known lever position counts; leaving P or N during the whole one switches to the short one.
- **Moving background only at standstill.** When the car moves off it runs out and fades into the still picture in 0.9 s.
- **Classic layout:** the shift lights stay; the rev strip shares its top line with their frame, its arms are flatter and
  everything below is 12 px lower, so nothing overlaps and the strip clears both stock dials.

### tele67: the gear picks the animation, fade-out on every double press (2026-12-22, on the car: works, ending cut off)
Replaces tele66's "once per ignition" rule.
- **P or N:** the whole one, every time the view comes on; it ends when the car moves off. **In gear, also while driving:** the
  short one, now 2.9 s and without the rev sweep: the lights draw the outline, then the live values come in. The lever is
  channel 31 (5 P, 7 N), else the gear (channel 13), else the speed.
- Until `ttvlive` is up after the MMI's start the view stays away, now also while driving.
- **Fade-out** 1.2 s, also in the middle of a start animation (that one runs on and goes dark). Mute twice also works with the
  OpenHaldex menu open.

### tele66: whole animation once per ignition, fast one after, closing animation (2026-12-22, replaced by tele67)
- **Whole one** the first time the view comes on after the ignition: by itself at the MMI's start, or, if the car was rolling
  then, at the first double press while standing. **Every other time** the fast one: the same ending at twice the speed (1.9 s).
- **Closing** (0.7 s) on a double press off: the fast one backwards into black, then the view goes. Also while driving. Pressed
  again meanwhile, the view stays; switched off during a start animation, it goes at once.
- **How:** both animation bits in the order byte = close. The jar keeps the view on for 780 ms (`TeleStart.closed`), then switches it off.
- **Ignition:** `TeleIgn` listens to the stock `DSIPowerManagement` clamp signal (terminal 15), so a short stop with the MMI
  still up counts too; dips under 2 s do not. Not seen on the car yet; without it the MMI's start counts.

### tele65: start animation, moving background, mute twice (2026-12-22, first seen on the car with tele67)
- **Whole animation** (Classic 9.3 s, Sport 10.3 s, Sport's drawn for the panel left of the big dial): once per MMI start,
  when `ttvlive` comes up (about 30 s in). Until then the dashboard stays away. **Short one** (3.8 s, two lights draw
  the frames): after a double press that switches the view on.
- Not above 3 km/h, with the Haldex menu open, on another page or on coming back from a tab; any of these also ends
  a running one. The shift sound and the power curves only see the real rpm, never the sweep.
- **How:** `TeleStart` puts an order in byte 7 of the frame header (bit 0 moving background, 1 whole, 2 short, 3 go,
  4-7 number) and rpm / 100 in one more byte at the end. `ttvlive` (`ttvstart.h`) loads the pictures one per frame on a
  black screen, starts on "go" and answers in `/tmp/tt-view-anim`; the jar then runs the rev sweep. Order 0 = as before.
- **Moving background:** the theme in layers, faster with the revs. If a frame takes over 25 ms in two 5 s
  reports in a row, it stands still until the view is switched on again (the log says so).
- **Mute twice** (within 600 ms) switches telemetry like the scroll wheel, which stays. Key 21 comes from the stock
  classes; it works on the car. Every mute press is logged.
- **Switches**, at once, no restart: `look.sh start on|off`, `background moving|still`, `keys` (key trace), `mute CODE`.
- The pictures are in `view/start.ttp` (LZ4, made by `gauges/tools/startpack.py`). They are the owner's and not in the
  repository; without the file there is no animation and the background stands still.
- PC checks: the opening scenes match the approved renders exactly, later frames differ slightly; every way to drop it
  tried on the jar's logic; the live loop ran with stand-in display libraries. Not measured: speed on the car.

### dash1: the dashboard-only jar (2026-12-17, PC-checked)
The repository became its own project, so the jar no longer carries the CarPlay port. `tt-dash.jar` holds
only the `Tele*` classes (30) and two stock classes with one call each (see [Build and test](Build-and-test.md)):
`TeleBoot` (start at `setupKDKBackground`, view size and drawing manager from `setViewSize`; it replaces what
`ZoomGate`, `TtPanel` and `RgdBus` gave the dashboard), `TeleLayers` (the layer lists for 61 only: stock lists
when ttvlive is off, no CarPlay layer 60) and `TeleLog` (`/tmp/tt-dash.log`; when the rename to `.1` fails it
starts the file again, as the old log grew past 500 KB). `TeleLayout` is the car's tele64 version (the
launch-timer banner proposal was never approved and stays in the history only).
- Build: verifier and library check clean, no reference to a class missing from the jar or the stock HMI.
  jar sha256 42e0c5c1...; `ttvlive` rebuilt from the repository is byte-identical to the car's (4ccb07fb...).
- Only one of `tt-zoom.jar` (CarPlay port, dashboard included) and `tt-dash.jar` may be in the jar folder.
  The user's car keeps `tt-zoom.jar`, and car tests go on with the tele kits built from that combined jar;
  dashboard changes are made in both repositories.

### Drive 2 on 2026-12-17 (tele64, OpenHaldex v1.1.65, engine board v0.1.36)
- Wheel pop-up proven: PRESET FWD and PRESET STREET, each answered with result 0 within 20 ms.
- 22 min: no receive gap of 500 ms or more from either board, about 750 datagrams per 10 s throughout.
  47.0 pictures/s in, 46.9 drawn (99.8 %), 11 ms. `bt 0` all the time moving.
- This log is drive 2 (about 17:04 to 17:23 Mac time; the MMI clock was about 13 h 27 min off). The MMI started
  again between the drives, so there is no head-unit log of drive 1, where both boards lost the hotspot at
  engine stop and start (start-stop). Drive 2 was clean on all three logs.
- `ttvlive` lacks glyphs for some letters at sizes 13, 16, 24, 28, 32 and for "<" ">" ("not in the pack"): Haldex
  corner and pop-up texts such as LINKED, STREET, FWD may show gaps (the user did not notice any). Needs a fuller TTV1 pack.

### tele64 in the car (2026-12-17): confirmed
- The HMI started `ttvlive` by itself 42 s after its own start (user 0, priority 11) and it ran for 21 minutes,
  with the iPhone plugged in and out twice. User: smooth, also with CarPlay on.
- In the 5 s windows with 40 or more pictures/s in: 45.8 in and 45.4 drawn per s (99 %), 13 ms from arrival to shown.
  The smooth drive with `TEST HOLD` had 48.7 / 47.6 and 13 ms.
- `bt 0` while moving after the start, about 46/s; `bt 1` parked, about 26/s. So the board's own silence works.
- One dropout in motion: nothing from OpenHaldex for 39.1 s as the car set off (board up 783.7 -> 822.9 s, so no
  restart; its seq rose by only 27). The engine board kept sending. After it, 12 minutes without a gap of 500 ms or more.
- Gaps of 6.1 and 12.6 s at the end, parked, as on the drive before (6.0 and 12.6 s).
- The engine board's channel 60 arrives now.
- Not shown by this log: wheel pop-up commands (none used), switching off and coming back.

### tele63: the fast view starts by itself (2026-12-16, confirmed with tele64)

- **`TeleAuto`** (jar, once a second): with `/mnt/app/root/tt/tele-fast` there and telemetry on, it writes
  the order `0 under jar` to `/tmp/tt-view-go` and starts ttvlive through `sh`, in the background.
  Not before 30 s after the HMI's start and 5 s of telemetry: time to switch telemetry off with the wheel
  if this should ever take the MMI down. At most two start tries, and none once ttvlive has run.
- Everything else is as with `ttview.sh`. If ttvlive does not come or goes, the jar draws the view itself.
  The order stays while telemetry is off; ttvlive then shows nothing and the stock lists are back.
- `TeleMap`: no `/tmp/tt-map-rest` now means `hide`; `ttview.sh ... keep` writes the word `keep`.
- **ttvlive:** closes inherited files and sockets first (an HMI restart needs the jar's ports free), sets
  priority 10 and logs the user and the priority it came with. When swaps fail for 5 s (display taken
  away, perhaps standby) it hands the view back to the jar, tries twice a second, and takes over
  again once one works.
- **ttview.sh (ttview6):** `off` = until `on` or the next MMI start; other calls are for tests and the jar goes
  on by itself about 8 s after they end.
- **`fast.sh install | undo`** in the kit checks the hashes, copies beside the old file and swaps it.
- **PC check** (the real `TeleAuto` class, the real script, fake display libraries): start, off, on, by hand
  and back, failing swaps, killed program: one process, one window, never closed.
- **Only the car can show:** whether the HMI may start it (its user and priority), standby and waking up
  with the view on, and the iPhone together with the stock map off.
- **tele64** = tele63 plus ", speed N, bt N" at the end of each 10 s `tele nat` line and each `tele rx gap` line:
  the car's speed, and OpenHaldex's channel 46 (Bluetooth 1 on, 0 silent, - not sent). The once-a-second
  vehicle lines stop after 600, about 10 minutes, so a long drive had no speed in the log.
- `/tmp/tt-rgd.log` was 466 KB on the car although it should be renamed at 256 KB, so the renaming seems not
  to work there. Nothing was lost; at about 200 KB an hour it keeps growing until the MMI restarts.

### Stock map off and OpenHaldex Bluetooth silent: smooth on the road (2026-12-16, car)

- User: "ultra smooth". `ttview.sh 0 under hide`, iPhone unplugged, catch-up off, about 3 minutes of
  driving with short stops.
- While driving (70-160 s in `ttvlive.log`): 48.7 pictures a second came in and 47.6 were drawn (98 %),
  rpm arrival to shown p50 13 ms. The tele62 drive with the map off but Bluetooth on had 27.8 in and 27.3 drawn;
  with the map on 16-20 drawn. After 165 s another layout was up, with fewer changes: 34 a second.
- No receive gap of 500 ms or more while driving; 75 messages a second in all from both boards, every 10 s
  window. The two gaps in the log (6 and 12.6 s) are after the engine was off, both boards at once, no
  sequence number missing.
- OpenHaldex ran v1.1.60 with `TEST HOLD` (Bluetooth held silent by hand). Without the hold, or v1.1.61 or
  later (silent by itself while moving), the data is bunched again.
- The Haldex pop-up was not used: still no proof of its commands in the car.
- Open: longer drives, the iPhone connected, starting without the laptop.

**Photos:** Head-unit screenshot and the ttvlive log from the smooth drive.

<p>
<a href="images/telemetry/2026-12-16-stock-map-off-and-openhaldex-1.jpg"><img src="images/telemetry/2026-12-16-stock-map-off-and-openhaldex-1.jpg" width="32%"></a>
<a href="images/telemetry/2026-12-17-stock-map-off-and-openhaldex-2.jpg"><img src="images/telemetry/2026-12-17-stock-map-off-and-openhaldex-2.jpg" width="32%"></a>
</p>

### tele62: the stock map rests behind the view (2026-12-16, car-tested: this was the lost frames)

- **Why:** frames drop only while the car moves, with or without the iPhone. Layer 19 is in no list
  then, but that only hides the map: nothing in our jar ever told the navigation to stop drawing.
  The manual test in the parking lot (`dc 906 61 16; sc 0 906`) stayed in a list of our own, tele60
  goes back to the HMI's context 10; `ttview.sh 0 hold` is the closest to it today.
- **`TeleMap`** calls the map viewer's own DSI service (OSGi `org.dsi.ifc.map.DSIMapViewerControl`,
  `DEVICE_INSTANCE` 0). The stock classes that hold it are version 49 and stay untouched.
  `hide` = `viewSetVisible(false)`, which stock `Context.showMap(false)` sends; `freeze` =
  `setFrameRateMode(0)`, the interface's "image frozen". Repeated every 2 s while the map tab shows,
  undone as soon as the native view is leaving, or at the next visit to the tab.
- **Switch:** third word of `ttview.sh`: `hide` (default since ttview5), `keep`, `freeze` or `auto`
  (`/tmp/tt-map-rest`; in the tele62 kit's ttview.sh nothing = keep).
  `auto` = 60 s each of keep, hide, keep, freeze. `/tmp/tt-map-rest.log`: every 5 s the seconds since
  ttvlive started (as in `ttvlive.log`), what is in force and the car's speed.
- `ttview.sh` no longer asks for the picture that froze the view for 1.5 s.
- **PC check:** 12 checks with a fake map service (tab changes, end on another tab, auto order,
  everything undone at the end).
- Catch-up (glide) stays off: the user saw the rpm lag behind the engine.
- **Car, one `auto` drive (iPhone unplugged):** speed as the HMI reports it, transition blocks left out.

  | Map | Speed | Frames drawn | Drawn/s | Swap p50 | rpm arrival to shown p50 |
  |---|---|---|---|---|---|
  | keep | 30-37 | 62 % | 18.3 | 37 ms | 65 ms |
  | **hide** | 37-43 | **98 %** | 27.3 | 0 ms | 11 ms |
  | keep | 28-49 | 51 % | 16.0 | 56 ms | 89 ms |
  | freeze | 20-45 | 54 % | 16.2 | 60 ms | 89 ms |
  | keep | 19-32 | 66 % | 19.5 | 48 ms | 78 ms |

  The change came within one 5 s block of each switch to and from `hide`. So the hidden stock map was
  taking the display side's time, and `viewSetVisible(false)` stops it. `setFrameRateMode(0)` does not
  help. The map drew again after `hide` ended (the frames dropped again). One minute of `hide` so far;
  not tested: with the iPhone connected, long drives.
- **About 7 s of thin data inside the good minute:** OpenHaldex dropped off the Wi-Fi and came back
  (gaps 4.5 and 2.5 s), and fewer rpm messages came in at the same time. Swaps stayed at 0 ms, so this is
  the radio, not the drawing.

### ttview3: ttvlive keeps its window (2026-12-16, works on the car)

- **Before:** after `ttview.sh 180` ended, the MMI showed as turned off while ssh stayed up. In
  other runs ttvlive printed "stopped" but stayed in memory, kept port 49172 and ignored `kill`.
- **Cause, very likely:** up to tele61 ttvlive destroyed window 61 a fixed 3 s after removing its
  switch file. The jar notices within 1 s and puts the layer lists back 3.3-3.4 s later (two stops in
  the tele60 log), so the window always went while the display manager still listed it. Not proven:
  there is no system log of a crash.
- **Now:** ttvlive starts once, blocks signals and stays until the MMI restarts; the window is never
  destroyed. `ttview.sh` only writes the order `/tmp/tt-view-go` ("SECONDS MODE PID") and removes it;
  `ttview.sh off` works from any ssh window. No `kill`, no `kill -9`. Off = no drawing, five short
  looks a second. Jar unchanged (tele61).
- **PC check:** run with stub display libraries and a fake jar with the car's timing, under mksh and
  dash: time limit, Ctrl-C, closed ssh, killed script, second start, ten fast on/offs, plain kill.
  One process, window opened once and never closed, nothing drawn while off. All 20 test pictures
  are the same as tele60's.
- **Car result (2026-12-16):** eight stops in one MMI run (by time limit and by hand),
  one ttvlive throughout, the jar took the lists back every time, no crash. The iPhone went away four
  times with the native view up, once with the CarPlay map on the cockpit before: the MMI stayed up.
  The unplug recording is empty, so no system log of it. Sleep and wake: no result yet.
- `ttovl.sh` closes its window the same unsafe way (before `sb 0`): do not use it any more.
- **Frame rate with CarPlay on:** in the driving log (tele60) 135-177 frames came in per 5 s, only
  81-110 were drawn, each swap waited 24-52 ms; without that load 0-1 ms and every frame drawn. The
  processor was about 70 % idle, so the wait is on the display side. Whether tele61's hidden CarPlay
  picture helps is not tested.
- **Not CarPlay, or not only:** in the last run (795-948 s) the iPhone had been gone for over a minute, yet
  from about 826 to 900 s only 84-180 of 176-240 frames per 5 s were drawn, swaps 40-57 ms in the
  worst blocks, 60-70 ms back to back, arrival to shown p50 up to 95 ms. Before and after: every
  frame drawn, swap 0-1 ms. The car was moving (user; the log has no speed there). Suspect: the
  stock map still draws while the car moves, although layer 19 is in no list.
- The stock map interface has `viewFreeze`, `viewSetVisible`, `setFrameRateMode` and
  `suspendMapViewer` (`org.dsi.ifc.map.DSIMapViewerControl`): a way to test that. Not tried.
- **The 1.4-1.5 s freeze about 10 s into each run** is our own: `ttview.sh` asks for the head unit's
  picture then (`tt-shot`). To be taken out of normal runs.

### tele61 (2026-12-16, on the car; the unplug test is still open)

- The stock parts are hidden while ttvlive shows on the map: main nodes of EALManager's screens,
  option-drawer-closed and selection-drawer-closed layers, and our turn panel's viewport node.
  Pop-ups and opened drawers have their own layers and stay.
- While the native view is wanted, `/tmp/tt-map-view` says 0 and `/tmp/mu1462-map-only` exists, so
  renderer build 6 hides its picture as on the CarPlay tab (keeps decoding). A phone plugged in
  meanwhile gets its renderer only after the native view ends.
- An iPhone change with the native lists in place runs no `dmdt` and no banner switch; it is caught
  up when the native view ends.
- Tick 16 ms while anything changed in the last 0.5 s. Catch-up (`/tmp/tt-tele-catch`) stays off by
  default; the kit has the user compare it.
- `ttwatch.sh` prints the system log and our logs as they grow, for recording on the laptop.

**Photos:** Head-unit screenshot with ttvlive drawing (2026-12-16).

<p>
<a href="images/telemetry/2026-12-16-tele61-2026-12-16-on-the-c-1.jpg"><img src="images/telemetry/2026-12-16-tele61-2026-12-16-on-the-c-1.jpg" width="32%"></a>
</p>

### Data arrives in step with the Wi-Fi beacon (2026-12-16, cause: Bluetooth on the board)

- In both saved receive traces (5 and 9 December) the frames come in bunches with a period of
  **102.4 ms**, the Wi-Fi beacon interval, from OpenHaldex and the powertrain board alike (phase lock
  0.95 / 0.89 and 0.74 / 0.73). The boards' own send times stay 22-25 ms apart.
- So of about 50 rpm values a second only about 26 (5 Dec) or 17 (9 Dec) reach a 60 Hz screen as a
  new picture. Delay over the best frame, OpenHaldex: 5 Dec p50 15, p95 55, max 80 ms; 9 Dec p50 61,
  p95 955 ms (backlogs of seconds, not explained). No driving trace yet.
- Suspects: Wi-Fi/Bluetooth sharing one radio on the ESP32 boards, power save, or the MMI's hotspot.
- The long dropouts (4.4-5.4 s, then 2.1-2.5 s) are a different problem: OpenHaldex only, five cases,
  the powertrain board kept arriving.
- **`gauges/headunit/ttbunch.sh`** (kit bunch1) records the parked test agreed with the OpenHaldex
  session: its test firmware steps through Bluetooth states by itself while the script records 30 s
  traces back to back, cut by the frames' seq numbers afterwards. PC-tested, not run in the car.
- **Test firmware v1.1.60** (OpenHaldex session, built, not flashed): `scripts/radio_test.py run`,
  `hold` or `stop`. Step limits for cutting: its `[TEST] BEGIN|END <step> ... seq= ms=` lines (after
  BEGIN's seq up to and including END's); ch45 carries the step in full frames, settle time included.
  A step = 3 s settling (A6 15 s) + 40 s. Car so far: v1.1.57 with ESP-NOW on; v1.1.59 turned it off.
  Kit bunch2 therefore records step `0` before flashing, and leaves out the iPhone unplug part
  (done with ttview3).

- **Result (2026-12-16 evening, v1.1.60, the board's own round trips; no recording on the head unit):**
  OpenHaldex's own Bluetooth makes the bunches. Average round trip, share under 15 ms: normal 28.8 ms,
  45 %; advertising only 28.8, 45 %; one advert a second 29.2, 45 %; **silent 13.9, 84 %**; silent and
  ESP-NOW 11.9, 94 %; normal again 28.2, 46 %. ESP-NOW is not the cause. The car began to move
  during the run, but normal at the start and at the end agree. OpenHaldex owns the rpm channel, so
  the view's rpm is affected directly. Not seen on the head unit yet; powertrain board not tested.
  Steps 0 to 8 of kit bunch2 are no longer needed.

### ttvlive + tele60: the whole view native (2026-12-16)

- **`ttvlive.c`** includes `ttview.c` for the pack, art and text rules and draws with GLES2 on
  displayable 61 (1440 x 542, opaque black background while showing, clear when the view is off).
  One shader; the car's second alpha is a per-vertex switch (pictures yes, texts no). Glyphs and
  icons share a 1024 x 1024 texture; shape masks use the jar's edge formula and are cached in a
  second one. A frame is drawn only when its content is new: 60-200 slots in 4-19 draw calls.
- **`TeleNat`** (tele60) sends the jar's finished slot list to 127.0.0.1:49172: `TTF1`, seq, part,
  parts, length, payload (format in the head of `ttvlive.c`), 1.3-5 KB a frame, unchanged frames
  again every 500 ms. `/tmp/tt-ovl-view` (made and touched by ttvlive, holds under / over / hold)
  turns it on; gone or 4 s old = the jar draws itself again.
- **While it runs:** ticks every 16 ms (33 ms at rest) and at once on a new rpm; no flash lead; the
  jar's own nodes are hidden once `Layers` has set contexts 10 = "16 61" and 89 = "20 16 61". To
  apply them with the map view on screen it goes through list 905 and back (`sc 0 905`, `sb 0`);
  `hold` stays in 905. With the OpenHaldex menu open the jar draws its own whole view on top.
  Layer calls to `dmdt` are now killed after 4 s (it hung once on the car).
- **`ttview.sh [SECONDS] [under|over|hold]`** starts it; log `/tmp/ttvlive.log` (draw and swap
  times, rpm arrival to shown), `tele nat` / `layers` lines in `/tmp/tt-rgd.log`. After 8 s it asks
  for the head unit's picture of the HMI layer alone (`/tmp/tt-view-hmi-*`).
- **PC checks:** all 20 car frames encoded by `TeleNat`, drawn by ttvlive on Mesa and compared with
  the car's shots: Classic 305-369 pixels off by more than 24 levels, Sport 0-30, nothing missing
  from the pack. A 600-tick sweep sent over UDP, also with datagrams left out and junk added, ends
  in the same picture as the last frame alone. The layer logic was run against a fake `dmdt`.
- **Parked car run (2026-12-16):** works in `under` mode, `sb 0` takes the list. Demo sweep: about 44
  drawn frames/s, 17 ms back to back, draw 2 ms. Live in P: rpm arrival to shown 7 ms (median),
  about 31 drawn frames/s (one per new value; tele60 ticked at 33 ms below 4000 rpm). The jar's own
  view: 0 frames/s, so the HMI is idle. The stock info bar and side tabs showed over the view.
- **While driving, ttvlive up, iPhone unplugged: the whole MMI went down** (key-combo restart; `/tmp`
  and with it every log lost). Cause not proven. Untested state in tele60: layer 60 in no list while
  the CarPlay renderer kept its picture on, and the jar ran `dmdt` and a banner switch at the unplug.

**Photos:** ttvlive starting on the car, 2026-12-16.

<p>
<a href="images/telemetry/2026-12-16-ttvlive--tele60-the-whole-1.jpg"><img src="images/telemetry/2026-12-16-ttvlive--tele60-the-whole-1.jpg" width="32%"></a>
</p>

### ttcar and ttview step 1 (2026-12-09)

- **Car shots, what went wrong first:** the head unit's `/tmp` has no folders (`mkdir` fails) and
  there is no `date`. The stock screenshot call renames its file: it drops the letter before
  `.png` and adds `_prOn`/`_prOff` (`/tmp/x-selftest.png` becomes `/tmp/x-selftes_prOn.png`).
  `ttref.sh` (flat `/tmp/tt-ref-*` names, asks for `NAMEx.png`) and `sh tt.sh shot` (numbered
  `/tmp/tt-shot-N.png`) follow that now.
- **`ttcar.sh`** (one parked session, kit `ttcar1`): ttref Classic and Sport, then the display
  manager (raw `dmdt`, `gs`/`gc`/`gd`, then 8 s of `gs` per pop-up button with a 3 s kill; on
  2026-12-06 `gs` answered once and then hung), then a 20 s receive trace counted on the spot
  (OpenHaldex frames with rpm per second = the rpm rate), then the jar log. Dry-run against a fake
  jar and a fake `dmdt` that hangs every fifth call.
- **`ttview.c`** (PC check `-DPCTEST`): draws a page from the static reference frame plus the
  changing slots, in the jar's order: boxes, quads (8 x 8 samples), texts from the glyph sheets
  placed with `metrics.txt` widths (light and dark numbers from the same sheets), the jar's icons
  tinted, the strip pictures (TTS4). A fixed slot that comes after a changing one (number shadows,
  the bars' dark band, the boost bar's highlight) is drawn again on the pixels the changing slots
  touched. **`ViewPack`** (`gauges/tools/sim`) makes the TTV1 pack from the sheet shots and
  `metrics.txt` (glyph alpha = how far the white ink moved each pixel from what is under it), the
  icons, and does the PC conversions and diffs. The jar already leaves the theme out of sheet
  frames, so the car's sheets are white on black.
- **Classic live, data set 1, simulator:** 91 changing slots drawn, 72 fixed ones again on top;
  against the jar's own frame 1392 pixels differ by more than 24 levels (of ~440 000 visible), all
  on the edges of the two turned texts (AUTOCROSS, 40 %): C turns the upright glyphs, the jar draws
  them turned. On the PC the glyph widths come from the simulator's fonts (`pcmetrics`); on the car
  from `metrics.txt`. The simulator's outline clip cut a sheet cell at x 60 (render sheets with
  `-Dtt.noclip=true`); the car's HMI shot has no clip.
- **Not done yet:** the car's own sheets and frames (ttcar), the other data sets and pages (the
  changing-slot mask is per slot list: at run time the jar has to mark them), the display side
  (ttovl's window code) and the jar sending the slot list.
- **Car run (ttcar1, 2026-12-09):** all 34 frames, 7 sheets and `metrics.txt` came back (shots
  1440 x 542, opaque). Car widths are whole pixels with **no kerning** at all, plus 216 whole
  strings. C drawn from the car's static frame + sheets + widths against the car's own d1 frame:
  every straight text (4200, temperatures, 62 %, 19 bar, strip numbers 1-8) matches pixel for
  pixel; 3386 of 777 600 pixels differ by more than 24 levels: icon edges (the gear "3"), the
  turned texts, and translucent pieces the car stacks differently from the slot order (the bars'
  top band: car = fill, highlight, then the dark band; the boost bar's band lies over every
  segment). No single global order (opaque first, translucent backwards or forwards) fits better
  than the slot order: the next step measures the order per overlapping pair from d1-d6.
- **rpm rate (parked, blips):** OpenHaldex 891 frames in 20 s = **44.6/s, every one with rpm**;
  powertrain board 25.6/s. Gaps: 656 under 15 ms, 104 of 70-120 ms, 18 over 120 ms (max 836):
  bursty Wi-Fi delivery, not the board.
- **dmdt:** `gs` prints nothing on this unit (31 calls, rc 0, 0 bytes); `gc` works (162
  contexts) and the lists stay the same during drive select, start-stop, ESC and volume pop-ups.
  So the pop-ups do not show as a layer-list change here.
- **The car's look explained (2026-12-16): it is blending, not stacking.** The slot order is right.
  The jar multiplies a picture's colour by its alpha (`TeleView.put`) and the HMI multiplies by
  alpha again: `dst = c*a*a + dst*(1-a)` for boxes, quads, icons and pictures; texts blend
  normally. So half-transparent pieces are darker on the car than in the simulator (`TTV_SIM=1`
  keeps the simulator's look). `ttview.c` also follows the jar's own edge formula, half-size
  drawing of shapes over 40 000 px (launch banner glow), half-pixel centring of odd text widths,
  and closes letter pairs (RO, TA, "Y "...) by what a whole string's width is short. Fixed slots
  above a changing one are taken off the static picture first, then everything is drawn in order.
  `TTV_ART=dir` reads the jar's art (notch glow, Sport bloom/emblem, Haldex cars) and its strip
  pictures: ttovl's `ovl-strip.rgba` has a different lit picture from `strip-lit.rgba`.
- **C against all 20 car frames** (Classic and Sport: live d1-d6, Haldex d1-d2, power d1-d2,
  launch banners in d5/d6; 777 600 pixels each), pixels more than 24 levels off: Classic live
  d1 3386 -> 296, Classic 296-455; Sport live and power 0-30, Sport Haldex 101-115. Left over:
  edges of the turned texts (AUTOCROSS, 40 %), Haldex tyre outlines, warning-icon edges. The theme
  was on for all of them.

**Photos:** Taking the reference shots on the car, 2026-12-09.

<p>
<a href="images/telemetry/2026-12-09-ttcar-and-ttview-step-1-202-1.jpg"><img src="images/telemetry/2026-12-09-ttcar-and-ttview-step-1-202-1.jpg" width="32%"></a>
<a href="images/telemetry/2026-12-09-ttcar-and-ttview-step-1-202-2.jpg"><img src="images/telemetry/2026-12-09-ttcar-and-ttview-step-1-202-2.jpg" width="32%"></a>
</p>

### Option B: the whole view in C, and tele59 reference shots (2026-12-06)

Run9 showed the jar's own redraws plus the hidden stock map are what keep the view slow while
driving; the native strip alone (ovl3) reacts instantly. User decision: draw the whole telemetry
view in C ("make the UI 1:1 matching + fix the existing text issues of the rpm gauge": the white
jar numbers and the dark sprite numbers differ in size, the 3 sits too high, 1-8 must align).
Plan: layer list `16 61` (the HMI on top, so the car's pop-ups - oil pressure, traction, drive
select - and the tab bar stay visible; the map layer left out while the view shows); C draws
background and every live part, the jar only handles the buttons, the link, settings, the buzzer,
and rare things (the OpenHaldex control pop-up) that float over C on the HMI layer. Steps: Classic
live, Sport live, Haldex pages, power page (curves cached, redrawn only when a band gets a new
best), launch banners.

**1:1 method.** Only text is drawn by the car itself (EAL text nodes, the car's font at
`size * fontPct / 100`, node at `y + 0.82 size`, centred/right texts moved by
`EALManager.getTextWidth`); boxes, quads, icons, the strip and the art are our own pictures. So:
- **tele59** (`TeleRef`, `TeleRefJob`): `/tmp/tt-tele-ref` asks for one fixed frame, drawn from a
  layout of its own (the session's curves and peaks stay): `static P` (the page with every slot
  that changes with the data hidden: set 1 against no link, sets 2-6, an all-different set and the
  other blink phase, matched as a longest common subsequence because the launch banner and the
  Haldex axle dashes change the slot count), `d1`..`d6 P` (fixed data: 4200 / 5800 / 6300 / 6700
  flash / launch armed / launch ready; power page with a fixed session curve), `sheet N` (every
  character of every text style of both views, white on black, one cell each, clear of the stock
  dials, tab bar and bottom bar; Classic only). Each frame writes its slot list or cell list to
  `/tmp/tt-ref`; the first sheet also writes `metrics.txt` (the car's widths per character,
  number-pair kerning, every string shown). The key bits 16+ give each request its own node set.
- **`ttref.sh classic|sport|off`**: walks pages 0/2/3 and all sets (and the sheets), waits for the
  jar's list, then takes the head unit's own screenshot of each (`/tmp/tt-shot`).
- **`ttpopup.sh [S]`**: `dmdt gs` every 0.2 s (2 s watchdog, stops after three hung calls), logs
  each change and all layer lists at the end, while the user presses drive select, start-stop, ESC.
Checked in the simulator (`--ref` in the scratch copy): the backgrounds keep frames, art, labels
and empty bars only; 7 sheets with the current text styles.

**Photos:** Reference renders for the native view (2026-12-06): launch, Haldex page, art layers, rev strip states.

<p>
<a href="images/telemetry/2026-12-06-option-b-the-whole-view-in-1.jpg"><img src="images/telemetry/2026-12-06-option-b-the-whole-view-in-1.jpg" width="32%"></a>
<a href="images/telemetry/2026-12-06-option-b-the-whole-view-in-2.jpg"><img src="images/telemetry/2026-12-06-option-b-the-whole-view-in-2.jpg" width="32%"></a>
<a href="images/telemetry/2026-12-06-option-b-the-whole-view-in-3.jpg"><img src="images/telemetry/2026-12-06-option-b-the-whole-view-in-3.jpg" width="32%"></a>
<a href="images/telemetry/2026-12-06-option-b-the-whole-view-in-4.jpg"><img src="images/telemetry/2026-12-06-option-b-the-whole-view-in-4.jpg" width="32%"></a>
<a href="images/telemetry/2026-12-06-option-b-the-whole-view-in-5.jpg"><img src="images/telemetry/2026-12-06-option-b-the-whole-view-in-5.jpg" width="32%"></a>
<a href="images/telemetry/2026-12-06-option-b-the-whole-view-in-6.jpg"><img src="images/telemetry/2026-12-06-option-b-the-whole-view-in-6.jpg" width="32%"></a>
<a href="images/telemetry/2026-12-06-option-b-the-whole-view-in-7.jpg"><img src="images/telemetry/2026-12-06-option-b-the-whole-view-in-7.jpg" width="32%"></a>
<a href="images/telemetry/2026-12-06-option-b-the-whole-view-in-8.jpg"><img src="images/telemetry/2026-12-06-option-b-the-whole-view-in-8.jpg" width="32%"></a>
<a href="images/telemetry/2026-12-06-option-b-the-whole-view-in-9.jpg"><img src="images/telemetry/2026-12-06-option-b-the-whole-view-in-9.jpg" width="32%"></a>
<a href="images/telemetry/2026-12-06-option-b-the-whole-view-in-10.jpg"><img src="images/telemetry/2026-12-06-option-b-the-whole-view-in-10.jpg" width="32%"></a>
<a href="images/telemetry/2026-12-06-option-b-the-whole-view-in-11.jpg"><img src="images/telemetry/2026-12-06-option-b-the-whole-view-in-11.jpg" width="32%"></a>
<a href="images/telemetry/2026-12-06-option-b-the-whole-view-in-12.jpg"><img src="images/telemetry/2026-12-06-option-b-the-whole-view-in-12.jpg" width="32%"></a>
<a href="images/telemetry/2026-12-06-option-b-the-whole-view-in-13.jpg"><img src="images/telemetry/2026-12-06-option-b-the-whole-view-in-13.jpg" width="32%"></a>
<a href="images/telemetry/2026-12-06-option-b-the-whole-view-in-14.jpg"><img src="images/telemetry/2026-12-06-option-b-the-whole-view-in-14.jpg" width="32%"></a>
</p>

### tele58 + ovl3: the overlay strip on live rpm (2026-12-06)

User after run8: "it looks perfect. let's move it over".
- **tele58** (`TeleOvl`): while ttovl runs, the receive thread passes each rpm frame straight on (UDP `127.0.0.1:49171`, 16 bytes `TOV1`, rpm, shift point, flags 1 link / 2 view showing / 4 demo sweep); the tick thread sends a heartbeat (rpm -1 when the rpm comes from the board). `/tmp/tt-ovl-strip` only counts while fresh (< 4 s, whole-second file times): ttovl refreshes it every second (`-F`), so a dead ttovl gives the strip back to the jar.
- **ttovl ovl3**: `-u PORT` live input (non-blocking, newest packet wins, `select` instead of the idle sleep so a new rpm draws at once); blank when the view is off, no link, or nothing for 1.5 s; demo flag = its own sweep as before; `-t 0` runs until Ctrl-C; logs packets/2s and "arrival to shown" (packet to swap). Same look and PC check as ovl2. Needs `libsocket.so.3` (as `ttlink`).
- **Limits:** still on test layer list 905 (`ttovl.sh`): any HMI layer switch (other screen, nav banner, call) hides the overlay while the jar still leaves the strip out until Ctrl-C. A permanent place needs 61 in the HMI's own cockpit lists (10/89, `Layers`), and 89 already holds 3 windows (20 16 19) - whether the display takes a 4th is unknown. While driving, the jar still redraws its other values, so the overlay may stay at 20-30 fps; the gain to look for is lag (no HMI queue).

**Photos:** Run9: the overlay on live rpm, and the layer list.

<p>
<a href="images/telemetry/2026-12-06-tele58--ovl3-the-overlay-s-1.jpg"><img src="images/telemetry/2026-12-06-tele58--ovl3-the-overlay-s-1.jpg" width="32%"></a>
<a href="images/telemetry/2026-12-06-tele58--ovl3-the-overlay-s-2.jpg"><img src="images/telemetry/2026-12-06-tele58--ovl3-the-overlay-s-2.jpg" width="32%"></a>
</p>

### Run8 car results (2026-12-06)

- ttovl costs 1-4 % of one core (`hogs`, 3 s blocks); with the display manager and GPU driver's extra work about 7 %. About 2.8 of the 4 cores stay idle; Java is ~65 % of one core either way. Priority (`on -p 13`), the 4th core (`on -C 3`) and every-frame drawing (`-r`) changed nothing.
- Over the jar's view running its 30 fps demo sweep, frames were 33-50 ms apart (20-30 fps; swap waits a 16 ms vsync, then misses one or two). With the demo off (the jar idle) they were 17 ms apart (60 fps). The limit is the shared GPU/composition with the jar's redraw, not the CPU. The "drawn/2s" count is low whenever the sweep idles at 1500; the back-to-back interval is the measure.

**Photos:** Run8 on the car: the native overlay strip.

<p>
<a href="images/telemetry/2026-12-06-run8-car-results-2026-12-06-1.jpg"><img src="images/telemetry/2026-12-06-run8-car-results-2026-12-06-1.jpg" width="32%"></a>
<a href="images/telemetry/2026-12-06-run8-car-results-2026-12-06-2.jpg"><img src="images/telemetry/2026-12-06-run8-car-results-2026-12-06-2.jpg" width="32%"></a>
</p>

### tele57 + ovl2: the rev strip on the native overlay (2026-12-06)

- **Export:** `gauges/tools/sim/local/tt/SimOvl.java` runs the simulator with the jar's own `TeleLayout`/`TeleStrip` and writes `ovl-strip.rgba` (TTS4): the lit (ice white to sakura pink), all-red and track pictures straight from `TeleStrip.paint`, dark and light number sprites, a per-rpm table (cut x and the white edge's box for 0-9000 rpm) and the shift point's red cut. The sim paints its strip pictures once, so a 6400 frame comes first (a 20000 shift point lost the pink fade, user caught it).
- **ttovl ovl2** (`gauges/headunit/ttovl.c`): draws the demo sweep on the jar's clock (`CLOCK_REALTIME`, flash `(ms/100)%2`) in the jar's order: picture to the cut, track sliver beside a dark number past the cut, white edge, red cut, numbers (light ones only where ttovl covers the jar's). Frames are drawn and swapped only when the strip changes; scissored to the strip's box; nearest filtering; textures uploaded once.
- **tele57** (`TeleLayout.ovlStrip`, `/tmp/tt-ovl-strip` made by `ttovl.sh`): the jar leaves out its lit strip, white edge and dark numbers (light numbers stay, so nothing there follows its rpm), turns shadows off and the HMI rest pause off while ttovl runs.
- **Check:** `gcc -DPCTEST ttovl.c` composites from the kit's file over the simulator's tele57 frame; 24 cases (every number switch, the shift point, the red cut, flash on/off) match the jar alone within 2 levels.
- **Backup:** `sh tt.sh backup save | new | restore` keeps one known-good jar at `/mnt/app/root/tt/tt-zoom-backup.jar`.

### tele56 and the overlay strip (2026-12-06)

- **Direct shift sound (ANN2):** run7 stuck on one repeating fragment after about a minute. tele55 killed `nvaudio_play` in the middle of the sound at every pull, while run5's play-to-the-end never stuck. tele56 plays one 0.68 s clip (`shift-clip.wav`, 5 ms fades) to its end and restarts it while the revs stay at the shift point. A player is killed only if it hangs for 3 s, followed by a short silence on the channel. Rescue: `sh tt.sh tele shiftsound unstick`.
- **Ringtone lead:** 250 ms by default (run7).
- **ovl1 result:** 58.5 fps before its layer list was shown, then 24-32 fps over the HMI. The Java view runs at 25. The display manager composites every window on the GPU.
- **Overlay strip:** first tried with the PC preview (`OvlStrip`, removed): it draws the strip from pieces and did not match the car. Replaced by the simulator export (tele57).

### Native overlay, step 1: ttovl (2026-12-05)

`gauges/headunit/ttovl.c` (+ `ttovl.sh`): a QNX 6.5 C program that opens displayable 61 exactly like
the stock `dmminimal` (read from its disassembly): `display_init(&w, &h)`, `eglGetDisplay(0)`,
`eglChooseConfig` (RGB 8, depth 16, no multisampling, ES2; ttovl adds alpha 8 unless `-a 0`),
`display_create_window(dpy, cfg, w, h, id, &native, &kdWindow)`, `eglCreateWindowSurface`, ES2
context. The NVIDIA libraries are `dlopen`ed, so it links against libc only. It draws one test bar
(under the temperature row, x 390-1050, y 432, 14 px high; half-transparent track, light fill, red
past 6200) from the same 5 s demo sweep as `TeleLink.sweepRpm`, and reports frames/s, frame
interval p50/p95/max and swap time every 2 s (`/tmp/ttovl.log`). `ttovl.sh SEC [ALPHA]` puts list
905 = 61 16 19 on screen, runs it and returns with `dmdt sb 0`. Build:
`arm-unknown-nto-qnx6.5.0eabi-gcc -O2 -std=gnu99 -Wall -Wextra -mfloat-abi=softfp ttovl.c -o ttovl`
in the `mhi2-qnx65-armv7-public:4.9` image. First run on the car: see tele56.

### tele55: lead time and the direct ANN2 sound (2026-12-05)

Run5 (parked, demo sweep at 5000 rpm/s):
- Ringtone loop: the decision is on time (6205-6290 rpm, 0 ms after the frame), but "playing" comes
  118-159 ms after the play call: 600-800 rpm late at that rate, the sound landed at the limiter.
- Quiet start: fade-in 83-118 ms after unmute, but the clip repeats silently in the background, so the
  user joins it at a random point (sometimes in the gap): inconsistent to the ear. Parked.
- nvaudio_play on ANN2 is heard every time, with or without an audio-manager connection. ANN1 and TEL
  also open and write but were not heard; ANN3-11 and MPL2 fail on write; MPL1 fails to open. ANN2 is
  48 kHz **mono** 16-bit (3 x 512-sample fragments), so the stereo ringtone played at half speed.

tele55:
- `TeleShift` keeps the last 16 rpm frames, takes the rate over at least 80 ms (at most 400 ms) and
  starts the sound when `rpm + rate x lead` reaches the shift point (at most 1000 rpm early). It stops
  when that predicted rpm falls 100 below, so an early start is not cut while still rising.
  Default lead 150 ms (ringtone), `shiftbeep lead N` or a 6th token on `loop`.
- `TeleDirect`: `shiftbeep direct [CH RPM LEAD]` (default ann2 6200 60) runs
  `nvaudio_play -d ann2 -f /mnt/app/root/tt/shift-ann2.wav` (48 kHz mono, the clip repeated to 3.4 s),
  kills it when the revs drop, restarts it if the file ends while still red, watchdog 4 s.
  Install with `shiftsound direct`. The file is the user's sound: kit only, never committed.

### tele54: demo sweep through the shift-sound path, quiet shift sound, flash on its switch moments (2026-12-05)

Run4 (tele53, 2026-12-05; CarPlay navigation was running on part of the drive):
- The shift sound is now decided on time: 1st-gear pull, 6231 rpm, 1 ms after the frame. The ringtone
  then reported "playing" 160 ms after the call (at ~5000 rpm/s that is ~800 rpm), and connection 87
  took 600-770 ms to fade in (ready ~60 ms before 6200).
- Quiet start: the ringtone repeating on a requested, not faded-in connection was silent (user).
  `unmute` was never tested: tele53 released the connection at once (5 s fade timeout counted from the
  start). Two more tele53 bugs: TeleShift stopped the lab's ringtone; the shift logic released a manual
  `hold` after 14 ms.
- System log: the ringtone opens no nvaudio path (played off the MMX's NVIDIA audio); music is
  mm-renderer on MPL1 (200 ms pre-roll); CarPlay prompts are dio_manager on ANN3, routed to
  TDM1_OUT_ANN1 once CarPlay audio starts. The audio-channel test was invalid: `nvaudio_play -v` takes a
  value, so `-f` was never parsed.
- Layer test: `dmminimal 61` drew over our view (layer 16) and under the cluster's tach, as hoped.
- Rest pause off: no difference the user could see. Run4's 30 s receive log ran while standing.
- Classic flash felt uneven: blink = (now / 100) % 2, sampled by frames every 50-65 ms that wait 0-60 ms
  in the HMI queue, so single phases lasted 50-150 ms.

Changes:
- Flash: while the lights flash, ticks are aimed at a 50 ms grid; the layout is built for the moment it
  will show (`layout.now` = grid point; lead = recent queue wait + build time, max 60 ms, in the stats
  line as "flash lead").
- `sh tt.sh tele demo sweep`: 1st gear, 1500 rpm, up at 5000 rpm/s to the limiter, 1 s there, down, every
  5 s. A feeder thread hands the demo rpm to TeleShift at 50 Hz, the same path as the board's rpm.
- `sh tt.sh tele shiftbeep quiet [CL CONN TONE RPM]`: QUIET mode in TeleSound (request only, ringtone
  repeating silently once started, `fadeToConnection` at the shift point, release below it, armed again
  on the next frame). The fade-in log line gives "N ms after unmute".
- Fixes: unmute timeout from the unmute; TeleShift and the view-off stop only touch the shift sound's own
  loop; the shift logic only releases a hold it made.
- `sh tt.sh tele rxlog auto [S]`: the trace starts when the speed passes 15 km/h. The trace shows "-"
  for a board that has sent no ch 60 (run4's powertrain "delay" was that, not the board).

### tele53: shift sound on receipt, quiet-start test, HMI rest-pause switch, receive trace (2026-12-04)

Findings that led here (run3, tele52 + OpenHaldex v1.1.50):
- Parked the HMI queue is ~0 and rpm age 13-27 ms; from the moment the car moves the queue is
  30-60 ms (max ~500), 14-17 frames/s, rpm age 60-90 ms. Auto zoom and the card only act on iPhone
  updates, so without CarPlay that load is all stock.
- 1st-gear buzzer very late: the start was decided in the drawing tick (waits on the HMI thread) on
  the smoothed rpm; the first value it saw was 6632. The ringtone then needs 94-208 ms to play.
- The ringtone player has no volume (RingTonePlayer: playTone, abort only); each audio connection has
  a fixed volume. Connection 87 went started -> faded in 60-110 ms in the earlier hold logs.

Changes:
- `TeleShift` (thread tt-tele-shift, top priority): `TeleLink.handle` hands each frame's raw rpm over
  after the ack (no wait); the thread starts/stops the ringtone loop at the shift-sound rpm. The tick
  thread still holds the connection (armed) and keeps start/stop only in demo. Log:
  `tele shift sound at N rpm (from 6200, on receipt: X ms after the frame, play call Y ms)`.
- Sound lab `tele beep pre [CL CONN TONE]` (default 5 87 8): `requestConnection` only, the ringtone
  repeating as soon as the connection has started (not faded in); `tele beep unmute` =
  `fadeToConnection`, logged "faded in ... N ms after unmute"; 60 s limit. Answers whether a started
  connection is silent and how fast the fade makes it heard (user's idea: play all the time, turn up at
  the shift point).
- `TeleHmi` (jobs on the HMI thread): `sh tt.sh tele hmisleep off|save|on`: stock adaptive sleeping
  (`EventDispatcher.setAdaptiveSleepingEnabled`; HMIEventDispatcher sleeps busy/10 ms once busy over
  50 ms) off while the view shows, back on when it hides. Stats line: `hmi sleep off|stock`.
- `sh tt.sh tele rxlog [S]` (2-30 s): `/tmp/tt-tele-rxlog.txt` (taken by `tt.sh save`): every board
  frame (arrival, seq, gap, the board's own send-time gap, delivery delay over the board's best frame,
  rpm), every drawn frame (queue wait, job ms, rpm age), the stock HMI queue once a second
  (`dumpEventQueue`) and the dispatcher statistics. Summary line in the log.
- Build: the library check now uses the car's java.* classes from the stock jar (hmix lacked
  Boolean, PrintStream, ByteArrayOutputStream, which stock code uses).

Research for the next steps (2026-12-04/05, firmware only, not tried on the car yet). The tele53
kit's NEXT-TEST.md carries both parked tests; `gauges/scripts/run-read.py RUNDIR` summarises a saved
run (receive trace per 5 s, HMI queue names, audio-channel and layer results, log lines).
- **Native overlay** (fast parts drawn outside the Java HMI). The display manager is an NVIDIA KD
  "GUI manager": a client opens a KD window whose caption (window property 0x45) is its displayable
  id as "%d", sets the size (0x42), realizes it and draws with EGL + GLES2. The stock helper
  `/eso/lib/libdisplayinit.so` does exactly that (`display_create_window(eglDisplay, eglConfig, w, h,
  id, &native, &kdWindow)`), and the stock test client `/eso/bin/apps/dmminimal [id]` draws
  triangles with it. Known displayables: 16 HMI 1440x542, 19 map, 20 banner 328x180, 18 browser,
  59/60 video streams. Contexts: `dmdt dc CID ID...` (first id on top, as in 89 = 20 16 19),
  `dmdt sc 0 CID`, `dmdt sb 0` back to the HMI's own. Parked test: dmminimal 61 in a test context
  with 16, both orders. Plan if it shows: the board link stays in Java; TeleLink's receive thread
  passes each frame to the native program (one receiver, one set of acks); the program draws the
  strip and lights from the approved pictures; Java switches the layer in like `Layers`.
- **Native sound.** The MMX has no `/dev/snd`; audio goes through NVIDIA's own driver
  (`/root/bin-target/deva-nvaudio`, `/dev/nvaudio-tdm`) with named channels ann1-ann11, tel,
  tel2-5, mpl1-7 (`libnvaudio`: nvaudio_pcm_open/write, own sample-rate converter). The stock tool
  `/mnt/app/armle/sbin/nvaudio_play -v -d annN -f file.wav` writes a WAV straight into one.
  Idea: hold the audio connection near the shift point and write PCM into the matching channel from a
  native program (silence while armed, the tone on the next buffer; own sample scaling for a lower
  volume). Parked test: the shift sound into each channel with connection 87 held, then without.
  Ruled out: a cluster chime over CAN (would mean faking warning messages).

### tele52: receiver priority, catch-up fix, node sets per slot count (2026-12-04)

Findings that led here (run2 + 240 fps cluster videos + OpenHaldex v1.1.47-1.1.50 board timing):
- The cluster shows every frame we draw (60 Hz screen); tick 16 reaches about 49 frames/s parked.
- Our rpm trailed the stock needle by about 100 ms at the start of a blip and held values for about 90 ms.
  The board reads 0x0A8 (MO_Drehzahl_01) at 100 Hz, clean. The holds were ESP32 Wi-Fi power save, left on
  by an Arduino setSleep bug (fixed in OpenHaldex v1.1.50). The remaining board-to-MMI ack round trip is
  10-90 ms.
- The car's own vehicle-states feed carries engineSpeed, boost, torque and pedal, but only 10-20 updates/s.

Changes:
- `tt-tele-rx` runs at `Thread.MAX_PRIORITY`.
- Catch-up: a value without an arrival time (demo) starts its move at the previous tick. Before, the
  demo needle froze.
- `VIEWS` is keyed by view key and slot count. A frame with a different slot count used to replace the
  set and lose its pictures: 8 rebuilds of 0.5 s on one drive, after which the limiter pictures were
  uploaded live (40-140 ms frames). A new set is pre-warmed again (`warmRestart`). The cap is 8 sets.
- Jar cd981773.

### tele51: catch-up instead of the glide (2026-12-04, off by default)

The glide always showed values one whole sample late (about 40 ms at 25 Hz). Catch-up
(`TeleGlide.catchUp`) moves each moving gauge in a straight line from where it is shown now to the
new sample, timed from that sample's arrival (`TeleLink.rxAt`), and gets there within one tick
(`auto`) or a set time, then holds. So it adds at most one drawn frame of lag. In the demo there are
no arrival times, so a changed value starts the move.

- `sh tt.sh tele glide catch [auto|MS]`, `catch save`, `catch off` (files `/tmp/tt-tele-catch`,
  `/mnt/app/root/tt/tele-catch`; MS 5-200). Catch-up wins over the glide; `glide on`, `off` and
  `boot-off` clear it.
- `tele stats` ends the timing part with `motion catch auto|N / glide / off`.
- Not tried on the car yet. Jar a34452e3; the kit sheet replaces tele50's.

### tele50: receive gaps logged with the board's uptime (2026-12-04)

For OpenHaldex's Wi-Fi stalls (v1.1.46: STA b/g only, radio restart after ~1.5 s of refused sends,
so a gap of about 4 s): every gap of 500 ms or more from a board logs `tele rx gap N ms from ...,
seq a -> b, board up X s -> Y s` (ch 60 = board millis()/1000 x1000; "after" can repeat "before"
when the first frame after the gap is a fast frame, which has no ch 60). Lines up board logs with
our log and `sh tt.sh rec` (sloginfo) to look for scans/channel switches on the MMI side.

### tele49: drawing timing and a tick switch (2026-12-04)

The user tried OpenHaldex v1.1.44's fast frame (rpm/pedal/speed at up to 100 Hz on top of the 25 Hz
full frame): no visible change. The head unit draws at 20/30 frames/s (tick 50/33 ms) and, while a
job was still on the HMI thread, skipped a whole extra tick. tele49: ticks paced start to start, a
job in flight waited for in 2 ms steps, `sh tt.sh tele tick N|auto|save` (10-100 ms, live), and
`tele stats` adds build ms (tick start to post), queue ms (post to HMI thread start) and rpm age
(sample received to job start). Default auto = tele48. Still unmeasured: how often the HMI's own
renderer and the cluster video link show a changed scene; tick 16 vs 25 vs auto on the demo sweep
answers that (frames/s stops rising where the HMI caps it). Next, if the faster tick holds: a short
time-based catch-up toward the newest value (about one frame) instead of the old glide.

### tele48: owners follow who reads the value (2026-12-04)

**Glide off, RaceChrono first (user, 2026-12-04).** For the road test the glide is off
(`sh tt.sh tele glide boot-off`, the tele41 switch; read every second, no restart), so values show as
they arrive; frame rates are looked at later. The powertrain board's channels and poll rates also
feed RaceChrono, so they are not cut or slowed to offload the board.

**Where the car's own feed comes from** (traced in the firmware files, 2026-12-04): CAN, then the IOC
chip (`V850app_MQBTT.bin`, CAN + BAP), then the RCC board (QNX, its `mib_vehicle_car` service is the
DSI server), then the Java proxy `DSICarVehicleStatesProxy` on the main processor, then `TeleVehicle`.
The head unit sees no raw CAN, and the OBD port sits behind the gateway (no broadcast frames there).
The DSI has no rate setting (~10 Hz); its only method is `setCarMenuState(boolean)`, which the stock
`MenuStateComponentEvo` sends while a car menu is visible. Parked check: open a stock Car menu and
watch the probe's update count. The mid data also has `currentGear` and
`automaticGearShiftTransMode` (display use only, if ever; see RaceChrono above).

The powertrain board (mqbtelemetryreader) is OBD-only: rpm, pedal and the temperatures reach it from
OpenHaldex over ESP-NOW (OHT1, ~25 Hz), so owning them there added a hop. tele48 table (user gave
me discretion): powertrain board 8 boost, 13 gear, 30 torque, 31 selector, 32 timing, 33 knock;
OpenHaldex everything else, 1 rpm, 3 pedal, 5-7 temps included. 18 oil pressure dropped (not
readable on this car). Asked: OpenHaldex to put 1/3/5/6/7 back on TTG1 at 20 Hz (v1.1.41 had
removed them; a 40 Hz rpm/pedal frame only after the watchdog-reset cause is known); PT board to
send only its OBD set at 25 Hz datagrams, boost every datagram, gear/selector polled ~5 Hz with
the freed OBD slots going to boost, oil pressure polling stopped.

### tele47: one owner board per channel (2026-12-04)

User decision: restructure before measuring rates or reworking glide; no backup copies. Each
channel is read only from its owner (`TeleLink.OWNER`), no fallback, no switching:
- Powertrain board (key 1): 1 rpm, 3 pedal, 5 coolant, 6 oil, 7 intake air, 8 boost, 13 gear,
  18 oil pressure, 30 engine torque, 31 selector, 32 timing, 33 knock. Asked for rpm/pedal/boost
  at 40-50 Hz, gear/selector/torque 20 Hz, temps ~2 Hz.
- OpenHaldex (key 0): everything else (2 speed, 4 DSG input torque, 10-12, 16, 19-24, 60-62), 20 Hz;
  asked to stop sending the engine channels to free loop time for control + BLE.
Board sessions were sent their parts 2026-12-04; replies pending. Later: capture timestamp on fast
samples, low-lag glide, rate measurement.

### tele46: demo holds the sound connection (2026-12-03)

User: in demo mode the ringtone connection stays held the whole time (like Tiptronic + Dynamic), so
the sweep's shift sound has no soft start. `armed = demo || link && sel == 14 && dynamic`.

**tele45 probe result (car parked, engine off, 2026-12-03):** the feed is live, about 10 updates/s.
View options state 2 (supplied): long/lat acceleration, engineSpeed, rel/abs boost, output power,
torque, yaw rate, brake pressure, wheel angle, pedal, speeds; mid: clutch, kickdown, braking,
gearbox oil temperature, battery voltage, lights; static: max boost 2.5, max power 170 kW,
displacement 2.0. State 0: powermeter, per-wheel torque split, AWD torque, shift light, ESP
over/understeer and wheel speeds, tyre pressures. currentGear/recommendedGear 1/1. Brake pressure
(0.3 -> 24.0), wheel angle (3 -> 6), yaw rate and gearbox oil temperature (51-52) moved; engine
values were 0 with the engine off, still to check running.

### tele45: vehicle-states probe (2026-12-03)

The stock MU1462 HMI has a Sport component (`de.audi.app.car.evo.sport.SportComponentEvo`, car
function coding id 52, built only when `isComponentAvailable`) fed by `DSICarVehicleStates`:
- `DynamicVehicleInfoHighFrequent` (attr 14): engineSpeed, powermeter, long/lat acceleration,
  rel/abs charging air pressure, currentOutputPower, currentTorque, yawRate, brakePressure,
  wheelAngle, acceleratorPosition, vehicle/real speed, torque distribution per wheel,
  allWheelDriveTorque, relAllWheelDriveTorque, shiftLight, ESP over/understeer, wheel speeds.
- `DynamicVehicleInfoMidFrequent` (15): current/recommended gear, gearbox oil temperature, clutch,
  kickdown, tyre pressures, battery voltage, lights.
- `SemiStaticVehicleData` (17): max boost/power/torque, displacement, injection type.
- View options (12, 13, 16): per-field `CarViewOption` state/reason, which values the car supplies.
- Oil temperature: `DSICarKombi` BC oil temperature (SportKombiComponentEvo).
On the TT the sport gauges live in the cluster; whether anything feeds this to the head unit is
unknown. `TeleVehicle` (own listener, subscribed like TeleDrive, attrs 11-18, no VIN/key) logs
`tele vehicle ...`: every view-option update, the static data, high-frequency data at most 1/s with
its update count, mid-frequency every 5 s, 600 data lines per start. No `java.lang.reflect.Modifier`
on the car's J9 (static check by `getModifiers() & 8`).

### tele44: speed (2026-12-03)

Classic lagged at the redline flash, Sport did not. Sport switches as many slots per blink but only
by visibility; Classic also recoloured the strip numerals 1-8 and their shadows ten times a second
(`setColor` on text). Now each numeral is two texts, normal (grey/red) and dark (on the lit strip),
and the blink only toggles which is visible. Also (user-approved, same look apart from the shadows):
- Text limit on the tick thread (`TeleView.gateTexts`): a slot's text changes at most every 100 ms;
  the rpm readout (`TeleLayout.rpmText`) is exempt. A held change goes out on the next frame after.
- Frame rate: 33 ms ticks from 4000 rpm, while rpm rises 60+ per tick or the menu is open; 50 ms
  otherwise (and while hidden).
- No shadow on fast numbers (`fastText`/`fastSlopeText`): rpm, pedal, brake, boost, Haldex values,
  power, torque split.
- STRIP clip rectangle updated only on a 2 px change (or when empty).
- A job over 30 ms logs its call counts: `tele job N ms (text, colour, visible, uploads, clip)`.
- Kit adds `shift-2s.wav`: shift.wav three times with 10 ms of its end crossfaded into its start
  (seamless join), for when the player's repeat of the 0.7 s file has gaps.

**Photos:** 2026-12-03/04: the tele44 test on the car, and frames from the drive videos (flash smoothness).

<p>
<a href="images/telemetry/2026-12-04-tele44-speed-2026-12-03-1.jpg"><img src="images/telemetry/2026-12-04-tele44-speed-2026-12-03-1.jpg" width="32%"></a>
<a href="images/telemetry/2026-12-04-tele44-speed-2026-12-03-2.jpg"><img src="images/telemetry/2026-12-04-tele44-speed-2026-12-03-2.jpg" width="32%"></a>
<a href="images/telemetry/2026-12-04-tele44-speed-2026-12-03-3.jpg"><img src="images/telemetry/2026-12-04-tele44-speed-2026-12-03-3.jpg" width="32%"></a>
<a href="images/telemetry/2026-12-04-tele44-speed-2026-12-03-4.jpg"><img src="images/telemetry/2026-12-04-tele44-speed-2026-12-03-4.jpg" width="32%"></a>
</p>

**Videos** (2026-12-04, the tele44 kit on the car):

<p>
<img src="videos/2026-12-04-drive-1.webp" width="49%" alt="Parked, demo rpm sweep: shift lights, colour build-up and flash">
<img src="videos/2026-12-04-drive-2.webp" width="49%" alt="Parked, live data at idle">
</p>

Left: parked, demo rev sweep through the shift lights. Right: parked, live data at idle.
Silent clips; with sound: [video 1](videos/2026-12-04-drive-1.mp4), [video 2](videos/2026-12-04-drive-2.mp4).

### tele41-43 (2026-12-03)

- tele41: smoothing (glide) on by default; `tt.sh tele glide off|boot-off` writes
  `/tmp/tt-tele-glide-off` or the flash file.
- tele42: shift sound on by default (`loop`) when the Kalimba backup exists; `shiftbeep off` writes
  "off" to RAM and flash.
- tele43: shift points 1st 6000, 2nd 6300, 3rd and up 6400. Sport bloom from 4000 (grows evenly),
  outline and bright layer from 5000, full at a fixed 6200 in every gear; the lights and the flash
  follow the gear's shift point.

### tele40: lights from 5000, shift sound at 6200, drive select (2026-12-03)

User 2026-12-03: both views' shift lights and the colour build-up start at 5000 rpm. `TeleLayout.LIGHTS_FROM`
= 5000: Classic's 6 lights per side and Sport's 10 arc segments are spread evenly from 5000 to the gear's
shift point (`lightOn(i, n)`), the strip's ice -> sakura colour runs from 5000 to the shift point, the
Sport bloom from 5000 (bright layer 5500). The shift sound starts at a fixed 6200 rpm (`shiftbeep loop
CL CONN TONE RPM`, default `5 87 8 6200`) and stops 100 rpm below. Ringtone id 9 (10-Bells) never plays;
ids 0-8 are files 01-09, so the sound moved to slot 9 Kalimba (id 8), stock format 48 kHz stereo 16-bit.

Drive select: `TeleDrive` subscribes to `DSICarDrivingCharacteristics` ATTR_CHARISMAACTIVEPROFILE (13)
with its own listener (registered as an OSGi `org.dsi.ifc.base.DSIListener`, DEVICE_NAME the listener
interface, instance 0, like stock components), so no class-version-49 stock class is replaced. Stock
profile constants: 1 comfort, 2 auto, 3 dynamic, 5 efficiency, 7 individual, 255 not ready. In
Tiptronic (selector ch 31 = 14) with Dynamic (3) the ringtone connection is held the whole time
(no 30 s limit), so the sound starts without the fade-in; log lines `tele drive select:` and
`tele shift sound: armed`.

### tele39: shift sound (2026-12-02)

Car results with tele38: the navigation beep and our own connection (lab 1-9) are heard; the stock
tones cannot be changed (generated natively; the touchpad/TTS WAVs are inside stage2.ifs) and each
connection has its own fixed volume. The head unit has no local sound device (no /dev/snd; audio is
mixed on the audio processor), so QNX `wave` cannot play. What does play a WAV file: the ringtone
player (WavePlayer.getRingTonePlayer) on audio connection 87 (the phone's ringtone-list preview),
client 5 or touchpad; with the connection held, a ringtone starts 190-530 ms after the request.

So the user's own sound (a 22050 Hz mono 16-bit WAV, kept out of git, shipped as the kit's
`shift.wav`) replaces ringtone slot 10 (`/mnt/app/hb/ringtones/10-Bells.wav`, ringtone id 9; the
original is kept as `/mnt/app/root/tt/ringtone-10-Bells.wav`): `sh tt.sh tele shiftsound install`,
`... restore`. `sh tt.sh tele shiftbeep loop 5 87 9` (and `... save` to keep it on flash in
`/mnt/app/root/tt/tele-shiftbeep`): the connection is faded in from 800 rpm below the first red shift
light (`TeleLayout.redRpm`: Classic shift point - 400, Sport - 360), the sound repeats
(PLAY_REPEATEDLY) from the first red light through the flashing and the limiter, and stops 100 rpm
below it; the connection is released 1100 rpm below, and the loop stops whenever the view is off.

**Photos:** Sound tests on the car, 2026-12-02/03: QNX `wave` has no device, then the ringtone player and slot installs.

<p>
<a href="images/telemetry/2026-12-02-tele39-shift-sound-2026-12-1.jpg"><img src="images/telemetry/2026-12-02-tele39-shift-sound-2026-12-1.jpg" width="32%"></a>
<a href="images/telemetry/2026-12-02-tele39-shift-sound-2026-12-2.jpg"><img src="images/telemetry/2026-12-02-tele39-shift-sound-2026-12-2.jpg" width="32%"></a>
<a href="images/telemetry/2026-12-03-tele39-shift-sound-2026-12-3.jpg"><img src="images/telemetry/2026-12-03-tele39-shift-sound-2026-12-3.jpg" width="32%"></a>
<a href="images/telemetry/2026-12-03-tele39-shift-sound-2026-12-4.jpg"><img src="images/telemetry/2026-12-03-tele39-shift-sound-2026-12-4.jpg" width="32%"></a>
<a href="images/telemetry/2026-12-03-tele39-shift-sound-2026-12-5.jpg"><img src="images/telemetry/2026-12-03-tele39-shift-sound-2026-12-5.jpg" width="32%"></a>
<a href="images/telemetry/2026-12-03-tele39-shift-sound-2026-12-6.jpg"><img src="images/telemetry/2026-12-03-tele39-shift-sound-2026-12-6.jpg" width="32%"></a>
<a href="images/telemetry/2026-12-03-tele39-shift-sound-2026-12-7.jpg"><img src="images/telemetry/2026-12-03-tele39-shift-sound-2026-12-7.jpg" width="32%"></a>
<a href="images/telemetry/2026-12-03-tele39-shift-sound-2026-12-8.jpg"><img src="images/telemetry/2026-12-03-tele39-shift-sound-2026-12-8.jpg" width="32%"></a>
</p>

### tele37: engine power page (2026-12-01)

A third page after live and Haldex (wheel roll: live -> Haldex -> power -> live, the other way
back). User 2026-12-01: rings were "too simple", approved as a live dyno sheet. Classic: POWER and
TORQUE now (value, unit, session peak with its rpm) on the left; on the right the session's power
curve (ice, area faintly filled) and torque curve (sakura) over 1000-7000 rpm, best value per 400 rpm
band, hp axis 0-400 left, Nm 0-500 right, red zone from the redline, a cursor at the rpm now with a dot
on each value now; the gear small bottom left. Sport: both readouts in a row over the sheet (no Nm
axis, the tach arc is there), the boost row under it. "NO TORQUE DATA" (amber) while the link is up
without channel 30.

Data: channel 30 = engine actual torque from the powertrain board (key + 1; in OBD-only mode Simos18
DID 0x437C, about 5 Hz, sent while younger than 2 s). Power is computed on the head unit:
hp = Nm x rpm / 7121 (rpm = channel 1 from OpenHaldex), crank power from the engine computer's torque
model (reads high against a dyno); overrun counts as 0. Curves and peaks are sampled on every page
and last until the MMI restarts. Slots: Classic power page 359, with the pop-up 383 (MAX 400).

### Autocross view on the head unit (tt-zoom tele28)

tele28 (2026-11-25 overnight, jar sha256 f07ace0e…263f) = tele26 plus, from the OpenHaldex board
session (board v1.1.21 flashed; v1.1.22 ready, not flashed):
- Torque split = min(lock, 50): lock % is the coupling target (5050 = 100, 6040 = 40, ..., FWD = 0).
- Launch banner follows ch 24 (GETRIEBE_14 GE_LaunchControl, v1.1.22) when sent; otherwise the
  brake/throttle rule. Hidden while the pop-up is open (worst case 370 of 400 slots).
- TEST DATA tag (magenta, 1 Hz) while TTG1 flags bit 0 is set (the board's test pattern,
  v1.1.22: 4 s held launch, then 16 s sweeps of every channel; app More > Wi-Fi, or TTC1 cmd 4).
- Board facts: TTG1 at 20 Hz carries ch 1-8, 10-13, 16, 18, 20-23, 60-62 (+24); ch 19 only
  while valid; brake not clamped (floor < 2 bar, clamp the display); no-gateway fallback .1 since
  v1.1.16; port sweep 49153-49162 since v1.1.19.

### tele26

tele26 (2026-11-25, jar sha256 55e1ad4b…410c): tele25 plus
- **Launch banner**, floating over the unchanged screen (live and Haldex page): armed at brake
  >= 50 bar (ch 21) and throttle >= 30 % (ch 3) while stopped (ch 2 < 3 km/h); off under 40 bar /
  20 % / over 5 km/h. Amber while armed, green and pulsing once the lock is >= 90 %.
- `sh tt.sh tele check` (read-only pre-flight: jar hash, pictures, switches, hotspot clients via
  uaputl, link and frame-rate lines, recent errors) and `sh tt.sh tele stats` (log lines).
- Same 11 pictures as tele25.

**Photos:** Haldex page render on a cockpit photo (2026-11-25).

<p>
<a href="images/telemetry/2026-11-25-tele26-1.jpg"><img src="images/telemetry/2026-11-25-tele26-1.jpg" width="32%"></a>
</p>

### tele25

tele25 (2026-11-25, jar sha256 6f0ed20b…7784), all renders approved in the simulator first:
- Visible areas from the user's clipping guides (sim `ref/`); in Sport only the left panel is ours.
- Classic: fender arches back, portraits clear of the Haldex readout, chibis beside the dials,
  thicker frames, the notch glow picture (`notch-glow.rgba`).
- Haldex page: app-style see-through tyres flush with the body (TYRE icon, steering), clutch
  plates, the torque split at the tail and nose (rear = min(lock, 50), nominal: lock is the coupling target, 5050 = 100), a LOCK row; Sport: a lock bar,
  the split beside the axles, the boost row.
- Sport: shift lights replaced by a red bloom from 4500 rpm (`sp-bloom.rgba`, bright layer
  `sp-bloom-hot.rgba` from 5300) with the user's line art (`sp-emblem.rgba`, shown from 5300) and a
  slim arc along the tach; a portrait top left (theme picture); no chibis; calmer spacing.
- Shadows on texts, icons and bars, switchable (`tele shadows`).
- Kit: the jar, tt.sh and 12 pictures; `sh tt.sh tele theme install` and `sh tt.sh tele pictures`.

**Photos:** The clip guide: what the cluster leaves visible (Classic outline and the two dials).

<p>
<a href="images/telemetry/2026-11-25-tele25-1.jpg"><img src="images/telemetry/2026-11-25-tele25-1.jpg" width="32%"></a>
</p>

### tele24

From the car photos and the tele23 render (user 2026-11-24):
- The rev strip's ends touched the cluster housing: now x 64 and 1376 (were 24 and 1416). The
  painted strip pictures must be exported again (they follow the geometry).
- The preset name was flatter than the strip's top edge and close to the frame's top: the strip
  tapers, so its top edge is steeper than the centre line the text followed (about 20 against 17
  degrees). Corner texts and icons now take the top edge's angle (edgeAngle) and sit closer to it;
  the preset starts at 36 % of the slope so it ends before the corner.
- Themed: a dark plate under the Haldex corner (the portrait sat behind the text and bar), chibis
  clear of the shift-light rail and the strip, fender arches tight around the measured dials.
- Haldex page: the gear inside the panel (it crossed its right edge).

**Photos:** Haldex page render (2026-11-24).

<p>
<a href="images/telemetry/2026-11-25-tele24-1.jpg"><img src="images/telemetry/2026-11-25-tele24-1.jpg" width="32%"></a>
</p>

### Earlier: tele23


**Stock dials measured** (user 2026-11-24: in the themed photos the theme's arches did not sit around
the dials and the dials covered the panel's edges). Measured on the themed Classic photo with our
own elements as the ruler (the strip's flat corners at x 335 / 1067, y 136..204; the gear notch as
a check): photo px = 872 + 1.223 (x - 335), about 1.19 vertically, 0.9 degrees tilt. The dials'
outer chrome rings come out at centres (237, 389) and (1208, 390), radius about 115: taken as
**235 / 1205, y 389, radius 116**, symmetric about x 720 (the simulator had 205 / 1235, radius 128).
Applied to the simulator's mask, drawn cockpit, skin layers and the theme's arches and panel
(now x 354..1086); the clip check then found the overlaps and tele23 fixes them: the temperature
row 362..1078, boost bar 8 px pitch, the Haldex page's car and stats moved in.

### Earlier: tele22


**Clip check** (simulator, `java -cp out local.tt.ClipCheck [margin]`): builds Classic and Sport,
live and Haldex page, with and without the pop-up, at idle, mid and redline, with both strip kinds,
and tests every element against the visible area (TeleSim.visible: the frame, stock dials, tab and
status bars, the Sport curve measured on the car photos). It lists anything cut and exits 1. Skipped
on purpose: backgrounds and tints, the Sport warning frame (drawn along the edge), the strip's ends
under the frame. The head unit's screenshot does not include the cluster bezel, so the mask comes
from photos and is only as exact as they are. tele22 fixes what it found, all in Sport: boost icon
(touched the bottom-left curve), pop-up card (under the left curve and the bottom: now x 98..440,
rows 76 px), Haldex page clutch bar (below the bottom edge).

### Earlier: tele21


First full car test (2026-11-24, tele20, selftest log and photos):
- Worked: 24-29 frames/s, instant view switching after the first build (0.3 s), car pictures and
  theme loaded, the painted-strip clip in group mode tracked the rpm exactly (clip on the picture
  itself landed at the wrong y), wheel keys traced: 17 scroll-wheel press, 20 roll (both ways), 19
  View, 15 Back.
- Gear digit flipped (2 <-> 5 at the redline flash): each slot kept one picture per colour, so a
  digit change in the same colour reused an old digit. tele21 keys the pictures by what they show
  (shape and colour), up to 12 per slot, replacing the oldest.
- Sport clipped on the left ("TOCROSS", boost icon hidden): the frame's curve cuts in further than
  the traced outline. tele21 outline and content follow the curve measured on the photos.
- Haldex page tyres were grey blocks over the livery: now outlines.
- Shift tone: silent for system tones 1-8, default and ringtone 1 (each "finished" in 7-150 ms).
  The only sound files are the 11 ringtones in /mnt/app/hb/ringtones/. Still open.
- tele21 draws the painted strip on the car (group clip) when the simulator-exported pictures
  strip-track/lit/red.rgba (1416 x 176) are installed (`sh tt.sh tele pictures`); painting them on
  the head unit took 4.7 s.
- Default wheel map (no key map file): double press of 17 switches the view, long press of 17 opens
  the Haldex pop-up, roll 20 (direction from WheelButtonEvent.getDirection) changes the page or
  moves in the pop-up, 15 Back closes it; inside the pop-up 17 is its press. Stock actions still
  happen. /tmp/tt-tele-keys-off disables the map.

**Photos:** First full car test with tele20, 2026-11-24: Sport, Classic, the Haldex page, and frames from the drive video.

<p>
<a href="images/telemetry/2026-11-24-earlier-tele21-1.jpg"><img src="images/telemetry/2026-11-24-earlier-tele21-1.jpg" width="32%"></a>
<a href="images/telemetry/2026-11-24-earlier-tele21-2.jpg"><img src="images/telemetry/2026-11-24-earlier-tele21-2.jpg" width="32%"></a>
<a href="images/telemetry/2026-11-24-earlier-tele21-3.jpg"><img src="images/telemetry/2026-11-24-earlier-tele21-3.jpg" width="32%"></a>
<a href="images/telemetry/2026-11-24-earlier-tele21-4.jpg"><img src="images/telemetry/2026-11-24-earlier-tele21-4.jpg" width="32%"></a>
<a href="images/telemetry/2026-11-24-earlier-tele21-5.jpg"><img src="images/telemetry/2026-11-24-earlier-tele21-5.jpg" width="32%"></a>
<a href="images/telemetry/2026-11-24-earlier-tele21-6.jpg"><img src="images/telemetry/2026-11-24-earlier-tele21-6.jpg" width="32%"></a>
<a href="images/telemetry/2026-11-24-earlier-tele21-7.jpg"><img src="images/telemetry/2026-11-24-earlier-tele21-7.jpg" width="32%"></a>
</p>

### Earlier: tele20


The Haldex page draws the car's own livery from above (the user's top-down picture, the iPhone app's
`CarTop.png`, 660 x 1360) under the drivetrain, placed with the app's `CarGeometry` (centre x 0.495,
front axle 0.232, rear 0.788, half tracks 0.359 / 0.353, tyre 0.105 x 0.140). The simulator exports
the two pictures at their screen size (`Theme --export`): `hx-car-up.rgba` 146 x 300 (Sport) and
`hx-car-side.rgba` 384 x 186 (Classic, nose right). On the car: copy them to /tmp,
`sh tt.sh tele car`, restart the MMI. Without them the page draws outlines (tele19).

### Earlier: tele19


**Haldex page** (user 2026-11-24, after the OpenHaldex iPhone app's drivetrain card,
`ios/OpenHaldex/HaldexVisual.swift`): the car from above with an x-ray drivetrain (front axle ice,
prop shaft and rear lit cyan in 5 steps with the actual lock, torque dashes travelling rearward,
faster with more lock, the coupling filling up, front wheels turned with the steering at 15:1), a
270-degree ring gauge for the actual lock with the target as a pink dot, and TARGET, STEERING
(channel 20) and CLUTCH (channel 19, bar to 120 °C, pink from 90). "STOCK CONTROL" when the mode is
STOCK, "NOT CONNECTED" without link. Classic: car sideways (nose right) in the panel, gauge and stats
right of it, the gear small top right; the strip, shift lights and corners stay. Sport: car upright
on the left, gauge and stats on the right, under the shift lights; the warning frame stays.
Switching: with the pop-up closed, roll (up/down) changes the page; `sh tt.sh tele ui page`; the
long press still opens the pop-up on either page. Simulator: Up/Down, or `--ui page`.

**Photos:** Reference: the OpenHaldex app's drivetrain card.

<p>
<a href="images/telemetry/2026-11-25-earlier-tele19-1.jpg"><img src="images/telemetry/2026-11-25-earlier-tele19-1.jpg" width="32%"></a>
</p>

### Earlier: tele18


User 2026-11-24: the Haldex control as a pop-up, not inside the panel. tele18:
- **Pop-up card** over the dimmed view (Classic centred on the gear, Sport over the panel): three
  rows PRESET, MODE, LOCK. Roll moves between rows; press edits the row (roll changes, press sends,
  back cancels); back closes; 20 s untouched closes. Opened by a **long press** of the toggle key
  (the double press still switches the view), or `sh tt.sh tele ui open`. Same commands and
  confirmation as tele17 below.
- **Screenshot**: `sh tt.sh shot` makes the head unit write a PNG of the cockpit itself
  (`HMIService.takeScreenshot(0, path)`, the call its own key-combo screenshot uses) to
  /tmp/tt-shot-HHMMSS.png; copy it off with scp. For exact stock positions and sharp sim backgrounds.
- Cleanup: dead helpers removed (old boost arc and cover, hxBar, linkText, old strip colours); a
  layout can no longer write past 400 slots (extra slots dropped, logged once).

### Earlier: tele17


**Haldex control page** (user 2026-11-24: presets, modes and a lock slider from the cockpit).
TeleUi: one cursor over the presets, then MODE, then LOCK; press on a preset applies it, on MODE
or LOCK it starts editing (roll changes, press sends, back cancels); closes after 20 s idle. Every
command is sent once and confirmed by the stream (channel 22 preset, 12 mode, 12 = 11 and 23 for
the lock); TTR1 refusals are shown in words, "NO ANSWER" after 3 s. Classic: presets left of the gear,
mode and slider right of it, status in the temperature row. Sport: in the temperature column.
Board contract (OpenHaldex v1.1.21, docs/PRESETS.md): TTC1 cmd 2 SET_MODE (mode 0..10, channel 12
numbering), cmd 3 SET_LOCK (0..100 %, enters MANUAL = 11, gated like the fixed lock modes, RAM
only: a reboot restores MAP), channel 23 = MANUAL setpoint (255 otherwise). Lock % is the lock
target: 100 = fully locked (like 50:50), 40 = 60:40.
- `sh tt.sh tele ui open|up|down|press|back|close` drives it from SSH.
- Steering wheel: `sh tt.sh tele ui map "CODE EVENT ACTION" ...` (EVENT pressed|turned|long; ACTION
  open|up|down|press|back), codes from the key trace; `tele ui savemap` keeps it on flash.

**Theme on the car**: the simulator exports the backgrounds (`java -cp out local.tt.Theme --export
DIR colour` -> theme-classic.rgba, theme-sport.rgba, 1440 x 540 RGBA, 3.1 MB each). Copy them to
the car's /tmp, `sh tt.sh tele theme install`, `sh tt.sh tele theme on` (or `boot`). TeleView reads
a view's file once and uploads it as slot 0's picture; the gear notch turns see-through. The log
shows the Java heap after loading (`grep "tele theme" /tmp/tt-rgd.log`).

**Glide** (TeleGlide, shared with the simulator): `sh tt.sh tele glide on|off|boot`; the moving
channels go along the line between the last two samples, one sample (about 50 ms) late.

**Shadows** (on by default, 2026-11-25): every text has a dark copy 1-3 px down-right, icons and
gear digits carry a soft shadow in their own picture, bars a recessed track and a raised fill.
Text shadows double the text slots (Classic 310 / Sport 108 of 400) and the text updates per
frame. To compare the frame rate: `sh tt.sh tele shadows off`, `sh tt.sh tele stats`, then
`sh tt.sh tele shadows on` (`boot-off` keeps them off at every start).

**Selftest**: `sh tt.sh tele selftest` walks through the parked test (view and build time,
switching, redline flash, sound list and tones, key trace, strip probe, shift tone), waits for
Enter between steps and writes everything to /tmp/tt-selftest-HHMMSS.txt.

### Earlier: tele13 to tele16


Sport view (user 2026-11-24): the panel outline (TeleLayout SP_X/SP_Y) traces what the cluster lets
through: the frame's diagonal, under the stock status line, around the big rev counter (8 px outside
its ring), along the bottom; the theme's housing uses the same outline. Content 20 px further left;
oil temperature dropped (the stock Sport view shows it), Haldex and boost bars 10 px, gear 170 px,
temperatures 36 px on 50 px rows. From the shift point a warning flashes with the shift lights: a
thick red frame with a glow along the outline, a red tint over the panel and a hazard band along its
top (fixed shapes, only shown or hidden). tele14: the top band is a shift-light row instead of hazard
stripes (ten glass segments lighting left to right over the last 1200 rpm, mint, cobalt, red, all
flashing red from the shift point); the theme puts the white-haired chibi in the panel's top-right. tele15: Sport content 10-18 px lower (the top
rows were against the frame's diagonal and top edge; the lower part had room). tele16: Sport shift lights 26 px tall (were
18), content another 6-10 px lower.

### Earlier: tele12


Steering-wheel keys (2026-11-24): the HMI queues key events on its event dispatcher, which accepts
filters (`HMIService.getEventDispatcherAdmin().addEventFilter`, `BaseJobFilter`; the stock
driving-school display uses one). TeleKeys is such a filter: every event goes on to the stock
handling first, unchanged; `KeyEvent`s (`getKeyCode`, `getID`: pressed 10401, released 10402, turned
10403, long 10405) are only looked at. Known codes include INC_MENU_ENTER 17, INC_ROLLER_LEFT 20,
INC_ROLLER_RIGHT 21, KEY_MENU 30, KEY_JOKER1 50; which ones the TT's wheel sends is to be traced.
- `sh tt.sh tele keys trace`, press the wheel buttons, `grep "tele key" /tmp/tt-rgd.log | tail -30`.
- `sh tt.sh tele keys toggle CODE` (RAM) / `keys save CODE` (flash): a double press of that key
  within 450 ms switches the view. The stock action of the key still happens.
- If the trace shows nothing for the wheel, its keys reach the HMI another way (the cluster's BAP
  MFL path, `de.audi.app.combi.bap.app.mfl`) and that is the next place to look.

### Earlier: tele11


User 2026-11-24: the view started slowly, and switching Sport -> Classic was slow (Classic -> Sport
fast). Cause: Classic is 273 slots with 161 quads (361 000 picture pixels, each tested at 16 sample
points) and Sport 29 slots with no quads; every view switch cleared all pictures and nodes, and every
new colour of a quad painted it again. tele11:
- Quad edges from the distance to the edges, one value per pixel (PC: 29x faster on Classic's
  shapes, mean difference 0.4/255), the coverage kept per shape and only recoloured per colour.
- Pictures keyed by shape and colour, not by view: nothing is cleared on a switch.
- Each view keeps its own node group (ViewNodes); a switch hides one and shows the other.
- At most 48 new pictures per HMI job: the first Classic build shows over a few frames instead of
  stalling the HMI thread.
- While nothing changes, the other view's pictures are painted in the background.
Also carries the tele10 shift tone probe (below). Measure on the car: `grep "tele job\|built" /tmp/tt-rgd.log`.

### Earlier: tele10


tele10 = the Classic layout reviewed in the simulator (fatter, lower strip; upright numbers and
ticks; everything on the centre line x 720; red line at 6800 with a hazard-striped red zone; flat
FL5-style boost bar; ice -> sakura -> red colours; strip and shift lights flash together and the
strip turns red from 6500) plus a **shift tone probe**.

Shift tone (2026-11-24): the head unit has no click or acknowledgement tone, but its own sound
effects go through the stock wave player service `de.audi.tghu.waveplayer.WavePlayer`
(`getSystemTonePlayer()` / `getRingTonePlayer()`, `playTone(PLAY_ONCE, id)`): the message chime and
the ringtone preview use it; underneath it is the native `DSIWavePlayer`, which requests its own
audio slot. Each caller gets its own player client, so the stock users are untouched. Reached
through `HMITerminal.getFramework().getBundleCxt()`. TeleBeep logs every state the player reports
with the milliseconds since the request (the delay is the open question; mixing with music does
not matter to the user).

Probe (parked, view on): `sh tt.sh tele sounds` lists the sound files on the head unit (tone ids
and formats); `sh tt.sh tele beep N` (or `beep N ring`, `beep default`, `beep stop`) plays tone N
once; `grep beep /tmp/tt-rgd.log | tail` shows "playing after X ms" and "finished after Y ms".
`sh tt.sh tele shiftbeep N` plays it each time rpm rises past 6500 (try with `tele demo on`).

**tele35 (2026-12-01): audio connection first.** The tele20 silence is explained by the stock code:
`WavePlayerMaster.playTone` only sends DSIWavePlayer `setPlayTone` + `audioTrigger`; the native
player's answer (`audioTriggerResponse`: busy / not possible / registration missing) is only logged,
and the client just sees ACTIVE -> IDLE. Every stock beep first asks the audio manager
(`HMIAudioService`) for a connection, waits for `fadedIn`, plays a system tone, and releases the
connection when it ends: radio preset store `BeepHandler` (client TTS_TOUCHPAD, connection 120, tone
17 BEEP_2), navigation POI warning (235, 21 NAVPOI), traffic mini map (120, 14 BEEP). The navigation
app does it in one public call, `Navigation.getInstance().getNaviAudioHandler().requestBeepTone(conn,
tone)`. Tone ids (DSIWavePlayer): 0-9 ringtones, 10 heartbeat, 12 SMS, 13 touchscreen, 14 beep, 15/16
warning, 17 beep 2, 19 beep 3, 20 touchscreen 2, 21 navi POI. tele35: `sh tt.sh tele beep navi CONN
TONE`, `sh tt.sh tele beeps` (8 candidates, 4 s apart), `tele shiftbeep navi CONN TONE`; the log has
"faded in, tone started after X ms" (request to sound, to the 33 ms frame) and the end. Not tried on
the car yet.

**tele36 sound lab (2026-12-01).** `sh tt.sh tele soundlab` runs every route once, numbered, about
90 s, and writes /tmp/tt-soundlab.txt: 1-3 navigation beep; 4 our own connection exactly like the radio
preset-store beep (client touchpad = CLIENT_TTS_TOUCHPAD, `requestConnection(120)`, `fadeToConnection`
on startConnection, tone 17); 5-10 the same with `requestAndFadeToConnection` and tones 17, 14, 15, 16,
19, 20; 11 the heartbeat connection (client tone, 48); 12 the TV warning-beep connection (121); 13 a
HELD connection with four taps (the delay without set-up); 14-15 ringtones 1 and 4 cut to 300 ms; 16
text to speech "Shift" (TTSService.speak). Our listener is an OSGi `HMIAudioServiceListener` service
with `AUDIO_CLIENT_ID` (AudioActivator hands it to ATIPAudioManager.registerListener; several
listeners per client are kept), and we only act on the connection we asked for; every request is
released on the tone's end or a timeout (5 s fade-in, 6 s tone, 30 s hold). `TeleSound` also logs the
native wave player's answers through a hook on `WavePlayerMaster$DSIWavePlayerListenerImpl`
(audioTriggerResponse incl. BUSY / NOT_POSSIBLE / REGISTRATION_MISSING, setPlayTone result, audio
state, asyncException). Single commands: `tele beep own|own2 CLIENT CONN TONE`, `hold CLIENT CONN`,
`tap TONE [ring]`, `release`, `ring CLIENT CONN TONE MS`, `tts TEXT`, `clients`. Shift tone with the
connection held from 800 rpm below the shift point: `tele shiftbeep hold touchpad 120 17`.

**tele38 (2026-12-02): navigation did not start with tele36/37.** The only stock class those two
added was the version-49 `WavePlayerMaster$DSIWavePlayerListenerImpl` (the wave player answer log);
replacing a version-49 class also hung navigation in v5 (map Context). tele38 = tele37 without that
override (`patchWaveSpy` off); the sound lab works the same, only the native answers are not logged.

**Photos:** The reviewed Classic layout from the simulator, laid on a cockpit photo.

<p>
<a href="images/telemetry/2026-11-24-earlier-tele10-1.jpg"><img src="images/telemetry/2026-11-24-earlier-tele10-1.jpg" width="32%"></a>
</p>

### Earlier: tele9


User 2026-11-24: make the UI more delicate, after screenshots of the stock cockpit. Reference: Audi's
RS performance layout (a retrofit company's photo of a real cluster): a thin outlined rev band with
the numbers beside it, 7 and 8 in red; Power and Torque as thin rings with a small red tick and light
numerals; hairline dividers; red only as an accent. tele9 (also has the tele8 probe):
- Rev strip 18..34 px (was 30..54), numbers 1..8 beside it in light weight (white once passed, red
  from the red line). Painted strip (sim, probe): an outlined band, the fill inset inside a 1.5 px edge.
- Shift lights 8 px slanted segments, no halo. No glow behind the gear; the notch is a red outline
  whose dark fill flashes. Red line and notch edges 2 px.
- Boost: 10 px coloured band between two hairline circles (TeleIcons RING); the turned cover is black.
- Bars 4..6 px, values in the regular (not bold) font; gear glyph strokes 5.5 (were 8.5).
Constants to go back: HALF_MIN/HALF_MAX in TeleLayout.

### Earlier: tele8 probe

tele7 on the car (photo 2026-11-23, 6620 rpm): the strip still glitched. A black notch where each
slope meets the flat middle (every piece is cut square to its own direction, so the cuts don't meet
at a bend), a staircase at the partly filled piece (a stretched, turned plain box over a tapered
track), and the 12 shift-light blocks read as a fence.

How the view draws (all builds so far): EAL only places pictures and text. Every shape is a
picture painted in Java once, then moved, scaled, turned or hidden per frame. The tele7 strip was
21 pieces (dark track + lit picture each, plus a scaled box for the piece holding the rpm), about
60 pictures.

What the stock EAL also offers (found in the stock jar, 2026-11-24):
- `IWrappedNode3D.setClippingRectangle(x, y, w, h)` with `setClippingInheritance(17)`,
  `useClippingRectangle(true)`, `setClipping(true)` (the order ComboBoxRendererHigh and
  MultilineTextFieldRendererHigh use). The rectangle is in the node's own coordinates; `clip()` adds
  each ancestor's translation and scale (not rotation) and ends in the native `INode3D.clip`.
- `IWrappedNode3DImage.setModulateColor(int)`: tint a picture (TitleBarRendererHigh, IconRendererHigh).
- `createQuickDrawNode3D` / `IWrappedNode3DQuickDraw`: polyline with line width and colour (the
  finger-trace screens).

tele8 is a probe of the clip, not a new view. `sh tt.sh tele probe on` (or `img`) replaces the view
with: the strip painted whole (TeleStrip: one continuous shape, round joins, soft edges, red zone,
1000 rpm ticks, lit picture white to amber to red), the lit picture under a clip rectangle whose
right edge is the rpm's x on the centre line, white marks above and below where the edge should be,
and a readout of the clip's screen rectangle. Modes: `on`/`grp` clip on a group holding the picture,
`img` clip on the picture itself. At the limiter the lit picture blinks (one visibility). The 10 s
`tele stats` line carries the same readout. PC preview: `gauges/tools/StripPreview.java` ->
`docs/strip-probe-preview.png`.

PC simulator: repo [audi-tt-8s-MHI2-drawing-sim](https://github.com/Tristar10/audi-tt-8s-MHI2-drawing-sim) (`sh run.sh`, `--live` for UDP from
`gauge-send.py` or OpenHaldex). It runs TeleLayout, TeleIcons, TeleStrip and TeleLink as they are
here (copied with its `sync.sh`; this branch stays the source of truth) and draws the slots with
AWT at the car's tick rate over the cockpit photos: demo or live data, painted or pieces strip,
glide between samples, 10/20/50 Hz data and 15-60 Hz ticks. For that, TeleLayout has a STRIP slot
kind and `paintedStrip` (off on the car, so tt-zoom tele8 draws as before). Not simulated: the
car's font size, EAL quirks, the head unit's speed.

Probe test (parked, map tab up): `sh tt.sh tele on`, `sh tt.sh tele demo on`, `sh tt.sh tele probe on`.
Pass: the lit part ends at the white marks while the demo sweeps, no freeze at the top (limiter
blink), frames/s in `grep tele /tmp/tt-rgd.log | tail` like tele7. If the whole strip stays dark or
fully lit, try `sh tt.sh tele probe img`. Then `sh tt.sh tele probe off`.

**Photos:** tele7 on the car, 2026-11-23: Classic and Sport in neutral, and the strip at 6620 rpm.

<p>
<a href="images/telemetry/2026-11-24-earlier-tele8-probe-1.jpg"><img src="images/telemetry/2026-11-24-earlier-tele8-probe-1.jpg" width="32%"></a>
<a href="images/telemetry/2026-11-24-earlier-tele8-probe-2.jpg"><img src="images/telemetry/2026-11-24-earlier-tele8-probe-2.jpg" width="32%"></a>
<a href="images/telemetry/2026-11-24-earlier-tele8-probe-3.jpg"><img src="images/telemetry/2026-11-24-earlier-tele8-probe-3.jpg" width="32%"></a>
</p>

### Earlier: tele7

tele5 photos and the tele6 preview: the slopes still showed seams and steps, the boost arc was
stepped, in Sport the values ran under the rev counter's ring and the preset row sat under the stock
status line, in Classic the preset ran off the left edge. tele7:
- Slopes: whole pieces are tapered quads that share edges (all tracks drawn before all fills); only
  the piece holding the rpm adds a box scaled to it.
- Boost: one fixed coloured ring (60 pieces, never redrawn) and a cover in the track colour made of
  two quarter rings (TeleIcons ARCQ) turned to the boost about the arc's centre; a black block under
  the centre line hides the cover's lower half. The arc sweeps smoothly and costs two turns a frame.
- Sport: content between x 52 and 432; preset and mode under the gear. Classic: preset at 30 % of the
  rising slope; glow behind the gear narrower (clear of the boost arc).

### Earlier: tele6

First road test (tele5 + OpenHaldex v1.1.19, 2026-11-23): mildly successful. Found: the screen froze
on reaching the limiter (all 84 strip pieces changed colour on every flash, and the first time each
needed new pictures); the brake read about 1 bar off the brakes; the stepped strip was not exact.
tele6: the strip is 21 straight pieces (10 per slope, the flat middle one), each a dark track plus a
fill box that is only scaled to the exact rpm (turned boxes on the slopes, `rot` on BOX slots); the lit
part takes one colour by rpm (4 steps white to amber, red past the shift point); at the limiter only
the fill blinks. Brake: EMA (0.3 per 30 Hz tick) with a 2 bar dead band.

**Photos:** tele5 on the first road test, 2026-11-23 (photos while driving), and putting the jar back after it.

<p>
<a href="images/telemetry/2026-11-23-earlier-tele6-1.jpg"><img src="images/telemetry/2026-11-23-earlier-tele6-1.jpg" width="32%"></a>
<a href="images/telemetry/2026-11-23-earlier-tele6-2.jpg"><img src="images/telemetry/2026-11-23-earlier-tele6-2.jpg" width="32%"></a>
<a href="images/telemetry/2026-11-23-earlier-tele6-3.jpg"><img src="images/telemetry/2026-11-23-earlier-tele6-3.jpg" width="32%"></a>
<a href="images/telemetry/2026-11-23-earlier-tele6-4.jpg"><img src="images/telemetry/2026-11-23-earlier-tele6-4.jpg" width="32%"></a>
<a href="images/telemetry/2026-11-23-earlier-tele6-5.jpg"><img src="images/telemetry/2026-11-23-earlier-tele6-5.jpg" width="32%"></a>
<a href="images/telemetry/2026-11-24-earlier-tele6-6.jpg"><img src="images/telemetry/2026-11-24-earlier-tele6-6.jpg" width="32%"></a>
</p>

### Earlier: tele5

The receiver's port. With wired CarPlay up, UDP 49160 was taken ("BindException ... 0.0.0.0:49160",
`*.49160` in netstat, no ttlink running): CarPlay's AirPlay receiver binds ports in the same
49153-49162 range the firewall opens. User decision 2026-11-23: port discovery. OpenHaldex v1.1.19
sweeps 49153..49162 with one probe every 250 ms until a TTA1 answers and then keeps the port the
answer came from (re-sweeping after 3 s without acks). tele5 binds the first free port from the top,
49162 down to 49153 (CarPlay seems to fill the range from the bottom), logs `tele rx listening udp N`,
and acks and commands leave from that socket. PC test with 49162 held: bound 49161, 121/121 acked,
presets ok. Not yet known: whether CarPlay ever wants the port we took when it connects after the
view is on (then CarPlay would fail); a netstat with the phone in and out would show its set.

### Earlier: tele4

tele3 on the car: once the view did not draw after `tele on` (a job posted while the HMI was still
starting can be dropped, and the tick thread then waited for it forever), and after a quick restart
the link stayed at "NO LINK" with OpenHaldex probing. tele4: a job with no answer in 2 s is given up
and the frame sent again (`tele job lost` in the log); every 10 s while the view is on, one
`tele stats:` line with frames/s, job times, a stuck job's age, and the receiver: port
open/binding/closed, rx, acks, bad datagrams and the last sender in those 10 s, bind errors (logged
on the first three and every 30th; the bind is retried every 2 s, e.g. while an exiting HMI still
holds 49160).

The switches are in /tmp: they survive an HMI-only restart, not a full MMI reboot (then the view is
off unless `sh tt.sh tele boot on`).

Wired CarPlay stopping during these tests was not tt-zoom: `smartphone_integrator` dropped the
iPhone (`[SI] disconnectDevice`); forgetting the car on the iPhone and pairing again fixed it.

### Earlier: tele3

tele2 on the car (2026-11-23): `-deg` tilt is right. The car's font draws about 1.45x the preview's at
the same size (cap height about the size itself), so texts crowded their neighbours; the gear was
soft; refresh looked slow. tele3: texts at 70 % of the layout size (`/tmp/tt-tele-font` holds another
percentage to try), the gear drawn as our own stroke glyphs (TeleIcons GLYPH, sharp at any size),
84 rev-strip pieces instead of 120, 20 Haldex pieces instead of 25, tick up to 30 frames/s.

### Earlier: tele2

First car run (tele1, 2026-11-23, parked, demo values): the whole layout draws and moves. Found:
- tele1 was built on the v63 *prototype* (90300bc), not on the v63 the car runs (4e07548): the
  prototype's screen-factory hook for the "About Apple CarPlay" page came back, and a wired
  iPhone's CarPlay did not start (the wireless dongle did). tele2 merges 4e07548; apart from the 7
  Tele classes and the hooks in RgdBus, RgiPlayer and TtPanel, every class is byte-identical to
  v63 (e434810).
- EAL blends pictures as premultiplied alpha: the 10-30 % glows came out as solid red. tele2
  premultiplies every picture.
- setRotationZ turns the other way: the corner text tilted against the slopes. tele2 defaults to
  `-deg`.
- The refresh looked slow; tele2 logs `tele stats` every 10 s (frames per second, job time,
  changed slots).
- The gear (font size 154) looks soft, probably scaled up from a smaller font size.

Built from the `telemetry` branch: v63's code (nothing on `main` is missing) plus:

| File | What |
|---|---|
| `hmi/src/local/tt/TeleLayout.java`, `TeleIcons.java` | The layout and icons (the same code the PC preview draws) |
| `hmi/src/local/tt/TeleLink.java` | Receiver: UDP 49160, open only while the view is on (so `ttlink` still works when it is off); acks every TTG1 with TTA1; reads the TTP1 catalog; merges channels from several senders; `apply` sends TTC1 to the catalog's sender |
| `hmi/src/local/tt/TeleView.java`, `TeleFrame`, `TeleSlot`, `TeleJob` | Drawing. Tick thread at 20 Hz builds the layout and draws every new picture off the HMI thread (quads with 4x4 soft edges, big glows at half size, icons, solid blocks); posts one job when the picture changed. The HMI thread only creates nodes, uploads those pictures and switches visibility, text, colour (one node per colour a slot uses), position and scale. Own viewport at index 228, above the turn panel (225), opaque, so the map and the panel are hidden while it shows |
| `RgdBus.start` | starts it; `RgiPlayer` playback line `tele apply N` / `tele info`; `TtPanel.ealManager()` |

It shows only while the map tab (Classic) or the small view's map area (Sport) is up. Switches,
RAM unless noted, read within 1 s, through the kit:

```
sh tt.sh tele on | off          # view on/off (until the double press is traced)
sh tt.sh tele demo on | off     # sweeping fake values, no OpenHaldex needed
sh tt.sh tele rot deg | -deg | rad | -rad | off   # how the tilted corner text turns
sh tt.sh tele boot on | off     # flash: on at every MMI start
```

Messages go to `/tmp/tt-rgd.log` (`tele rx listening`, `tele catalog`, `tele job N ms` when a job
takes over 30 ms or reports something).

Not known until the car:
- Tilted text and icons use `setRotationZ` on a group node, never used on the car before: degrees
  or radians, and which way. `tele rot` switches it live; `off` makes them level.
- Positions come from photos; the cluster's own parts are drawn above our layer.
- How long the first build takes (about 300 nodes) and the per-frame jobs.
- The fonts are the HMI's, so text widths differ a little from the preview.

### Parked test (tele1)

| # | Do | Pass |
|---|---|---|
| T1 | Copy `hmi/out/tele1/tt-zoom.jar` (as `/tmp/tt-zoom-tele1.jar`) and the new `kit/tt.sh` to the car. `mount -uw /mnt/app; cp /tmp/tt-zoom-tele1.jar /mnt/app/eso/hmi/lsd/jars/tt-zoom.jar; cp /tmp/tt.sh /mnt/app/root/tt.sh; mount -ur /mnt/app`, restart the MMI | CarPlay, the map and the turn panel work as with v63 (the view is off by default). Back: `sh tt.sh use v63` |
| T2 | Map tab, Classic view: `sh tt.sh tele demo on`, then `sh tt.sh tele on` | The autocross view replaces the map within a second and sweeps: shift lights, rev strip, gear, boost arc. Photo. `tele job` lines in the log |
| T3 | `sh tt.sh tele rot -deg`, `rad`, `-rad` in turn if the corner text is not along the slopes | One of them follows the slopes; note which |
| T4 | Switch to the Sport view, then the car tab, then back to the map | Sport layout in the map area; nothing on the car tab; back on the map tab the view returns |
| T5 | `sh tt.sh tele off` | The map is back at once |
| T6 | With OpenHaldex on the hotspot and `ttlink` not running: `sh tt.sh tele demo off; sh tt.sh tele on` | Live values; link "Hz" shown only when slow; `tele info` (playback) shows rx and rate |

## Car test plan (parked, one step per test)

The first link test, planned on 2026-11-22/23.

| # | Do | Pass |
|---|---|---|
| 1 | MMI: turn the Wi-Fi hotspot on and note the SSID and password. Join it with the laptop | Laptop gets a 10.173.189.x address; `ping 10.173.189.1` answers. Note whether the laptop got a gateway (expected: none). If the hotspot will not start without a data plan, stop here |
| 2 | Copy `ttlink` to `/mnt/app/root/tt/`, then over SSH run `chmod +x` on it and start it with `-v` | `ttlink listening on udp 49160`. If the bind fails, the port is taken: `-p 49161`. Run it by hand for this test, not at boot |
| 3 | Laptop: `python3 gauge-send.py --host 10.173.189.1 --presets` | Laptop shows acks and rtt; ttlink shows rx, values and the catalog. Typing `2` in ttlink applies preset 2 on the laptop. This proves the path without the ESP32 |
| 4 | OpenHaldex `one-board-ble` **v1.1.16** or later (no-gateway fallback; already flashed on the board). In the OpenHaldex app enter the MMI hotspot SSID and password | The app's More > Wi-Fi > MMI gauge link "Head unit" reads 10.173.189.1 (first real run of the fallback); `uaputl sta_list` lists the ESP32; ttlink shows `esp_up_s`, `rssi`, live rpm and the catalog; the app's Wi-Fi page shows the MMI link as linked. Gear, boost and oil pressure may read 0 (that CAN message probably isn't on the Haldex bus) |
| 5 | Engine running, parked: rev it; in ttlink type a preset id | rpm follows in ttlink; `reply ... ok` and `active preset` change; the app shows the same preset; Haldex control unaffected |

## Next, after the link works

The first plan, from 2026-11-22/23, kept as written; the version log shows what became of it.

- Find how the scroll-wheel **press** reaches the HMI. Rotation arrives as
  `AbstractGUI.increment(400898, ...)` ([HMI patching](HMI-patching.md)); the press has not been
  traced yet.
- Move the receiver into `tt-zoom.jar` (Java, as RgdBus does) and draw the text page with EAL
  text nodes over the map area ([Cockpit drawing](Cockpit-drawing.md)).
- Autocross view, third draft (2026-11-23, after the FL5 Civic Type R's +R screen; waiting for the
  user's OK). Layout code `hmi/src/local/tt/TeleLayout.java` (pure Java: slots of boxes, quads,
  icons and texts, no EAL), icons `hmi/src/local/tt/TeleIcons.java` (drawn from shapes in code,
  same pixels on the car and the PC). PC preview `gauges/tools/TelePreview.java` draws the slots
  over the cockpit photos into `docs/telemetry-preview.png`, clipped by what the cluster draws above
  our layer: dials, tab bar, bottom bar and the frame over the top corners (the top corners of the
  screen do not show). A slot cut by them is a collision.
  - The map is hidden by our own opaque full-screen layer; CarPlay keeps running underneath, so
    switching back is instant. Our turn panel hides while the autocross view shows.
  - Classic view (2026-11-23, fourth pass):
    - Rev strip: straight pieces following the cluster housing, up the frame's top-left edge, flat,
      down the top-right edge. The flat middle is the fattest part (54 px) and ends exactly at the
      shift point; the slopes taper to 30 px, so every number fits inside. The scale has three parts: left slope 0-3000 rpm,
      middle 3000 rpm to the shift point, right slope shift point to 8000 (room for a higher
      rev limit later). Red zone from 7000: the unlit track there is dark red and its numbers red. Numbers sit inside the strip, dark on the lit
      part. Dark track with hairline edges; lit from cool white warming to amber over the last
      1500 rpm before the shift point, all red past it, flashing at the limiter; red marks over the
      limiter range on the outer edge.
    - Shift lights: 12 slanted lights above the strip, as wide as its fat middle, lighting from
      both ends towards the middle: green, blue, red over the last 1200 rpm (a glow behind each lit
      one). From the shift point all flash red, together with the gear notch and the red glow
      behind it.
    - Gear in a two-layer red notch under a red line with a soft glow.
    - Left of the notch: rpm, and the driver's inputs under it: accelerator (green bar, percent)
      and brake pressure (channel 21, red bar full at 100 bar, value in bar). Right of it: boost as a
      turbo-style arc from -1 to +1.5 bar (user, 2026-11-23: bar; psi as an option): segments sweep
      from vacuum (steel blue) through a white zero mark into boost, warming amber, orange, red from
      1.2 bar, with a glow while on boost; a white marker holds the peak for 3 s; the big value sits
      inside the arc; channel 8 is taken as kPa above atmosphere and probably
      reads 0 until the second LilyGO.
    - Top-left pocket, tilted along the slope: the active preset with its mode, and a Wi-Fi warning
      icon only while the link is slow (under 10 Hz) or lost. Top-right pocket, tilted: Haldex lock,
      icon and big percent over a bar along the slope with the target tick.
    - The five temperatures in one row at the bottom, one icon each, in C; amber or red out of range,
      blue while the oil is cold.
    - Tilted text and icons need EAL `setRotationZ` on the car, untested (the dial sketch never
      calibrated degrees vs radians or the sign); if it does not work they fall back to level.
    - Not on the screen: speed (the stock speedometer shows it), engine torque (not sent), G-meter,
      stopwatch.
  - Sport view, in the map area left of the rev counter (top to bottom): the preset with its mode
    (and the Wi-Fi warning when the link is slow or lost), a Haldex lock strip with the target tick
    and percent, the big gear with the five temperatures beside it, and a boost strip from -1 to
    +1.5 bar with zero marked and the value.
  - Defaults (user, 2026-11-23): shift 6500, limiter 6800, temperatures in C.
  - Presets page (kept from the first draft, for later): a panel with the catalog, green mark on the
    active preset, cursor row.
  - Open: how the scroll-wheel double press reaches the HMI (needs a trace in the car).
  - Gear: channel 13 as sent; it probably reads 0 ("N") until a second LilyGO on the powertrain
    CAN sends it (user decision 2026-11-23: no gear worked out from rpm and speed). The hotspot
    takes several clients (dnsmasq leases .10-.99), so that board can join it too: the head-unit
    receiver merges channels from every TTG1 sender, and preset commands go only to the sender of
    the preset catalog (TTP1).
- Shift cue: a sound clip played by the head unit. How to play one, and its delay, is not known
  yet.
