# ExcelPilot

An Android companion that types a **reviewed spreadsheet plan** into **Microsoft Excel on your PC**,
through your existing Bluetooth Keyboard app — the same IME route used by Keyloom.

It is *not* a `.xlsx` generator and not a desktop-Excel automation agent. It sends keystrokes to
the Excel window **you** focus, and it is honest about what it cannot know.

---

## Start here: the navigation probe

**Nothing else in this app is trustworthy until you run the probe once on your real setup.**

Excel needs `Tab` and `Enter` to *move between cells*. Keyloom only ever proved that committed
*text* reaches the PC. A `'\t'` character is not the `Tab` key, and this app will never treat them
as interchangeable.

So the first screen runs four steps:

| Step | What the app sends | What Excel should do |
| :--- | :--- | :--- |
| 1 | the text `probe` | the cell shows `probe`; selection stays put |
| 2 | a **real `Tab` key event** (down + up) | selection moves one cell right, no tab character in the text |
| 3 | a **real `Enter` key event** (down + up) | selection moves down, no line break in the text |
| 4 | a **real `Left`-arrow key event** | selection moves one cell left |

You record what actually happened. The app then decides:

- **Tab *and* Enter both moved the selection** → multi-column entry is unlocked.
- **A key arrived as cell text, or did not reach Excel** → the app stays **single-column** and
  says plainly that this route cannot move between cells reliably.
- **Partial** (only Tab worked) → still single-column. Both keys are required.

Answers are stored locally so you only do this once. "Clear probe answers" locks multi-column
entry again.

---

## How input actually reaches Excel

```
ExcelPilot keyboard (InputMethodService)
  ├─ text      → InputConnection.commitText(one character, 1)
  └─ navigation → InputConnection.sendKeyEvent(KeyEvent.DOWN, code)
                  InputConnection.sendKeyEvent(KeyEvent.UP,   code)
                          ↓
        your Bluetooth Keyboard app's focused text field
                          ↓
                     your PC, focused Excel window
```

This is the Keyloom route, unchanged: no Accessibility service, no screen overlay, no native
Bluetooth HID, no PC companion. `minSdk 27` (Android 8.1), no Gradle.

A failed `sendKeyEvent` is treated as a **hard failure**. The run stops and says cell placement is
no longer certain — it never carries on pretending the cursor is where it planned to be.

---

## What the app cannot do

Stated in the UI, not just here:

- It **cannot see your PC screen**.
- It **cannot confirm which cell is selected** in Excel.
- It **cannot know whether Excel accepted a key**, even when the Android side reported success.
- It **never claims a target range is empty**. It cannot inspect the workbook.
- **Stopping does not undo anything.** Values already entered stay in Excel. The app will not
  send `Ctrl+Z` or clear cells behind your back.
- Formulas are typed as text for Excel to calculate. The app never claims Excel calculated them.

Anything you type into those cells is therefore *planned*, not *verified*. Check Excel afterwards.

---

## Repository layout

```
AndroidManifest.xml          minSdk 27 / targetSdk 28, IME service + launcher
build.sh                     aapt2 → javac → d8 → zipalign → apksigner
test.sh                      plain JVM tests, no Android needed
src/app/excelpilot/
  KeyNav.java                navigation strategies behind one interface
  EntryPlan.java             validated, deterministic plan + exact traversal
  EntrySession.java          countdown, paced entry, pause/resume/stop, progress
  NavigationProbe.java       the four-step probe and what it implies
  ExcelPilotIme.java         Android side: commitText + real KeyEvent sending
  PendingSpec.java           reviewed-plan hand-off between activity and IME
  MainActivity.java          launcher + probe screen
test/app/excelpilot/
  CoreTest.java              the tests described below
```

`KeyNav`, `EntryPlan`, `EntrySession` and `NavigationProbe` deliberately contain **no `android.*`
imports**. `test.sh` fails the build if that ever changes, so the logic stays testable on a plain JVM.

---

## Build and run in Termux

```bash
apt update
apt install -y openjdk-21 aapt aapt2 d8 apksigner zip openssl libcurl curl
git clone https://github.com/heavensassunder/browser
cd browser
bash test.sh     # pure JVM tests
bash build.sh    # signed APK at build/ExcelPilot.apk
termux-open --view build/ExcelPilot.apk
```

