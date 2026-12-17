# ExcelPilot

An Android companion that types a **reviewed spreadsheet plan** into **Microsoft Excel on your PC**,
through your existing Bluetooth Keyboard app — the same IME route used by Keyloom.

It is *not* a `.xlsx` generator and not a desktop-Excel automation agent. It sends keystrokes to
the Excel window **you** focus, and it is honest about what it cannot know.

---

## Workspace and navigation safety

The app opens directly to a visual table editor. Enter a worksheet and start cell, headings,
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
  TableModel.java            editable table structure and validation
  TableEditor.java           visual cell editor
  DraftStore.java            private named drafts
  XlsxImport.java            bounded offline .xlsx worksheet import
  GeminiClient.java          optional structured Gemini request
  GeminiVault.java           encrypted, manually selected API key slots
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
- **Speed ceilings** — normal mode never exceeds 3.5 CPS; separate opt-in Lab Mode never exceeds
  4 CPS, including around simulated errors and corrections.
- **Lab safety** — random bounds, optional uncorrected typos, formula exclusion, Backspace failure,
  and Stop during a temporary typo; ordinary entry never gets injected errors.
- **Key delivery failure** — an undeliverable Tab fails the run and says placement is uncertain.
- **Probe logic** — a partial probe recommends nothing; a key that arrives as text is never
  counted as navigation.

### What `test.sh` does **not** prove

It cannot prove that your Bluetooth Keyboard app forwards key events, or that Excel accepts them.
**I have not run this against Excel or your keyboard app, and I cannot from here.** The probe
exists because that question can only be answered on your tablet.

---

## Wi-Fi connection test preview

The separate **Connections, diagnostics & history** page includes a Wi-Fi PC connection test.
The Windows component and setup are in `windows-companion/README.md`. This preview performs an
explicitly pinned, one-time encrypted connectivity test only: it cannot transmit a worksheet or
type into Windows. The full Wi-Fi typing route and Mouse Without Borders support are not implemented.
Bluetooth remains unchanged as the typing route.

## Using the workspace

1. Enter a worksheet and start cell. Use **+ Row**, **− Row**, **+ Column** and **− Column**
   to edit the table (removal affects the last row or column). Swipe horizontally for more
   columns. The editor pages through up to 10,000 data rows and 256 columns, subject to a 50,000-cell total. All cells must have values.
2. Check **fx** only for a formula you intend to type, beginning with `=`. Text that starts
   with `=` is rejected. No formula is calculated by ExcelPilot. Starter templates contain example
   values; the invoice's example total refers to the first data row based on the start cell when
   the template is inserted. Update it if the start cell or rows change, and review every formula.
3. Use **Save draft** to save a named, possibly incomplete table on this device. Open, replace or
   delete drafts from the workspace. Drafts contain spreadsheet contents in app-private storage;
   they are not encrypted by ExcelPilot and are not included in app backup. Uninstalling or
   clearing app storage deletes them. The current working copy is also auto-saved separately after
   edits and when leaving the app; named drafts are never changed by auto-save. Storage errors,
   size limits or sudden process death can prevent the latest changes from being saved, so save
   important work as named drafts. Prepared plans and run logs are separate from drafts.
4. Choose 1 to 3.5 characters per second, or enter an optional target duration in hours
   (up to 12). Duration distributes waits over the plan and overrides the pace field; a target
   that would exceed 3.5 CPS is rejected. Optional varied timing alternates slower and faster
   waits without exceeding the ceiling. Optional breaks add 3 seconds after every 40 characters.
   Neither option inserts typos, backspaces or changes values. The preview shows estimated active
   time and key actions before confirmation; the countdown, manual pauses and device/connection
   delays are extra. Confirmation stores the plan privately; it sends nothing yet.
