#!/usr/bin/env bash
set -euo pipefail
root="$(cd "$(dirname "$0")/../.." && pwd)"; o="$(mktemp -d)"; trap 'rm -rf "$o"' EXIT
java="${JAVA_HOME:-/usr/lib/jvm/java-17-openjdk-amd64}/bin/java"
: "${GRADLE_HOME:?set path of Gradle 9.4.1}"
stdlib="$(find "$GRADLE_HOME/lib" -maxdepth 1 -name 'kotlin-stdlib-*.jar'|head -1)"
nice -n15 "$java" -Xmx320m -XX:ActiveProcessorCount=2 -cp "$GRADLE_HOME/lib/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -classpath "$stdlib" -d "$o/cache.jar" "$root"/app/src/main/java/dev/lensflow/app/PreviewFileCache.kt "$root"/qa/performance/CacheBench.kt
nice -n15 "$java" -Xmx256m -XX:ActiveProcessorCount=2 -cp "$stdlib:$o/cache.jar" dev.lensflow.app.CacheBenchKt
