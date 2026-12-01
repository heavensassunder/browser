#!/usr/bin/env python3
"""Vela — QtWebEngine fallback engine (PyQt5 / PyQt6).

The GTK3 + WebKit2GTK front-end is the primary UI. This module mirrors its
feature set closely enough to keep Vela usable on distributions where the
WebKit2GTK tyre is unavailable but QtWebEngine is installed.
"""

from __future__ import annotations

import html
import os
import sys
import time
from pathlib import Path
from typing import Any

from vela_core import (
    ACCENTS,
    APP_NAME,
    HELP_TEXT,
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
    safe_filename,
    search_engine_label,
    search_url,
    site_zoom_for,
    unique_download_path,
    with_site_zoom,
    without_site_zoom,
)
from vela_pages import render_page

prepare_runtime_env()

try:  # PyQt6 first — modern distributions ship it by default.
    from PyQt6.QtCore import QStringListModel, Qt, QTimer, QUrl
    from PyQt6.QtGui import QAction, QDesktopServices, QIcon, QKeySequence
    from PyQt6.QtWebEngineCore import QWebEnginePage, QWebEngineProfile, QWebEngineSettings
    from PyQt6.QtWebEngineWidgets import QWebEngineView
    from PyQt6.QtWidgets import (
        QApplication,
        QCompleter,
        QFileDialog,
        QHBoxLayout,
        QLabel,
        QLineEdit,
        QMainWindow,
        QMenu,
        QProgressBar,
        QPushButton,
        QStatusBar,
        QTabWidget,
        QToolButton,
        QVBoxLayout,
        QWidget,
    )

    IS_QT6 = True
    QT_LABEL = "QtWebEngine (Qt 6)"
except ImportError:
    try:
        from PyQt5.QtCore import QStringListModel, Qt, QTimer, QUrl
        from PyQt5.QtGui import QDesktopServices, QIcon, QKeySequence
        from PyQt5.QtWebEngineWidgets import (
            QWebEnginePage,
            QWebEngineProfile,
            QWebEngineSettings,
            QWebEngineView,
        )
        from PyQt5.QtWidgets import (
            QAction,
            QApplication,
            QCompleter,
            QFileDialog,
            QHBoxLayout,
            QLabel,
            QLineEdit,
            QMainWindow,
            QMenu,
            QProgressBar,
            QPushButton,
            QStatusBar,
            QTabWidget,
            QToolButton,
            QVBoxLayout,
            QWidget,
        )

        IS_QT6 = False
        QT_LABEL = "QtWebEngine (Qt 5)"
    except ImportError as exc:  # pragma: no cover
        print(f"{APP_NAME}: PyQt5/PyQt6 with QtWebEngine is unavailable ({exc}).", file=sys.stderr)
        raise SystemExit(1) from exc

APP_DIR = Path(__file__).resolve().parent.parent
ICON_256 = APP_DIR / "assets" / "icons" / "256x256.png"


def _enum(owner: Any, group: str, name: str) -> Any:
    """Fetch an enum member from scoped (Qt6) or flat (Qt5) namespaces."""
    try:
        return getattr(getattr(owner, group), name)
    except AttributeError:
        return getattr(owner, name)


KEY_ESCAPE = _enum(Qt, "Key", "Key_Escape")
TOOL_ICON_ONLY = _enum(Qt, "ToolButtonStyle", "ToolButtonIconOnly")
TOOL_INSTANT = _enum(Qt, "ToolButtonPopupMode", "InstantPopup")
CASE_INSENSITIVE = _enum(Qt, "CaseSensitivity", "CaseInsensitive")
def _completion_mode() -> Any:
    try:
        return QCompleter.CompletionMode.PopupCompletion
    except AttributeError:
        return QCompleter.PopupCompletion


POPUP_COMPLETION = _completion_mode()


def _web_attribute(name: str) -> Any:
    try:
        return getattr(QWebEngineSettings.WebAttribute, name)
    except AttributeError:
        return getattr(QWebEngineSettings, name)


def _cookie_policy() -> Any:
    try:
        return QWebEngineProfile.PersistentCookiesPolicy.ForcePersistentCookies
    except AttributeError:
        return QWebEngineProfile.ForcePersistentCookies


def _window_flag(name: str) -> Any:
    try:
        return getattr(Qt.WindowType, name)
    except AttributeError:
        return getattr(Qt, name)


def _qt_stylesheet(accent: dict[str, str]) -> str:
    return f"""
    QMainWindow, QWidget#velaRoot {{ background-color: #080a10; color: #e6ecf8; }}
    QWidget#velaToolbar {{ background-color: #0e121a; border-bottom: 1px solid #1d2433; }}
    QToolButton {{
        background: transparent; border: 1px solid transparent; border-radius: 7px;
        color: #c3ccdd; padding: 3px 7px; min-height: 26px; min-width: 28px;
        font-size: 15px;
    }}
    QToolButton:hover {{ background-color: #1b2231; color: #ffffff; }}
    QToolButton:disabled {{ color: #495468; }}
    QLineEdit#velaUrl {{
        background-color: #151a26; border: 1px solid #232c3e; border-radius: 9px;
        padding: 6px 10px; color: #e6ecf8; selection-background-color: {accent["from"]};
        font-size: 13px;
    }}
    QLineEdit#velaUrl:focus {{ border: 1px solid {accent["from"]}; }}
    QLabel#velaSecurity {{ color: #8b95ab; padding: 0 6px; }}
    QToolButton#velaStar {{ font-size: 16px; color: #8b95ab; }}
    QToolButton#velaStar:hover, QToolButton#velaStar[starred="true"] {{ color: {accent["from"]}; }}
    QWidget#velaBookmarksBar {{ background-color: #0c1017; border-bottom: 1px solid #1a2130; }}
    QPushButton#velaBookmark {{
        background: transparent; border: none; color: #aab4c7; padding: 3px 8px;
        font-size: 11px; border-radius: 6px;
    }}
    QPushButton#velaBookmark:hover {{ background-color: #1b2231; color: #ffffff; }}
    QTabWidget::pane {{ border: none; border-top: 1px solid #1d2433; background: #080a10; }}
    QTabBar {{ background: #0a0d14; }}
    QTabBar::tab {{
        background: #10141d; color: #98a3b8; padding: 6px 10px; margin-right: 3px;
        border: 1px solid #1c2434; border-bottom: none;
        border-top-left-radius: 8px; border-top-right-radius: 8px;
    }}
    QTabBar::tab:hover {{ background: #161c28; color: #cdd6e6; }}
    QTabBar::tab:selected {{ background: #1a2130; color: #ffffff; border-color: #2c374d; }}
    QTabBar::close-button {{ subcontrol-position: right; }}
    QProgressBar {{
        border: none; background-color: #10141d; max-height: 2px; min-height: 2px;
    }}
    QProgressBar::chunk {{ background-color: {accent["from"]}; }}
    QStatusBar {{
        background-color: #0a0d14; color: #7d889e; border-top: 1px solid #161d2a;
        font-size: 11px;
    }}
    QStatusBar QLabel {{ color: #7d889e; padding: 0 6px; }}
    QMenu {{ background-color: #11151f; border: 1px solid #232c3e; padding: 4px; }}
    QMenu::item {{ padding: 6px 24px 6px 18px; border-radius: 5px; color: #c9d2e3; }}
    QMenu::item:selected {{ background-color: #1e2637; color: #ffffff; }}
    QMenu::separator {{ height: 1px; background: #1d2433; margin: 4px 6px; }}
    QWidget#velaFindBar {{ background-color: #0e121a; border-top: 1px solid #1d2433; }}
    QLineEdit#velaFind {{
        background-color: #151a26; border: 1px solid #232c3e; border-radius: 7px;
        padding: 4px 9px; color: #e6ecf8;
    }}
    QLineEdit#velaFind:focus {{ border: 1px solid {accent["from"]}; }}
    QLabel#velaFindCount {{ color: #7d889e; font-size: 11px; padding: 0 6px; }}
    """


