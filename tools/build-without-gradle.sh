#!/bin/bash
# Build + sign without Gradle (Debian/Ubuntu: apt install aapt zipalign apksigner dalvik-exchange android-framework-res).
# usage: KS=/path/aura-release.jks KS_ALIAS=aura KS_PASS=... AJ=/path/android.jar tools/build-without-gradle.sh <project root> <out.apk>
# NOTE: dx does NOT desugar lambdas / method references. The sources must stay lambda-free (7.4), or use D8 instead of dx.
set -e
# 9.0 NOTE: this script builds the Java part only (no NDK). The result has no libaura_native.so and runs on the AudioTrack fallback. Use Gradle / the Colab notebook for the native engine.
P="$1"; OUT="$2"
: "${AJ:?set AJ to an API 34+ android.jar}" "${KS:?set KS to the .jks}" "${KS_PASS:?set KS_PASS}"
KS_ALIAS=${KS_ALIAS:-aura}
M="$P/app/src/main"
W=$(mktemp -d); mkdir -p $W/gen $W/classes
VN=$(grep versionName "$P/app/build.gradle" | sed "s/.*'\(.*\)'.*/\1/")
VC=$(grep versionCode "$P/app/build.gradle" | awk '{print $2}')
sed 's#<manifest #<manifest package="com.aura.player" #' $M/AndroidManifest.xml > $W/AndroidManifest.xml
aapt package -f -m -J $W/gen -M $W/AndroidManifest.xml -S $M/res -I /usr/share/android-framework-res/framework-res.apk \
  --min-sdk-version 34 --target-sdk-version 36 --version-code $VC --version-name $VN -F $W/res.apk
javac -encoding UTF-8 --release 8 -nowarn -classpath $AJ -d $W/classes $(find $M/java $W/gen -name '*.java')
# guard: no invokedynamic (lambdas) may reach the dex
if for c in $W/classes/com/aura/player/*.class; do javap -c -p "$c"; done | grep -q invokedynamic; then echo "ERROR: invokedynamic found (lambda/method reference)"; exit 1; fi
/usr/lib/android-sdk/build-tools/debian/dx --dex --min-sdk-version=34 --output=$W/classes.dex $W/classes
cp $W/res.apk $W/unsigned.apk
(cd $W && zip -q -j unsigned.apk classes.dex)
zipalign -f -p 4 $W/unsigned.apk $W/aligned.apk
apksigner sign --ks "$KS" --ks-key-alias "$KS_ALIAS" --ks-pass env:KS_PASS --key-pass env:KS_PASS \
  --v1-signing-enabled false --v2-signing-enabled true --v3-signing-enabled true --out "$OUT" $W/aligned.apk
apksigner verify --verbose --print-certs "$OUT" | head -8
ls -la "$OUT"