5. Select the named sheet and starting cell in Excel. Focus the Bluetooth Keyboard app's
   field, switch to ExcelPilot, and press **Start**. There is a countdown and a progress dashboard.
   The keyboard shows estimated active time before starting and approximate time remaining during
   accurate entry (excluding manual pauses and an in-progress delay). Lab Mode is unpredictable.
   A same-editor Android input restart (for example after Enter clears the Bluetooth app's input)
   does not pause the run. Hiding the keyboard or changing input target still pauses a live session;
   the keyboard shows the reason. Return to the same Bluetooth app,
   check the connection and Excel's current cell and editing position, then press **Resume** and
   **Confirm resume**. The app cannot verify that position. Stopping cannot undo entered data.
   Android may kill the keyboard process, or a connection/key event may fail; those runs cannot be
   safely resumed. Keep the tablet powered and the connection active.
6. Verify the result in Excel. Android accepting events does not prove Excel received them,
   and ExcelPilot does not calculate or verify formulas. After interruption, the dashboard shows
   the last cell in progress, not a verified restart point. If the keyboard process is killed,
   inspect Excel, use **Delete prepared plan** to discard the interrupted run, and prepare a new
   plan from a manually chosen point. ExcelPilot never automatically replays uncertain cells.

Long-duration runs are best-effort estimates, not scheduled background jobs or guarantees of
completion at an exact time. The app cannot verify Excel during a run. If interrupted, inspect
Excel before preparing a new plan; there is no automatic replay or undo.

The prepared plan is removed on completion, failure, or stop, or via **Delete prepared plan**.
It can remain after abrupt termination until explicitly deleted. **Run history** stores only
local timestamps, outcome and character counts, not spreadsheet data; it can be deleted.
Templates and manual planning work offline.

## Import a PDF offline (best effort)

Choose **Import PDF (best effort)** and optionally select a page range. The app extracts selectable text locally, then offers an
editable three-column table: PDF page, line number and extracted text. It does not create a
workbook file; after review and Prepare, the keyboard types the table into the Excel cell you
select. This is **not** a reconstruction of the PDF's original rows, columns, merges or formatting.
Extraction may omit or misorder text. Pages with no selectable text are reported; scanned/image-only
PDFs require OCR and are not supported. Some PDFs with unusual fonts or encryption cannot be read.
Whitespace and control characters are normalized, long lines split, and lines beginning with
`=`, `+`, `-` or `@` get a `Text: ` prefix to reduce formula-injection risk. Excel may still
reinterpret values. Review before using the result and do not use it for critical data without
verification. Multi-column navigation must be verified just as for other three-column plans.

PDFs are limited to 8 MiB, 100 pages, 8,000 extracted lines and 1.5 million extracted characters;
the ordinary plan limits still apply. Large documents can take a long time to type at the safety
pace. Extraction uses bundled PDF.js in a network-blocked WebView, never uploads the document,
and may require an updated Android System WebView. PDF.js license details are in `third_party/`.

## Import an Excel workbook

Use **Import Excel file (.xlsx)** and select a local workbook with Android's file picker. Choose a
worksheet, then confirm before it replaces the current editor table. Reading is offline; the file
is not sent to Gemini. The app loads the used cells into their relative row and column positions,
sets the worksheet name, and suggests the used range's top-left cell as the starting cell. You
must select that worksheet and cell yourself on the PC: ExcelPilot cannot control or see Excel.

The first used row is treated as headings; it cannot contain formulas. Blank cells within the
used range appear blank and must be filled before entry: the app will not clear existing target
cells. Each selected worksheet is limited to 10,000 data rows plus headings, 256 columns, 50,000
cells, 2,000 characters per cell and 2 million characters total. Workbooks are limited to 128 MiB
compressed ZIP stream, 512 MiB expanded, 20,000 ZIP entries, and 32 MiB per selected XML part; shared
strings are limited to 200,000. Large files can still exceed the tablet’s available memory. Only one
worksheet is loaded per plan. Named drafts have an 8-million-character serialized size limit;
the automatic working copy is limited to 32 MiB and may be slow for large tables.
Gemini generation has separate smaller limits. Encrypted workbooks,
old `.xls` files, Excel error cells, shared/array formulas and formulas in the heading row are
not supported. Ordinary formula text is imported explicitly as a formula; formulas retain their
original references if you change the start cell, and ExcelPilot does not calculate them. Some
formula constructs are rejected during plan validation; edit them before preparing.

Import does **not** reproduce formatting, number formats, charts, macros, images, merged layouts
or calculated results. Dates and currency can appear as raw numeric values, and Excel may
reinterpret values when typed. Review and edit every cell and formula before preparing a run.
Use a disposable worksheet first. Imported content stays on the device unless you separately
include it in a Gemini prompt; named drafts contain data until you delete them.

## Lab Mode (synthetic test data only)

Lab Mode is separate from ordinary accurate entry. Enable it in the workspace to use random
intervals (no typing faster than **4 characters per second**) without setting a CPS value. Its
settings override the normal pace, target duration and normal timing options. Finish time is
unpredictable. You can adjust:

- **Typo chance:** 0–10% per eligible ASCII letter. Headings and text cells are eligible; digits,
  non-ASCII characters and formula cells do not receive simulated typos. The actual percentage
  will vary. By default each simulated wrong letter is followed by a real Backspace and the
  intended letter. You can explicitly opt to leave some errors uncorrected; approximately 35%
  of generated typo events then remain wrong, like Keyloom's synthetic mode.
- **Pause chance and maximum:** a random break opportunity occurs after 250–600 characters;
  the user-set chance is applied at each opportunity, with a maximum break of 0–180 seconds.
  Short plans may have no breaks. Pause, resume and stop work during breaks.

Before enabling a nonzero typo rate, use **Test Backspace for Lab typos** in the app. In a
**disposable** Excel cell, follow the instructions to send `probe`, Backspace and Enter through
the same Bluetooth Keyboard app; confirm only if the cell contains exactly `prob`. Re-test
when the keyboard app, device or connection changes. The app cannot see Excel and cannot
verify the correction: if Backspace, focus, the connection or Stop behaves unexpectedly, wrong
characters may remain or other data may be deleted. **Never use Lab Mode on important data.**
Review the plan and explicit Lab warning before preparing, then press Start in the keyboard.

Normal mode stays accurate and keeps its **3.5 CPS** ceiling; it does not insert typos or
Backspace. Lab Mode has the separately requested 4 CPS maximum. Neither mode can guarantee
what Excel received or undo changes. If interrupted, check every affected cell manually.

## Optional Gemini table drafting

The app needs Internet permission only for this optional feature. Open **Gemini key settings**
for your own Google Gemini API key and choose an available model ID. Three manually selectable
slots are encrypted with a device-local Android Keystore key; saved keys are never displayed.
You can delete each slot. This is separate from Keyloom's keys: ExcelPilot does not access another
app's storage. The app makes no automatic retries or key changes to bypass rate limits.

Choose **Draft table with Gemini**, type a request and explicitly press **Send request**. Leave
the optional content-length field blank for one small draft. To aim for a longer worksheet, enter
hours (up to 12): the app requests multiple batches, up to 30 requests, until the estimated active
typing time reaches the target or a limit/error stops it. It estimates at the workspace's normal
pace and optional breaks, not the separate target-duration setting. In Lab Mode it uses a 2 CPS
reference only; random pauses and typos make the actual duration unpredictable. This is an estimate,
not a guarantee, and the final batch can overshoot. Each request asks for up to 100 rows and 12
columns, and is still subject to model output limits and the overall worksheet safeguards.

Multi-batch generation can take time and use more quota or incur charges. The prompt is sent with
each request, along with the headings generated by the first batch. The existing workspace is not
sent. You may stop and choose whether to use already completed batches; incompatible or incomplete
batches aren't added. If Gemini repeats rows, changes its headings, hits a limit or fails, the result
may be shorter than requested. A completed result is never automatically inserted: inspect the
summary and choose **Use draft** or **Keep current table**. The selected key is never automatically
changed and errors are not automatically retried. Do not include confidential information unless
you intend to send it to Google.

Requests can accept JSON in a code fence or simple scalar cells. Unmarked `=` values are rejected,
not silently converted to formulas. Gemini produces structured table data, **not executable code**;
the app validates the result and always requires a separate plan review, confirmation and keyboard
Start. Check every cell and formula: AI can invent data or repeat rows. ExcelPilot does not calculate
formulas or verify Excel's response.

Gemini connectivity, billing, model availability and Android Keystore behaviour require testing
on your device with your own account. Core tests do not contact Google. Optional JVM tests of draft
and Gemini JSON parsing can be run with a local org.json jar using `JSON_JAR=/path/to/json.jar bash
test-json.sh`; no extra jar is needed to build the Android app.
