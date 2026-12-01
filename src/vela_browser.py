#!/usr/bin/env python3
"""Vela — a fast, native GTK3 + WebKit2GTK web browser for Linux.

The UI layer is intentionally thin: configuration, storage and URL handling live
in :mod:`vela_core`, and every built-in page is rendered by :mod:`vela_pages`.
"""

from __future__ import annotations

import html
import os
import sys
import time
from dataclasses import dataclass
from pathlib import Path
from typing import Any
from urllib.parse import urlparse

from vela_core import (
    ACCENTS,
    APP_ID,
    APP_NAME,
    EDITABLE_SETTINGS,
    HELP_TEXT,
    START_PAGE,
    VERSION,
    BookmarkStore,
    ConfigStore,
    DownloadStore,
    HistoryStore,
    LaunchOptions,
    clamp_zoom,
    friendly_error,
    get_config_dir,
    get_data_dir,
    get_download_dir,
    hex_to_rgba,
    host_of,
    internal_url,
    is_internal_url,
    is_restorable_url,
    is_web_url,
    normalize_homepage,
    normalize_navigation_input,
    parse_launch_args,
    parse_vela_url,
    prepare_runtime_env,
    pretty_url,
    safe_filename,
    search_engine_label,
    search_url,
    site_zoom_for,
    unique_download_path,
    with_site_zoom,
    without_site_zoom,
)
from vela_pages import render_page

# Environment flags must be set before GTK/WebKit are imported.
prepare_runtime_env()

try:
    import gi

    gi.require_version("Gtk", "3.0")
    gi.require_version("Gdk", "3.0")
    _WEBKIT_VERSION = None
    for _candidate in ("4.1", "4.0"):
        try:
            gi.require_version("WebKit2", _candidate)
            _WEBKIT_VERSION = _candidate
            break
        except ValueError:
            continue
    if _WEBKIT_VERSION is None:
        raise ImportError("WebKit2 4.1 / 4.0 typelib not found")
    from gi.repository import Gdk, GdkPixbuf, Gio, GLib, Gtk, Pango, WebKit2
except Exception as exc:  # pragma: no cover - depends on the host system
    print(f"{APP_NAME}: the GTK/WebKit2GTK engine is unavailable ({exc}).", file=sys.stderr)
    print("Install python3-gi, gir1.2-gtk-3.0 and gir1.2-webkit2-4.1.", file=sys.stderr)
    raise SystemExit(1) from exc

APP_DIR = Path(__file__).resolve().parent.parent
ICON_256 = APP_DIR / "assets" / "icons" / "256x256.png"
ICON_32 = APP_DIR / "assets" / "icons" / "32x32.png"
ICON_16 = APP_DIR / "assets" / "icons" / "16x16.png"

try:
    WEBKIT_LABEL = (
        f"WebKitGTK {WebKit2.get_major_version()}."
        f"{WebKit2.get_minor_version()}.{WebKit2.get_micro_version()}"
    )
except Exception:  # pragma: no cover
    WEBKIT_LABEL = "WebKitGTK"


# ---------------------------------------------------------------------------
# Chrome stylesheet
# ---------------------------------------------------------------------------

_CHROME_CSS = """
window.vela-window, .vela-root { background-color: #080a10; color: #e6ecf8; }
.vela-toolbar {
    background-image: linear-gradient(180deg, #11151f, #0b0e15);
    border-bottom: 1px solid #1d2433;
    padding: 7px 8px;
}
.vela-nav-btn, .vela-menu-btn {
    background: transparent; border: 1px solid transparent; border-radius: 8px;
    color: #c3ccdd; padding: 4px 6px; min-height: 28px; min-width: 30px; box-shadow: none;
}
.vela-nav-btn:hover, .vela-menu-btn:hover { background-color: #1b2231; color: #ffffff; }
.vela-nav-btn:active, .vela-menu-btn:active { background-color: #242d40; }
.vela-nav-btn:disabled { color: #495468; }
.vela-urlbox {
    background-color: #151a26; border: 1px solid #232c3e; border-radius: 10px;
    padding: 2px 8px; min-height: 32px;
}
.vela-url {
    background: transparent; border: none; box-shadow: none; color: #e6ecf8;
    caret-color: __A1__; font-size: 13px; padding: 2px; min-height: 26px;
}
.vela-url:focus { background: transparent; }
.vela-star {
    background: transparent; border: none; box-shadow: none; color: #8b95ab;
    font-size: 16px; padding: 0 4px; min-height: 24px; min-width: 26px;
}
.vela-star:hover, .vela-star.starred { color: __A1__; }
.vela-notebook { background-color: #080a10; }
.vela-notebook header {
    background-color: #0a0d14; border-bottom: 1px solid #1a2130; padding: 4px 6px 0 6px;
}
.vela-notebook tab {
    background-color: #10141d; border: 1px solid #1c2434; border-bottom: none;
    border-radius: 9px 9px 0 0; padding: 4px 8px; margin-right: 4px;
    color: #98a3b8; min-height: 28px;
}
.vela-notebook tab:hover { background-color: #161c28; color: #cdd6e6; }
.vela-notebook tab:checked { background-color: #1a2130; color: #ffffff; border-color: #2c374d; }
.vela-tab-close {
    background: transparent; border: none; box-shadow: none; color: #8b95ab;
    padding: 0; min-height: 18px; min-width: 18px; border-radius: 5px; margin-left: 2px;
}
.vela-tab-close:hover { background-color: #2c374d; color: #ffffff; }
.vela-tab-title { font-size: 12px; }
.vela-bmbar {
    background-color: #0c1017; border-bottom: 1px solid #1a2130; padding: 4px 8px;
}
.vela-bm-btn {
    background: transparent; border: 1px solid transparent; border-radius: 7px;
    color: #aab4c7; padding: 3px 8px; font-size: 11.5px; box-shadow: none; min-height: 24px;
}
.vela-bm-btn:hover { background-color: #1b2231; color: #ffffff; }
.vela-bm-empty { color: #616c82; font-size: 11px; padding: 4px 6px; }
.vela-progress { min-height: 2px; background-color: transparent; }
.vela-progress trough {
    min-height: 2px; background-color: #10141d; border: none; padding: 0;
}
.vela-progress progress {
    min-height: 2px; border: none; border-radius: 0;
    background-image: linear-gradient(90deg, __A1__, __A2__);
}
.vela-findbar { background-color: #0e121a; border-top: 1px solid #1d2433; padding: 6px 9px; }
.vela-find-entry {
    background-color: #151a26; border: 1px solid #232c3e; border-radius: 8px;
    color: #e6ecf8; padding: 3px 9px; min-height: 26px;
}
.vela-find-entry:focus { border-color: __A1_LINE__; }
.vela-find-count { color: #7d889e; font-size: 11.5px; padding: 0 8px; }
.vela-statusbar { background-color: #0a0d14; border-top: 1px solid #161d2a; padding: 4px 10px; }
.vela-status-label { color: #7d889e; font-size: 11px; }
.vela-zoom {
    background: transparent; border: none; box-shadow: none; color: #8b95ab;
    font-size: 11px; padding: 1px 7px; min-height: 20px; border-radius: 6px;
}
.vela-zoom:hover { background-color: #1b2231; color: #ffffff; }
.vela-private-pill {
    color: #c4b5fd; background-color: rgba(167, 139, 250, 0.14);
    border: 1px solid rgba(167, 139, 250, 0.32); border-radius: 20px;
    font-size: 10.5px; padding: 3px 9px; margin-right: 4px;
}
.vela-menu { background-color: #11151f; border: 1px solid #232c3e; padding: 5px; }
.vela-menu menuitem { padding: 6px 10px; border-radius: 6px; color: #c9d2e3; }
.vela-menu menuitem:hover { background-color: #1e2637; color: #ffffff; }
.vela-menu separator { background-color: #1d2433; margin: 4px 2px; }
"""


def build_chrome_css(accent: dict[str, str]) -> bytes:
    css = (
        _CHROME_CSS.replace("__A1__", accent["from"])
        .replace("__A2__", accent["to"])
        .replace("__A1_LINE__", hex_to_rgba(accent["from"], 0.55))
        .replace("__A1_SOFT__", hex_to_rgba(accent["from"], 0.12))
    )
    return css.encode("utf-8")


# ---------------------------------------------------------------------------
# Helpers
# ---------------------------------------------------------------------------


def _safe_set_property(obj: object, name: str, value: object) -> None:
    try:
        obj.set_property(name, value)  # type: ignore[attr-defined]
    except Exception:
        pass


def _connect(obj: object, signal: str, callback: Any) -> int:
    try:
        return obj.connect(signal, callback)  # type: ignore[attr-defined]
    except Exception:
        return 0


def _icon_image(name: str, size: int = 16) -> Gtk.Image:
    image = Gtk.Image.new_from_icon_name(name, Gtk.IconSize.MENU)
    try:
        image.set_pixel_size(size)
    except Exception:
        pass
    return image


@dataclass
class Tab:
    view: Any
    title_label: Gtk.Label
    favicon: Gtk.Image
    box: Gtk.Box
    title: str = "New Tab"
    internal_page: str = ""
    error_url: str = ""
    source_text: str = ""
    source_url: str = ""
    last_vela_failure: str = ""
    last_vela_failure_at: float = 0.0
    ignore_blank_until: float = 0.0


# ---------------------------------------------------------------------------
# WebKit setup
# ---------------------------------------------------------------------------


def create_web_settings() -> Any:
    settings = WebKit2.Settings()
    wanted = {
        "enable-javascript": True,
        "javascript-can-open-windows-automatically": True,
        "javascript-can-access-clipboard": True,
        "enable-webgl": True,
        "enable-webaudio": True,
        "enable-smooth-scrolling": True,
        "enable-page-cache": True,
        "enable-html5-database": True,
        "enable-html5-local-storage": True,
        "enable-media-stream": True,
        "enable-mediasource": True,
        "enable-site-specific-quirks": True,
        "enable-accelerated-2d-canvas": True,
        "enable-back-forward-navigation-gestures": True,
        "allow-modal-dialogs": True,
        "enable-developer-extras": False,
        "enable-hyperlink-auditing": False,
    }
    for key, value in wanted.items():
        _safe_set_property(settings, key, value)
    try:
        settings.set_user_agent_with_application_details(f"{APP_NAME}/{VERSION}", None)
    except Exception:
        pass
    return settings


def create_web_context() -> Any:
    profile_root = get_data_dir() / "profile"
    data_dir = profile_root / "data"
    cache_dir = profile_root / "cache"
    context = None
    try:
        data_dir.mkdir(parents=True, exist_ok=True)
        cache_dir.mkdir(parents=True, exist_ok=True)
        manager = WebKit2.WebsiteDataManager(
            base_data_directory=str(data_dir),
            base_cache_directory=str(cache_dir),
        )
        context = WebKit2.WebContext.new_with_website_data_manager(manager)
    except Exception:
        try:
            context = WebKit2.WebContext.get_default()
        except Exception:
            context = WebKit2.WebContext()

    try:
        cookie_manager = context.get_cookie_manager()
        cookie_manager.set_persistent_storage(
            str(profile_root / "cookies.sqlite"), WebKit2.CookiePersistentStorage.SQLITE
        )
        cookie_manager.set_accept_policy(WebKit2.CookieAcceptPolicy.ALWAYS)
    except Exception:
        pass
    try:
        context.set_cache_model(WebKit2.CacheModel.WEB_BROWSER)
    except Exception:
        pass
    return context


