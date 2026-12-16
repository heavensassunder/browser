#!/usr/bin/env bash
# Build ExcelPilot from a Termux checkout (or any Linux shell with the Android tools).
#   bash build.sh
set -euo pipefail
cd "$(dirname "$0")"
umask 077

for tool in java javac keytool aapt2 d8 zip zipalign apksigner; do
    if ! command -v "$tool" >/dev/null; then
        echo "Missing $tool. In Termux: pkg install openjdk-21 aapt aapt2 d8 apksigner zip openssl libcurl curl" >&2
        exit 1
    fi
done

# Prefer an installed SDK. A bare Termux install needs only this one platform file.
sdk_root=${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}
if [[ -z ${ANDROID_JAR:-} && -n "$sdk_root" && -f "$sdk_root/platforms/android-35/android.jar" ]]; then
    ANDROID_JAR="$sdk_root/platforms/android-35/android.jar"
fi
if [[ -z ${ANDROID_JAR:-} ]]; then
    # Reuse the copy Keyloom already fetched, if it is there and intact. Same pinned
    # file, same checksum, so there is no reason to download it twice.
    sha=4566663c3876e022b4fa4ced8c8697c4ab1688267f090114fd92d027b32e619b
    for candidate in "$HOME"/keyloom-git/build/platform/android-35.jar \
                     "$HOME"/arena-git/build/platform/android-35.jar; do
        if [[ -f "$candidate" ]] && echo "$sha  $candidate" | sha256sum -c - >/dev/null 2>&1; then
            ANDROID_JAR="$candidate"
            echo "Reusing the verified android.jar from $candidate"
            break
        fi
    done

    if [[ -z ${ANDROID_JAR:-} ]]; then
        ANDROID_JAR=build/platform/android-35.jar
        revision=1e98db1a199e8f7f85541af26bfc27019501b132
        mkdir -p build/platform
        if [[ ! -f "$ANDROID_JAR" ]]; then
            echo 'Fetching the pinned API 35 compilation stubs (26 MiB)…'
            # Mobile links drop long-lived streams. HTTP/1.1 avoids the HTTP/2 resets
            # that Termux's curl reports as "stream ... reset by server", and the
            # retries plus an idle timeout let a slow link finish rather than hang.
            # Note: this endpoint does not support byte ranges, so the download must
            # restart rather than resume; -C - would fail with "doesn't support byte
            # ranges" and never make progress.
            curl -fL --http1.1 \
                 --retry 10 --retry-delay 3 --retry-all-errors \
                 --connect-timeout 30 \
                 --speed-limit 512 --speed-time 120 \
                 --proto '=https' \
                 -H 'Accept: application/vnd.github.raw+json' \
                 "https://api.github.com/repos/Sable/android-platforms/contents/android-35/android.jar?ref=$revision" \
                 -o "$ANDROID_JAR.part" || {
                echo >&2
                echo "The android.jar download failed." >&2
                echo "If Keyloom is already built on this device, reuse its copy instead:" >&2
                echo "  ANDROID_JAR=\$HOME/keyloom-git/build/platform/android-35.jar bash build.sh" >&2
                echo "Or point at a real SDK platform jar with ANDROID_JAR=/path/to/android.jar" >&2
                echo "Re-running build.sh will try the download again." >&2
                exit 1
            }
            echo "$sha  $ANDROID_JAR.part" | sha256sum -c -
            mv "$ANDROID_JAR.part" "$ANDROID_JAR"
        fi
        echo "$sha  $ANDROID_JAR" | sha256sum -c -
    fi
fi
[[ -f "$ANDROID_JAR" ]] || { echo "Cannot read ANDROID_JAR=$ANDROID_JAR" >&2; exit 1; }

work=build/work
apk=build/ExcelPilot.apk
rm -rf "$work"
mkdir -p "$work"/{gen,classes,dex}

echo 'Compiling Android resources and Java…'
aapt2 compile --dir res -o "$work/res.zip"
aapt2 link -I "$ANDROID_JAR" --manifest AndroidManifest.xml --java "$work/gen" -A assets \
    -o "$work/unsigned.apk" "$work/res.zip"

javac -encoding UTF-8 --release 8 -Xlint:-options -classpath "$ANDROID_JAR" \
    -d "$work/classes" src/app/excelpilot/*.java "$work/gen/app/excelpilot/R.java"

(cd "$work/classes" && zip -q -r ../classes.jar .)
d8 --min-api 27 --lib "$ANDROID_JAR" --output "$work/dex" "$work/classes.jar"
zip -q -j "$work/unsigned.apk" "$work/dex/classes.dex"
zipalign -f 4 "$work/unsigned.apk" "$work/aligned.apk"

# Keep a private, stable local identity so the next build can update this install.
keys=${XDG_CONFIG_HOME:-"$HOME/.config"}/excelpilot
mkdir -p "$keys"
store="$keys/signing.p12"
pass="$keys/signing.pass"
if [[ ! -f "$store" && ! -f "$pass" ]]; then
    echo 'Creating a local signing key…'
    head -c 32 /dev/urandom | base64 > "$pass"
    keytool -genkeypair -noprompt -storetype PKCS12 -keystore "$store" -storepass:file "$pass" \
        -alias excelpilot -keyalg RSA -keysize 3072 -validity 10000 -dname 'CN=ExcelPilot Local Build'
fi
if [[ ! -s "$store" || ! -s "$pass" ]]; then
    echo "Incomplete signing identity. Restore signing.p12 and signing.pass in $keys." >&2
    exit 1
fi
apksigner sign --ks "$store" --ks-pass "file:$pass" --ks-key-alias excelpilot \
    --out "$apk" "$work/aligned.apk"
apksigner verify --min-sdk-version 27 "$apk"
zipalign -c 4 "$apk"
echo "Signed and verified: $apk"
