#!/usr/bin/env bash
# Standalone offline builder. Only JDK 17+, Android SDK, and zip are needed.
set -euo pipefail
cd "$(dirname "$0")"
SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-../sdk}}"
TOOLS="$SDK/build-tools/${BUILD_TOOLS_VERSION:-35.0.1}"
JAR="$SDK/platforms/android-35/android.jar"
mkdir -p out/{tmp,gen,classes,dex}
export TMPDIR="$PWD/out/tmp"
export JAVA_TOOL_OPTIONS="${JAVA_TOOL_OPTIONS:-} -Djava.io.tmpdir=$TMPDIR"
rm -rf out/classes out/gen out/dex
mkdir -p out/{gen,classes,dex}
SRC=app/src/main
"$TOOLS/aapt2" compile --dir "$SRC/res" -o out/res.zip
# Android Studio injects the namespace via the Gradle plugin.
sed 's/<manifest /<manifest package="io.orbit.power" /' "$SRC/AndroidManifest.xml" > out/AndroidManifest.xml
"$TOOLS/aapt2" link -I "$JAR" --manifest out/AndroidManifest.xml --java out/gen --min-sdk-version 26 --target-sdk-version 35 --version-code 5 --version-name 0.1.2 -o out/base.apk out/res.zip
find "$SRC/java" out/gen -type f -name '*.java' | sort > out/java.list
java -m jdk.compiler/com.sun.tools.javac.Main -encoding UTF-8 -source 8 -target 8 -Xlint:-options -bootclasspath "$JAR:$TOOLS/core-lambda-stubs.jar" -d out/classes @out/java.list
find out/classes -name '*.class' | sort > out/dex.list
"$TOOLS/d8" --min-api 26 --release --lib "$JAR" --output out/dex @out/dex.list
(cd out/dex && zip -q -0 ../base.apk classes*.dex)
"$TOOLS/zipalign" -f -p 4 out/base.apk out/aligned.apk
KEY="${ORBIT_KEYSTORE:-$PWD/out/orbit-local.p12}"
if [[ -n "${ORBIT_KEYSTORE:-}" && -z "${ORBIT_KEYPASS:-}" ]]; then
    echo "Provide ORBIT_KEYPASS for your signing key." >&2
    exit 1
fi
: "${ORBIT_KEYPASS:=android}"
export ORBIT_KEYPASS
if [ ! -f "$KEY" ]; then
    (umask 077; keytool -genkeypair -storetype PKCS12 -keystore "$KEY" -storepass:env ORBIT_KEYPASS -alias orbit -keyalg RSA -keysize 3072 -validity 10000 -dname "CN=Orbit Local Build")
fi
"$TOOLS/apksigner" sign --ks "$KEY" --ks-pass env:ORBIT_KEYPASS --out out/Orbit.apk out/aligned.apk
"$TOOLS/apksigner" verify --verbose --print-certs out/Orbit.apk
"$TOOLS/zipalign" -c 4 out/Orbit.apk