# ---------------------------------------------------------------------------
# Downloads
# ---------------------------------------------------------------------------


class DownloadController:
    """Handles every WebKit download for one or more web contexts."""

    def __init__(self, app: VelaBrowser, context: Any) -> None:
        self.app = app
        self.store: DownloadStore = app.downloads
        self.observers: list[Any] = []
        self.active: dict[int, dict[str, Any]] = {}
        self.attach(context)

    def attach(self, context: Any) -> None:
        _connect(context, "download-started", self._on_download_started)

    def add_observer(self, callback: Any) -> None:
        if callback not in self.observers:
            self.observers.append(callback)

    def remove_observer(self, callback: Any) -> None:
        if callback in self.observers:
            self.observers.remove(callback)

    def _notify(self, kind: str, info: dict[str, Any] | None = None) -> None:
        for observer in list(self.observers):
            try:
                observer(kind, info or {})
            except Exception:
                pass

    def _info(self, download: Any) -> dict[str, Any]:
        return self.active.setdefault(
            id(download),
            {"download": download, "store_id": 0, "path": Path(), "last_save": 0.0},
        )

    def _on_download_started(self, _context: Any, download: Any) -> None:
        self._info(download)
        _connect(download, "decide-destination", self._on_decide_destination)
        _connect(download, "received-data", self._on_received_data)
        _connect(download, "finished", self._on_finished)
        _connect(download, "failed", self._on_failed)

    def _on_decide_destination(self, download: Any, suggested: str | None) -> bool:
        info = self._info(download)
        folder = get_download_dir(self.app.store.data)
        path = unique_download_path(folder, suggested)
        try:
            download.set_destination(GLib.filename_to_uri(str(path), None))
        except Exception:
            try:
                download.set_destination(str(path))
            except Exception:
                return False
        info["path"] = path
        try:
            uri = download.get_request().get_uri() or ""
        except Exception:
            uri = ""
        info["store_id"] = self.store.begin(uri, path.name, str(path))
        self._notify("started", {"filename": path.name, "path": str(path)})
        return True

    def _on_received_data(self, download: Any, _length: int) -> None:
        info = self._info(download)
        if not info["store_id"]:
            return
        now = time.time()
        if now - float(info["last_save"]) < 0.4:
            return
        info["last_save"] = now
        received = 0
        total = 0
        try:
            received = int(download.get_received_data_length() or 0)
        except Exception:
            pass
        try:
            total = int(download.get_estimated_content_length() or 0)
        except Exception:
            pass
        self.store.progress(int(info["store_id"]), received, total)
        self._notify(
            "progress",
            {"filename": info["path"].name, "received": received, "total": total},
        )

    def _on_finished(self, download: Any) -> None:
        info = self.active.pop(id(download), None)
        if not info:
            return
        if info["store_id"]:
            self.store.finish(int(info["store_id"]), "completed")
        self._notify("finished", {"filename": info["path"].name, "path": str(info["path"])})

    def _on_failed(self, download: Any, error: Any) -> None:
        info = self.active.pop(id(download), None)
        message = ""
        try:
            message = error.message if error else ""
        except Exception:
            pass
        if info and info["store_id"]:
            self.store.finish(int(info["store_id"]), "failed")
        self._notify(
            "failed",
            {"filename": (info or {}).get("path", Path("download")).name, "message": message},
        )

    def status_text(self) -> str:
        active = self.store.active()
        if not active:
            return ""
        item = active[0]
        received = int(item.get("received", 0) or 0)
        total = int(item.get("total", 0) or 0)
        percent = int(received / total * 100) if total else 0
        return f"Downloading {item.get('filename', 'file')} — {percent}%"


# ---------------------------------------------------------------------------
# Main window
# ---------------------------------------------------------------------------


