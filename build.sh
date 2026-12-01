#!/usr/bin/env bash
# Build a Debian package for Vela.
set -euo pipefail

REPO_DIR="$(cd -P "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
VERSION="1.1.0"
APP_ID="vela-browser"
OUT_DIR="$REPO_DIR/dist"
STAGE_DIR="$OUT_DIR/deb-staging/${APP_ID}_${VERSION}_all"

echo "==> Building Vela ${VERSION} (.deb)..."

rm -rf "$STAGE_DIR"
mkdir -p \
  "$STAGE_DIR/DEBIAN" \
  "$STAGE_DIR/opt/vela-browser" \
  "$STAGE_DIR/usr/bin" \
  "$STAGE_DIR/usr/local/bin" \
  "$STAGE_DIR/usr/share/applications" \
  "$STAGE_DIR/usr/share/pixmaps"

cp -r "$REPO_DIR/src" "$REPO_DIR/assets" "$REPO_DIR/bin" "$REPO_DIR/desktop" \
  "$STAGE_DIR/opt/vela-browser/"
cp "$REPO_DIR/install.sh" "$REPO_DIR/uninstall.sh" "$STAGE_DIR/opt/vela-browser/"
chmod 755 \
  "$STAGE_DIR/opt/vela-browser/bin/vela" \
  "$STAGE_DIR/opt/vela-browser/install.sh" \
  "$STAGE_DIR/opt/vela-browser/uninstall.sh"

ln -sf /opt/vela-browser/bin/vela "$STAGE_DIR/usr/bin/vela"
ln -sf /opt/vela-browser/bin/vela "$STAGE_DIR/usr/local/bin/vela"

for size in 16 24 32 48 64 128 256 512; do
  ICON_DIR="$STAGE_DIR/usr/share/icons/hicolor/${size}x${size}/apps"
  mkdir -p "$ICON_DIR"
  cp "$REPO_DIR/assets/icons/${size}x${size}.png" "$ICON_DIR/${APP_ID}.png"
done
mkdir -p "$STAGE_DIR/usr/share/icons/hicolor/scalable/apps"
cp "$REPO_DIR/assets/icons/vela.svg" "$STAGE_DIR/usr/share/icons/hicolor/scalable/apps/${APP_ID}.svg"
cp "$REPO_DIR/assets/icons/256x256.png" "$STAGE_DIR/usr/share/pixmaps/${APP_ID}.png"

sed \
  -e "s|@EXEC_PATH@|/usr/bin/vela|g" \
  -e "s|@ICON_VALUE@|/opt/vela-browser/assets/icons/512x512.png|g" \
  "$REPO_DIR/desktop/vela.desktop.in" > "$STAGE_DIR/usr/share/applications/${APP_ID}.desktop"
chmod 644 "$STAGE_DIR/usr/share/applications/${APP_ID}.desktop"

INSTALLED_KB="$(du -sk "$STAGE_DIR" | awk '{print $1}')"

cat > "$STAGE_DIR/DEBIAN/control" <<EOF
Package: ${APP_ID}
Version: ${VERSION}
Section: web
Priority: optional
Architecture: all
Installed-Size: ${INSTALLED_KB}
Depends: python3, python3-gi, python3-gi-cairo, gir1.2-gtk-3.0, gir1.2-webkit2-4.1 | gir1.2-webkit2-4.0 | python3-pyqt5.qtwebengine, ca-certificates
Recommends: xdg-utils, shared-mime-info
Maintainer: Vela Contributors <vela@localhost>
Homepage: https://github.com/heavensassunder/browser
Description: Vela — a fast, native web browser for Linux
 A standalone, general-purpose web browser built on GTK3 and WebKit2GTK
 (with a QtWebEngine fallback). Vela has tabs, bookmarks, history,
 downloads, find-in-page, private windows, session restore and a built-in
 start page — without Electron or a bundled Chrome.
EOF

cat > "$STAGE_DIR/DEBIAN/postinst" <<'EOF'
#!/usr/bin/env bash
set -e

command -v gtk-update-icon-cache >/dev/null 2>&1 && \
  gtk-update-icon-cache -f -t /usr/share/icons/hicolor >/dev/null 2>&1 || true
command -v update-desktop-database >/dev/null 2>&1 && \
  update-desktop-database /usr/share/applications >/dev/null 2>&1 || true
command -v xdg-mime >/dev/null 2>&1 && \
  xdg-mime default vela-browser.desktop x-scheme-handler/vela >/dev/null 2>&1 || true

create_shortcut_for_home() {
  local uhome="$1"
  local uowner="$2"
  if [ -d "$uhome" ]; then
    mkdir -p "$uhome/Desktop"
    local shortcut="$uhome/Desktop/vela-browser.desktop"
    cp /usr/share/applications/vela-browser.desktop "$shortcut"
    chmod 755 "$shortcut"
    [ -n "$uowner" ] && chown "$uowner:$uowner" "$uhome/Desktop" "$shortcut" 2>/dev/null || true
  fi
}

if [ -n "${SUDO_USER:-}" ] && [ "${SUDO_USER}" != "root" ]; then
  UHOME="$(getent passwd "$SUDO_USER" | cut -d: -f6 || true)"
  [ -n "$UHOME" ] && create_shortcut_for_home "$UHOME" "$SUDO_USER"
else
  create_shortcut_for_home "/root" "root"
fi
EOF
chmod 755 "$STAGE_DIR/DEBIAN/postinst"

cat > "$STAGE_DIR/DEBIAN/postrm" <<'EOF'
#!/usr/bin/env bash
set -e
if [ "${1:-}" = "remove" ] || [ "${1:-}" = "purge" ]; then
  rm -f /root/Desktop/vela-browser.desktop 2>/dev/null || true
  if [ -n "${SUDO_USER:-}" ] && [ "${SUDO_USER}" != "root" ]; then
    UHOME="$(getent passwd "$SUDO_USER" | cut -d: -f6 || true)"
    [ -n "$UHOME" ] && rm -f "$UHOME/Desktop/vela-browser.desktop" 2>/dev/null || true
  fi
fi
command -v gtk-update-icon-cache >/dev/null 2>&1 && \
  gtk-update-icon-cache -f -t /usr/share/icons/hicolor >/dev/null 2>&1 || true
command -v update-desktop-database >/dev/null 2>&1 && \
  update-desktop-database /usr/share/applications >/dev/null 2>&1 || true
EOF
chmod 755 "$STAGE_DIR/DEBIAN/postrm"

mkdir -p "$OUT_DIR"
DEB_OUT="$OUT_DIR/${APP_ID}_${VERSION}_all.deb"
dpkg-deb --build --root-owner-group "$STAGE_DIR" "$DEB_OUT" >/dev/null
rm -rf "$OUT_DIR/deb-staging"
echo "==> Built Debian package: $DEB_OUT ($(du -h "$DEB_OUT" | awk '{print $1}'))"
