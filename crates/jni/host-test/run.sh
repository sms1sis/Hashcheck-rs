#!/usr/bin/env bash
# Loads the JNI library into a desktop JVM and exercises every native function.
# Needs a JDK (javac) and Linux (it checks descriptors through /proc).
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
root="$(cd "$here/../../.." && pwd)"
cargo build --manifest-path "$root/Cargo.toml" -p hashcheck-jni
out="$(mktemp -d)"
trap 'rm -rf "$out"' EXIT
javac -d "$out" "$here"/app/hashcheck/*.java
java --add-opens java.base/java.io=ALL-UNNAMED -cp "$out" app.hashcheck.HostTest \
  "$root/target/debug/libhashcheck_jni.so"
