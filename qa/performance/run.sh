#!/usr/bin/env bash
set -euo pipefail
root="$(cd "$(dirname "$0")/../.." && pwd)"; o="$(mktemp -d)"; trap 'rm -rf "$o"' EXIT
java="${JAVA_HOME:-/usr/lib/jvm/java-17-openjdk-amd64}/bin/java"
if command -v kotlinc >/dev/null; then kotlinc "$root"/core/src/main/kotlin/dev/lensflow/core/*.kt "$root/qa/performance/CatalogBench.kt" -include-runtime -d "$o/bench.jar"; cp="$o/bench.jar"
else
  : "${GRADLE_HOME:?set Gradle 9.4.1 directory or install Kotlin CLI}"
  stdlib="$(find "$GRADLE_HOME/lib" -maxdepth 1 -name 'kotlin-stdlib-*.jar' | head -1)"
  "$java" -Xmx320m -XX:ActiveProcessorCount=2 -cp "$GRADLE_HOME/lib/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -classpath "$stdlib" -d "$o/bench.jar" "$root"/core/src/main/kotlin/dev/lensflow/core/*.kt "$root/qa/performance/CatalogBench.kt"
  cp="$o/bench.jar:$stdlib"
fi
nice -n 15 "$java" -Xms32m -Xmx256m -XX:ActiveProcessorCount=2 -cp "$cp" dev.lensflow.qa.CatalogBenchKt "${1:-7}"
