#!/usr/bin/env bash
# Install Vela — the native Linux web browser.
set -euo pipefail

REPO_DIR="$(cd -P "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
APP_ID="vela-browser"
IS_ROOT=0
[ "$(id -u)" -eq 0 ] && IS_ROOT=1

SKIP_DEPS=0
CREATE_DESKTOP_ICON=1

for arg in "$@"; do
  case "$arg" in
    --skip-deps) SKIP_DEPS=1 ;;
    --no-desktop-icon) CREATE_DESKTOP_ICON=0 ;;
    -h|--help)
      cat <<'EOF'
Usage: ./install.sh [OPTIONS]

Installs Vela's native browser, a system launcher entry, and a Desktop icon.

Options:
  --skip-deps         Skip the package-manager check for a rendering engine
  --no-desktop-icon   Do not create a shortcut icon on the Desktop
  -h, --help          Show this help message
EOF
      exit 0
      ;;
  esac
done

if [ "$IS_ROOT" -eq 1 ]; then
  INSTALL_DIR="/opt/vela-browser"
  BIN_DIR="/usr/local/bin"
  APPS_DIR="/usr/share/applications"
  ICONS_BASE="/usr/share/icons/hicolor"
  PIXMAPS_DIR="/usr/share/pixmaps"
else
  INSTALL_DIR="${XDG_DATA_HOME:-$HOME/.local/share}/vela-browser"
  BIN_DIR="$HOME/.local/bin"
  APPS_DIR="${XDG_DATA_HOME:-$HOME/.local/share}/applications"
  ICONS_BASE="${XDG_DATA_HOME:-$HOME/.local/share}/icons/hicolor"
  PIXMAPS_DIR="${XDG_DATA_HOME:-$HOME/.local/share}/pixmaps"
fi

echo "==> Installing Vela to $INSTALL_DIR..."
mkdir -p "$INSTALL_DIR" "$BIN_DIR" "$APPS_DIR" "$PIXMAPS_DIR"

if [ "$REPO_DIR" != "$INSTALL_DIR" ]; then
  rm -rf "$INSTALL_DIR/src" "$INSTALL_DIR/assets" "$INSTALL_DIR/bin" "$INSTALL_DIR/desktop"
  cp -r "$REPO_DIR/src" "$REPO_DIR/assets" "$REPO_DIR/bin" "$REPO_DIR/desktop" "$INSTALL_DIR/"
  cp "$REPO_DIR/install.sh" "$INSTALL_DIR/install.sh"
  [ -f "$REPO_DIR/uninstall.sh" ] && cp "$REPO_DIR/uninstall.sh" "$INSTALL_DIR/uninstall.sh"
fi
chmod 755 "$INSTALL_DIR/bin/vela" "$INSTALL_DIR/install.sh"
[ -f "$INSTALL_DIR/uninstall.sh" ] && chmod 755 "$INSTALL_DIR/uninstall.sh"

EXEC_BIN="$BIN_DIR/vela"
ln -sf "$INSTALL_DIR/bin/vela" "$EXEC_BIN"
if [ "$IS_ROOT" -eq 1 ]; then
  ln -sf "$INSTALL_DIR/bin/vela" "/usr/bin/vela"
fi

# Install a native rendering engine if none is present.
if [ "$SKIP_DEPS" -eq 0 ]; then
  if ! "$INSTALL_DIR/bin/vela" --check-engine >/dev/null 2>&1; then
    echo "==> Installing a native browser engine (WebKit2GTK or QtWebEngine)..."
    export DEBIAN_FRONTEND=noninteractive
    PRIV=()
    [ "$IS_ROOT" -eq 0 ] && command -v sudo >/dev/null 2>&1 && PRIV=(sudo)
    if command -v apt-get >/dev/null 2>&1; then
      "${PRIV[@]}" apt-get update -y
      if apt-cache show gir1.2-webkit2-4.1 >/dev/null 2>&1; then
        "${PRIV[@]}" apt-get install -y --no-install-recommends \
          python3 python3-gi python3-gi-cairo gir1.2-gtk-3.0 gir1.2-webkit2-4.1 \
          ca-certificates libglib2.0-bin shared-mime-info xdg-utils
      elif apt-cache show gir1.2-webkit2-4.0 >/dev/null 2>&1; then
        "${PRIV[@]}" apt-get install -y --no-install-recommends \
          python3 python3-gi python3-gi-cairo gir1.2-gtk-3.0 gir1.2-webkit2-4.0 \
          ca-certificates libglib2.0-bin shared-mime-info xdg-utils
      else
        "${PRIV[@]}" apt-get install -y --no-install-recommends \
          python3 python3-pyqt5 python3-pyqt5.qtwebengine ca-certificates
      fi
    elif command -v dnf >/dev/null 2>&1; then
      "${PRIV[@]}" dnf install -y python3 python3-gobject gtk3 webkit2gtk4.1 ca-certificates || \
        "${PRIV[@]}" dnf install -y python3 python3-gobject gtk3 webkit2gtk3 ca-certificates
    elif command -v pacman >/dev/null 2>&1; then
      "${PRIV[@]}" pacman -Sy --noconfirm python python-gobject gtk3 webkit2gtk-4.1 ca-certificates || \
        "${PRIV[@]}" pacman -Sy --noconfirm python python-gobject gtk3 webkit2gtk ca-certificates
    elif command -v apk >/dev/null 2>&1; then
      "${PRIV[@]}" apk add --no-cache python3 py3-gobject3 gtk+3.0 webkit2gtk-4.1 ca-certificates || \
        "${PRIV[@]}" apk add --no-cache python3 py3-gobject3 gtk+3.0 webkit2gtk ca-certificates
    elif command -v zypper >/dev/null 2>&1; then
      "${PRIV[@]}" zypper --non-interactive install python3 python3-gobject \
        typelib-1_0-Gtk-3_0 typelib-1_0-WebKit2-4_1 ca-certificates
    fi
  fi
