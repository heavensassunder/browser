#!/usr/bin/env bash
# Optional extra JVM tests with a locally supplied org.json jar; never needed to build the APK.
set -euo pipefail
cd "$(dirname "$0")"
: "${JSON_JAR:?Set JSON_JAR to a local org.json jar}"
mkdir -p build/test-json
javac -encoding UTF-8 -source 1.8 -target 1.8 -Xlint:-options -classpath "$JSON_JAR" -d build/test-json \
    src/app/excelpilot/{KeyNav,EntryPlan,TableModel,TableJson,GeminiClient}.java test/app/excelpilot/JsonTest.java
java -ea -cp "build/test-json:$JSON_JAR" app.excelpilot.JsonTest

# Storage/ownership tests use small Android API doubles, not an emulator.
javac -encoding UTF-8 -source 1.8 -target 1.8 -Xlint:-options -classpath "$JSON_JAR:build/test-json" -d build/test-json \
    test/stubs/android/content/{Context,SharedPreferences}.java test/stubs/android/util/AtomicFile.java \
    src/app/excelpilot/{EntrySession,TimingProfile,LabProfile,PendingSpec,WorkspaceStore,GeminiSeries}.java test/app/excelpilot/{StorageTest,GeminiSeriesTest}.java
java -ea -cp "build/test-json:$JSON_JAR" app.excelpilot.StorageTest
java -ea -cp "build/test-json:$JSON_JAR" app.excelpilot.GeminiSeriesTest
