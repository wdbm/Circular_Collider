#!/usr/bin/env bash
set -euo pipefail

usage(){
    cat <<'EOF'
Circular Collider 2026-12-02T0143Z
Usage: ./build.sh [build|test|install|device-test|--help|--version]

Build a debug APK using JDK 17+ and Android SDK platform 33/build-tools 36.0.0+.
No Gradle installation or network connection is required.
Set ANDROID_SDK_ROOT if the SDK is not at ~/Android or ~/Android/Sdk.
The test command requires Python 3 and docopt (tools/requirements.txt).
EOF
}

project_directory="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
cd "${project_directory}"
action="${1:-build}"
case "${action}" in
    --help|-h) usage; exit 0 ;;
    --version) echo 'Circular Collider 2026-12-02T0143Z'; exit 0 ;;
    build|test|install|device-test) ;;
    *) usage >&2; exit 2 ;;
esac

build_directory="${project_directory}/build"
mkdir -p "${build_directory}"
if [[ "${action}" == test ]]; then
    mkdir -p "${build_directory}/tests"
    javac --release 8 -d "${build_directory}/tests" \
        app/src/main/java/org/circularcollider/TransitData.java \
        app/src/main/java/org/circularcollider/ScheduleEngine.java \
        app/src/main/java/org/circularcollider/LiveVehicle.java \
        app/src/main/java/org/circularcollider/LivePositionController.java \
        tests/ScheduleEngineTest.java tests/LivePositionTest.java
    java -cp "${build_directory}/tests" org.circularcollider.ScheduleEngineTest
    java -cp "${build_directory}/tests" org.circularcollider.LivePositionTest
    if [[ -n "${ANDROID_JSON_JAR:-}" ]]; then
        javac --release 8 -cp "${build_directory}/tests:${ANDROID_JSON_JAR}" -d "${build_directory}/tests" \
            app/src/main/java/org/circularcollider/SptransPositionClient.java tests/SptransPositionClientTest.java
        java -cp "${build_directory}/tests:${ANDROID_JSON_JAR}" org.circularcollider.SptransPositionClientTest
    else
        echo 'SKIP: API adapter checks require ANDROID_JSON_JAR; see docs/validation.md.'
    fi
    python3 -m unittest discover -s tests -p 'test_*.py' -v
    exit 0
fi

sdk_directory="${ANDROID_SDK_ROOT:-${ANDROID_HOME:-${HOME}/Android}}"
if [[ ! -d "${sdk_directory}/platforms" && -d "${sdk_directory}/Sdk/platforms" ]]; then
    sdk_directory="${sdk_directory}/Sdk"
fi
platform_path="${sdk_directory}/platforms/android-33/android.jar"
if [[ ! -f "${platform_path}" ]]; then
    echo "Android platform 33 was not found at ${platform_path}. Install platforms;android-33 using sdkmanager." >&2
    exit 2
fi
tools_directory="${sdk_directory}/build-tools/36.0.0"
if [[ ! -x "${tools_directory}/aapt2" ]]; then
    tools_directory="$(find "${sdk_directory}/build-tools" -mindepth 1 -maxdepth 1 -type d | sort -V | tail -1)"
fi
tools_version="${tools_directory##*/}"
if [[ "${tools_version%%.*}" -lt 36 ]]; then
    echo 'Android build-tools 36.0.0 or later are required. Install build-tools;36.0.0 using sdkmanager.' >&2
    exit 2
fi
for command in javac java jar keytool zip python3; do
    command -v "${command}" >/dev/null || { echo "Required command is unavailable: ${command}" >&2; exit 2; }
done
for command in aapt2 d8 zipalign apksigner; do
    [[ -x "${tools_directory}/${command}" ]] || { echo "Required SDK tool is unavailable: ${tools_directory}/${command}" >&2; exit 2; }
done

# Each build gets isolated intermediate files, so removed classes cannot survive a rebuild.
work_directory="$(mktemp -d "${build_directory}/compile.XXXXXXXX")"
mkdir -p "${work_directory}/generated" "${work_directory}/classes" "${work_directory}/dex"
"${tools_directory}/aapt2" compile --dir app/src/main/res -o "${work_directory}/resources.zip"
"${tools_directory}/aapt2" link -I "${platform_path}" --manifest app/src/main/AndroidManifest.xml \
    -A app/src/main/assets --java "${work_directory}/generated" --debug-mode --version-code 29936263 --version-name 2026-12-02T0143Z \
    -o "${work_directory}/unsigned.apk" "${work_directory}/resources.zip"
find app/src/main/java "${work_directory}/generated" -name '*.java' -print > "${work_directory}/sources.txt"
javac --release 8 -encoding UTF-8 -cp "${platform_path}" -d "${work_directory}/classes" @"${work_directory}/sources.txt"
jar cf "${work_directory}/classes.jar" -C "${work_directory}/classes" .
"${tools_directory}/d8" --release --min-api 26 --lib "${platform_path}" \
    --output "${work_directory}/dex" "${work_directory}/classes.jar"
zip -q -j "${work_directory}/unsigned.apk" "${work_directory}/dex/classes.dex"
"${tools_directory}/zipalign" -f 4 "${work_directory}/unsigned.apk" "${work_directory}/aligned.apk"
keystore_path="${build_directory}/debug.keystore"
if [[ ! -f "${keystore_path}" ]]; then
    keytool -genkeypair -keystore "${keystore_path}" -storepass android -keypass android \
        -alias androiddebugkey -keyalg RSA -keysize 2048 -validity 10000 \
        -dname 'CN=Android Debug,O=Circular Collider,C=IE' >/dev/null
fi
apk_path="${build_directory}/circular-collider-debug.apk"
"${tools_directory}/apksigner" sign --ks "${keystore_path}" --ks-pass pass:android \
    --out "${apk_path}" "${work_directory}/aligned.apk"
"${tools_directory}/apksigner" verify "${apk_path}"
echo "Built and verified ${apk_path}"
if [[ "${action}" == install || "${action}" == device-test ]]; then
    adb install -r "${apk_path}"
fi
if [[ "${action}" == install ]]; then
    adb shell am start -n org.circularcollider/.MainActivity
fi
if [[ "${action}" == device-test ]]; then
    mkdir -p "${work_directory}/test-classes" "${work_directory}/test-dex"
    "${tools_directory}/aapt2" link -I "${platform_path}" --manifest tests/AndroidManifest.xml \
        -o "${work_directory}/test-unsigned.apk"
    javac --release 8 -encoding UTF-8 -cp "${platform_path}" \
        -d "${work_directory}/test-classes" tests/DeviceChecks.java
    jar cf "${work_directory}/test-classes.jar" -C "${work_directory}/test-classes" .
    "${tools_directory}/d8" --release --min-api 26 --lib "${platform_path}" \
        --output "${work_directory}/test-dex" "${work_directory}/test-classes.jar"
    zip -q -j "${work_directory}/test-unsigned.apk" "${work_directory}/test-dex/classes.dex"
    "${tools_directory}/zipalign" -f 4 "${work_directory}/test-unsigned.apk" "${work_directory}/test-aligned.apk"
    "${tools_directory}/apksigner" sign --ks "${keystore_path}" --ks-pass pass:android \
        --out "${build_directory}/circular-collider-tests.apk" "${work_directory}/test-aligned.apk"
    adb install -r "${build_directory}/circular-collider-tests.apk"
    adb shell am instrument -w org.circularcollider.test/.DeviceChecks | tee "${build_directory}/device-test.txt"
    rg -q '^PASS:' "${build_directory}/device-test.txt"
fi
