#!/usr/bin/env bash
# Uninstall Vela.
set -euo pipefail

APP_ID="vela-browser"
PURGE=0
[ "${1:-}" = "--purge" ] && PURGE=1

echo "==> Uninstalling Vela..."

if [ "$(id -u)" -eq 0 ]; then
  rm -rf "/opt/vela-browser"
  rm -f "/usr/local/bin/vela" "/usr/bin/vela"
  rm -f "/usr/share/applications/${APP_ID}.desktop" "/usr/share/pixmaps/${APP_ID}.png"
  for size in 16 24 32 48 64 128 256 512; do
    rm -f "/usr/share/icons/hicolor/${size}x${size}/apps/${APP_ID}.png"
  done
  rm -f "/usr/share/icons/hicolor/scalable/apps/${APP_ID}.svg"
fi

INSTALL_DIR="${XDG_DATA_HOME:-$HOME/.local/share}/vela-browser"
ICONS_BASE="${XDG_DATA_HOME:-$HOME/.local/share}/icons/hicolor"
CONFIG_DIR="${XDG_CONFIG_HOME:-$HOME/.config}/vela"
DATA_DIR="${XDG_DATA_HOME:-$HOME/.local/share}/vela"
CACHE_DIR="${XDG_CACHE_HOME:-$HOME/.cache}/vela"

rm -rf "$INSTALL_DIR"
rm -f "$HOME/.local/bin/vela"
rm -f "${XDG_DATA_HOME:-$HOME/.local/share}/applications/${APP_ID}.desktop"
rm -f "${XDG_DATA_HOME:-$HOME/.local/share}/pixmaps/${APP_ID}.png"
for size in 16 24 32 48 64 128 256 512; do
  rm -f "$ICONS_BASE/${size}x${size}/apps/${APP_ID}.png"
done
rm -f "$ICONS_BASE/scalable/apps/${APP_ID}.svg"

if command -v xdg-user-dir >/dev/null 2>&1; then
  DESKTOP_DIR="$(xdg-user-dir DESKTOP 2>/dev/null || echo "$HOME/Desktop")"
else
  DESKTOP_DIR="$HOME/Desktop"
fi
[ "$DESKTOP_DIR" = "$HOME" ] && DESKTOP_DIR="$HOME/Desktop"
rm -f "$DESKTOP_DIR/${APP_ID}.desktop" "$HOME/Desktop/${APP_ID}.desktop"

if [ "$PURGE" -eq 1 ]; then
  rm -rf "$CONFIG_DIR" "$DATA_DIR" "$CACHE_DIR"
  echo "==> Removed saved bookmarks, history and browser profile."
fi

echo "==> Vela has been uninstalled."
