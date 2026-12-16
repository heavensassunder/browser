#!/usr/bin/env bash
# Run with `bash test.sh` from a Termux checkout.
# These are plain JVM tests: no Android SDK, no tablet, no Excel, no Bluetooth app.
set -euo pipefail
cd "$(dirname "$0")"
umask 077

classes=build/test
rm -rf "$classes"
mkdir -p "$classes"

# Only the pure-Java classes are compiled here. They must never import android.*.
core="src/app/excelpilot/KeyNav.java
      src/app/excelpilot/EntryPlan.java
      src/app/excelpilot/EntrySession.java
      src/app/excelpilot/NavigationProbe.java
      src/app/excelpilot/FocusTransition.java
      src/app/excelpilot/PlanInput.java
      src/app/excelpilot/TableModel.java
      src/app/excelpilot/TimingProfile.java
      src/app/excelpilot/LabProfile.java
      src/app/excelpilot/XlsxImport.java
      src/app/excelpilot/PlanReview.java"

echo 'Compiling the pure-Java core…'
javac -encoding UTF-8 -source 1.8 -target 1.8 -Xlint:-options \
    -d "$classes" $core test/app/excelpilot/CoreTest.java test/app/excelpilot/XlsxImportTest.java

if grep -l 'import android' $core >/dev/null 2>&1; then
    echo 'The core must stay free of android imports so it can be tested off-device.' >&2
    exit 1
fi

echo 'Running tests…'
java -ea -cp "$classes" app.excelpilot.CoreTest

# Optional standalone PDF layout tests; Android/Termux builds do not require Node.js.
if command -v node >/dev/null 2>&1; then node test/pdf/extract.test.js; node test/pdf/runtime.test.js;
else echo 'PDF JavaScript tests skipped (Node.js is not installed).'; fi
