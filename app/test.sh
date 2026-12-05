#!/bin/sh
# PC에서 규칙 테스트 (core 패키지 + 소리 연결 sfx.AudioDirector, 안드로이드 없이). 사용: sh test.sh
set -e
cd "$(dirname "$0")"
JAVA_HOME="${JAVA_HOME:-$(/usr/libexec/java_home -v 11 2>/dev/null || true)}"
JAVAC="${JAVA_HOME:+$JAVA_HOME/bin/}javac"
JAVA="${JAVA_HOME:+$JAVA_HOME/bin/}java"
OUT=build/test
rm -rf "$OUT" && mkdir -p "$OUT"
"$JAVAC" -encoding UTF-8 -source 8 -target 8 -Xlint:-options -d "$OUT" \
    src/uos/silentdial/core/*.java test/uos/silentdial/core/*.java     src/uos/silentdial/sfx/Mix.java src/uos/silentdial/sfx/Cue.java src/uos/silentdial/sfx/AudioSink.java src/uos/silentdial/sfx/AudioDirector.java
"$JAVA" -ea -cp "$OUT" uos.silentdial.core.CoreTest