# ---------------------------------------------------------------------------
# Downloads
# ---------------------------------------------------------------------------


class QtDownloads:
    def __init__(self, app: VelaApp, profile: Any) -> None:
        self.app = app
        self.store: DownloadStore = app.downloads
        self.observers: list[Any] = []
        try:
            profile.downloadRequested.connect(self._on_requested)
        except Exception:
            pass

    def add_observer(self, callback: Any) -> None:
        if callback not in self.observers:
            self.observers.append(callback)

    def remove_observer(self, callback: Any) -> None:
        if callback in self.observers:
            self.observers.remove(callback)

    def _notify(self, kind: str, info: dict[str, Any]) -> None:
        for observer in list(self.observers):
            try:
                observer(kind, info)
            except Exception:
                pass

    def _on_requested(self, item: Any) -> None:
        try:
            suggested = item.downloadFileName() or "vela-download"
            try:
                keep_path = bool(item.isSavePageDownload())
            except Exception:
                keep_path = False
            if keep_path:
                # QWebEnginePage.save() already chose the destination.
                path = Path(item.path() or suggested)
            else:
                path = unique_download_path(get_download_dir(self.app.store.data), suggested)
                item.setPath(str(path))
            try:
                uri = item.url().toString()
            except Exception:
                uri = ""
            download_id = self.store.begin(uri, path.name, str(path))
            try:
                item.downloadProgress.connect(
                    lambda received, total, sid=download_id: self._on_progress(
                        sid, received, total
                    )
                )
            except Exception:
                pass
            try:
                item.finished.connect(lambda sid=download_id, p=path: self._on_finished(sid, p))
            except Exception:
                pass
            item.accept()
            self._notify("started", {"filename": path.name, "path": str(path)})
        except Exception:
            pass

    def _on_progress(self, download_id: int, received: int, total: int) -> None:
        self.store.progress(download_id, received, total)
        self._notify("progress", {"received": received, "total": total})

    def _on_finished(self, download_id: int, path: Path) -> None:
        self.store.finish(download_id, "completed")
        self._notify("finished", {"filename": path.name, "path": str(path)})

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
# Pages
# ---------------------------------------------------------------------------


class VelaQtPage(QWebEnginePage):
    def __init__(self, profile: Any, window: VelaQtWindow) -> None:
        super().__init__(profile, window)
        self.window_ref = window
        self.internal_page = ""
        self.error_url = ""
        self.source_text = ""
        self.source_url = ""
        self.ignore_blank_until = 0.0
        try:
            for name in (
                "JavascriptEnabled",
                "LocalStorageEnabled",
                "JavascriptCanOpenWindows",
                "JavascriptCanAccessClipboard",
                "WebGLEnabled",
                "Accelerated2dCanvasEnabled",
                "FullScreenSupportEnabled",
                "LinksIncludedInFocusChain",
            ):
                try:
                    self.settings().setAttribute(_web_attribute(name), True)
                except Exception:
                    continue
            self.settings().setAttribute(_web_attribute("PluginsEnabled"), False)
        except Exception:
            pass

    def acceptNavigationRequest(self, url: Any, nav_type: Any, is_main_frame: bool) -> bool:  # noqa: N802
        target = url.toString()
        if target.startswith("vela://"):
            if self.internal_page:
                QTimer.singleShot(0, lambda: self.window_ref.dispatch_vela(target, self))
            return False
        if is_main_frame and target and not target.startswith(
            ("http", "https", "file", "about", "data", "blob", "javascript", "chrome")
        ):
            QDesktopServices.openUrl(url)
            return False
        if is_main_frame and target.startswith(("http://", "https://", "file://")):
            # about:blank / data: targets come from setHtml() for our own pages,
            # so only real web navigations reset the internal-page marker.
            self.internal_page = ""
            self.error_url = ""
        return super().acceptNavigationRequest(url, nav_type, is_main_frame)

    def createWindow(self, _window_type: Any) -> Any:  # noqa: N802
        view = self.window_ref.open_tab(None, switch_to=True, show_start=False)
        return view.page()


class VelaWebView(QWebEngineView):
    """QWebEngineView with Vela's extended right-click menu."""

    def __init__(self, window: VelaQtWindow) -> None:
        super().__init__(window)
        self.window_ref = window

    def contextMenuEvent(self, event: Any) -> None:  # noqa: N802
        try:
            menu = self.createStandardContextMenu()
        except Exception:
            super().contextMenuEvent(event)
            return
        try:
            self.window_ref.extend_context_menu(self, menu)
        except Exception:
            pass
        try:
            menu.exec(event.globalPos())
        except Exception:
            try:
                menu.exec_(event.globalPos())
            except Exception:
                pass


def _context_request(page: Any) -> Any:
    for attribute in ("lastContextMenuRequest", "contextMenuData"):
        try:
            request = getattr(page, attribute)()
        except Exception:
            continue
        if request is not None:
            return request
    return None


def _print_classes() -> Any:
    try:
        if IS_QT6:
            from PyQt6.QtPrintSupport import QPrintDialog, QPrinter
        else:
            from PyQt5.QtPrintSupport import QPrintDialog, QPrinter
        return QPrintDialog, QPrinter
    except Exception:
        return None


def _save_page_format(page: Any) -> Any:
    owners = []
    try:
        owners.append(page.SavePageFormat)
    except Exception:
        pass
    try:
        if IS_QT6:
            from PyQt6.QtWebEngineCore import QWebEngineDownloadRequest as request_class
        else:
            from PyQt5.QtWebEngineWidgets import QWebEngineDownloadRequest as request_class
        owners.append(request_class.SavePageFormat)
    except Exception:
        pass
    for owner in owners:
        for name in ("MimeHtmlSaveFormat", "MimeHtml"):
            try:
                return getattr(owner, name)
            except Exception:
                continue
    return None


def _dialog_exec(dialog: Any) -> int:
    try:
        return dialog.exec()
    except AttributeError:
        return dialog.exec_()


# ---------------------------------------------------------------------------
# Window
# ---------------------------------------------------------------------------