class VelaWindow(Gtk.ApplicationWindow):
    def __init__(
        self, app: VelaBrowser, urls: list[str] | None, private: bool = False
    ) -> None:
        super().__init__(application=app, title=APP_NAME)
        self.app = app
        self.store: ConfigStore = app.store
        self.history: HistoryStore = app.history
        self.bookmarks: BookmarkStore = app.bookmarks
        self.downloads: DownloadStore = app.downloads
        self.private = private
        self.web_settings = app.web_settings
        self.web_context = app.create_private_context() if private else app.context

        self._tabs: dict[Any, Tab] = {}
        self._closed_tabs: list[str] = []
        self._zoom = self.store.zoom()
        self._chrome_visible = bool(self.store.get("show_toolbar", True))
        self._closing = False
        self._status_token = 0
        self._syncing_url = False
        self._reload_source = 0
        self._context_link = ""
        self._context_image = ""
        self._context_selection = ""
        self._find_visible = False
        self._is_fullscreen = False
        self._syncing_menu = False
        self._print_operation: Any = None
        self._render_stamps: list[float] = []

        self.set_wmclass(APP_ID, APP_NAME)
        try:
            self.set_role(f"{APP_ID}-{'private' if private else 'browser'}")
        except Exception:
            pass
        self.get_style_context().add_class("vela-window")
        if ICON_256.is_file():
            try:
                Gtk.Window.set_default_icon_from_file(str(ICON_256))
                self.set_icon_from_file(str(ICON_256))
            except Exception:
                pass
        self.set_default_size(
            max(720, int(self.store.get("width", 1280))),
            max(480, int(self.store.get("height", 860))),
        )
        self.set_position(Gtk.WindowPosition.CENTER)

        self._build_ui()
        self._build_actions()
        self._build_context_actions()
        self._build_menu()
        self._update_url_placeholder()
        app.download_controller.add_observer(self._on_download_event)

        _connect(self, "key-press-event", self._on_window_key_press)
        _connect(self, "delete-event", self._on_delete_event)
        _connect(self, "destroy", self._on_destroy)

        initial = [url for url in (urls or []) if url] or [self._new_tab_url()]
        for position, url in enumerate(initial[:25]):
            self.open_tab(url, switch_to=(position == 0))

        if bool(self.store.get("maximized", False)):
            self.maximize()
        self.show_all()
        self._apply_chrome_visibility()
        self._update_bookmarks_bar()
        self._sync_from_active()
        self._sync_menu_checks()
        self._apply_always_on_top()

    # -- UI ----------------------------------------------------------------

    def _build_ui(self) -> None:
        self.root = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=0)
        self.root.get_style_context().add_class("vela-root")
        self.add(self.root)

        # Toolbar
        self.toolbar = Gtk.Box(orientation=Gtk.Orientation.HORIZONTAL, spacing=4)
        self.toolbar.get_style_context().add_class("vela-toolbar")
        self.back_button = self._nav_button("go-previous-symbolic", "Back (Alt + Left)", self.go_back)
        self.forward_button = self._nav_button(
            "go-next-symbolic", "Forward (Alt + Right)", self.go_forward
        )
        self.reload_button = self._nav_button("view-refresh-symbolic", "Reload (Ctrl + R)", self.reload)
        self.home_button = self._nav_button("go-home-symbolic", "Home (Alt + Home)", self.go_home)
        for button in (self.back_button, self.forward_button, self.reload_button, self.home_button):
            self.toolbar.pack_start(button, False, False, 0)

        self.url_box = Gtk.Box(orientation=Gtk.Orientation.HORIZONTAL, spacing=6)
        self.url_box.get_style_context().add_class("vela-urlbox")
        self.security_icon = Gtk.Image()
        try:
            self.security_icon.set_pixel_size(14)
        except Exception:
            pass
        self.security_icon.get_style_context().add_class("vela-security")
        self.url_entry = Gtk.Entry()
        self.url_entry.get_style_context().add_class("vela-url")
        self.url_entry.set_has_frame(False)
        self.url_entry.set_width_chars(40)
        self.url_entry.set_max_width_chars(240)
        self.url_entry.set_placeholder_text("Search or enter address")
        self.url_entry.set_input_purpose(Gtk.InputPurpose.FREE_FORM)
        _connect(self.url_entry, "activate", self._on_url_activate)
        _connect(self.url_entry, "changed", self._on_url_changed)
        _connect(self.url_entry, "focus-in-event", self._on_url_focus_in)
        _connect(self.url_entry, "key-press-event", self._on_url_key_press)

        self.completion_model = Gtk.ListStore(str, str)
        completion = Gtk.EntryCompletion()
        completion.set_model(self.completion_model)
        completion.set_text_column(0)
        completion.set_minimum_key_length(1)
        completion.set_popup_single_match(False)
        _connect(completion, "match-selected", self._on_completion_selected)
        self.url_entry.set_completion(completion)

        self.star_button = Gtk.Button(label="☆")
        self.star_button.get_style_context().add_class("vela-star")
        self.star_button.set_relief(Gtk.ReliefStyle.NONE)
        self.star_button.set_focus_on_click(False)
        self.star_button.set_tooltip_text("Bookmark this page (Ctrl + D)")
        _connect(self.star_button, "clicked", lambda *_: self.toggle_bookmark())

        self.url_box.pack_start(self.security_icon, False, False, 0)
        self.url_box.pack_start(self.url_entry, True, True, 0)
        self.url_box.pack_end(self.star_button, False, False, 0)
        self.toolbar.pack_start(self.url_box, True, True, 4)

        if self.private:
            pill = Gtk.Label(label="Private")
            pill.get_style_context().add_class("vela-private-pill")
            self.toolbar.pack_end(pill, False, False, 4)

        self.menu_button = Gtk.MenuButton()
        self.menu_button.get_style_context().add_class("vela-menu-btn")
        self.menu_button.set_relief(Gtk.ReliefStyle.NONE)
        self.menu_button.set_image(_icon_image("open-menu-symbolic", 16))
        self.menu_button.set_tooltip_text("Menu")
        self.toolbar.pack_end(self.menu_button, False, False, 0)

        self.root.pack_start(self.toolbar, False, False, 0)

        # Bookmarks bar
        self.bookmarks_bar = Gtk.Box(orientation=Gtk.Orientation.HORIZONTAL, spacing=2)
        self.bookmarks_bar.get_style_context().add_class("vela-bmbar")
        self.root.pack_start(self.bookmarks_bar, False, False, 0)

        # Tabs + web views
        self.notebook = Gtk.Notebook()
        self.notebook.get_style_context().add_class("vela-notebook")
        self.notebook.set_scrollable(True)
        self.notebook.set_show_border(False)
        self.notebook.set_tab_pos(Gtk.PositionType.TOP)
        _connect(self.notebook, "switch-page", self._on_switch_page)
        self.new_tab_button = Gtk.Button()
        self.new_tab_button.set_relief(Gtk.ReliefStyle.NONE)
        self.new_tab_button.set_image(_icon_image("list-add-symbolic", 14))
        self.new_tab_button.set_tooltip_text("New tab (Ctrl + T)")
        self.new_tab_button.get_style_context().add_class("vela-nav-btn")
        _connect(self.new_tab_button, "clicked", lambda *_: self.open_tab(self._new_tab_url()))
        try:
            self.notebook.set_action_widget(self.new_tab_button, Gtk.PackType.END)
            self.new_tab_button.show()
        except Exception:
            self.toolbar.pack_end(self.new_tab_button, False, False, 0)
        self.root.pack_start(self.notebook, True, True, 0)

        # Loading progress
        self.progress = Gtk.ProgressBar()
        self.progress.get_style_context().add_class("vela-progress")
        self.progress.set_show_text(False)
        self.progress.set_no_show_all(True)
        self.root.pack_start(self.progress, False, False, 0)

        # Find bar
        self.findbar = Gtk.Box(orientation=Gtk.Orientation.HORIZONTAL, spacing=6)
        self.findbar.get_style_context().add_class("vela-findbar")
        self.findbar.set_no_show_all(True)
        self.find_entry = Gtk.Entry()
        self.find_entry.get_style_context().add_class("vela-find-entry")
        self.find_entry.set_placeholder_text("Find in page")
        self.find_entry.set_width_chars(26)
        self.find_count = Gtk.Label(label="")
        self.find_count.get_style_context().add_class("vela-find-count")
        _connect(self.find_entry, "changed", lambda *_: self._find_search())
        _connect(self.find_entry, "key-press-event", self._on_find_key_press)
        prev_button = self._nav_button("go-up-symbolic", "Previous match", self.find_previous)
        next_button = self._nav_button("go-down-symbolic", "Next match", self.find_next)
        close_button = self._nav_button("window-close-symbolic", "Close find bar (Esc)", self.hide_find)
        self.findbar.pack_start(self.find_entry, False, False, 0)
        self.findbar.pack_start(self.find_count, False, False, 0)
        self.findbar.pack_end(close_button, False, False, 0)
        self.findbar.pack_end(next_button, False, False, 0)
        self.findbar.pack_end(prev_button, False, False, 0)
        self.root.pack_start(self.findbar, False, False, 0)

        # Status bar
        self.statusbar = Gtk.Box(orientation=Gtk.Orientation.HORIZONTAL, spacing=8)
        self.statusbar.get_style_context().add_class("vela-statusbar")
        self.status_label = Gtk.Label(label="")
        self.status_label.get_style_context().add_class("vela-status-label")
        self.status_label.set_ellipsize(Pango.EllipsizeMode.END)
        self.status_label.set_halign(Gtk.Align.START)
        self.status_label.set_xalign(0.0)
        self.zoom_button = Gtk.Button(label="100%")
        self.zoom_button.get_style_context().add_class("vela-zoom")
        self.zoom_button.set_relief(Gtk.ReliefStyle.NONE)
        self.zoom_button.set_focus_on_click(False)
        self.zoom_button.set_tooltip_text("Reset zoom (Ctrl + 0)")
        _connect(self.zoom_button, "clicked", lambda *_: self.reset_zoom())
        self.statusbar.pack_start(self.status_label, True, True, 0)
        self.statusbar.pack_end(self.zoom_button, False, False, 0)
        self.root.pack_start(self.statusbar, False, False, 0)

    def _nav_button(self, icon_name: str, tooltip: str, callback: Any) -> Gtk.Button:
        button = Gtk.Button()
        button.set_relief(Gtk.ReliefStyle.NONE)
        button.set_focus_on_click(False)
        button.set_image(_icon_image(icon_name, 15))
        button.set_tooltip_text(tooltip)
        button.get_style_context().add_class("vela-nav-btn")
        _connect(button, "clicked", lambda *_: callback())
        return button

    def _build_menu(self) -> None:
        menu = Gtk.Menu()
        menu.get_style_context().add_class("vela-menu")

        def item(label: str, callback: Any) -> Gtk.MenuItem:
            entry = Gtk.MenuItem(label=label)
            _connect(entry, "activate", lambda *_: callback())
            menu.append(entry)
            return entry

        def check(label: str, active: bool, callback: Any) -> Gtk.CheckMenuItem:
            entry = Gtk.CheckMenuItem(label=label)
            entry.set_active(active)
            _connect(entry, "toggled", lambda widget: callback(widget.get_active()))
            menu.append(entry)
            return entry

        item("New tab", lambda: self.open_tab(self._new_tab_url()))
        item("New window", lambda: self.app.open_window([self._new_tab_url()]))
        item("Private window", lambda: self.app.open_private_window())
        menu.append(Gtk.SeparatorMenuItem())
        item("Bookmarks", lambda: self.show_internal("bookmarks"))
        item("History", lambda: self.show_internal("history"))
        item("Downloads", lambda: self.show_internal("downloads"))
        menu.append(Gtk.SeparatorMenuItem())
        item("Find in page", self.show_find)
        item("Zoom in", self.zoom_in)
        item("Zoom out", self.zoom_out)
        item("Actual size", self.reset_zoom)
        menu.append(Gtk.SeparatorMenuItem())
        item("Save page…", self.save_page)
        item("Print…", self.print_page)
        item("View page source", self.view_source)
        menu.append(Gtk.SeparatorMenuItem())
        self.menu_bookmarks_item = check(
            "Bookmarks bar", bool(self.store.get("show_bookmarks_bar")), self._set_bookmarks_bar
        )
        self.menu_on_top_item = check(
            "Always on top", bool(self.store.get("always_on_top")), self._set_always_on_top
        )
        item("Immersive mode", self.toggle_immersive)
        menu.append(Gtk.SeparatorMenuItem())
        item("Settings", lambda: self.show_internal("settings"))
        item("Keyboard shortcuts", lambda: self.show_internal("shortcuts"))
        item("About Vela", lambda: self.show_internal("about"))
        menu.append(Gtk.SeparatorMenuItem())
        item("Quit Vela", self.app.quit)

        menu.show_all()
        self.menu_button.set_popup(menu)
        self.menu = menu

    def _build_context_actions(self) -> None:
        def action(name: str, callback: Any) -> Gio.SimpleAction:
            entry = Gio.SimpleAction.new(name, None)
            entry.connect("activate", lambda *_: callback())
            self.add_action(entry)
            return entry

        self._ctx_open_tab = action("ctx-open-tab", lambda: self._ctx_open("tab"))
        self._ctx_open_window = action("ctx-open-window", lambda: self._ctx_open("window"))
        self._ctx_open_private = action("ctx-open-private", lambda: self._ctx_open("private"))
        self._ctx_copy_link = action("ctx-copy-link", lambda: self._copy_text(self._context_link))
        self._ctx_open_image = action("ctx-open-image", self._open_context_image)
        self._ctx_save_image = action("ctx-save-image", self._save_context_image)
        self._ctx_search_selection = action(
            "ctx-search-selection", self._search_context_selection
        )
        self._ctx_source = action("ctx-source", self.view_source)
        self._ctx_save_page = action("ctx-save-page", self.save_page)
        self._ctx_print = action("ctx-print", self.print_page)

    def _ctx_open(self, target: str) -> None:
        uri = self._context_link
        if not (is_web_url(uri) or is_internal_url(uri)):
            return
        if target == "window":
            self.app.open_window([uri])
        elif target == "private":
            self.app.open_private_window([uri])
        else:
            self.open_tab(uri)

    def _open_context_image(self) -> None:
        if is_web_url(self._context_image):
            self.open_tab(self._context_image)

    def _save_context_image(self) -> None:
        view = self.active_view()
        if view is not None and is_web_url(self._context_image):
            try:
                view.download_uri(self._context_image)
                self._set_status("Saving image…", 2000)
            except Exception:
                self._set_status("Couldn't save that image", 3000)

    def _search_context_selection(self) -> None:
        text = (self._context_selection or "").strip()
        if text:
            self.open_tab(search_url(text[:500], self.store.search_engine))

    # -- actions -----------------------------------------------------------

    def _add_action(self, name: str, callback: Any, accels: tuple[str, ...] = ()) -> None:
        action = Gio.SimpleAction.new(name, None)
        action.connect("activate", lambda *_: callback())
        self.add_action(action)
        if accels:
            try:
                self.app.set_accels_for_action(f"win.{name}", list(accels))
            except Exception:
                pass

    def _build_actions(self) -> None:
        self._add_action("new-tab", lambda: self.open_tab(self._new_tab_url()), ("<Primary>t",))
        self._add_action("close-tab", self.close_current_tab, ("<Primary>w",))
        self._add_action("reopen-tab", self.reopen_closed_tab, ("<Primary><Shift>t",))
        self._add_action("next-tab", lambda: self.cycle_tab(1), ("<Primary>Tab",))
        self._add_action("prev-tab", lambda: self.cycle_tab(-1), ("<Primary><Shift>Tab",))
        for number in range(1, 10):
            self._add_action(
                f"tab-{number}", lambda n=number: self.select_tab(n - 1), (f"<Alt>{number}",)
            )
        self._add_action("new-window", lambda: self.app.open_window([self._new_tab_url()]), ("<Primary>n",))
        self._add_action("private-window", lambda: self.app.open_private_window(), ("<Primary><Shift>n",))
        self._add_action("quit", self.app.quit, ("<Primary>q",))
        self._add_action("focus-url", self.focus_url, ("<Primary>l", "<Alt>d"))
        self._add_action("reload", self.reload, ("<Primary>r",))
        self._add_action("hard-reload", self.hard_reload, ("<Primary><Shift>r",))
        self._add_action("back", self.go_back, ("<Alt>Left",))
        self._add_action("forward", self.go_forward, ("<Alt>Right",))
        self._add_action("home", self.go_home, ("<Alt>Home",))
        self._add_action("find", self.show_find, ("<Primary>f",))
        self._add_action("bookmark", self.toggle_bookmark, ("<Primary>d",))
        self._add_action("bookmarks-page", lambda: self.show_internal("bookmarks"), ("<Primary><Shift>o",))
        self._add_action("history-page", lambda: self.show_internal("history"), ("<Primary>h",))
        self._add_action("downloads-page", lambda: self.show_internal("downloads"), ("<Primary>j",))
        self._add_action("settings-page", lambda: self.show_internal("settings"), ("<Primary>comma",))
        self._add_action("zoom-in", self.zoom_in, ("<Primary>plus", "<Primary>equal"))
        self._add_action("zoom-out", self.zoom_out, ("<Primary>minus",))
        self._add_action("zoom-reset", self.reset_zoom, ("<Primary>0",))
        self._add_action("save-page", self.save_page, ("<Primary>s",))
        self._add_action("print-page", self.print_page, ("<Primary>p",))
        self._add_action("view-source", self.view_source, ("<Primary>u",))
        self._add_action("fullscreen", self.toggle_fullscreen, ("F11",))
        self._add_action("immersive", self.toggle_immersive, ("<Primary><Shift>i",))
        self._add_action("bookmarks-bar", self.toggle_bookmarks_bar, ("<Primary><Shift>b",))

    # -- tabs --------------------------------------------------------------

    def _make_tab_label(self, title: str) -> tuple[Gtk.Box, Gtk.Image, Gtk.Label, Gtk.Button]:
        box = Gtk.Box(orientation=Gtk.Orientation.HORIZONTAL, spacing=6)
        favicon = Gtk.Image()
        try:
            favicon.set_pixel_size(16)
        except Exception:
            pass
        self._set_fallback_favicon(favicon)
        label = Gtk.Label(label=title)
        label.get_style_context().add_class("vela-tab-title")
        label.set_ellipsize(Pango.EllipsizeMode.END)
        label.set_max_width_chars(24)
        label.set_width_chars(1)
        close = Gtk.Button()
        close.set_relief(Gtk.ReliefStyle.NONE)
        close.set_focus_on_click(False)
        close.set_image(_icon_image("window-close-symbolic", 12))
        close.get_style_context().add_class("vela-tab-close")
        close.set_tooltip_text("Close tab (Ctrl + W)")
        box.pack_start(favicon, False, False, 0)
        box.pack_start(label, True, True, 0)
        box.pack_end(close, False, False, 0)
        return box, favicon, label, close

    def _set_fallback_favicon(self, image: Gtk.Image) -> None:
        if ICON_16.is_file():
            try:
                image.set_from_file(str(ICON_16))
                return
            except Exception:
                pass
        try:
            image.set_from_icon_name("web-browser-symbolic", Gtk.IconSize.MENU)
        except Exception:
            pass

    def _attach_tab(self, view: Any, title: str = "New Tab", switch_to: bool = True) -> Tab:
        box, favicon, label, close = self._make_tab_label(title)
        page_number = self.notebook.append_page(view, box)
        try:
            self.notebook.set_tab_reorderable(view, True)
        except Exception:
            pass
        tab = Tab(view=view, title_label=label, favicon=favicon, box=box)
        self._tabs[view] = tab
        _connect(close, "clicked", lambda *_: self._close_tab(view))
        box.show_all()
        if switch_to:
            self.notebook.set_current_page(page_number)
        return tab

    def open_tab(self, url: str | None = None, switch_to: bool = True) -> Any:
        view = self._create_view()
        self._attach_tab(view, switch_to=switch_to)
        if url:
            self._navigate_view(view, url)
        else:
            self._show_internal(view, "start")
        if switch_to:
            try:
                view.grab_focus()
            except Exception:
                pass
            self._sync_from_active()
        return view

    def _create_view(self) -> Any:
        try:
            view = WebKit2.WebView.new_with_context(self.web_context)
        except Exception:
            view = WebKit2.WebView()
        try:
            view.set_settings(self.web_settings)
        except Exception:
            pass
        try:
            view.set_zoom_level(self._zoom)
        except Exception:
            pass
        for signal, callback in (
            ("notify::title", self._on_notify_title),
            ("notify::uri", self._on_notify_uri),
            ("notify::is-loading", self._on_notify_loading),
            ("notify::estimated-load-progress", self._on_notify_progress),
            ("notify::favicon", self._on_notify_favicon),
            ("notify::can-go-back", self._on_notify_nav_state),
            ("notify::can-go-forward", self._on_notify_nav_state),
            ("load-changed", self._on_load_changed),
            ("load-failed", self._on_load_failed),
            ("decide-policy", self._on_decide_policy),
            ("create", self._on_create),
            ("mouse-target-changed", self._on_mouse_target_changed),
            ("context-menu", self._on_context_menu),
            ("key-press-event", self._on_view_key_press),
        ):
            _connect(view, signal, callback)
        try:
            controller = view.get_find_controller()
            _connect(controller, "found-text", self._on_found_text)
            _connect(controller, "failed-to-find-text", self._on_failed_to_find)
        except Exception:
            pass
        return view

    def active_view(self) -> Any:
        page = self.notebook.get_current_page()
        if page < 0:
            return None
        return self.notebook.get_nth_page(page)

    def active_tab(self) -> Tab | None:
        view = self.active_view()
        return self._tabs.get(view) if view else None

    @staticmethod
    def _debug(message: str) -> None:
        if os.environ.get("VELA_DEBUG"):
            print(f"vela: {message}", file=sys.stderr)

    def _display_url(self, view: Any) -> str:
        """The URL to show for a view: internal pages live at about:blank."""
        tab = self._tabs.get(view)
        if tab is not None and tab.internal_page:
            if tab.internal_page == "error":
                return tab.error_url
            return internal_url(tab.internal_page)
        try:
            uri = view.get_uri() or ""
        except Exception:
            uri = ""
        return "" if uri == "about:blank" else uri

    def _close_tab(self, view: Any) -> None:
        if self._closing:
            return
        page = self.notebook.page_num(view)
        if page < 0:
            return
        tab = self._tabs.get(view)
        if tab is not None:
            uri = self._display_url(view)
            if uri:
                self._closed_tabs.append(uri)
                del self._closed_tabs[:-20]
            self._tabs.pop(view, None)
        self.notebook.remove_page(page)
        if self.notebook.get_n_pages() == 0:
            self.close()
        else:
            self._sync_from_active()

    def close_current_tab(self) -> None:
        view = self.active_view()
        if view is not None:
            self._close_tab(view)

    def reopen_closed_tab(self) -> None:
        if not self._closed_tabs:
            self._set_status("No recently closed tabs", 2000)
            return
        self.open_tab(self._closed_tabs.pop())

    def cycle_tab(self, delta: int) -> None:
        count = self.notebook.get_n_pages()
        if count < 2:
            return
        current = self.notebook.get_current_page()
        self.notebook.set_current_page((current + delta) % count)

    def select_tab(self, index: int) -> None:
        if 0 <= index < self.notebook.get_n_pages():
            self.notebook.set_current_page(index)

    def _new_tab_url(self) -> str:
        return normalize_homepage(self.store.homepage)

    # -- navigation --------------------------------------------------------

    def _navigate_view(self, view: Any, url: str) -> None:
        tab = self._tabs.get(view)
        text = (url or "").strip()
        if not text:
            return
        if is_internal_url(text):
            name, _params = parse_vela_url(text)
            if name in ("start", "bookmarks", "history", "downloads", "settings", "shortcuts", "about"):
                self._show_internal(view, name)
            elif name == "blank":
                if tab:
                    tab.internal_page = "blank"
                view.load_html("<!DOCTYPE html><title>New Tab</title>")
            else:
                if tab:
                    tab.internal_page = tab.internal_page or "start"
                self._handle_vela(text, view)
            return
        if tab is not None:
            tab.internal_page = ""
            tab.error_url = ""
            tab.ignore_blank_until = time.time() + 1.5
        if is_web_url(text) or text.startswith(("file://", "about:")):
            view.load_uri(text)
        else:
            view.load_uri(
                normalize_navigation_input(text, self.store.search_engine, self.store.homepage)
            )

    def _show_internal(self, view: Any, page: str, error: dict[str, str] | None = None) -> None:
        now = time.time()
        self._render_stamps = [stamp for stamp in self._render_stamps if now - stamp < 2.0]
        self._render_stamps.append(now)
        if len(self._render_stamps) > 12:
            self._debug(f"internal render storm on {page}; skipping render")
            self._set_status("Vela stopped a reload loop — press Ctrl+R to retry", 5000)
            return
        tab = self._tabs.get(view)
        if tab is not None:
            tab.internal_page = page
            if page != "error":
                tab.error_url = ""
        try:
            view.set_zoom_level(self._zoom)
        except Exception:
            pass
        html_text = render_page(
            page,
            settings=dict(self.store.data),
            bookmarks=self.bookmarks.sorted(),
            history=self.history.sorted(),
            downloads=self.downloads.recent(120),
            private=self.private,
            download_dir=str(get_download_dir(self.store.data)),
            engine=WEBKIT_LABEL,
            toolkit="GTK 3 + WebKit2GTK",
            data_dir=str(get_data_dir()),
            config_dir=str(get_config_dir()),
            error=error,
            source=tab.source_text if (tab is not None and page == "source") else "",
            source_url=tab.source_url if (tab is not None and page == "source") else "",
        )
        self._debug(f"render internal page {page}")
        try:
            # Load without a vela:// base URI. Some WebKit builds emit a policy
            # decision (or an unsupported-protocol failure) for the base URI,
            # which used to re-enter this method and flash the tab.
            view.load_html(html_text)
        except Exception:
            pass

    def _show_error(self, view: Any, url: str, message: str, code: str) -> None:
        tab = self._tabs.get(view)
        if tab is not None:
            tab.internal_page = "error"
            tab.error_url = url
        payload = {
            "title": "This page didn't load",
            "message": friendly_error(message, url),
            "url": url,
            "code": code,
        }
        html_text = render_page(
            "error",
            settings=dict(self.store.data),
            bookmarks=self.bookmarks.sorted(),
            history=self.history.sorted(),
            downloads=self.downloads.recent(20),
            private=self.private,
            download_dir=str(get_download_dir(self.store.data)),
            engine=WEBKIT_LABEL,
            toolkit="GTK 3 + WebKit2GTK",
            data_dir=str(get_data_dir()),
            config_dir=str(get_config_dir()),
            error=payload,
        )
        try:
            view.load_alternate_html(html_text, url, url)
            return
        except Exception:
            pass
        self._show_internal(view, "error", error=payload)

    def show_internal(self, page: str) -> None:
        view = self.active_view()
        if view is None:
            self.open_tab(self._new_tab_url())
            view = self.active_view()
        if view is not None:
            self._show_internal(view, page)
            self._sync_from_active()

    def go_back(self) -> None:
        view = self.active_view()
        if view is not None:
            try:
                view.go_back()
            except Exception:
                pass

    def go_forward(self) -> None:
        view = self.active_view()
        if view is not None:
            try:
                view.go_forward()
            except Exception:
                pass

    def go_home(self) -> None:
        view = self.active_view()
        if view is not None:
            self._navigate_view(view, self._new_tab_url())

    def reload(self) -> None:
        view = self.active_view()
        if view is None:
            return
        tab = self._tabs.get(view)
        try:
            if view.is_loading():
                view.stop_loading()
                return
        except Exception:
            pass
        if tab is not None and tab.internal_page:
            if tab.internal_page == "source" and tab.source_text:
                self._show_source_text(view, tab.source_url, tab.source_text)
                return
            if tab.internal_page == "error":
                if tab.error_url:
                    self._navigate_view(view, tab.error_url)
                return
            if tab.internal_page != "blank":
                self._show_internal(view, tab.internal_page)
                return
        try:
            view.reload()
        except Exception:
            pass

    def hard_reload(self) -> None:
        view = self.active_view()
        if view is None:
            return
        try:
            view.reload_bypass_cache()
        except Exception:
            self.reload()

    # -- page tools --------------------------------------------------------

    def print_page(self) -> None:
        view = self.active_view()
        if view is None:
            return
        try:
            operation = WebKit2.PrintOperation.new(view)
            # Keep a reference until the print job finishes; otherwise the
            # GObject could be collected while the dialog is still printing.
            self._print_operation = operation
            operation.connect("finished", self._on_print_finished)
            operation.connect("failed", self._on_print_failed)
            response = operation.run_dialog(self)
            try:
                if response == WebKit2.PrintOperationResponse.CANCEL:
                    self._print_operation = None
            except Exception:
                pass
        except Exception:
            self._print_operation = None
            self._set_status("Printing isn't available on this system", 3500)

    def _on_print_finished(self, *_args: Any) -> None:
        self._print_operation = None
        self._set_status("Printing finished", 3000)

    def _on_print_failed(self, _operation: Any, error: Any) -> None:
        self._print_operation = None
        message = ""
        try:
            message = error.message or ""
        except Exception:
            pass
        self._set_status(f"Printing failed: {message}" if message else "Printing failed", 4000)

    def save_page(self) -> None:
        view = self.active_view()
        if view is None:
            return
        try:
            uri = view.get_uri() or ""
        except Exception:
            uri = ""
        if not (is_web_url(uri) or uri.startswith("file://")):
            self._set_status("Only web pages and local files can be saved", 3000)
            return
        try:
            title = view.get_title() or host_of(uri) or "page"
        except Exception:
            title = "page"
        dialog = Gtk.FileChooserDialog(
            "Save page",
            self,
            Gtk.FileChooserAction.SAVE,
            ("Cancel", Gtk.ResponseType.CANCEL, "Save", Gtk.ResponseType.OK),
        )
        dialog.set_do_overwrite_confirmation(True)
        try:
            dialog.set_current_folder(str(get_download_dir(self.store.data)))
        except Exception:
            pass
        dialog.set_current_name(f"{safe_filename(title, 'page')}.mhtml")
        response = dialog.run()
        chosen = dialog.get_filename() if response == Gtk.ResponseType.OK else ""
        dialog.destroy()
        if not chosen:
            return
        path = Path(chosen)
        if not path.suffix:
            path = path.with_suffix(".mhtml")
        self._save_page_to(view, uri, path)

    def _save_page_to(self, view: Any, uri: str, path: Path) -> None:
        def finished(webview: Any, result: Any, _data: Any) -> None:
            try:
                saved = bool(webview.save_to_file_finish(result))
            except Exception:
                saved = False
            if saved:
                self._set_status(f"Saved page to {path.name}", 5000)
            else:
                self._set_status("Couldn't save that page", 4000)

        try:
            target = Gio.File.new_for_path(str(path))
            view.save_to_file(target, WebKit2.SaveMode.MHTML, None, finished, None)
            self._set_status(f"Saving {path.name}…")
        except AttributeError:
            try:
                view.download_uri(uri)
                self._set_status("Saving page through the download manager…", 3000)
            except Exception:
                self._set_status("Saving pages isn't available", 3500)
        except Exception:
            self._set_status("Couldn't save that page", 3500)

    def view_source(self) -> None:
        view = self.active_view()
        if view is None:
            return
        try:
            uri = view.get_uri() or ""
        except Exception:
            uri = ""
        if not (is_web_url(uri) or uri.startswith("file://")):
            self._set_status("Source is only available for web pages", 3000)
            return
        script = "document.documentElement.outerHTML"

        def finished(webview: Any, result: Any, _data: Any) -> None:
            try:
                value = webview.evaluate_javascript_finish(result)
                text = value.to_string() if value is not None else ""
            except Exception:
                text = ""
            self._show_source_text(webview, uri, text, new_tab=True)

        def legacy_finished(webview: Any, result: Any, _data: Any) -> None:
            try:
                text = webview.run_javascript_finish(result).get_js_value().to_string()
            except Exception:
                text = ""
            self._show_source_text(webview, uri, text, new_tab=True)

        try:
            view.evaluate_javascript(script, -1, None, None, None, finished, None)
        except AttributeError:
            try:
                view.run_javascript(script, None, legacy_finished, None)
            except Exception:
                self._set_status("Couldn't read the page source", 3500)
        except Exception:
            self._set_status("Couldn't read the page source", 3500)

    def _show_source_text(
        self, view: Any, uri: str, text: str, new_tab: bool = False
    ) -> None:
        source = text or ""
        if len(source) > 4_000_000:
            source = source[:4_000_000] + "\n<!-- source truncated by Vela -->"
        if new_tab:
            try:
                view = self._create_view()
                self._attach_tab(view, switch_to=True)
            except Exception:
                pass
        tab = self._tabs.get(view)
        if tab is not None:
            tab.internal_page = "source"
            tab.source_text = source
            tab.source_url = uri
            tab.error_url = ""
        try:
            view.set_zoom_level(self._zoom)
        except Exception:
            pass
        html_text = render_page(
            "source",
            settings=dict(self.store.data),
            bookmarks=self.bookmarks.sorted(),
            history=self.history.sorted(),
            downloads=self.downloads.recent(20),
            private=self.private,
            download_dir=str(get_download_dir(self.store.data)),
            engine=WEBKIT_LABEL,
            toolkit="GTK 3 + WebKit2GTK",
            data_dir=str(get_data_dir()),
            config_dir=str(get_config_dir()),
            source=source,
            source_url=uri,
        )
        try:
            view.load_html(html_text)
        except Exception:
            self._set_status("Couldn't show the page source", 3000)
            return
        if view is self.active_view():
            self._sync_from_active()
            self._set_status("Showing page source", 2000)

    # -- URL bar -----------------------------------------------------------

    def _update_url_placeholder(self) -> None:
        label = search_engine_label(self.store.search_engine)
        self.url_entry.set_placeholder_text(f"Search with {label} or enter address")

    def focus_url(self) -> None:
        self.url_entry.grab_focus()
        self.url_entry.select_region(0, -1)

    def _on_url_focus_in(self, entry: Gtk.Entry, _event: Any) -> bool:
        GLib.idle_add(entry.select_region, 0, -1)
        return False

    def _on_url_key_press(self, _entry: Gtk.Entry, event: Any) -> bool:
        if event.keyval == Gdk.KEY_Escape:
            self._sync_from_active()
            view = self.active_view()
            if view:
                view.grab_focus()
            return True
        return False

    def _on_url_activate(self, _entry: Gtk.Entry) -> None:
        text = self.url_entry.get_text().strip()
        if not text:
            return
        url = normalize_navigation_input(text, self.store.search_engine, self.store.homepage)
        view = self.active_view()
        if view is not None:
            self._navigate_view(view, url)
            view.grab_focus()

    def _on_url_changed(self, entry: Gtk.Entry) -> None:
        if self._syncing_url:
            return
        self._populate_completion(entry.get_text())

    def _populate_completion(self, text: str) -> None:
        self.completion_model.clear()
        needle = (text or "").strip()
        if len(needle) < 1:
            return
        seen: set[str] = set()
        items: list[dict[str, Any]] = []
        items.extend(self.bookmarks.suggestions(needle, 4))
        items.extend(self.history.suggestions(needle, 8))
        for item in items:
            url = str(item.get("url", ""))
            if not is_web_url(url) or url in seen:
                continue
            seen.add(url)
            title = str(item.get("title") or url)
            display = f"{title} — {pretty_url(url, 46)}"
            self.completion_model.append([display, url])
            if len(seen) >= 8:
                break

    def _on_completion_selected(
        self, _completion: Gtk.EntryCompletion, model: Gtk.TreeModel, tree_iter: Gtk.TreeIter
    ) -> bool:
        url = model.get_value(tree_iter, 1)
        self._syncing_url = True
        self.url_entry.set_text(url)
        self._syncing_url = False
        view = self.active_view()
        if view is not None:
            self._navigate_view(view, url)
            view.grab_focus()
        return True

    # -- web view signals --------------------------------------------------

    def _on_notify_title(self, view: Any, _pspec: Any) -> None:
        tab = self._tabs.get(view)
        if tab is None:
            return
        try:
            title = view.get_title() or ""
        except Exception:
            title = ""
        if not title:
            try:
                uri = view.get_uri() or ""
            except Exception:
                uri = ""
            title = pretty_url(uri, 40) if uri else "New Tab"
        tab.title = title
        tab.title_label.set_text(title)
        tab.title_label.set_tooltip_text(title)
        if view is self.active_view():
            self._update_window_title()

    def _update_window_title(self) -> None:
        tab = self.active_tab()
        title = tab.title if tab and tab.title else ""
        if not title or title in ("New Tab",):
            self.set_title(f"{APP_NAME} — Private" if self.private else APP_NAME)
        elif self.private:
            self.set_title(f"Private · {title} — {APP_NAME}")
        else:
            self.set_title(f"{title} — {APP_NAME}")

    def _on_notify_uri(self, view: Any, _pspec: Any) -> None:
        tab = self._tabs.get(view)
        try:
            current = view.get_uri() or ""
            loading = bool(view.is_loading())
        except Exception:
            current, loading = "", False
        if (
            tab is not None
            and not tab.internal_page
            and current == "about:blank"
            and not loading
            and time.time() > tab.ignore_blank_until
        ):
            # Back/forward landed on one of our internal pages (they are loaded
            # as about:blank documents), or the tab is genuinely blank.
            self._show_internal(view, "start")
        if tab is not None:
            try:
                tab.title_label.set_tooltip_text(view.get_uri() or tab.title)
            except Exception:
                pass
        if view is self.active_view():
            self._sync_from_active()

    def _on_notify_loading(self, view: Any, _pspec: Any) -> None:
        if view is not self.active_view():
            return
        self._update_reload_button()
        try:
            if view.is_loading():
                self.progress.show()
            else:
                self.progress.hide()
        except Exception:
            pass

    def _on_notify_progress(self, view: Any, _pspec: Any) -> None:
        if view is not self.active_view():
            return
        try:
            if not view.is_loading():
                return
            fraction = view.get_estimated_load_progress()
            self.progress.show()
            self.progress.set_fraction(max(0.0, min(1.0, fraction)))
        except Exception:
            pass

    def _on_notify_nav_state(self, view: Any, _pspec: Any) -> None:
        if view is self.active_view():
            self._update_nav_buttons()

    def _on_notify_favicon(self, view: Any, _pspec: Any) -> None:
        tab = self._tabs.get(view)
        if tab is None:
            return
        try:
            pixbuf = view.get_favicon()
        except Exception:
            pixbuf = None
        if not pixbuf:
            self._set_fallback_favicon(tab.favicon)
            return
        try:
            scaled = pixbuf.scale_simple(16, 16, GdkPixbuf.InterpType.BILINEAR)
            if scaled:
                tab.favicon.set_from_pixbuf(scaled)
        except Exception:
            pass

    def _on_load_changed(self, view: Any, event: Any) -> None:
        tab = self._tabs.get(view)
        try:
            uri = view.get_uri() or ""
        except Exception:
            uri = ""
        self._debug(f"load event {event} uri={uri!r}")
        if event == WebKit2.LoadEvent.STARTED:
            if view is self.active_view():
                self.progress.show()
                self.progress.set_fraction(0.0)
                self._update_reload_button()
                self._update_nav_buttons()
        elif event == WebKit2.LoadEvent.COMMITTED:
            if tab is not None and is_web_url(uri) and tab.internal_page != "error":
                tab.internal_page = ""
            if tab is not None and is_internal_url(uri):
                name, _params = parse_vela_url(uri)
                if name != "error":
                    tab.internal_page = name
            if is_web_url(uri):
                self._apply_site_zoom(view, uri)
            if view is self.active_view():
                self._sync_from_active()
        elif event == WebKit2.LoadEvent.FINISHED:
            if (
                tab is not None
                and is_web_url(uri)
                and not (tab.internal_page == "error" and uri == tab.error_url)
            ):
                tab.internal_page = ""
            if (
                is_web_url(uri)
                and not self.private
                and bool(self.store.get("remember_history"))
                and not (tab and tab.internal_page)
            ):
                try:
                    title = view.get_title() or host_of(uri)
                except Exception:
                    title = host_of(uri)
                self.history.record(uri, title)
            if view is self.active_view():
                self.progress.hide()
                self._update_reload_button()
                self._update_nav_buttons()
                self._sync_from_active()
                self._set_status(self.app.download_controller.status_text())

    def _on_load_failed(self, view: Any, _event: Any, failing_uri: str, error: Any) -> bool:
        if failing_uri and is_internal_url(failing_uri):
            # Some WebKit builds report an unsupported scheme instead of emitting
            # a policy decision for vela:// links. Handle the action here instead.
            tab = self._tabs.get(view)
            if (tab is not None and tab.internal_page) or self._page_is_internal(view):
                target = internal_url(tab.internal_page) if tab and tab.internal_page else ""
                if target and failing_uri.split("?")[0] == target:
                    # The page we are already showing was rejected as a URL.
                    # Re-rendering it here would loop forever.
                    self._debug(f"ignoring self-referential load failure {failing_uri}")
                    return True
                now = time.time()
                if (
                    tab is not None
                    and tab.last_vela_failure == failing_uri
                    and now - tab.last_vela_failure_at < 1.5
                ):
                    self._debug(f"ignoring repeated load failure {failing_uri}")
                    return True
                if tab is not None:
                    tab.last_vela_failure = failing_uri
                    tab.last_vela_failure_at = now
                self._debug(f"dispatching action from load failure {failing_uri}")
                self._handle_vela(failing_uri, view)
            return True
        if not failing_uri:
            return False
        try:
            code = int(error.code)
        except Exception:
            code = -1
        if code == 1:  # cancelled
            return False
        message = ""
        try:
            message = error.message or ""
        except Exception:
            pass
        self._show_error(view, failing_uri, message, f"Error {code}" if code > 0 else "")
        if view is self.active_view():
            self._update_nav_buttons()
            self._sync_from_active()
        return True

    def _on_create(self, _view: Any, navigation_action: Any) -> Any:
        new_view = self._create_view()
        self._attach_tab(new_view, switch_to=True)
        self._sync_from_active()
        return new_view

    def _on_mouse_target_changed(self, view: Any, hit_test_result: Any, _modifiers: int) -> None:
        if view is not self.active_view():
            return
        uri = ""
        try:
            if hit_test_result is not None:
                uri = hit_test_result.get_link_uri() or ""
        except Exception:
            uri = ""
        if uri:
            self._set_status(uri)
        elif not self.app.download_controller.status_text():
            self._set_status("")

    def _on_context_menu(
        self, view: Any, menu: Any, _event: Any, hit_test_result: Any
    ) -> bool:
        def probe(getter: str) -> str:
            try:
                return (getattr(hit_test_result, getter)() or "") if hit_test_result else ""
            except Exception:
                return ""

        self._context_link = probe("get_link_uri")
        self._context_image = probe("get_image_uri")
        self._context_selection = probe("get_selected_text")

        def add(action: Any, label: str) -> None:
            try:
                menu.append(WebKit2.ContextMenuItem.new_from_gaction(action, label, None))
            except Exception:
                try:
                    menu.append(WebKit2.ContextMenuItem.new_from_gtk_action(action))
                except Exception:
                    pass

        try:
            menu.append(WebKit2.ContextMenuItem.new_separator())
            if self._context_link:
                add(self._ctx_open_tab, "Open Link in New Tab")
                add(self._ctx_open_window, "Open Link in New Window")
                add(self._ctx_open_private, "Open Link in Private Window")
                add(self._ctx_copy_link, "Copy Link Address")
            if self._context_image:
                add(self._ctx_open_image, "Open Image in New Tab")
                add(self._ctx_save_image, "Save Image")
            if self._context_selection:
                snippet = " ".join(self._context_selection.split())[:40]
                add(self._ctx_search_selection, f'Search for "{snippet}"')
            menu.append(WebKit2.ContextMenuItem.new_separator())
            add(self._ctx_source, "View Page Source")
            add(self._ctx_save_page, "Save Page…")
            add(self._ctx_print, "Print…")
        except Exception:
            pass
        return False

    def _on_switch_page(self, _notebook: Any, _page: Any, _page_num: int) -> None:
        if self._find_visible:
            self.hide_find()
        self._sync_from_active()

    def _sync_from_active(self) -> None:
        view = self.active_view()
        if view is None:
            return
        uri = self._display_url(view)
        if not self.url_entry.has_focus():
            self._syncing_url = True
            self.url_entry.set_text(uri)
            self._syncing_url = False
        self._update_security_icon(uri)
        self._sync_bookmark_button(uri)
        self._update_nav_buttons()
        self._update_reload_button()
        self._sync_zoom_label()
        self._update_window_title()

    def _update_security_icon(self, uri: str) -> None:
        icon = "web-browser-symbolic"
        tooltip = "Vela page"
        scheme = ""
        try:
            scheme = (urlparse(uri).scheme or "").lower()
        except Exception:
            pass
        if scheme == "https":
            icon = "channel-secure-symbolic"
            tooltip = "Connection is secure"
        elif scheme == "http":
            icon = "dialog-warning-symbolic"
            tooltip = "Not secure — this connection is not encrypted"
        elif scheme == "file":
            icon = "folder-symbolic"
            tooltip = "Local file"
        elif is_internal_url(uri):
            icon = "web-browser-symbolic"
            tooltip = "Vela page"
        try:
            self.security_icon.set_from_icon_name(icon, Gtk.IconSize.MENU)
            self.security_icon.set_pixel_size(14)
        except Exception:
            pass
        self.security_icon.set_tooltip_text(tooltip)

    def _sync_bookmark_button(self, uri: str) -> None:
        starred = is_web_url(uri) and self.bookmarks.contains(uri)
        self.star_button.set_label("★" if starred else "☆")
        self.star_button.set_sensitive(is_web_url(uri))
        context = self.star_button.get_style_context()
        if starred:
            context.add_class("starred")
        else:
            context.remove_class("starred")
        self.star_button.set_tooltip_text(
            "Remove bookmark (Ctrl + D)" if starred else "Bookmark this page (Ctrl + D)"
        )

    def _update_nav_buttons(self) -> None:
        view = self.active_view()
        back = forward = False
        if view is not None:
            try:
                back = bool(view.can_go_back())
            except Exception:
                back = False
            try:
                forward = bool(view.can_go_forward())
            except Exception:
                forward = False
        self.back_button.set_sensitive(back)
        self.forward_button.set_sensitive(forward)

    def _update_reload_button(self) -> None:
        view = self.active_view()
        loading = False
        if view is not None:
            try:
                loading = bool(view.is_loading())
            except Exception:
                loading = False
        icon = "process-stop-symbolic" if loading else "view-refresh-symbolic"
        self.reload_button.set_image(_icon_image(icon, 15))
        self.reload_button.set_tooltip_text("Stop loading (Esc)" if loading else "Reload (Ctrl + R)")

    # -- bookmarks ---------------------------------------------------------

    def toggle_bookmark(self) -> None:
        view = self.active_view()
        if view is None:
            return
        try:
            uri = view.get_uri() or ""
        except Exception:
            uri = ""
        if not is_web_url(uri):
            self._set_status("This page can't be bookmarked", 2500)
            return
        try:
            title = view.get_title() or host_of(uri)
        except Exception:
            title = host_of(uri)
        added = self.bookmarks.toggle(uri, title)
        self._sync_bookmark_button(uri)
        self._update_bookmarks_bar()
        self._set_status("Bookmark added" if added else "Bookmark removed", 2500)
        self._refresh_internal({"bookmarks"})

    def _update_bookmarks_bar(self) -> None:
        for child in self.bookmarks_bar.get_children():
            self.bookmarks_bar.remove(child)
        if not bool(self.store.get("show_bookmarks_bar")):
            self.bookmarks_bar.hide()
            return
        items = self.bookmarks.sorted()[:14]
        if not items:
            label = Gtk.Label(label="Bookmark pages with Ctrl + D — they'll appear here.")
            label.get_style_context().add_class("vela-bm-empty")
            label.set_halign(Gtk.Align.START)
            self.bookmarks_bar.pack_start(label, False, False, 0)
        else:
            for item in items:
                title = str(item.get("title") or item.get("url", ""))
                button = Gtk.Button(label=title)
                button.get_style_context().add_class("vela-bm-btn")
                button.set_relief(Gtk.ReliefStyle.NONE)
                button.set_tooltip_text(str(item.get("url", "")))
                button.set_focus_on_click(False)
                if len(title) > 26:
                    button.set_label(title[:25] + "…")
                _connect(
                    button,
                    "clicked",
                    lambda _b, url=str(item.get("url", "")): self.open_tab(url),
                )
                self.bookmarks_bar.pack_start(button, False, False, 0)
        manage = Gtk.Button(label="Edit")
        manage.get_style_context().add_class("vela-bm-btn")
        manage.set_relief(Gtk.ReliefStyle.NONE)
        manage.set_focus_on_click(False)
        _connect(manage, "clicked", lambda *_: self.show_internal("bookmarks"))
        self.bookmarks_bar.pack_end(manage, False, False, 0)
        self.bookmarks_bar.show_all()

    def _set_bookmarks_bar(self, enabled: bool) -> None:
        if self._syncing_menu:
            return
        self.store.set("show_bookmarks_bar", bool(enabled))
        self._update_bookmarks_bar()
        self._sync_menu_checks()

    def toggle_bookmarks_bar(self) -> None:
        self._set_bookmarks_bar(not bool(self.store.get("show_bookmarks_bar")))

    def _sync_menu_checks(self) -> None:
        self._syncing_menu = True
        try:
            self.menu_bookmarks_item.set_active(bool(self.store.get("show_bookmarks_bar")))
            self.menu_on_top_item.set_active(bool(self.store.get("always_on_top")))
        except Exception:
            pass
        self._syncing_menu = False

    # -- zoom / chrome -----------------------------------------------------

    def zoom_in(self) -> None:
        self._set_zoom(self._zoom + 0.1)

    def zoom_out(self) -> None:
        self._set_zoom(self._zoom - 0.1)

    def reset_zoom(self) -> None:
        view = self.active_view()
        uri = self._current_uri()
        if view is not None and is_web_url(uri):
            self.store.set("site_zoom", without_site_zoom(dict(self.store.data), uri))
            try:
                view.set_zoom_level(1.0)
            except Exception:
                pass
            self._sync_zoom_label()
            self._set_status("Zoom reset for this site", 1500)
            return
        self._set_zoom(1.0)

    def _apply_site_zoom(self, view: Any, uri: str) -> None:
        try:
            view.set_zoom_level(site_zoom_for(self.store.data, uri))
        except Exception:
            pass

    def _current_uri(self) -> str:
        view = self.active_view()
        if view is None:
            return ""
        try:
            return view.get_uri() or ""
        except Exception:
            return ""

    def _sync_zoom_label(self) -> None:
        view = self.active_view()
        level = None
        if view is not None:
            try:
                level = float(view.get_zoom_level())
            except Exception:
                level = None
        if level is None:
            level = site_zoom_for(self.store.data, self._current_uri())
        self.zoom_button.set_label(f"{round(level * 100)}%")

    def _set_zoom(self, level: float) -> None:
        target = clamp_zoom(level)
        view = self.active_view()
        uri = self._current_uri()
        if view is not None and is_web_url(uri):
            # Chrome-style per-site zoom: only this site changes.
            self.store.set("site_zoom", with_site_zoom(dict(self.store.data), uri, target))
            try:
                view.set_zoom_level(target)
            except Exception:
                pass
        else:
            self._zoom = target
            self.store.set("zoom_level", target)
            mapping = self.store.get("site_zoom") or {}
            for open_view in self._tabs:
                try:
                    open_uri = open_view.get_uri() or ""
                except Exception:
                    open_uri = ""
                if not is_web_url(open_uri) or host_of(open_uri) not in mapping:
                    try:
                        open_view.set_zoom_level(target)
                    except Exception:
                        pass
        self._sync_zoom_label()
        self._set_status(f"Zoom {round(target * 100)}%", 1500)

    def _apply_always_on_top(self) -> None:
        try:
            self.set_keep_above(bool(self.store.get("always_on_top")))
        except Exception:
            pass

    def _set_always_on_top(self, enabled: bool) -> None:
        if self._syncing_menu:
            return
        self.store.set("always_on_top", bool(enabled))
        self._apply_always_on_top()
        self._sync_menu_checks()

    def toggle_fullscreen(self) -> None:
        if self._is_fullscreen:
            self.unfullscreen()
        else:
            self.fullscreen()
        self._is_fullscreen = not self._is_fullscreen

    def toggle_immersive(self) -> None:
        self._chrome_visible = not self._chrome_visible
        self._apply_chrome_visibility()

    def _apply_chrome_visibility(self) -> None:
        show = self._chrome_visible
        self.toolbar.set_visible(show)
        self.statusbar.set_visible(show)
        try:
            self.notebook.set_show_tabs(show)
        except Exception:
            pass
        if show:
            self._update_bookmarks_bar()
        else:
            self.bookmarks_bar.hide()

    def _on_window_key_press(self, _widget: Any, event: Any) -> bool:
        if event.keyval == Gdk.KEY_Escape:
            return self._handle_escape()
        return False

    def _on_view_key_press(self, view: Any, event: Any) -> bool:
        if event.keyval != Gdk.KEY_Escape:
            return False
        if view is not self.active_view():
            return False
        return self._handle_escape()

    def _handle_escape(self) -> bool:
        if self._find_visible:
            self.hide_find()
            return True
        view = self.active_view()
        if view is not None:
            try:
                if view.is_loading():
                    view.stop_loading()
                    return True
            except Exception:
                pass
        if not self._chrome_visible:
            self.toggle_immersive()
            return True
        return False

    # -- find in page ------------------------------------------------------

    def show_find(self) -> None:
        self.findbar.show_all()
        self._find_visible = True
        self.find_entry.grab_focus()
        self.find_entry.select_region(0, -1)
        self._find_search()

    def hide_find(self) -> None:
        view = self.active_view()
        if view is not None:
            try:
                view.get_find_controller().search_finish()
            except Exception:
                pass
        self.findbar.hide()
        self._find_visible = False
        self.find_count.set_text("")
        if view is not None:
            view.grab_focus()

    def _find_options(self) -> Any:
        try:
            return WebKit2.FindOptions.CASE_INSENSITIVE | WebKit2.FindOptions.WRAP_AROUND
        except Exception:
            return 0

    def _find_search(self) -> None:
        view = self.active_view()
        if view is None:
            return
        text = self.find_entry.get_text()
        try:
            controller = view.get_find_controller()
        except Exception:
            return
        if not text:
            try:
                controller.search_finish()
            except Exception:
                pass
            self.find_count.set_text("")
            return
        try:
            controller.search(text, self._find_options(), 500)
        except Exception:
            pass

    def find_next(self) -> None:
        view = self.active_view()
        if view is None:
            return
        try:
            view.get_find_controller().search_next()
        except Exception:
            pass

    def find_previous(self) -> None:
        view = self.active_view()
        if view is None:
            return
        try:
            view.get_find_controller().search_previous()
        except Exception:
            pass

    def _on_found_text(self, _controller: Any, match_count: int) -> None:
        if self._find_visible:
            self.find_count.set_text(f"{match_count} match" + ("" if match_count == 1 else "es"))

    def _on_failed_to_find(self, _controller: Any) -> None:
        if self._find_visible:
            self.find_count.set_text("No matches")

    def _on_find_key_press(self, _widget: Any, event: Any) -> bool:
        if event.keyval == Gdk.KEY_Escape:
            self.hide_find()
            return True
        if event.keyval in (Gdk.KEY_Return, Gdk.KEY_KP_Enter):
            if event.state & Gdk.ModifierType.SHIFT_MASK:
                self.find_previous()
            else:
                self.find_next()
            return True
        return False

    # -- vela:// bridge ----------------------------------------------------

    def _on_decide_policy(self, view: Any, decision: Any, decision_type: Any) -> bool:
        try:
            if decision_type != WebKit2.PolicyDecisionType.NAVIGATION_ACTION:
                return False
            action = decision.get_navigation_action()
            if action is None:
                return False
            request = action.get_request()
            uri = request.get_uri() if request is not None else ""
            if not uri:
                return False
            if is_internal_url(uri):
                decision.ignore()
                GLib.idle_add(self._dispatch_vela, uri, view)
                return True
            if action.is_main_frame():
                scheme = (urlparse(uri).scheme or "").lower()
                if scheme and scheme not in (
                    "http",
                    "https",
                    "file",
                    "about",
                    "data",
                    "blob",
                    "javascript",
                ):
                    decision.ignore()
                    GLib.idle_add(self._open_external, uri)
                    return True
        except Exception:
            return False
        return False

    def _page_is_internal(self, view: Any) -> bool:
        try:
            return is_internal_url(view.get_uri() or "")
        except Exception:
            return False

    def _dispatch_vela(self, uri: str, view: Any) -> bool:
        tab = self._tabs.get(view)
        if (tab is not None and tab.internal_page) or self._page_is_internal(view):
            self._handle_vela(uri, view)
        return False

    def _open_external(self, uri: str) -> bool:
        try:
            Gio.AppInfo.launch_default_for_uri(uri, None)
        except Exception:
            self._set_status(f"Can't open {uri}", 3000)
        return False

    def _handle_vela(self, uri: str, view: Any) -> None:
        try:
            name, params = parse_vela_url(uri)
            if name in ("start", "bookmarks", "history", "downloads", "settings", "shortcuts", "about"):
                self._show_internal(view, name)
                return
            if name == "go":
                text = params.get("q", "").strip()
                if text:
                    self._navigate_view(
                        view,
                        normalize_navigation_input(
                            text, self.store.search_engine, self.store.homepage
                        ),
                    )
                return
            if name == "open":
                target = params.get("url", "").strip()
                if is_web_url(target) or is_internal_url(target):
                    self._navigate_view(view, target)
                return
            if name == "open-new":
                target = params.get("url", "").strip()
                if is_web_url(target) or is_internal_url(target):
                    self.open_tab(target)
                return
            if name == "back":
                try:
                    view.go_back()
                except Exception:
                    pass
                return
            if name == "forward":
                try:
                    view.go_forward()
                except Exception:
                    pass
                return
            if name == "retry":
                target = params.get("url", "").strip()
                tab = self._tabs.get(view)
                if not target and tab is not None:
                    target = tab.error_url
                if target:
                    self._navigate_view(view, target)
                return
            if name == "bookmark":
                target = params.get("url", "").strip()
                if is_web_url(target):
                    title = params.get("title", "") or host_of(target)
                    self.bookmarks.toggle(target, title)
                    self._update_bookmarks_bar()
                    self._sync_from_active()
                return
            if name == "remove-bookmark":
                target = params.get("url", "").strip()
                if self.bookmarks.remove(target):
                    self._update_bookmarks_bar()
                    self._sync_from_active()
                    self._set_status("Bookmark removed", 2000)
                self._refresh_internal({"bookmarks"})
                return
            if name == "delete-history":
                target = params.get("url", "").strip()
                self.history.remove_url(target)
                self._refresh_internal({"history"})
                return
            if name == "clear-history":
                self.history.clear()
                self._set_status("History cleared", 2500)
                self._refresh_internal({"history"})
                return
            if name == "copy-source":
                tab = self._tabs.get(view)
                if tab is not None and tab.source_text:
                    self._copy_text(tab.source_text)
                    self._set_status("Page source copied", 2000)
                return
            if name == "clear-downloads":
                self.downloads.clear()
                self._refresh_internal({"downloads"})
                return
            if name == "remove-download":
                try:
                    download_id = int(params.get("id", "0"))
                except ValueError:
                    download_id = 0
                if download_id:
                    self.downloads.remove_id(download_id)
                self._refresh_internal({"downloads"})
                return
            if name == "open-download":
                path = self._safe_download_path(params.get("path", ""))
                if path is not None:
                    self._launch_uri(path.as_uri())
                else:
                    self._set_status("That file is no longer available", 3000)
                return
            if name == "show-download":
                path = self._safe_download_path(params.get("path", ""))
                if path is not None:
                    self._launch_uri(path.parent.as_uri())
                return
            if name == "open-downloads-folder":
                folder = get_download_dir(self.store.data)
                try:
                    folder.mkdir(parents=True, exist_ok=True)
                except Exception:
                    pass
                self._launch_uri(folder.as_uri())
                return
            if name == "choose-download-dir":
                self._choose_download_dir(view)
                return
            if name == "export-bookmarks":
                self._export_bookmarks()
                return
            if name in ("set-setting", "toggle-setting"):
                key = params.get("key", "")
                if name == "set-setting":
                    changed = self.store.set_validated(key, params.get("value", ""))
                else:
                    changed = self.store.toggle(key) if key in EDITABLE_SETTINGS else False
                if changed:
                    self._after_setting_change(key)
                    if key != "accent":
                        self._refresh_internal({"settings"})
                else:
                    self._set_status("That setting couldn't be saved", 2500)
                return
            if name == "reset-site-zoom":
                self.store.set("site_zoom", {})
                self._zoom = self.store.zoom()
                for open_view in self._tabs:
                    try:
                        open_view.set_zoom_level(self._zoom)
                    except Exception:
                        pass
                self._sync_zoom_label()
                self._set_status("Zoom reset for all sites", 2500)
                self._refresh_internal({"settings"})
                return
            if name == "reset-settings":
                self.store.reset()
                self._zoom = 1.0
                for open_view in self._tabs:
                    try:
                        open_view.set_zoom_level(1.0)
                    except Exception:
                        pass
                self._sync_zoom_label()
                self.app.reload_chrome_css()
                self._apply_always_on_top()
                self._update_url_placeholder()
                self._update_bookmarks_bar()
                self._sync_menu_checks()
                self._show_internal(view, "settings")
                self._set_status("Settings reset", 2500)
                return
            if name == "clear-data":
                self._clear_browsing_data()
                self._show_internal(view, "settings")
                return
            if name == "private-window":
                self.app.open_private_window()
                return
            if name == "new-window":
                self.app.open_window([self._new_tab_url()])
                return
            if name == "new-tab":
                self.open_tab(self._new_tab_url())
                return
            if name == "quit":
                self.app.quit()
                return
        except Exception:
            self._set_status("Something went wrong", 3000)

    def _after_setting_change(self, key: str) -> None:
        if key == "accent":
            self.app.reload_chrome_css()
            self.app.refresh_internal_pages()
        elif key == "show_bookmarks_bar":
            self._update_bookmarks_bar()
            self._sync_menu_checks()
        elif key == "always_on_top":
            self._apply_always_on_top()
            self._sync_menu_checks()
        elif key == "search_engine":
            self._update_url_placeholder()
            self.app.refresh_internal_pages(exclude={"settings"})
        elif key == "homepage":
            pass

    def _refresh_internal(self, allowed: set[str]) -> None:
        view = self.active_view()
        if view is None:
            return
        tab = self._tabs.get(view)
        if tab is None or tab.internal_page not in allowed:
            return
        page = tab.internal_page
        if page in ("start", "bookmarks", "history", "downloads", "settings"):
            self._show_internal(view, page)

    def reload_internal_page(self) -> None:
        view = self.active_view()
        if view is None:
            return
        tab = self._tabs.get(view)
        if tab is None or not tab.internal_page or tab.internal_page == "error":
            return
        if tab.internal_page == "source" and not tab.source_text:
            return
        self._show_internal(view, tab.internal_page)

    # -- downloads / files -------------------------------------------------

    def _on_download_event(self, kind: str, info: dict[str, Any]) -> None:
        if self._closing:
            return
        if (
            kind != "progress"
            and self.active_tab() is not None
            and self.active_tab().internal_page == "downloads"
        ):
            if self._reload_source:
                try:
                    GLib.source_remove(self._reload_source)
                except Exception:
                    pass
            self._reload_source = GLib.timeout_add(350, self._reload_downloads_page)
        if kind == "started":
            self._set_status(f"Downloading {info.get('filename', 'file')}…")
        elif kind == "finished":
            self._set_status(f"Downloaded {info.get('filename', 'file')}", 4000)
        elif kind == "failed":
            self._set_status("Download failed", 4000)
        else:
            status = self.app.download_controller.status_text()
            if status:
                self._set_status(status)

    def _reload_downloads_page(self) -> bool:
        self._reload_source = 0
        view = self.active_view()
        tab = self._tabs.get(view) if view else None
        if tab is not None and tab.internal_page == "downloads":
            self._show_internal(view, "downloads")
        return False

    def _safe_download_path(self, raw_path: str) -> Path | None:
        if not raw_path:
            return None
        try:
            path = Path(raw_path).expanduser().resolve()
            base = get_download_dir(self.store.data).expanduser().resolve()
        except Exception:
            return None
        try:
            path.relative_to(base)
        except ValueError:
            return None
        return path if path.exists() else None

    def _launch_uri(self, uri: str) -> None:
        try:
            Gio.AppInfo.launch_default_for_uri(uri, None)
        except Exception:
            self._set_status("No application found to open that", 3000)

    def _choose_download_dir(self, view: Any) -> None:
        dialog = Gtk.FileChooserDialog(
            "Choose download folder",
            self,
            Gtk.FileChooserAction.SELECT_FOLDER,
            ("Cancel", Gtk.ResponseType.CANCEL, "Select", Gtk.ResponseType.OK),
        )
        try:
            dialog.set_current_folder(str(get_download_dir(self.store.data)))
        except Exception:
            pass
        response = dialog.run()
        if response == Gtk.ResponseType.OK:
            folder = dialog.get_filename()
            if folder:
                self.store.set_validated("download_dir", folder)
                self._show_internal(view, "settings")
                self._set_status("Download folder updated", 2500)
        dialog.destroy()

    def _export_bookmarks(self) -> None:
        if not self.bookmarks:
            self._set_status("There are no bookmarks to export", 2500)
            return
        folder = get_download_dir(self.store.data)
        path = unique_download_path(folder, "vela-bookmarks.html")
        lines = [
            "<!DOCTYPE NETSCAPE-Bookmark-file-1>",
            '<META HTTP-EQUIV="Content-Type" CONTENT="text/html; charset=UTF-8">',
            "<TITLE>Vela Bookmarks</TITLE>",
            "<H1>Vela Bookmarks</H1>",
            "<DL><p>",
        ]
        for item in self.bookmarks.sorted():
            title = (
                str(item.get("title", ""))
                .replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
            )
            lines.append(
                f'    <DT><A HREF="{html.escape(str(item.get("url", "")), quote=True)}" '
                f'ADD_DATE="{int(item.get("added_at", 0))}">{title}</A>'
            )
        lines.append("</DL><p>")
        try:
            path.write_text("\n".join(lines) + "\n", encoding="utf-8")
            self._set_status(f"Bookmarks exported to {path.name}", 5000)
        except Exception:
            self._set_status("Couldn't export bookmarks", 3000)

    def _clear_browsing_data(self) -> None:
        try:
            context = self.web_context
            manager = context.get_website_data_manager()
            try:
                types = WebKit2.WebsiteDataTypes.ALL
            except Exception:
                types = 0
            for args in ((types, 0, None, None, None), (types, 0, None, None), (types, 0)):
                try:
                    manager.clear(*args)
                    break
                except TypeError:
                    continue
                except Exception:
                    break
        except Exception:
            pass
        try:
            self.web_context.get_cookie_manager().delete_all_cookies()
        except Exception:
            pass
        try:
            self.web_context.clear_cache()
        except Exception:
            pass
        self._set_status("Browsing data cleared", 4000)

    # -- clipboard / status ------------------------------------------------

    def _copy_text(self, text: str) -> None:
        if not text:
            return
        try:
            clipboard = Gtk.Clipboard.get(Gdk.SELECTION_CLIPBOARD)
            clipboard.set_text(text, -1)
            clipboard.store()
            self._set_status("Link copied", 2000)
        except Exception:
            pass

    def _set_status(self, text: str, timeout_ms: int = 0) -> None:
        self.status_label.set_text(text or "")
        self._status_token += 1
        token = self._status_token
        if timeout_ms:
            def clear_status() -> bool:
                if token == self._status_token:
                    self.status_label.set_text("")
                return False

            GLib.timeout_add(timeout_ms, clear_status)

    # -- lifecycle ---------------------------------------------------------

    def _on_delete_event(self, *_args: Any) -> bool:
        self._closing = True
        self._save_session()
        return False

    def _on_destroy(self, *_args: Any) -> None:
        self._closing = True
        self.app.download_controller.remove_observer(self._on_download_event)
        if self in self.app.windows:
            self.app.windows.remove(self)
        if not self.app.windows:
            GLib.idle_add(self.app.quit)

    def _save_session(self) -> None:
        if self.private:
            return
        try:
            width, height = self.get_size()
        except Exception:
            width, height = 1280, 860
        try:
            maximized = bool(self.is_maximized())
        except Exception:
            maximized = False
        tabs: list[str] = []
        for view in self._tabs:
            tab = self._tabs.get(view)
            if tab is not None and tab.internal_page == "error":
                continue
            uri = self._display_url(view)
            if uri:
                tabs.append(uri)
        patch: dict[str, Any] = {
            "width": max(720, int(width)),
            "height": max(480, int(height)),
            "maximized": maximized,
        }
        if bool(self.store.get("restore_session")):
            patch["last_tabs"] = tabs[-20:] or [START_PAGE]
        try:
            self.store.update(patch)
        except Exception:
            pass