fi

# Icons
for size in 16 24 32 48 64 128 256 512; do
  TARGET_ICON_DIR="$ICONS_BASE/${size}x${size}/apps"
  mkdir -p "$TARGET_ICON_DIR"
  cp "$INSTALL_DIR/assets/icons/${size}x${size}.png" "$TARGET_ICON_DIR/${APP_ID}.png"
done
mkdir -p "$ICONS_BASE/scalable/apps"
cp "$INSTALL_DIR/assets/icons/vela.svg" "$ICONS_BASE/scalable/apps/${APP_ID}.svg"
cp "$INSTALL_DIR/assets/icons/256x256.png" "$PIXMAPS_DIR/${APP_ID}.png"
if [ ! -f "$ICONS_BASE/index.theme" ] && [ -f /usr/share/icons/hicolor/index.theme ]; then
  cp /usr/share/icons/hicolor/index.theme "$ICONS_BASE/index.theme"
fi

# Application menu entry
ICON_PNG="$INSTALL_DIR/assets/icons/512x512.png"
APP_DESKTOP_FILE="$APPS_DIR/${APP_ID}.desktop"
sed \
  -e "s|@EXEC_PATH@|$EXEC_BIN|g" \
  -e "s|@ICON_VALUE@|$ICON_PNG|g" \
  "$INSTALL_DIR/desktop/vela.desktop.in" > "$APP_DESKTOP_FILE"
chmod 755 "$APP_DESKTOP_FILE"

make_desktop_shortcut() {
  local target_home="$1"
  local target_owner="${2:-}"
  local desktop_dir="$target_home/Desktop"

  if [ "$target_home" = "$HOME" ] && command -v xdg-user-dir >/dev/null 2>&1; then
    desktop_dir="$(xdg-user-dir DESKTOP 2>/dev/null || echo "$target_home/Desktop")"
    [ "$desktop_dir" = "$target_home" ] && desktop_dir="$target_home/Desktop"
  fi

  mkdir -p "$desktop_dir"
  local front_file="$desktop_dir/${APP_ID}.desktop"
  sed \
    -e "s|@EXEC_PATH@|$EXEC_BIN|g" \
    -e "s|@ICON_VALUE@|$ICON_PNG|g" \
    "$INSTALL_DIR/desktop/vela.desktop.in" > "$front_file"
  chmod 755 "$front_file"

  if [ -n "$target_owner" ] && [ "$IS_ROOT" -eq 1 ]; then
    chown "$target_owner:$target_owner" "$desktop_dir" "$front_file" 2>/dev/null || true
  fi

  if command -v gio >/dev/null 2>&1; then
    gio set "$front_file" metadata::trusted true >/dev/null 2>&1 || true
  fi

  echo "==> Desktop shortcut created at: $front_file"
}

if [ "$CREATE_DESKTOP_ICON" -eq 1 ]; then
  make_desktop_shortcut "$HOME" ""
  if [ "$IS_ROOT" -eq 1 ] && [ -n "${SUDO_USER:-}" ] && [ "${SUDO_USER}" != "root" ]; then
    SUDO_HOME="$(getent passwd "$SUDO_USER" | cut -d: -f6 || true)"
    if [ -n "$SUDO_HOME" ] && [ -d "$SUDO_HOME" ]; then
      make_desktop_shortcut "$SUDO_HOME" "$SUDO_USER"
    fi
  fi
fi

command -v gtk-update-icon-cache >/dev/null 2>&1 && \
  gtk-update-icon-cache -f -t "$ICONS_BASE" >/dev/null 2>&1 || true
command -v update-desktop-database >/dev/null 2>&1 && \
  update-desktop-database "$APPS_DIR" >/dev/null 2>&1 || true
command -v xdg-mime >/dev/null 2>&1 && \
  xdg-mime default "${APP_ID}.desktop" x-scheme-handler/vela >/dev/null 2>&1 || true

echo "==> Vela installed successfully!"
echo "    • Run from anywhere:           vela"
echo "    • Start page:                  vela vela://start"
echo "    • Desktop shortcut:            ~/Desktop/${APP_ID}.desktop"
echo "    • Make Vela your default:      xdg-settings set default-web-browser ${APP_ID}.desktop"