`build.sh` fetches a pinned, SHA-256-checked API 35 `android.jar` (about 26 MiB) on first run. Set
`ANDROID_JAR` to an existing platform jar to skip that, or `ANDROID_HOME` to an SDK that has
`platforms/android-35/android.jar`.

The signing identity lives in `${XDG_CONFIG_HOME:-$HOME/.config}/excelpilot/`. Keep it private and
back it up: an APK signed with a different identity cannot update an installed copy, and
uninstalling first loses your probe answers.

### Run the probe

1. In your Bluetooth Keyboard app, connect to the PC and confirm ordinary typing reaches a text
   field there.
2. In ExcelPilot, press **Enable ExcelPilot keyboard** and enable it in Android's input settings.
3. In the Bluetooth app, focus its text field and switch to **ExcelPilot keyboard**.
4. On the PC, click an empty Excel cell to start from.
5. In the ExcelPilot keyboard panel, press **Send probe step**, then record what Excel did in the
   app. Repeat for each of the four steps.

A short manual comparison is worth doing too: type `Tab` and `Enter` yourself from inside the
Bluetooth app's field and see whether Excel moves. If Excel does not move for a physical Tab, no
amount of app-side key events will fix that, and single-column is the honest answer.

---

## Tests

`bash test.sh` runs real assertions and prints a pass line only when all of them hold. It needs no
Android SDK, no tablet, no Excel and no Bluetooth app.

Covered:

- **Plan shape** — dimensions, row-major ordering, offset start cells, heading placement.
- **Exact values** — non-ASCII text, currency, `&`, quotes, formulas preserved byte for byte.
- **Injection guards** — text beginning with `=` is refused rather than rewritten; it is accepted
  only when explicitly declared a formula. Unbalanced formulas, embedded line breaks, control
  characters, fake numbers and impossible dates (`31/02/2020`) are refused.
- **Cell references** — `A/Z/AA/AZ/AAA/XFD` round trips, rejecting `A0`, `1A` and past `XFD`.
- **Traversal** — the exact key sequence. Two columns over four rows is
  `Tab, Down, Left, Tab, Down, Left, Tab, Down, Left, Tab`; three columns steps `Left` twice;
  a single column emits no `Tab` and no `Left` at all.
- **Navigation honesty** — only real key navigation may drive a multi-column plan; committed
  characters never advertise themselves as navigation.
- **No input before confirmation** — running without an explicit `start()` sends nothing.
- **Pause/resume** — nothing is sent while paused; no characters are lost or duplicated.
- **Stop** — ends the run, sends nothing afterwards, and the message never claims a rollback.
- **Countdown** — holds every keystroke until it finishes.
- **3.5 CPS ceiling** — enforced at construction and in the delay actually used; `3.5` is a
  genuine pace, not rounded up to 4.
- **Key delivery failure** — an undeliverable Tab fails the run and says placement is uncertain.
- **Probe logic** — a partial probe recommends nothing; a key that arrives as text is never
  counted as navigation.

### What `test.sh` does **not** prove

It cannot prove that your Bluetooth Keyboard app forwards key events, or that Excel accepts them.
**I have not run this against Excel or your keyboard app, and I cannot from here.** The probe
exists because that question can only be answered on your tablet.

---

## Status

Built and tested: the core plan/validation/traversal/session logic and its tests, the probe, the
IME key-sending layer, and the build scripts.

**Not yet built:** the plan-entry screen (choose a template or rows → review exact cells and
formulas → set the starting cell → Prepare) and persisting the prepared plan for the IME to run.
`PendingSpec.load()` currently returns `null` on purpose, so the keyboard panel says "no reviewed
plan is prepared" rather than inventing one. That is the next piece, and it will only allow
multi-column plans once the probe has confirmed Tab and Enter.

No AI service is used anywhere in this app. Nothing leaves the device.

## Deliberate limits

- No simulated typos, backspaces or fake corrections. Values are exact; variable pacing would
  affect timing only, never content.
- The app is presented as automation. It is not dressed up as a human operator.
- No logs of spreadsheet contents are written.
- No `Ctrl+Z`, no clearing cells, no attempt to repair a questionable run.

## License

MIT — see `LICENSE`.
