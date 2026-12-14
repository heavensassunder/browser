#!/usr/bin/env bash
# Install ExcelPilot from GitHub on the tablet itself, then install the APK.
set -euo pipefail

repo=${REPO:-heavensassunder/browser}
branch=${BRANCH:-}
dest="$HOME/excelpilot-git"

if [[ -z ${branch:-} ]]; then
    echo "Set the branch you want to install from, for example:" >&2
    echo "  BRANCH=arena/7a83d0c3-browser bash install-termux.sh" >&2
    exit 1
fi

echo "Checking Android version…"
if command -v getprop >/dev/null; then
    sdk=$(getprop ro.build.version.sdk || true)
    echo "  Android API ${sdk:-unknown} (ExcelPilot needs 27+)"
fi

echo "Installing build tools…"
pkg install -y openjdk-21 aapt aapt2 d8 apksigner zip openssl libcurl curl >/dev/null 2>&1 || true

if [[ -d "$dest/.git" ]]; then
    echo "Updating $dest…"
    git -C "$dest" fetch --depth 1 origin "$branch"
    git -C "$dest" checkout -B "$branch" FETCH_HEAD
else
    echo "Cloning $repo ($branch)…"
    git clone --depth 1 --branch "$branch" "https://github.com/$repo" "$dest"
fi

cd "$dest"
bash test.sh
bash build.sh
termux-open --view build/ExcelPilot.apk 2>/dev/null || echo "APK is at $dest/build/ExcelPilot.apk"