# ---------------------------------------------------------------------------
# Application
# ---------------------------------------------------------------------------


class VelaBrowser(Gtk.Application):
    def __init__(self, options: LaunchOptions) -> None:
        super().__init__(application_id=None, flags=Gio.ApplicationFlags.FLAGS_NONE)
        self.options = options
        self.store = ConfigStore()
        self.history = HistoryStore()
        self.bookmarks = BookmarkStore()
        self.downloads = DownloadStore()
        self.downloads.mark_interrupted()

        self.css_provider = Gtk.CssProvider()
        self._install_css()
        self.web_settings = create_web_settings()
        self.context = create_web_context()
        self.private_contexts: list[Any] = []
        self.windows: list[VelaWindow] = []
        self.download_controller = DownloadController(self, self.context)
        _connect(self, "activate", self._on_activate)

    def _install_css(self) -> None:
        accent = ACCENTS.get(self.store.accent, ACCENTS["sky"])
        try:
            self.css_provider.load_from_data(build_chrome_css(accent))
        except Exception:
            pass
        try:
            screen = Gdk.Screen.get_default()
            if screen is not None:
                Gtk.StyleContext.add_provider_for_screen(
                    screen, self.css_provider, Gtk.STYLE_PROVIDER_PRIORITY_APPLICATION
                )
        except Exception:
            pass

    def reload_chrome_css(self) -> None:
        self._install_css()

    def refresh_internal_pages(self, exclude: set[str] | None = None) -> None:
        for window in list(self.windows):
            try:
                tab = window.active_tab()
                if exclude and tab is not None and tab.internal_page in exclude:
                    continue
                window.reload_internal_page()
            except Exception:
                pass

    def create_private_context(self) -> Any:
        try:
            context = WebKit2.WebContext.new_ephemeral()
        except Exception:
            context = WebKit2.WebContext()
        self.download_controller.attach(context)
        self.private_contexts.append(context)
        return context

    def _initial_urls(self) -> list[str]:
        urls: list[str] = []
        if self.options.search:
            urls.append(search_url(self.options.search, self.store.search_engine))
        for raw in self.options.urls:
            text = (raw or "").strip()
            if not text:
                continue
            if is_internal_url(text):
                urls.append(text)
            else:
                urls.append(
                    normalize_navigation_input(
                        text, self.store.search_engine, self.store.homepage
                    )
                )
        if not urls and bool(self.store.get("restore_session")):
            restored = [
                url
                for url in self.store.last_tabs()
                if is_restorable_url(url) and not url.startswith("vela://error")
            ]
            urls.extend(restored)
        return urls or [normalize_homepage(self.store.homepage)]

    def _on_activate(self, _app: Gtk.Application) -> None:
        if self.windows:
            window = self.windows[-1]
            window.present()
            return
        if self.options.private:
            self.open_private_window(self._initial_urls())
        else:
            self.open_window(self._initial_urls())

    def open_window(self, urls: list[str] | None = None, private: bool = False) -> VelaWindow:
        window = VelaWindow(self, urls, private=private)
        self.windows.append(window)
        window.present()
        return window

    def open_private_window(self, urls: list[str] | None = None) -> VelaWindow:
        return self.open_window(urls or [normalize_homepage(self.store.homepage)], private=True)


# ---------------------------------------------------------------------------
# Entry point
# ---------------------------------------------------------------------------


def main(argv: list[str] | None = None) -> int:
    args = list(sys.argv[1:] if argv is None else argv)
    options, action = parse_launch_args(args)
    if action == "help":
        print(HELP_TEXT)
        return 0
    if action == "version":
        print(f"{APP_NAME} {VERSION} — {WEBKIT_LABEL}")
        return 0
    if action == "engine":
        print(f"engine=webkit2gtk\nversion={WEBKIT_LABEL}")
        return 0
    if action == "start-page":
        print(
            render_page(
                "start",
                settings=dict(ConfigStore().data),
                download_dir=str(get_download_dir(ConfigStore().data)),
                engine=WEBKIT_LABEL,
                toolkit="GTK 3 + WebKit2GTK",
                data_dir=str(get_data_dir()),
                config_dir=str(get_config_dir()),
            )
        )
        return 0

    try:
        settings = Gtk.Settings.get_default()
        if settings is not None:
            settings.set_property("gtk-application-prefer-dark-theme", True)
    except Exception:
        pass

    application = VelaBrowser(options)
    return application.run([sys.argv[0]])


if __name__ == "__main__":
    raise SystemExit(main())
