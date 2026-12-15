# ExcelPilot

An Android companion that types a **reviewed spreadsheet plan** into **Microsoft Excel on your PC**,
through your existing Bluetooth Keyboard app — the same IME route used by Keyloom.

It is *not* a `.xlsx` generator and not a desktop-Excel automation agent. It sends keystrokes to
the Excel window **you** focus, and it is honest about what it cannot know.

---

## Workspace and navigation safety

The app opens directly to the planning workspace. Enter a worksheet and start cell, headings,
rows, and a typing pace. Review the exact cells and key sequence before confirming; Start is a
separate action in the keyboard. The app cannot inspect Excel, so select the correct worksheet
and starting cell yourself, and test in a disposable range first.

Individual key diagnostics remain under **Navigation & keyboard settings**. A successful Enter
probe is required for a plan. Multi-column plans additionally require the explicit two-column
row-transition test in settings. This is a manual test with real text, Tab, Enter and Left; merely
knowing that individual keys work does not prove their combined behaviour. Re-test after changing
the keyboard app, connection, Excel settings or device. Do not confirm unless the test lands on
the specified cell and both test values are present.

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
  MainActivity.java          planning workspace and navigation settings
  PlanInput.java             validated delimited plan input
  SessionLog.java            local metadata-only run history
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
5. In the ExcelPilot keyboard panel, press the corresponding probe button, then record what Excel did in the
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
  `Tab, Enter, Left, Tab, Enter, Left, Tab, Enter, Left, Tab`; three columns steps `Left` twice;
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

## Using the workspace

1. Set the worksheet name, start cell, headings and data. Separate columns with `|`, with
   one data row per line. Enter `\|` for a literal pipe and `\\` for a backslash.
   Blank cells and blank lines are not supported. Values are not silently trimmed.
2. Prefix an explicitly intended formula with `FORMULA:`, for example `FORMULA:=SUM(A2:A3)`.
   A text value starting with `=` is rejected rather than silently turned into a formula.
   Use `TEXT:` to enter text beginning with the literal `FORMULA:` prefix.
3. Starter templates insert example headings and rows; replace them with your own data and
   review all values and formulas. Multi-column plans require the row-transition test above.
4. Choose 1 to 3.5 characters per second. Review the exact planned cells and key actions,
   then confirm. This privately stores the plan; it sends nothing yet.
5. Select the named sheet and starting cell in Excel. Focus the Bluetooth Keyboard app's
   field, switch to ExcelPilot, and press **Start**. There is a countdown. Pause, resume or
   stop from the keyboard; stopping cannot undo already-entered data.
6. Verify the result in Excel. Android accepting events does not prove Excel received them,
   and ExcelPilot does not calculate or verify formulas.

The prepared plan is removed on completion, failure, or stop, or via **Delete prepared plan**.
It can remain after abrupt termination until explicitly deleted. **Run history** stores only
local timestamps, outcome and character counts, not spreadsheet data; it can be deleted.
Templates work offline. There is no AI integration or account in this version.
