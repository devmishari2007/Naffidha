#!/usr/bin/env bash
# JVM unit tests for the pure core (no Android, no device needed).
set -euo pipefail
cd "$(dirname "$0")/.."
mkdir -p build/test-classes
javac -encoding UTF-8 -d build/test-classes \
  src/com/defha/naffidha/Arabic.java \
  src/com/defha/naffidha/CommandParser.java \
  src/com/defha/naffidha/AgentJson.java \
  src/com/defha/naffidha/AppAliases.java \
  src/com/defha/naffidha/Learned.java \
  src/com/defha/naffidha/ModelSelect.java \
  src/com/defha/naffidha/GeminiRequest.java \
  src/com/defha/naffidha/PianoEngine.java \
  src/com/defha/naffidha/OfflinePolicy.java \
  src/com/defha/naffidha/Routines.java \
  src/com/defha/naffidha/ColorFinder.java \
  src/com/defha/naffidha/SpokenCalc.java \
  src/com/defha/naffidha/LocalIntent.java \
  tests/TestMain.java
java -cp build/test-classes TestMain
