#!/usr/bin/env bash
# Сборка отладочного APK модуля Stretch 4:3.
# Требуется JDK 17 (AGP 8.5.x не поддерживает JDK 27) и Android SDK с platform 34.
set -euo pipefail

# При необходимости поправьте пути под свою машину:
export JAVA_HOME="${JAVA_HOME:-/tmp/opencode/tools/jdk}"
export ANDROID_HOME="${ANDROID_HOME:-/tmp/opencode/tools/sdk}"
export PATH="$JAVA_HOME/bin:$PATH"

if [ ! -x "$JAVA_HOME/bin/java" ]; then
  echo "JDK 17 не найден в $JAVA_HOME — задайте JAVA_HOME." >&2
  exit 1
fi

echo "sdk.dir=$ANDROID_HOME" > local.properties

./gradlew assembleDebug --no-daemon
echo
echo "APK: app/build/outputs/apk/debug/app-debug.apk"