class VelaQtWindow(QMainWindow):
    def __init__(
        self,
        app: VelaApp,
        urls: list[str] | None,
        private: bool = False,
        profile: Any = None,
    ) -> None:
        super().__init__()
        self.app = app
        self.store: ConfigStore = app.store
        self.history: HistoryStore = app.history
        self.bookmarks: BookmarkStore = app.bookmarks
        self.downloads: DownloadStore = app.downloads
        self.private = private
        self.profile = profile or app.profile
        self._closed_tabs: list[str] = []
        self._status_token = 0
        self._find_visible = False
        self._zoomed = self.store.zoom()
        self._render_stamps: list[float] = []
        self._chrome_visible = True
        self._syncing_url = False

        if private:
            self.downloads_controller = QtDownloads(app, self.profile)
            self.downloads_controller.add_observer(self._on_download_event)
        else:
            self.downloads_controller = app.downloads_controller
            self.downloads_controller.add_observer(self._on_download_event)

        self.setWindowTitle(APP_NAME)
        if ICON_256.is_file():
            try:
                self.setWindowIcon(QIcon(str(ICON_256)))
            except Exception:
                pass
        self.resize(max(720, int(self.store.get("width", 1280))), max(480, int(self.store.get("height", 860))))
        self._build_ui()
        self._build_actions()

        initial = [url for url in (urls or []) if url] or [self._new_tab_url()]
        for position, url in enumerate(initial[:25]):
            self.open_tab(url, switch_to=(position == 0))

        if bool(self.store.get("maximized", False)):
            self.showMaximized()
        else:
            self.show()
        self._update_bookmarks_bar()
        self._sync_from_active()

    # -- UI ----------------------------------------------------------------

    def _build_ui(self) -> None:
        central = QWidget()
        central.setObjectName("velaRoot")
        self.setCentralWidget(central)
        layout = QVBoxLayout(central)
        layout.setContentsMargins(0, 0, 0, 0)
        layout.setSpacing(0)

        # Toolbar
        self.toolbar = QWidget()
        self.toolbar.setObjectName("velaToolbar")
        toolbar = QHBoxLayout(self.toolbar)
        toolbar.setContentsMargins(6, 6, 6, 6)
        toolbar.setSpacing(3)

        def tool(text: str, tip: str, callback: Any) -> QToolButton:
            button = QToolButton()
            button.setText(text)
            button.setToolTip(tip)
            button.setToolButtonStyle(TOOL_ICON_ONLY)
            button.clicked.connect(lambda *_: callback())
            toolbar.addWidget(button)
            return button

        self.back_button = tool("←", "Back (Alt + Left)", self.go_back)
        self.forward_button = tool("→", "Forward (Alt + Right)", self.go_forward)
        self.reload_button = tool("⟳", "Reload (Ctrl + R)", self.reload)
        self.home_button = tool("⌂", "Home (Alt + Home)", self.go_home)

        self.security_label = QLabel("◈")
        self.security_label.setObjectName("velaSecurity")
        toolbar.addWidget(self.security_label)

        self.url_edit = QLineEdit()
        self.url_edit.setObjectName("velaUrl")
        self.url_edit.setPlaceholderText("Search or enter address")
        self.url_edit.returnPressed.connect(self._on_url_entered)
        self.url_edit.textEdited.connect(self._on_url_edited)
        self.url_edit.setPlaceholderText(
            f"Search with {search_engine_label(self.store.search_engine)} or enter address"
        )
        self._completion_model = QStringListModel(self)
        self._completer = QCompleter(self._completion_model, self)
        self._completer.setCaseSensitivity(CASE_INSENSITIVE)
        self._completer.setCompletionMode(POPUP_COMPLETION)
        self.url_edit.setCompleter(self._completer)
        toolbar.addWidget(self.url_edit, 1)

        self.star_button = QToolButton()
        self.star_button.setObjectName("velaStar")
        self.star_button.setText("☆")
        self.star_button.setToolTip("Bookmark this page (Ctrl + D)")
        self.star_button.clicked.connect(lambda *_: self.toggle_bookmark())
        toolbar.addWidget(self.star_button)

        self.menu_button = QToolButton()
        self.menu_button.setText("⋯")
        self.menu_button.setToolButtonStyle(TOOL_ICON_ONLY)
        self.menu_button.setPopupMode(TOOL_INSTANT)
        toolbar.addWidget(self.menu_button)

        self.add_button = tool("＋", "New tab (Ctrl + T)", lambda: self.open_tab(self._new_tab_url()))
        layout.addWidget(self.toolbar)

        # Bookmarks bar
        self.bookmarks_bar = QWidget()
        self.bookmarks_bar.setObjectName("velaBookmarksBar")
        self.bookmarks_layout = QHBoxLayout(self.bookmarks_bar)
        self.bookmarks_layout.setContentsMargins(6, 3, 6, 3)
        self.bookmarks_layout.setSpacing(2)
        layout.addWidget(self.bookmarks_bar)
        self.bookmarks_bar.hide()

        # Tabs
        self.tabs = QTabWidget()
        self.tabs.setTabsClosable(True)
        self.tabs.setMovable(True)
        self.tabs.setDocumentMode(True)
        self.tabs.setElideMode(_enum(Qt, "TextElideMode", "ElideRight"))
        self.tabs.tabCloseRequested.connect(self._close_tab_index)
        self.tabs.currentChanged.connect(lambda _index: self._sync_from_active())
        layout.addWidget(self.tabs, 1)

        # Progress
        self.progress = QProgressBar()
        self.progress.setTextVisible(False)
        self.progress.setRange(0, 100)
        self.progress.hide()
        layout.addWidget(self.progress)

        # Find bar
        self.findbar = QWidget()
        self.findbar.setObjectName("velaFindBar")
        find_layout = QHBoxLayout(self.findbar)
        find_layout.setContentsMargins(8, 5, 8, 5)
        find_layout.setSpacing(5)
        self.find_edit = QLineEdit()
        self.find_edit.setObjectName("velaFind")
        self.find_edit.setPlaceholderText("Find in page")
        self.find_edit.textChanged.connect(lambda _text: self._find_search())
        self.find_edit.returnPressed.connect(self.find_next)
        self.find_count = QLabel("")
        self.find_count.setObjectName("velaFindCount")
        find_layout.addWidget(self.find_edit, 1)
        find_layout.addWidget(self.find_count)

        def find_tool(text: str, tip: str, callback: Any) -> QToolButton:
            button = QToolButton()
            button.setText(text)
            button.setToolTip(tip)
            button.clicked.connect(lambda *_: callback())
            find_layout.addWidget(button)
            return button

        find_tool("↑", "Previous match", self.find_previous)
        find_tool("↓", "Next match", self.find_next)
        find_tool("✕", "Close (Esc)", self.hide_find)
        layout.addWidget(self.findbar)
        self.findbar.hide()

        # Status bar
        self.status = QStatusBar()
        self.status.setSizeGripEnabled(False)
        self.setStatusBar(self.status)
        self.zoom_label = QLabel("100%")
        self.status.addPermanentWidget(self.zoom_label)

    def _build_actions(self) -> None:
        self.menu = QMenu(self)

        def add(
            label: str, callback: Any, shortcut: str | None = None, checkable: bool = False
        ) -> QAction:
            action = QAction(label, self)
            if shortcut:
                action.setShortcut(QKeySequence(shortcut))
            if checkable:
                action.setCheckable(True)
            action.triggered.connect(callback)
            self.addAction(action)
            self.menu.addAction(action)
            return action

        add("New tab", lambda: self.open_tab(self._new_tab_url()), "Ctrl+T")
        add("New window", lambda: self.app.open_window([self._new_tab_url()]), "Ctrl+N")
        add("Private window", lambda: self.app.open_private_window(), "Ctrl+Shift+N")
        self.menu.addSeparator()
        add("Bookmarks", lambda: self.show_internal("bookmarks"), "Ctrl+Shift+O")
        add("History", lambda: self.show_internal("history"), "Ctrl+H")
        add("Downloads", lambda: self.show_internal("downloads"), "Ctrl+J")
        self.menu.addSeparator()
        add("Close tab", self.close_current_tab, "Ctrl+W")
        add("Reopen closed tab", self.reopen_closed_tab, "Ctrl+Shift+T")
        add("Next tab", lambda: self.cycle_tab(1), "Ctrl+Tab")
        add("Previous tab", lambda: self.cycle_tab(-1), "Ctrl+Shift+Tab")
        add("Focus address bar", self.focus_url, "Ctrl+L")
        add("Find in page", self.show_find, "Ctrl+F")
        add("Bookmark this page", self.toggle_bookmark, "Ctrl+D")
        add("Reload", self.reload, "Ctrl+R")
        add("Hard reload", self.hard_reload, "Ctrl+Shift+R")
        add("Back", self.go_back, "Alt+Left")
        add("Forward", self.go_forward, "Alt+Right")
        add("Home", self.go_home, "Alt+Home")
        add("Zoom in", self.zoom_in, "Ctrl+=")
        add("Zoom out", self.zoom_out, "Ctrl+-")
        add("Actual size", self.reset_zoom, "Ctrl+0")
        add("Save page…", self.save_page, "Ctrl+S")
        add("Print…", self.print_page, "Ctrl+P")
        add("View page source", self.view_source, "Ctrl+U")
        self.menu.addSeparator()
        self.bookmarks_check = add(
            "Bookmarks bar", self._set_bookmarks_bar, "Ctrl+Shift+B", checkable=True
        )
        self.on_top_check = add("Always on top", self._set_always_on_top, checkable=True)
        add("Immersive mode", self.toggle_immersive, "Ctrl+Shift+I")
        add("Fullscreen", self.toggle_fullscreen, "F11")
        self.menu.addSeparator()
        add("Settings", lambda: self.show_internal("settings"), "Ctrl+,")
        add("Keyboard shortcuts", lambda: self.show_internal("shortcuts"))
        add("About Vela", lambda: self.show_internal("about"))
        self.menu.addSeparator()
        add("Quit Vela", self.app.quit, "Ctrl+Q")

        self.bookmarks_check.setChecked(bool(self.store.get("show_bookmarks_bar")))
        self.on_top_check.setChecked(bool(self.store.get("always_on_top")))
        self.menu_button.setMenu(self.menu)

    # -- tabs --------------------------------------------------------------

    def open_tab(
        self, url: str | None = None, switch_to: bool = True, show_start: bool = True
    ) -> QWebEngineView:
        view = VelaWebView(self)
        page = VelaQtPage(self.profile, self)
        view.setPage(page)
        try:
            view.setZoomFactor(self._zoomed)
        except Exception:
            pass
        index = self.tabs.addTab(view, "New Tab")
        try:
            view.iconChanged.connect(lambda _icon=None, v=view: self._on_icon(v))
        except Exception:
            pass
        view.titleChanged.connect(lambda title, v=view: self._on_title(v, title))
        view.urlChanged.connect(lambda _url, v=view: self._on_url_changed(v))
        view.loadStarted.connect(lambda v=view: self._on_load_started(v))
        view.loadProgress.connect(lambda value, v=view: self._on_load_progress(v, value))
        view.loadFinished.connect(lambda ok, v=view: self._on_load_finished(v, ok))
        try:
            page.linkHovered.connect(self._on_link_hovered)
        except Exception:
            pass
        if switch_to:
            self.tabs.setCurrentIndex(index)
        if url:
            self._navigate_view(view, url)
        elif show_start:
            self._show_internal_view(view, "start")
        if switch_to:
            view.setFocus()
            self._sync_from_active()
        return view

    def active_view(self) -> QWebEngineView | None:
        widget = self.tabs.currentWidget()
        return widget if isinstance(widget, QWebEngineView) else None

    def active_page(self) -> VelaQtPage | None:
        view = self.active_view()
        return view.page() if view is not None else None

    def close_current_tab(self) -> None:
        self._close_tab_index(self.tabs.currentIndex())

    def _close_tab_index(self, index: int) -> None:
        if index < 0:
            return
        view = self.tabs.widget(index)
        if isinstance(view, QWebEngineView):
            try:
                uri = view.url().toString()
            except Exception:
                uri = ""
            page = view.page()
            if page is not None and page.internal_page:
                uri = internal_url(page.internal_page)
            if uri:
                self._closed_tabs.append(uri)
                del self._closed_tabs[:-20]
        self.tabs.removeTab(index)
        if isinstance(view, QWebEngineView):
            view.deleteLater()
        if self.tabs.count() == 0:
            self.close()

    def reopen_closed_tab(self) -> None:
        if not self._closed_tabs:
            self._set_status("No recently closed tabs", 2000)
            return
        self.open_tab(self._closed_tabs.pop())

    def cycle_tab(self, delta: int) -> None:
        count = self.tabs.count()
        if count > 1:
            self.tabs.setCurrentIndex((self.tabs.currentIndex() + delta) % count)

    def _new_tab_url(self) -> str:
        return normalize_homepage(self.store.homepage)

    # -- navigation --------------------------------------------------------

    def _navigate_view(self, view: QWebEngineView, url: str) -> None:
        text = (url or "").strip()
        page = view.page()
        if not text or page is None:
            return
        if is_internal_url(text):
            name, _params = parse_vela_url(text)
            if name in ("start", "bookmarks", "history", "downloads", "settings", "shortcuts", "about"):
                self._show_internal_view(view, name)
            elif name == "blank":
                page.internal_page = ""
                page.setHtml("<!DOCTYPE html><title>New Tab</title>")
            else:
                self.dispatch_vela(text, page)
            return
        page.internal_page = ""
        page.error_url = ""
        page.ignore_blank_until = time.time() + 1.5
        if is_web_url(text) or text.startswith(("file://", "about:")):
            view.load(QUrl(text))
        else:
            view.load(
                QUrl(
                    normalize_navigation_input(
                        text, self.store.search_engine, self.store.homepage
                    )
                )
            )

    def _render(
        self, page_name: str, error: dict[str, str] | None = None, **extra: Any
    ) -> str:
        return render_page(
            page_name,
            settings=dict(self.store.data),
            bookmarks=self.bookmarks.sorted(),
            history=self.history.sorted(),
            downloads=self.downloads.recent(120),
            private=self.private,
            download_dir=str(get_download_dir(self.store.data)),
            engine=QT_LABEL,
            toolkit="Qt 5/6 + QtWebEngine",
            data_dir=str(get_data_dir()),
            config_dir=str(get_config_dir()),
            error=error,
            **extra,
        )

    def _show_internal_view(self, view: QWebEngineView, page_name: str) -> None:
        now = time.time()
        self._render_stamps = [stamp for stamp in self._render_stamps if now - stamp < 2.0]
        self._render_stamps.append(now)
        if len(self._render_stamps) > 12:
            self._debug(f"internal render storm on {page_name}; skipping render")
            self._set_status("Vela stopped a reload loop — press Ctrl+R to retry", 5000)
            return
        self._debug(f"render internal page {page_name}")
        page = view.page()
        if page is None:
            return
        extra: dict[str, Any] = {}
        if page_name == "source":
            extra = {"source": page.source_text, "source_url": page.source_url}
        page.setHtml(self._render(page_name, **extra))
        page.internal_page = page_name
        page.error_url = ""
        try:
            view.setZoomFactor(self._zoomed)
        except Exception:
            pass
        if view is self.active_view():
            self.url_edit.setText(internal_url(page_name))
            self._update_security_label(internal_url(page_name))

    def _show_error_view(self, view: QWebEngineView, url: str, message: str) -> None:
        page = view.page()
        if page is None:
            return
        payload = {
            "title": "This page didn't load",
            "message": friendly_error(message, url),
            "url": url,
            "code": "",
        }
        page.internal_page = "error"
        page.error_url = url
        page.setHtml(self._render("error", payload))
        if view is self.active_view():
            self.url_edit.setText(url)
            self._update_security_label(url)

    def show_internal(self, page_name: str) -> None:
        view = self.active_view()
        if view is None:
            view = self.open_tab(self._new_tab_url())
        self._show_internal_view(view, page_name)
        self._sync_from_active()

    def go_back(self) -> None:
        view = self.active_view()
        if view is not None:
            view.history().back()

    def go_forward(self) -> None:
        view = self.active_view()
        if view is not None:
            view.history().forward()

    def go_home(self) -> None:
        view = self.active_view()
        if view is not None:
            self._navigate_view(view, self._new_tab_url())

    def reload(self) -> None:
        view = self.active_view()
        if view is None:
            return
        page = view.page()
        if page is not None and page.internal_page and not view.isLoading():
            if page.internal_page == "source" and page.source_text:
                self._show_source_view(view, page.source_url, page.source_text)
                return
            if page.internal_page == "error":
                if page.error_url:
                    self._navigate_view(view, page.error_url)
                return
            if page.internal_page != "blank":
                self._show_internal_view(view, page.internal_page)
                return
        view.reload()

    def hard_reload(self) -> None:
        view = self.active_view()
        if view is not None:
            try:
                view.page().triggerAction(_enum(QWebEnginePage, "WebAction", "ReloadAndBypassCache"))
            except Exception:
                view.reload()

    # -- page tools --------------------------------------------------------

    def print_page(self) -> None:
        view = self.active_view()
        if view is None:
            return
        classes = _print_classes()
        if classes is None:
            self._set_status("Printing isn't available on this system", 3500)
            return
        dialog_class, printer_class = classes
        try:
            printer = (
                printer_class(printer_class.PrinterMode.HighResolution)
                if IS_QT6
                else printer_class(printer_class.HighResolution)
            )
        except Exception:
            printer = printer_class()
        dialog = dialog_class(printer, self)
        if _dialog_exec(dialog) != 1:
            return
        page = view.page()
        if page is None:
            return

        self._print_printer = printer

        def finished(ok: bool) -> None:
            self._print_printer = None
            self._set_status("Sent to printer" if ok else "Printing failed", 4000)

        try:
            page.print(printer, finished)
        except Exception:
            try:
                page.print(printer)
            except Exception:
                try:
                    view.print_(printer)
                except Exception:
                    self._print_printer = None
                    self._set_status("Printing isn't available on this system", 3500)

    def save_page(self) -> None:
        view = self.active_view()
        page = view.page() if view is not None else None
        if view is None or page is None:
            return
        try:
            uri = view.url().toString()
        except Exception:
            uri = ""
        if not (is_web_url(uri) or uri.startswith("file://")):
            self._set_status("Only web pages and local files can be saved", 3000)
            return
        title = view.title() or host_of(uri) or "page"
        suggested = str(
            Path(get_download_dir(self.store.data)) / f"{safe_filename(title, 'page')}.mhtml"
        )
        try:
            path, _selected = QFileDialog.getSaveFileName(
                self,
                "Save page",
                suggested,
                "Web page, single file (*.mhtml);;HTML (*.html);;All files (*)",
            )
        except Exception:
            path = ""
        if not path:
            return
        if not Path(path).suffix:
            path += ".mhtml"
        fmt = _save_page_format(page)
        try:
            if fmt is not None:
                page.save(path, fmt)
            else:
                page.save(path)
            self._set_status(f"Saving {Path(path).name}…", 3000)
        except TypeError:
            try:
                page.save(path)
                self._set_status(f"Saving {Path(path).name}…", 3000)
            except Exception:
                self._set_status("Couldn't save that page", 3500)
        except AttributeError:
            try:
                page.download(QUrl(uri))
                self._set_status("Saving page through the download manager…", 3000)
            except Exception:
                self._set_status("Saving pages isn't available", 3500)
        except Exception:
            self._set_status("Couldn't save that page", 3500)

    def view_source(self) -> None:
        view = self.active_view()
        page = view.page() if view is not None else None
        if view is None or page is None:
            return
        try:
            uri = view.url().toString()
        except Exception:
            uri = ""
        if not (is_web_url(uri) or uri.startswith("file://")):
            self._set_status("Source is only available for web pages", 3000)
            return

        def done(source: str) -> None:
            self._show_source_view(view, uri, source or "", new_tab=True)

        try:
            page.toHtml(done)
        except Exception:
            self._set_status("Couldn't read the page source", 3500)

    def _show_source_view(
        self,
        view: QWebEngineView,
        uri: str,
        source: str,
        new_tab: bool = False,
    ) -> None:
        if new_tab:
            try:
                view = self.open_tab(None, switch_to=True, show_start=False)
            except Exception:
                pass
        try:
            page = view.page()
        except RuntimeError:
            return
        if page is None:
            return
        text = source or ""
        if len(text) > 4_000_000:
            text = text[:4_000_000] + "\n<!-- source truncated by Vela -->"
        page.source_text = text
        page.source_url = uri
        page.internal_page = "source"
        page.error_url = ""
        try:
            view.setZoomFactor(self._zoomed)
        except Exception:
            pass
        page.setHtml(self._render("source", source=text, source_url=uri))
        if view is self.active_view():
            self._sync_from_active()
            self._set_status("Showing page source", 2000)

    # -- context menu ------------------------------------------------------

    def extend_context_menu(self, view: QWebEngineView, menu: QMenu) -> None:
        page = view.page()
        request = _context_request(page) if page is not None else None

        def url_of(getter: str) -> str:
            try:
                value = getattr(request, getter)() if request is not None else None
                return value.toString() if value is not None and value.isValid() else ""
            except Exception:
                return ""

        link = url_of("linkUrl")
        media = url_of("mediaUrl")
        try:
            selection = (request.selectedText() or "").strip() if request is not None else ""
        except Exception:
            selection = ""

        def add(label: str, callback: Any) -> None:
            try:
                action = menu.addAction(label)
                action.triggered.connect(lambda _checked=False: callback())
            except Exception:
                pass

        menu.addSeparator()
        if link:
            add("Open Link in New Tab", lambda: self.open_tab(link))
            add("Open Link in New Window", lambda: self.app.open_window([link]))
            add("Open Link in Private Window", lambda: self.app.open_private_window([link]))
            add("Copy Link Address", lambda: QApplication.clipboard().setText(link))
        if media:
            add("Open Image in New Tab", lambda: self.open_tab(media))
            add("Save Image", lambda: page.download(QUrl(media)) if page else None)
        if selection:
            snippet = " ".join(selection.split())[:40]
            add(
                f'Search for "{snippet}"',
                lambda: self.open_tab(search_url(selection[:500], self.store.search_engine)),
            )
        menu.addSeparator()
        add("View Page Source", self.view_source)
        add("Save Page…", self.save_page)
        add("Print…", self.print_page)

    # -- signals -----------------------------------------------------------

    def _on_title(self, view: QWebEngineView, title: str) -> None:
        index = self.tabs.indexOf(view)
        if index >= 0:
            label = title or "New Tab"
            self.tabs.setTabText(index, label[:24])
            self.tabs.setTabToolTip(index, title)
        if view is self.active_view():
            self._update_window_title(title)

    def _on_icon(self, view: QWebEngineView) -> None:
        index = self.tabs.indexOf(view)
        if index < 0:
            return
        try:
            icon = view.icon()
            if not icon.isNull():
                self.tabs.setTabIcon(index, icon)
        except Exception:
            pass

    def _on_url_changed(self, view: QWebEngineView) -> None:
        try:
            current = view.url().toString()
            loading = view.isLoading()
        except Exception:
            current, loading = "", False
        page = view.page()
        if page is not None and not page.internal_page and current == "about:blank" and not loading:
            QTimer.singleShot(0, lambda v=view: self._recover_blank(v))
        if view is self.active_view():
            self._sync_from_active()

    def _recover_blank(self, view: QWebEngineView) -> None:
        try:
            page = view.page()
        except RuntimeError:
            return
        if page is None or page.internal_page:
            return
        if time.time() < page.ignore_blank_until:
            return
        try:
            current = view.url().toString()
        except Exception:
            return
        if current == "about:blank" and not view.isLoading():
            self._show_internal_view(view, "start")

    @staticmethod
    def _debug(message: str) -> None:
        if os.environ.get("VELA_DEBUG"):
            print(f"vela: {message}", file=sys.stderr)

    def _on_load_started(self, view: QWebEngineView) -> None:
        try:
            self._debug(f"load started uri={view.url().toString()!r}")
        except Exception:
            pass
        if view is not self.active_view():
            return
        self.progress.show()
        self.progress.setValue(0)
        self._update_reload_button()

    def _on_load_progress(self, view: QWebEngineView, value: int) -> None:
        if view is not self.active_view():
            return
        self.progress.show()
        self.progress.setValue(int(value))

    def _on_load_finished(self, view: QWebEngineView, ok: bool) -> None:
        page = view.page()
        if page is None:
            return
        if not ok:
            try:
                failed = view.url().toString()
            except Exception:
                failed = ""
            if not page.internal_page and is_web_url(failed):
                self._show_error_view(view, failed, "The page could not be loaded.")
        else:
            try:
                uri = view.url().toString()
            except Exception:
                uri = ""
            if is_web_url(uri):
                self._apply_site_zoom(view, uri)
            if (
                is_web_url(uri)
                and not page.internal_page
                and not self.private
                and bool(self.store.get("remember_history"))
            ):
                self.history.record(uri, view.title() or host_of(uri))
        if view is self.active_view():
            self.progress.hide()
            self._update_reload_button()
            self._sync_from_active()
            self._set_status(self.downloads_controller.status_text())

    def _on_link_hovered(self, uri: str) -> None:
        if uri:
            self._set_status(uri)
        elif not self.downloads_controller.status_text():
            self._set_status("")

    def _sync_from_active(self) -> None:
        view = self.active_view()
        if view is None:
            return
        page = view.page()
        if page is not None and page.internal_page:
            shown = page.error_url if page.internal_page == "error" else internal_url(page.internal_page)
        else:
            shown = view.url().toString()
        self._syncing_url = True
        if not self.url_edit.hasFocus():
            self.url_edit.setText(shown)
        self._syncing_url = False
        self._update_security_label(shown)
        self._sync_star(shown)
        self.back_button.setEnabled(view.history().canGoBack())
        self.forward_button.setEnabled(view.history().canGoForward())
        self._sync_zoom_label()
        self._update_window_title(view.title())
        self._update_reload_button()

    def _update_window_title(self, title: str) -> None:
        if title:
            self.setWindowTitle(
                f"{'Private · ' if self.private else ''}{title} — {APP_NAME}"
            )
        else:
            self.setWindowTitle(f"{APP_NAME} — Private" if self.private else APP_NAME)

    def _update_security_label(self, url: str) -> None:
        lowered = (url or "").lower()
        if lowered.startswith("https://"):
            text, tip = "🔒", "Connection is secure"
        elif lowered.startswith("http://"):
            text, tip = "⚠", "Not secure"
        elif lowered.startswith("vela://"):
            text, tip = "◈", "Vela page"
        elif lowered.startswith("file://"):
            text, tip = "▤", "Local file"
        else:
            text, tip = "◈", "Vela"
        self.security_label.setText(text)
        self.security_label.setToolTip(tip)

    def _sync_star(self, url: str) -> None:
        starred = is_web_url(url) and self.bookmarks.contains(url)
        self.star_button.setText("★" if starred else "☆")
        self.star_button.setEnabled(is_web_url(url))
        try:
            self.star_button.setProperty("starred", "true" if starred else "false")
            self.star_button.style().unpolish(self.star_button)
            self.star_button.style().polish(self.star_button)
        except Exception:
            pass
        self.star_button.setToolTip(
            "Remove bookmark (Ctrl + D)" if starred else "Bookmark this page (Ctrl + D)"
        )

    def _update_reload_button(self) -> None:
        view = self.active_view()
        loading = False
        if view is not None:
            try:
                loading = view.isLoading()
            except Exception:
                loading = False
        self.reload_button.setText("✕" if loading else "⟳")
        self.reload_button.setToolTip("Stop loading" if loading else "Reload (Ctrl + R)")

    # -- URL bar -----------------------------------------------------------

    def focus_url(self) -> None:
        self.url_edit.setFocus()
        self.url_edit.selectAll()

    def _on_url_edited(self, text: str) -> None:
        if self._syncing_url:
            return
        urls = [
            str(item.get("url", ""))
            for item in (
                self.bookmarks.suggestions(text, 4) + self.history.suggestions(text, 8)
            )
            if is_web_url(str(item.get("url", "")))
        ]
        self._completion_model.setStringList(urls)

    def _on_url_entered(self) -> None:
        text = self.url_edit.text().strip()
        view = self.active_view()
        if not text or view is None:
            return
        self._navigate_view(
            view,
            normalize_navigation_input(text, self.store.search_engine, self.store.homepage),
        )
        view.setFocus()

    # -- bookmarks / chrome ------------------------------------------------

    def toggle_bookmark(self) -> None:
        view = self.active_view()
        if view is None:
            return
        uri = view.url().toString()
        if not is_web_url(uri):
            self._set_status("This page can't be bookmarked", 2500)
            return
        added = self.bookmarks.toggle(uri, view.title() or host_of(uri))
        self._sync_star(uri)
        self._update_bookmarks_bar()
        self._set_status("Bookmark added" if added else "Bookmark removed", 2500)
        self._refresh_internal({"bookmarks"})

    def _update_bookmarks_bar(self) -> None:
        while self.bookmarks_layout.count():
            item = self.bookmarks_layout.takeAt(0)
            widget = item.widget()
            if widget is not None:
                widget.deleteLater()
        if not bool(self.store.get("show_bookmarks_bar")):
            self.bookmarks_bar.hide()
            return
        for bookmark in self.bookmarks.sorted()[:14]:
            title = str(bookmark.get("title") or bookmark.get("url", ""))
            button = QPushButton(title[:26])
            button.setObjectName("velaBookmark")
            button.setToolTip(str(bookmark.get("url", "")))
            button.setFlat(True)
            button.clicked.connect(
                lambda _checked=False, url=str(bookmark.get("url", "")): self.open_tab(url)
            )
            self.bookmarks_layout.addWidget(button)
        self.bookmarks_layout.addStretch(1)
        manage = QPushButton("Edit")
        manage.setObjectName("velaBookmark")
        manage.setFlat(True)
        manage.clicked.connect(lambda: self.show_internal("bookmarks"))
        self.bookmarks_layout.addWidget(manage)
        if self._chrome_visible:
            self.bookmarks_bar.show()

    def _set_bookmarks_bar(self, checked: bool) -> None:
        self.store.set("show_bookmarks_bar", bool(checked))
        self._update_bookmarks_bar()

    def _set_always_on_top(self, checked: bool) -> None:
        self.store.set("always_on_top", bool(checked))
        try:
            self.setWindowFlag(_window_flag("WindowStaysOnTopHint"), bool(checked))
            self.show()
        except Exception:
            pass

    def _sync_menu_checks(self) -> None:
        try:
            self.bookmarks_check.setChecked(bool(self.store.get("show_bookmarks_bar")))
            self.on_top_check.setChecked(bool(self.store.get("always_on_top")))
        except Exception:
            pass

    # -- zoom / view -------------------------------------------------------

    def zoom_in(self) -> None:
        self._set_zoom(self._effective_zoom() + 0.1)

    def zoom_out(self) -> None:
        self._set_zoom(self._effective_zoom() - 0.1)

    def reset_zoom(self) -> None:
        view = self.active_view()
        uri = self._current_uri()
        if view is not None and is_web_url(uri):
            self.store.set("site_zoom", without_site_zoom(dict(self.store.data), uri))
            try:
                view.setZoomFactor(1.0)
            except Exception:
                pass
            self._sync_zoom_label()
            self._set_status("Zoom reset for this site", 1500)
            return
        self._set_zoom(1.0)

    def _current_uri(self) -> str:
        view = self.active_view()
        if view is None:
            return ""
        try:
            return view.url().toString()
        except Exception:
            return ""

    def _effective_zoom(self) -> float:
        view = self.active_view()
        if view is not None:
            try:
                return float(view.zoomFactor())
            except Exception:
                pass
        return site_zoom_for(self.store.data, self._current_uri())

    def _sync_zoom_label(self) -> None:
        self.zoom_label.setText(f"{round(self._effective_zoom() * 100)}%")

    def _apply_site_zoom(self, view: QWebEngineView, uri: str) -> None:
        try:
            view.setZoomFactor(site_zoom_for(self.store.data, uri))
        except Exception:
            pass

    def _set_zoom(self, value: float) -> None:
        target = clamp_zoom(value)
        view = self.active_view()
        uri = self._current_uri()
        if view is not None and is_web_url(uri):
            self.store.set("site_zoom", with_site_zoom(dict(self.store.data), uri, target))
            try:
                view.setZoomFactor(target)
            except Exception:
                pass
        else:
            self._zoomed = target
            self.store.set("zoom_level", target)
            mapping = self.store.get("site_zoom") or {}
            for index in range(self.tabs.count()):
                widget = self.tabs.widget(index)
                if not isinstance(widget, QWebEngineView):
                    continue
                try:
                    open_uri = widget.url().toString()
                except Exception:
                    open_uri = ""
                if not is_web_url(open_uri) or host_of(open_uri) not in mapping:
                    try:
                        widget.setZoomFactor(target)
                    except Exception:
                        pass
        self._sync_zoom_label()
        self._set_status(f"Zoom {round(target * 100)}%", 1500)

    def toggle_fullscreen(self) -> None:
        if self.isFullScreen():
            self.showNormal()
        else:
            self.showFullScreen()

    def toggle_immersive(self) -> None:
        self._chrome_visible = not self._chrome_visible
        self.toolbar.setVisible(self._chrome_visible)
        self.status.setVisible(self._chrome_visible)
        try:
            self.tabs.tabBar().setVisible(self._chrome_visible)
        except Exception:
            pass
        if self._chrome_visible:
            self._update_bookmarks_bar()
        else:
            self.bookmarks_bar.hide()

    # -- find --------------------------------------------------------------

    def show_find(self) -> None:
        self.findbar.show()
        self._find_visible = True
        self.find_edit.setFocus()
        self.find_edit.selectAll()
        self._find_search()

    def hide_find(self) -> None:
        self.findbar.hide()
        self._find_visible = False
        self.find_count.setText("")
        view = self.active_view()
        if view is not None:
            view.setFocus()

    def _find_search(self) -> None:
        view = self.active_view()
        if view is None:
            return
        text = self.find_edit.text()
        page = view.page()
        if page is None:
            return
        if not text:
            self.find_count.setText("")
            return
        try:
            page.findText(text)
        except TypeError:
            try:
                page.findText(text, 0)
            except Exception:
                pass
        except Exception:
            pass

    def find_next(self) -> None:
        view = self.active_view()
        if view is not None and view.page() is not None:
            try:
                view.page().findText(self.find_edit.text())
            except Exception:
                pass

    def find_previous(self) -> None:
        self.find_next()

    # -- vela:// bridge ----------------------------------------------------

    def dispatch_vela(self, uri: str, page: VelaQtPage) -> None:
        view = page.view()
        if view is None:
            return
        try:
            name, params = parse_vela_url(uri)
            if name in ("start", "bookmarks", "history", "downloads", "settings", "shortcuts", "about"):
                self._show_internal_view(view, name)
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
                view.history().back()
                return
            if name == "retry":
                target = params.get("url", "").strip() or page.error_url
                if target:
                    self._navigate_view(view, target)
                return
            if name == "bookmark":
                target = params.get("url", "").strip()
                if is_web_url(target):
                    self.bookmarks.toggle(target, params.get("title", "") or host_of(target))
                    self._update_bookmarks_bar()
                    self._sync_from_active()
                return
            if name == "remove-bookmark":
                self.bookmarks.remove(params.get("url", "").strip())
                self._update_bookmarks_bar()
                self._sync_from_active()
                self._refresh_internal({"bookmarks"})
                return
            if name == "delete-history":
                self.history.remove_url(params.get("url", "").strip())
                self._refresh_internal({"history"})
                return
            if name == "clear-history":
                self.history.clear()
                self._set_status("History cleared", 2500)
                self._refresh_internal({"history"})
                return
            if name == "copy-source":
                if page.source_text:
                    QApplication.clipboard().setText(page.source_text)
                    self._set_status("Page source copied", 2000)
                return
            if name == "clear-downloads":
                self.downloads.clear()
                self._refresh_internal({"downloads"})
                return
            if name == "remove-download":
                try:
                    self.downloads.remove_id(int(params.get("id", "0")))
                except ValueError:
                    pass
                self._refresh_internal({"downloads"})
                return
            if name in ("open-download", "show-download"):
                path = self._safe_download_path(params.get("path", ""))
                if path is not None:
                    target = path if name == "open-download" else path.parent
                    QDesktopServices.openUrl(QUrl.fromLocalFile(str(target)))
                return
            if name == "open-downloads-folder":
                folder = get_download_dir(self.store.data)
                try:
                    folder.mkdir(parents=True, exist_ok=True)
                except Exception:
                    pass
                QDesktopServices.openUrl(QUrl.fromLocalFile(str(folder)))
                return
            if name == "choose-download-dir":
                self._choose_download_dir()
                return
            if name == "export-bookmarks":
                self._export_bookmarks()
                return
            if name in ("set-setting", "toggle-setting"):
                key = params.get("key", "")
                if name == "set-setting":
                    changed = self.store.set_validated(key, params.get("value", ""))
                else:
                    changed = (
                        self.store.toggle(key)
                        if key in ("show_bookmarks_bar", "restore_session", "remember_history", "always_on_top")
                        else False
                    )
                if changed:
                    self._after_setting_change(key)
                return
            if name == "reset-site-zoom":
                self.store.set("site_zoom", {})
                self._zoomed = self.store.zoom()
                for index in range(self.tabs.count()):
                    widget = self.tabs.widget(index)
                    if isinstance(widget, QWebEngineView):
                        try:
                            widget.setZoomFactor(self._zoomed)
                        except Exception:
                            pass
                self._sync_zoom_label()
                self._set_status("Zoom reset for all sites", 2500)
                self._refresh_internal({"settings"})
                return
            if name == "reset-settings":
                self.store.reset()
                self._zoomed = 1.0
                for index in range(self.tabs.count()):
                    widget = self.tabs.widget(index)
                    if isinstance(widget, QWebEngineView):
                        try:
                            widget.setZoomFactor(1.0)
                        except Exception:
                            pass
                self._sync_zoom_label()
                self.app.apply_stylesheet()
                self._update_bookmarks_bar()
                self._sync_menu_checks()
                self._show_internal_view(view, "settings")
                return
            if name == "clear-data":
                self._clear_browsing_data()
                self._show_internal_view(view, "settings")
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
            self.app.apply_stylesheet()
            self.app.refresh_internal_pages()
        elif key == "show_bookmarks_bar":
            self._update_bookmarks_bar()
            self._sync_menu_checks()
        elif key == "always_on_top":
            self._sync_menu_checks()
        elif key == "search_engine":
            pass

    def _refresh_internal(self, allowed: set[str]) -> None:
        view = self.active_view()
        if view is None:
            return
        page = view.page()
        if page is None or page.internal_page not in allowed:
            return
        self._show_internal_view(view, page.internal_page)

    def reload_internal_page(self) -> None:
        view = self.active_view()
        if view is None:
            return
        page = view.page()
        if page is None or not page.internal_page or page.internal_page == "error":
            return
        self._show_internal_view(view, page.internal_page)

    # -- files -------------------------------------------------------------

    def _on_download_event(self, kind: str, info: dict[str, Any]) -> None:
        if kind == "progress":
            status = self.downloads_controller.status_text()
            if status:
                self._set_status(status)
            return
        if kind == "finished":
            self._set_status(f"Downloaded {info.get('filename', 'file')}", 4000)
        elif kind == "failed":
            self._set_status("Download failed", 4000)
        elif kind == "started":
            self._set_status(f"Downloading {info.get('filename', 'file')}…")
        view = self.active_view()
        page = view.page() if view is not None else None
        if page is not None and page.internal_page == "downloads":
            QTimer.singleShot(350, self._reload_downloads_page)

    def _reload_downloads_page(self) -> None:
        view = self.active_view()
        if view is None:
            return
        page = view.page()
        if page is not None and page.internal_page == "downloads":
            self._show_internal_view(view, "downloads")

    def _safe_download_path(self, raw: str) -> Path | None:
        if not raw:
            return None
        try:
            path = Path(raw).expanduser().resolve()
            base = get_download_dir(self.store.data).expanduser().resolve()
        except Exception:
            return None
        try:
            path.relative_to(base)
        except ValueError:
            return None
        return path if path.exists() else None

    def _choose_download_dir(self) -> None:
        folder = QFileDialog.getExistingDirectory(
            self, "Choose download folder", str(get_download_dir(self.store.data))
        )
        if folder:
            self.store.set_validated("download_dir", folder)
            self._set_status("Download folder updated", 2500)
            view = self.active_view()
            if view is not None:
                self._show_internal_view(view, "settings")

    def _export_bookmarks(self) -> None:
        if not self.bookmarks:
            self._set_status("There are no bookmarks to export", 2500)
            return
        path = unique_download_path(get_download_dir(self.store.data), "vela-bookmarks.html")
        lines = [
            "<!DOCTYPE NETSCAPE-Bookmark-file-1>",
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
            self.profile.clearHttpCache()
        except Exception:
            pass
        try:
            self.profile.cookieStore().deleteAllCookies()
        except Exception:
            pass
        self._set_status("Browsing data cleared", 4000)

    def _set_status(self, text: str, timeout_ms: int = 0) -> None:
        self.status.showMessage(text or "", timeout_ms)
        self._status_token += 1

    # -- lifecycle ---------------------------------------------------------

    def keyPressEvent(self, event: Any) -> None:  # noqa: N802
        if event.key() == KEY_ESCAPE:
            if self._find_visible:
                self.hide_find()
                return
            if not self._chrome_visible:
                self.toggle_immersive()
                return
        super().keyPressEvent(event)

    def closeEvent(self, event: Any) -> None:  # noqa: N802
        self._save_session()
        try:
            self.downloads_controller.remove_observer(self._on_download_event)
        except Exception:
            pass
        if self in self.app.windows:
            self.app.windows.remove(self)
        super().closeEvent(event)

    def _save_session(self) -> None:
        if self.private:
            return
        size = self.size()
        patch: dict[str, Any] = {
            "width": max(720, int(size.width())),
            "height": max(480, int(size.height())),
            "maximized": bool(self.isMaximized()),
        }
        if bool(self.store.get("restore_session")):
            tabs: list[str] = []
            for index in range(self.tabs.count()):
                view = self.tabs.widget(index)
                if not isinstance(view, QWebEngineView):
                    continue
                page = view.page()
                if page is not None and page.internal_page:
                    tabs.append(internal_url(page.internal_page))
                elif view.url().toString():
                    tabs.append(view.url().toString())
            patch["last_tabs"] = tabs[-20:] or [normalize_homepage(self.store.homepage)]
        self.store.update(patch)


# ---------------------------------------------------------------------------
# Application
# ---------------------------------------------------------------------------


class VelaApp:
    def __init__(self, qapp: QApplication, options: LaunchOptions) -> None:
        self.qapp = qapp
        self.options = options
        self.store = ConfigStore()
        self.history = HistoryStore()
        self.bookmarks = BookmarkStore()
        self.downloads = DownloadStore()
        self.downloads.mark_interrupted()
        self.windows: list[VelaQtWindow] = []
        self.profile = self._make_profile()
        self.downloads_controller = QtDownloads(self, self.profile)
        self.private_profiles: list[Any] = []

    def _make_profile(self) -> Any:
        profile = QWebEngineProfile.defaultProfile()
        try:
            root = get_data_dir() / "qt-profile"
            storage = root / "storage"
            cache = root / "cache"
            storage.mkdir(parents=True, exist_ok=True)
            cache.mkdir(parents=True, exist_ok=True)
            profile.setPersistentStoragePath(str(storage))
            profile.setCachePath(str(cache))
            profile.setPersistentCookiesPolicy(_cookie_policy())
        except Exception:
            pass
        try:
            profile.setHttpUserAgent(f"{profile.httpUserAgent()} {APP_NAME}/{VERSION}")
        except Exception:
            pass
        return profile

    def apply_stylesheet(self) -> None:
        accent = ACCENTS.get(self.store.accent, ACCENTS["sky"])
        try:
            self.qapp.setStyleSheet(_qt_stylesheet(accent))
        except Exception:
            pass

    def refresh_internal_pages(self) -> None:
        for window in list(self.windows):
            try:
                window.reload_internal_page()
            except Exception:
                pass

    def create_private_profile(self) -> Any:
        try:
            profile = QWebEngineProfile(self.qapp)
        except Exception:
            profile = QWebEngineProfile()
        self.private_profiles.append(profile)
        return profile

    def initial_urls(self) -> list[str]:
        urls: list[str] = []
        if self.options.search:
            urls.append(search_url(self.options.search, self.store.search_engine))
        for raw in self.options.urls:
            text = (raw or "").strip()
            if not text:
                continue
            urls.append(
                text
                if is_internal_url(text)
                else normalize_navigation_input(
                    text, self.store.search_engine, self.store.homepage
                )
            )
        if not urls and bool(self.store.get("restore_session")):
            urls.extend(
                url
                for url in self.store.last_tabs()
                if is_restorable_url(url) and not url.startswith("vela://error")
            )
        return urls or [normalize_homepage(self.store.homepage)]

    def open_window(self, urls: list[str] | None = None, private: bool = False) -> VelaQtWindow:
        profile = self.create_private_profile() if private else self.profile
        window = VelaQtWindow(self, urls, private=private, profile=profile)
        self.windows.append(window)
        window.show()
        return window

    def open_private_window(self, urls: list[str] | None = None) -> VelaQtWindow:
        return self.open_window(
            urls or [normalize_homepage(self.store.homepage)], private=True
        )

    def start(self) -> None:
        if self.options.private:
            self.open_private_window(self.initial_urls())
        else:
            self.open_window(self.initial_urls())

    def quit(self) -> None:
        self.qapp.quit()


def main(argv: list[str] | None = None) -> int:
    args = list(sys.argv[1:] if argv is None else argv)
    options, action = parse_launch_args(args)
    if action == "help":
        print(HELP_TEXT)
        return 0
    if action == "version":
        print(f"{APP_NAME} {VERSION} — {QT_LABEL}")
        return 0
    if action == "engine":
        print(f"engine=qtwebengine\nversion={QT_LABEL}")
        return 0
    if action == "start-page":
        store = ConfigStore()
        print(
            render_page(
                "start",
                settings=dict(store.data),
                download_dir=str(get_download_dir(store.data)),
                engine=QT_LABEL,
            toolkit="Qt 5/6 + QtWebEngine",
                data_dir=str(get_data_dir()),
                config_dir=str(get_config_dir()),
            )
        )
        return 0

    qapp = QApplication([sys.argv[0]])
    qapp.setApplicationName(APP_NAME)
    try:
        qapp.setApplicationDisplayName(APP_NAME)
    except Exception:
        pass
    try:
        qapp.setDesktopFileName("vela-browser")
    except Exception:
        pass
    if ICON_256.is_file():
        try:
            qapp.setWindowIcon(QIcon(str(ICON_256)))
        except Exception:
            pass
    vela = VelaApp(qapp, options)
    vela.apply_stylesheet()
    vela.start()
    run = getattr(qapp, "exec", None) or qapp.exec_
    return int(run())


if __name__ == "__main__":
    raise SystemExit(main())
