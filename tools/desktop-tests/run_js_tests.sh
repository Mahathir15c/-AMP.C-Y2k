#!/bin/sh
# Builds the QuickJS bridge for this machine and runs the JavaScript runtime tests on the desktop JVM.
# Needs: gcc, a JDK 17+, the app sources, and org.json (apt: libandroid-json-org-java) plus any android.jar (compile only).
set -e
cd "$(dirname "$0")"
ROOT=$(cd ../.. && pwd); CPP=$ROOT/app/src/main/cpp; OUT=${OUT:-/tmp/ampc-js-test}
JSON=${JSON:-/usr/share/java/json-android.jar}; ANDROID=${ANDROID_JAR:-/usr/lib/android-sdk/platforms/android-23/android.jar}
JH=${JAVA_HOME:-$(dirname $(dirname $(readlink -f $(which javac))))}
rm -rf $OUT; mkdir -p $OUT/classes
gcc -O2 -shared -fPIC -std=gnu11 -D_GNU_SOURCE -I$CPP/quickjs -I$JH/include -I$JH/include/linux \
  $CPP/quickjs/quickjs.c $CPP/quickjs/libregexp.c $CPP/quickjs/libunicode.c $CPP/quickjs/dtoa.c $CPP/ampcjs/ampcjs_jni.c -o $OUT/libampcjs.so -lm -lpthread
P=$ROOT/app/src/main/java/com/aura/player
# only the runtime classes and what they need; Main, Tidal and AdapterRegistry are desktop stubs (they need Android)
javac -encoding UTF-8 -proc:none -nowarn -cp $JSON:$ANDROID -d $OUT/classes stubs/com/aura/player/*.java JsTest.java SubsonicTest.java $P/Js*.java \
  $P/AddonJson.java $P/AddonError.java $P/AddonStore.java $P/AddonPerm.java $P/AddonRepo.java $P/AddonAdapter.java $P/AddonNet.java $P/SubsonicAdapter.java $P/YtQuickAdapter.java $P/YtSession.java $P/YtProxy.java $P/AudioFileProbe.java 2>&1 | grep -v "^Note\|Picked up" || true
java -Dampc.jslib=$OUT/libampcjs.so -Dampc.prelude=$ROOT/app/src/main/assets/ampc/prelude.js -cp $OUT/classes:$JSON:$ANDROID com.aura.player.JsTest
java -cp $OUT/classes:$JSON:$ANDROID com.aura.player.SubsonicTest
