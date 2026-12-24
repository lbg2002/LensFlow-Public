#!/bin/sh
# Uses the installed Kotlin CLI or a caller-provided compiler classpath. No network or real device.
set -eu
cd "$(dirname "$0")"
out=$(mktemp -d "${TMPDIR:-/tmp}/lensflow-corecheck-XXXXXX")
trap 'rm -rf -- "$out"' EXIT
if command -v kotlinc >/dev/null 2>&1; then
  kotlinc src/main/kotlin src/test/kotlin -jvm-target 17 -include-runtime -d "$out/checks.jar"
  java -cp "$out/checks.jar" dev.lensflow.core.CoreChecksKt
else
  : "${KOTLIN_COMPILER_CP:?Set KOTLIN_COMPILER_CP to the Kotlin compiler and dependencies, or install kotlinc.}"
  : "${KOTLIN_STDLIB:?Set KOTLIN_STDLIB to the matching stdlib jar.}"
  java -cp "$KOTLIN_COMPILER_CP" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -jvm-target 17 -no-stdlib -no-reflect -classpath "$KOTLIN_STDLIB" -d "$out/checks.jar" src/main/kotlin src/test/kotlin
  java -cp "$out/checks.jar:$KOTLIN_STDLIB" dev.lensflow.core.CoreChecksKt
fi
