#!/bin/sh
# Loads real .sflx packages (SFLX_DIR) through the real validator + QuickJS runtime on the desktop JVM.
set -e
cd "$(dirname "$0")"
ROOT=$(cd ../.. && pwd); CPP=$ROOT/app/src/main/cpp; OUT=${OUT:-/tmp/ampc-real-sflx}
JSON=${JSON:-/usr/share/java/json-android.jar}; ANDROID=${ANDROID_JAR:-/usr/lib/android-sdk/platforms/android-23/android.jar}
JH=${JAVA_HOME:-$(dirname $(dirname $(readlink -f $(which javac))))}
P=$ROOT/app/src/main/java/com/aura/player
mkdir -p $OUT/classes
[ -f $OUT/libampcjs.so ] || gcc -O2 -shared -fPIC -std=gnu11 -D_GNU_SOURCE -I$CPP/quickjs -I$JH/include -I$JH/include/linux \
  $CPP/quickjs/quickjs.c $CPP/quickjs/libregexp.c $CPP/quickjs/libunicode.c $CPP/quickjs/dtoa.c $CPP/ampcjs/ampcjs_jni.c -o $OUT/libampcjs.so -lm -lpthread
javac -encoding UTF-8 -proc:none -nowarn -cp $JSON:$ANDROID -d $OUT/classes stubs/com/aura/player/*.java JsTestStore.java "${@:-RealSflxTest.java}" $P/Js*.java \
  $P/AddonJson.java $P/AddonError.java $P/AddonStore.java $P/AddonPerm.java $P/AddonRepo.java $P/AddonAdapter.java $P/AddonNet.java $P/SubsonicAdapter.java $P/AudioFileProbe.java 2>&1 | grep -v "^Note\|Picked up" || true
