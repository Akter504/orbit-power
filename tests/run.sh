#!/bin/sh
set -eu
cd "$(dirname "$0")/.."
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
java -m jdk.compiler/com.sun.tools.javac.Main -source 8 -target 8 -Xlint:-options -encoding UTF-8 -d "$out" \
    app/src/main/java/io/orbit/power/protocol/*.java tests/ProtocolTest.java
java -cp "$out" io.orbit.power.protocol.ProtocolTest
