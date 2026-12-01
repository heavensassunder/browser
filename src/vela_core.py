#!/usr/bin/env python3
"""Core configuration, storage and URL helpers for the Vela browser.

Everything in this module is free of GUI dependencies so that it can be unit
tested on a headless machine. The GTK and Qt front-ends only deal with widgets;
all state, validation and URL logic lives here.
"""

from __future__ import annotations

import copy
import glob
import html
import json
import os
import re
import time
from dataclasses import dataclass, field
from datetime import datetime, timedelta
from functools import lru_cache
from pathlib import Path
from typing import Any
from urllib.parse import parse_qs, quote, quote_plus, urlparse

APP_NAME = "Vela"
APP_ID = "vela-browser"
APP_TAGLINE = "A fast, native web browser for Linux"
VERSION = "1.1.0"
SCHEME = "vela"
START_PAGE = "vela://start"
NEW_TAB_PAGE = START_PAGE
PROJECT_URL = "https://github.com/heavensassunder/browser"

# ---------------------------------------------------------------------------
# Command line
# ---------------------------------------------------------------------------


@dataclass
class LaunchOptions:
    """Parsed command line arguments shared by the GTK and Qt engines."""

    urls: list[str] = field(default_factory=list)
    search: str = ""
    private: bool = False
    new_window: bool = False


HELP_TEXT = f"""Vela {VERSION} — a fast, native web browser for Linux

Usage: vela [OPTIONS] [URL ...]

Options:
  -p, --private        Open a private (incognito) window
  -n, --new-window     Force a new window
  -s, --search TEXT    Search the web immediately
      --print-start-page   Print the built-in start page HTML and exit
      --check-engine       Print the detected rendering engine
  -v, --version        Show version information
  -h, --help           Show this help message

URLs may be full addresses (https://example.com), bare domains
(example.com) or vela:// internal pages (vela://bookmarks).
"""


def parse_launch_args(argv: list[str]) -> tuple[LaunchOptions, str]:
    """Parse Vela's command line into options plus an action keyword."""
    options = LaunchOptions()
    action = "run"
    index = 0
    while index < len(argv):
        arg = argv[index]
        if arg in ("-h", "--help"):
            action = "help"
        elif arg in ("-v", "--version"):
            action = "version"
        elif arg == "--check-engine":
            action = "engine"
        elif arg == "--print-start-page":
            action = "start-page"
        elif arg in ("-p", "--private", "--incognito"):
            options.private = True
        elif arg in ("-n", "--new-window"):
            options.new_window = True
        elif arg in ("-s", "--search"):
            index += 1
            if index < len(argv):
                options.search = argv[index]
        elif arg == "--":
            options.urls.extend(argv[index + 1 :])
            break
        elif arg.startswith("-") and arg != "-":
            pass
        else:
            options.urls.append(arg)
        index += 1
    return options, action


# ---------------------------------------------------------------------------
# Search engines
# ---------------------------------------------------------------------------

SEARCH_ENGINES: dict[str, dict[str, str]] = {
    "duckduckgo": {
        "label": "DuckDuckGo",
        "url": "https://duckduckgo.com/?q={query}&ia=web",
        "hint": "Privacy-first search",
    },
    "google": {
        "label": "Google",
        "url": "https://www.google.com/search?q={query}",
        "hint": "The classic",
    },
    "bing": {
        "label": "Bing",
        "url": "https://www.bing.com/search?q={query}",
        "hint": "Microsoft search",
    },
    "brave": {
        "label": "Brave Search",
        "url": "https://search.brave.com/search?q={query}",
        "hint": "Independent index",
    },
    "startpage": {
        "label": "Startpage",
        "url": "https://www.startpage.com/sp/search?query={query}",
        "hint": "Google results, privately",
    },
    "wikipedia": {
        "label": "Wikipedia",
        "url": "https://en.wikipedia.org/w/index.php?search={query}",
        "hint": "Straight to the encyclopaedia",
    },
}
DEFAULT_SEARCH_ENGINE = "duckduckgo"

# ---------------------------------------------------------------------------
# Accent palettes (used by both the GTK chrome and the built-in pages)
# ---------------------------------------------------------------------------

ACCENTS: dict[str, dict[str, str]] = {
    "sky": {"label": "Sky", "from": "#38bdf8", "to": "#6366f1"},
    "violet": {"label": "Violet", "from": "#a78bfa", "to": "#6366f1"},
    "emerald": {"label": "Emerald", "from": "#34d399", "to": "#0ea5e9"},
    "amber": {"label": "Amber", "from": "#fbbf24", "to": "#f97316"},
    "rose": {"label": "Rose", "from": "#fb7185", "to": "#a855f7"},
}
DEFAULT_ACCENT = "sky"


def hex_to_rgba(hex_color: str, alpha: float) -> str:
    """Convert #rrggbb (or #rgb) to a CSS rgba() string."""
    text = str(hex_color or "").lstrip("#")
    if len(text) == 3:
        text = "".join(char * 2 for char in text)
    try:
        red, green, blue = (int(text[index : index + 2], 16) for index in (0, 2, 4))
    except (ValueError, IndexError):
        red, green, blue = 56, 189, 248
    return f"rgba({red}, {green}, {blue}, {alpha})"


# ---------------------------------------------------------------------------
# Internal pages
# ---------------------------------------------------------------------------

INTERNAL_PAGES = (
    "start",
    "bookmarks",
    "history",
    "downloads",
    "settings",
    "shortcuts",
    "about",
    "source",
)

INTERNAL_PAGE_TITLES = {
    "start": "New Tab",
    "bookmarks": "Bookmarks",
    "history": "History",
    "downloads": "Downloads",
    "settings": "Settings",
    "shortcuts": "Keyboard shortcuts",
    "about": "About Vela",
    "source": "Page source",
    "blank": "Blank page",
}

# ---------------------------------------------------------------------------
# Settings
# ---------------------------------------------------------------------------

DEFAULT_SETTINGS: dict[str, Any] = {
    "width": 1280,
    "height": 860,
    "maximized": False,
    "zoom_level": 1.0,
    "always_on_top": False,
    "show_toolbar": True,
    "show_bookmarks_bar": False,
    "restore_session": True,
    "remember_history": True,
    "search_engine": DEFAULT_SEARCH_ENGINE,
    "homepage": START_PAGE,
    "accent": DEFAULT_ACCENT,
    "download_dir": "",
    "site_zoom": {},
    "last_tabs": [START_PAGE],
}

BOOLEAN_SETTINGS = {
    key for key, value in DEFAULT_SETTINGS.items() if isinstance(value, bool)
}

# Settings that the built-in settings page is allowed to change.
EDITABLE_SETTINGS = {
    "accent",
    "search_engine",
    "homepage",
    "restore_session",
    "remember_history",
    "show_bookmarks_bar",
    "always_on_top",
    "download_dir",
}

# ---------------------------------------------------------------------------
# Paths
# ---------------------------------------------------------------------------


def _xdg_dir(env_var: str, fallback: Path) -> Path:
    value = os.environ.get(env_var)
    if value:
        return Path(value).expanduser()
    return fallback


def get_config_dir() -> Path:
    return _xdg_dir("XDG_CONFIG_HOME", Path.home() / ".config") / "vela"


def get_data_dir() -> Path:
    return _xdg_dir("XDG_DATA_HOME", Path.home() / ".local" / "share") / "vela"


def get_cache_dir() -> Path:
    return _xdg_dir("XDG_CACHE_HOME", Path.home() / ".cache") / "vela"


@lru_cache(maxsize=1)
def _xdg_download_dir() -> str:
    """Read XDG_DOWNLOAD_DIR from user-dirs.dirs, falling back to ~/Downloads."""
    config = os.environ.get("XDG_CONFIG_HOME") or str(Path.home() / ".config")
    user_dirs = Path(config) / "user-dirs.dirs"
    try:
        for line in user_dirs.read_text(encoding="utf-8", errors="ignore").splitlines():
            line = line.strip()
            if not line.startswith("XDG_DOWNLOAD_DIR="):
                continue
            value = line.split("=", 1)[1].strip().strip('"')
            value = value.replace("$HOME", str(Path.home()))
            if value and Path(value).is_absolute():
                return value
    except Exception:
        pass
    return str(Path.home() / "Downloads")


def get_download_dir(settings: dict[str, Any] | None = None) -> Path:
    """Resolve the download folder, honouring XDG user dirs when available."""
    if settings:
        configured = str(settings.get("download_dir") or "").strip()
        if configured:
            return Path(configured).expanduser()
    return Path(_xdg_download_dir())


# ---------------------------------------------------------------------------
# Atomic JSON persistence
# ---------------------------------------------------------------------------


def atomic_write_json(path: Path, payload: Any) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    tmp = path.with_name(path.name + ".tmp")
    tmp.write_text(json.dumps(payload, indent=2, ensure_ascii=False), encoding="utf-8")
    os.replace(tmp, path)


def read_json(path: Path, fallback: Any) -> Any:
    try:
        if path.is_file():
            parsed = json.loads(path.read_text(encoding="utf-8"))
            if isinstance(parsed, type(fallback)):
                return parsed
    except Exception:
        pass
    return copy.deepcopy(fallback)


class ConfigStore:
    """Atomic JSON settings store with type validation."""

    def __init__(self, config_dir: Path | str | None = None) -> None:
        self.config_dir = Path(config_dir) if config_dir else get_config_dir()
        self.file_path = self.config_dir / "settings.json"
        self.data: dict[str, Any] = self._load()

    def _load(self) -> dict[str, Any]:
        merged = copy.deepcopy(DEFAULT_SETTINGS)
        parsed = read_json(self.file_path, {})
        if isinstance(parsed, dict):
            for key, value in parsed.items():
                if key in DEFAULT_SETTINGS:
                    try:
                        merged[key] = coerce_setting(key, value)
                    except Exception:
                        merged[key] = copy.deepcopy(DEFAULT_SETTINGS[key])
        return merged

    def get(self, key: str, default: Any = None) -> Any:
        return self.data.get(key, default)

    def set(self, key: str, value: Any) -> None:
        self.data[key] = value
        self.save()

    def update(self, patch: dict[str, Any]) -> None:
        self.data.update(patch)
        self.save()

    def set_validated(self, key: str, value: Any) -> bool:
        """Validate and persist one editable setting. Returns True on success."""
        if key not in EDITABLE_SETTINGS:
            return False
        try:
            coerced = coerce_setting(key, value)
        except Exception:
            return False
        if self.data.get(key) == coerced:
            return True
        self.data[key] = coerced
        self.save()
        return True

    def toggle(self, key: str) -> bool:
        if key not in BOOLEAN_SETTINGS:
            return False
        self.data[key] = not bool(self.data.get(key))
        self.save()
        return True

    def save(self) -> None:
        try:
            atomic_write_json(self.file_path, self.data)
        except Exception:
            pass

    def reset(self) -> None:
        self.data = copy.deepcopy(DEFAULT_SETTINGS)
        self.save()

    # -- convenience -------------------------------------------------------
    @property
    def search_engine(self) -> str:
        engine = str(self.get("search_engine", DEFAULT_SEARCH_ENGINE))
        return engine if engine in SEARCH_ENGINES else DEFAULT_SEARCH_ENGINE

    @property
    def accent(self) -> str:
        accent = str(self.get("accent", DEFAULT_ACCENT))
        return accent if accent in ACCENTS else DEFAULT_ACCENT

    @property
    def homepage(self) -> str:
        return normalize_homepage(self.get("homepage", START_PAGE))

    def zoom(self) -> float:
        try:
            return clamp_zoom(float(self.get("zoom_level", 1.0)))
        except Exception:
            return 1.0

    def last_tabs(self) -> list[str]:
        tabs = self.get("last_tabs", [START_PAGE])
        if not isinstance(tabs, list):
            return [START_PAGE]
        clean = [t for t in tabs if isinstance(t, str) and t.strip()]
        return clean[:30] or [START_PAGE]


class JsonListStore:
    """Base class for list-backed stores (history, bookmarks, downloads)."""

    filename = "data.json"
    limit = 10_000

    def __init__(self, directory: Path | str | None = None) -> None:
        self.directory = Path(directory) if directory else get_config_dir()
        self.file_path = self.directory / self.filename
        parsed = read_json(self.file_path, [])
        self.items: list[dict[str, Any]] = [x for x in parsed if isinstance(x, dict)]

    # -- persistence -------------------------------------------------------
    def save(self) -> None:
        try:
            atomic_write_json(self.file_path, self.items[: self.limit])
        except Exception:
            pass

    def clear(self) -> None:
        self.items = []
        self.save()

    # -- queries -----------------------------------------------------------
    def all(self) -> list[dict[str, Any]]:
        return list(self.items)

    def __len__(self) -> int:
        return len(self.items)

    def find(self, url: str) -> dict[str, Any] | None:
        for item in self.items:
            if item.get("url") == url:
                return item
        return None

    def remove_url(self, url: str) -> bool:
        before = len(self.items)
        self.items = [item for item in self.items if item.get("url") != url]
        changed = len(self.items) != before
        if changed:
            self.save()
        return changed


class HistoryStore(JsonListStore):
    filename = "history.json"
    limit = 5000

    def record(self, url: str, title: str = "", when: float | None = None) -> bool:
        """Remember a visit. One entry per URL, with a visit counter."""
        if not is_recordable_url(url):
            return False
        timestamp = int(when if when is not None else time.time())
        title = (title or "").strip()
        existing = self.find(url)
        if existing is not None:
            existing["title"] = title or existing.get("title", "")
            existing["visited_at"] = timestamp
            existing["count"] = int(existing.get("count", 1)) + 1
            moved = True
        else:
            self.items.append(
                {"url": url, "title": title, "visited_at": timestamp, "count": 1}
            )
            moved = True
        if moved:
            self._trim()
            self.save()
        return True

    def _trim(self) -> None:
        if len(self.items) > self.limit:
            self.items.sort(key=lambda item: int(item.get("visited_at", 0)), reverse=True)
            del self.items[self.limit :]

    def sorted(self) -> list[dict[str, Any]]:
        return sorted(
            self.items, key=lambda item: int(item.get("visited_at", 0)), reverse=True
        )

    def recent(self, limit: int = 8) -> list[dict[str, Any]]:
        return self.sorted()[:limit]

    def search(self, query: str, limit: int = 200) -> list[dict[str, Any]]:
        needle = (query or "").strip().lower()
        if not needle:
            return self.sorted()[:limit]
        results = []
        for item in self.sorted():
            haystack = f"{item.get('title', '')} {item.get('url', '')}".lower()
            if needle in haystack:
                results.append(item)
            if len(results) >= limit:
                break
        return results

    def total_visits(self) -> int:
        return sum(int(item.get("count", 1)) for item in self.items)

    def groups(self, limit: int = 400) -> list[tuple[str, list[dict[str, Any]]]]:
        """History grouped by day for the history page."""
        grouped: dict[str, list[dict[str, Any]]] = {}
        for item in self.sorted()[:limit]:
            label = format_day(int(item.get("visited_at", 0)))
            grouped.setdefault(label, []).append(item)
        return list(grouped.items())

    def suggestions(self, text: str, limit: int = 6) -> list[dict[str, Any]]:
        needle = (text or "").strip().lower()
        if not needle:
            return []
        ranked: list[tuple[int, dict[str, Any]]] = []
        for item in self.items:
            url = str(item.get("url", ""))
            title = str(item.get("title", ""))
            haystack = f"{title} {url}".lower()
            if needle not in haystack:
                continue
            score = 0
            host = host_of(url).lower()
            if host.startswith(needle):
                score += 3
            if title.lower().startswith(needle):
                score += 2
            if url.lower().startswith(needle):
                score += 1
            ranked.append((score, item))
        ranked.sort(key=lambda pair: (pair[0], int(pair[1].get("count", 1))), reverse=True)
        return [item for _, item in ranked[:limit]]


class BookmarkStore(JsonListStore):
    filename = "bookmarks.json"
    limit = 3000

    def add(self, url: str, title: str = "") -> bool:
        if not is_web_url(url):
            return False
        url = url.strip()
        existing = self.find(url)
        if existing is not None:
            if title:
                existing["title"] = title.strip()
                self.save()
            return False
        self.items.append(
            {
                "url": url,
                "title": (title or host_of(url)).strip(),
                "added_at": int(time.time()),
            }
        )
        self.items.sort(key=lambda item: int(item.get("added_at", 0)), reverse=True)
        self.save()
        return True

    def remove(self, url: str) -> bool:
        return self.remove_url(url)

    def toggle(self, url: str, title: str = "") -> bool:
        """Toggle a bookmark. Returns True when the URL is now bookmarked."""
        if not is_web_url(url):
            return False
        if self.find(url) is not None:
            self.remove(url)
            return False
        return self.add(url, title)

    def contains(self, url: str) -> bool:
        return self.find((url or "").strip()) is not None

    def sorted(self) -> list[dict[str, Any]]:
        return sorted(
            self.items, key=lambda item: int(item.get("added_at", 0)), reverse=True
        )

    def recent(self, limit: int = 8) -> list[dict[str, Any]]:
        return self.sorted()[:limit]

    def search(self, query: str) -> list[dict[str, Any]]:
        needle = (query or "").strip().lower()
        items = self.sorted()
        if not needle:
            return items
        return [
            item
            for item in items
            if needle in f"{item.get('title', '')} {item.get('url', '')}".lower()
        ]

    def suggestions(self, text: str, limit: int = 5) -> list[dict[str, Any]]:
        needle = (text or "").strip().lower()
        if not needle:
            return []
        results = [
            item
            for item in self.items
            if needle in f"{item.get('title', '')} {item.get('url', '')}".lower()
        ]
        return results[:limit]


class DownloadStore(JsonListStore):
    filename = "downloads.json"
    limit = 200

    def begin(self, url: str, filename: str, path: str) -> int:
        download_id = max(
            (int(item.get("id", 0)) for item in self.items), default=0
        ) + 1
        self.items.insert(
            0,
            {
                "id": download_id,
                "url": url,
                "filename": filename,
                "path": path,
                "state": "in_progress",
                "received": 0,
                "total": 0,
                "started_at": int(time.time()),
                "finished_at": 0,
            },
        )
        del self.items[self.limit :]
        self.save()
        return download_id

    def progress(self, download_id: int, received: int, total: int) -> None:
        item = self._by_id(download_id)
        if item is None:
            return
        item["received"] = int(received)
        item["total"] = int(total)
        self.save()

    def finish(self, download_id: int, state: str = "completed") -> None:
        item = self._by_id(download_id)
        if item is None:
            return
        item["state"] = state
        item["finished_at"] = int(time.time())
        if state == "completed":
            try:
                item["total"] = max(int(item.get("total", 0)), Path(item["path"]).stat().st_size)
            except Exception:
                pass
        self.save()

    def _by_id(self, download_id: int) -> dict[str, Any] | None:
        for item in self.items:
            if int(item.get("id", 0)) == int(download_id):
                return item
        return None

    def mark_interrupted(self) -> None:
        changed = False
        for item in self.items:
            if item.get("state") == "in_progress":
                item["state"] = "interrupted"
                changed = True
        if changed:
            self.save()

    def active(self) -> list[dict[str, Any]]:
        return [item for item in self.items if item.get("state") == "in_progress"]

    def recent(self, limit: int = 50) -> list[dict[str, Any]]:
        return list(self.items)[:limit]

    def remove_id(self, download_id: int) -> bool:
        before = len(self.items)
        self.items = [
            item for item in self.items if int(item.get("id", 0)) != int(download_id)
        ]
        changed = len(self.items) != before
        if changed:
            self.save()
        return changed


# ---------------------------------------------------------------------------
# URL handling
# ---------------------------------------------------------------------------

_KNOWN_SCHEME_RE = re.compile(
    r"^(?:https?|file|ftp|ftps|mailto|tel|about|data|blob|view-source):", re.IGNORECASE
)
_DOMAIN_RE = re.compile(
    r"^(?:[a-zA-Z0-9](?:[a-zA-Z0-9-]{0,61}[a-zA-Z0-9])?\.)+[a-zA-Z]{2,63}"
    r"(?::\d{1,5})?(?:[/?#].*)?$"
)
_LOCAL_RE = re.compile(
    r"^(?:localhost|127(?:\.\d{1,3}){3}|0\.0\.0\.0|\[::1\])"
    r"(?::\d{1,5})?(?:[/?#].*)?$",
    re.IGNORECASE,
)
_IPV4_RE = re.compile(r"^\d{1,3}(?:\.\d{1,3}){3}(?::\d{1,5})?(?:[/?#].*)?$")
_UNSAFE_FILENAME_RE = re.compile(r"[\x00-\x1f/\\]+")


def is_web_url(url: str | None) -> bool:
    if not url or not isinstance(url, str):
        return False
    try:
        parsed = urlparse(url.strip())
    except Exception:
        return False
    return parsed.scheme in ("http", "https") and bool(parsed.netloc)


def is_internal_url(url: str | None) -> bool:
    return bool(url) and str(url).strip().lower().startswith(f"{SCHEME}://")


def is_recordable_url(url: str | None) -> bool:
    return is_web_url(url)


def is_restorable_url(url: str | None) -> bool:
    """URLs worth saving in a session: web pages, local files and Vela pages."""
    if not url:
        return False
    text = str(url).strip()
    return is_web_url(text) or is_internal_url(text) or text.startswith("file://")


def host_of(url: str) -> str:
    try:
        host = urlparse(url).hostname or ""
    except Exception:
        host = ""
    return host[4:] if host.startswith("www.") else host


def pretty_url(url: str, max_length: int = 60) -> str:
    """Human friendly URL for cards and lists."""
    if is_internal_url(url):
        name, _ = parse_vela_url(url)
        return f"Vela · {INTERNAL_PAGE_TITLES.get(name, name.title())}"
    text = re.sub(r"^https?://", "", (url or "").strip())
    text = re.sub(r"^www\.", "", text)
    text = text.rstrip("/")
    if len(text) > max_length:
        text = text[: max_length - 1] + "…"
    return text


def display_url(url: str) -> str:
    """Compact label for the address bar security chip."""
    if is_internal_url(url):
        return "Vela"
    if is_web_url(url):
        return host_of(url) or url
    return url or ""


def normalize_homepage(value: Any) -> str:
    text = str(value or "").strip()
    if not text:
        return START_PAGE
    if is_internal_url(text):
        name, _ = parse_vela_url(text)
        return f"{SCHEME}://{name}" if name in INTERNAL_PAGES else START_PAGE
    if is_web_url(text):
        return text
    if _DOMAIN_RE.match(text) or _LOCAL_RE.match(text):
        return f"https://{text}"
    return START_PAGE


def looks_like_url(text: str) -> bool:
    value = (text or "").strip()
    if not value or " " in value:
        return False
    if value.startswith(("http://", "https://", "file://", f"{SCHEME}://")):
        return True
    if _DOMAIN_RE.match(value) or _LOCAL_RE.match(value):
        return True
    return bool(_IPV4_RE.match(value))


def search_url(query: str, engine: str = DEFAULT_SEARCH_ENGINE) -> str:
    spec = SEARCH_ENGINES.get(engine, SEARCH_ENGINES[DEFAULT_SEARCH_ENGINE])
    return spec["url"].format(query=quote_plus((query or "").strip()))


def search_engine_label(engine: str = DEFAULT_SEARCH_ENGINE) -> str:
    return SEARCH_ENGINES.get(engine, SEARCH_ENGINES[DEFAULT_SEARCH_ENGINE])["label"]


def normalize_navigation_input(
    raw_text: str,
    engine: str = DEFAULT_SEARCH_ENGINE,
    homepage: str = START_PAGE,
) -> str:
    """Turn address-bar text into a URL. Bare words become a web search."""
    text = (raw_text or "").strip()
    if not text:
        return normalize_homepage(homepage)
    lowered = text.lower()
    if lowered in (f"{SCHEME}:", f"{SCHEME}://"):
        return START_PAGE
    if is_internal_url(text):
        name, params = parse_vela_url(text)
        if name in INTERNAL_PAGES or name:
            return text
    if _KNOWN_SCHEME_RE.match(text):
        return text
    if text.startswith(("/", "./", "../", "~/")):
        try:
            candidate = Path(text).expanduser()
            if candidate.exists():
                return candidate.resolve().as_uri()
        except Exception:
            pass
    if looks_like_url(text):
        if text.startswith("//"):
            return f"https:{text}"
        return f"https://{text}"
    return search_url(text, engine)


def build_vela_url(action: str, **params: Any) -> str:
    query = "&".join(
        f"{key}={quote(str(value), safe='')}"
        for key, value in params.items()
        if value is not None
    )
    return f"{SCHEME}://{action}{('?' + query) if query else ''}"


def parse_vela_url(uri: str) -> tuple[str, dict[str, str]]:
    """Parse vela://action?x=y into (action, params)."""
    text = (uri or "").strip()
    if not is_internal_url(text):
        return "", {}
    parsed = urlparse(text)
    name = (parsed.netloc or parsed.path.strip("/").split("/")[0]).lower()
    params = {key: values[-1] for key, values in parse_qs(parsed.query).items()}
    return name, params


def internal_url(page: str) -> str:
    return f"{SCHEME}://{page}"


def coerce_setting(key: str, value: Any) -> Any:
    """Coerce/validate a value for a known setting key."""
    if key not in DEFAULT_SETTINGS:
        raise KeyError(key)
    default = DEFAULT_SETTINGS[key]
    if key == "search_engine":
        return value if value in SEARCH_ENGINES else DEFAULT_SEARCH_ENGINE
    if key == "accent":
        return value if value in ACCENTS else DEFAULT_ACCENT
    if key == "homepage":
        return normalize_homepage(value)
    if key == "site_zoom":
        return clean_site_zoom(value)
    if key == "last_tabs":
        if isinstance(value, list):
            return [str(v) for v in value if isinstance(v, str)][:30] or [START_PAGE]
        return [START_PAGE]
    if isinstance(default, bool):
        if isinstance(value, bool):
            return value
        return str(value).strip().lower() in {"1", "true", "yes", "on"}
    if isinstance(default, int):
        try:
            return max(1, int(float(value)))
        except Exception:
            return default
    if isinstance(default, float):
        try:
            return clamp_zoom(float(value))
        except Exception:
            return default
    if key == "download_dir":
        return str(value or "").strip()
    return str(value)


def clamp_zoom(level: float) -> float:
    return max(0.5, min(3.0, round(level, 2)))


def clean_site_zoom(mapping: Any) -> dict[str, float]:
    """Validate a host -> zoom map loaded from disk or built by the UI."""
    if not isinstance(mapping, dict):
        return {}
    cleaned: dict[str, float] = {}
    for raw_host, raw_level in mapping.items():
        host = str(raw_host or "").strip().lower()
        if not host:
            continue
        host = host.split("://")[-1].split("/")[0].strip()
        if host.startswith("www."):
            host = host[4:]
        if not host or len(host) > 255:
            continue
        try:
            cleaned[host] = clamp_zoom(float(raw_level))
        except (TypeError, ValueError):
            continue
    if len(cleaned) > 500:
        cleaned = dict(list(cleaned.items())[-500:])
    return cleaned


def site_zoom_for(settings: dict[str, Any], url: str) -> float:
    """Effective zoom for a URL: per-site override, else the global default."""
    host = host_of(url)
    mapping = settings.get("site_zoom") if isinstance(settings, dict) else None
    if host and isinstance(mapping, dict):
        value = mapping.get(host)
        if value is not None:
            try:
                return clamp_zoom(float(value))
            except (TypeError, ValueError):
                pass
    try:
        return clamp_zoom(float(settings.get("zoom_level", 1.0)))
    except (TypeError, ValueError):
        return 1.0


def with_site_zoom(settings: dict[str, Any], url: str, level: float) -> dict[str, float]:
    """Return a new site_zoom map with ``url``'s host pinned to ``level``."""
    mapping = dict((settings or {}).get("site_zoom") or {})
    host = host_of(url)
    if host:
        mapping[host] = clamp_zoom(level)
    return clean_site_zoom(mapping)


def without_site_zoom(settings: dict[str, Any], url: str) -> dict[str, float]:
    mapping = dict((settings or {}).get("site_zoom") or {})
    mapping.pop(host_of(url), None)
    return clean_site_zoom(mapping)


def safe_filename(name: str, fallback: str = "page", max_length: int = 80) -> str:
    """Turn a page title into a filename that is safe on every desktop."""
    candidate = _UNSAFE_FILENAME_RE.sub("_", str(name or "").strip())
    candidate = re.sub(r'[:*?"<>|]', "_", candidate).strip(" .")
    candidate = candidate[:max_length].rstrip(" .")
    return candidate or fallback


# ---------------------------------------------------------------------------
# Downloads / files
# ---------------------------------------------------------------------------


def unique_download_path(downloads_dir: Path | str, suggested_name: str | None) -> Path:
    folder = Path(downloads_dir)
    folder.mkdir(parents=True, exist_ok=True)
    raw_name = os.path.basename((suggested_name or "").strip()) or "vela-download"
    safe_name = _UNSAFE_FILENAME_RE.sub("_", raw_name).strip(" .") or "vela-download"
    candidate = folder / safe_name
    if not candidate.exists():
        return candidate
    stem, suffix = candidate.stem, candidate.suffix
    counter = 1
    while True:
        numbered = folder / f"{stem} ({counter}){suffix}"
        if not numbered.exists():
            return numbered
        counter += 1


def human_size(size: int | float) -> str:
    value = float(size or 0)
    if value < 1024:
        return f"{int(value)} B"
    for unit in ("KB", "MB", "GB", "TB"):
        value /= 1024.0
        if value < 1024 or unit == "TB":
            return f"{value:.1f} {unit}"
    return f"{value:.1f} TB"


# ---------------------------------------------------------------------------
# Formatting helpers
# ---------------------------------------------------------------------------


def _local_datetime(epoch: int | float) -> datetime:
    try:
        return datetime.fromtimestamp(int(epoch))
    except Exception:
        return datetime.fromtimestamp(0)


def format_time(epoch: int | float) -> str:
    return _local_datetime(epoch).strftime("%H:%M")


def format_day(epoch: int | float) -> str:
    moment = _local_datetime(epoch)
    today = datetime.now().date()
    that_day = moment.date()
    if that_day == today:
        return "Today"
    if that_day == today - timedelta(days=1):
        return "Yesterday"
    if today - timedelta(days=6) < that_day < today:
        return moment.strftime("%A")
    return f"{moment.strftime('%B')} {moment.day}, {moment.year}"


def format_date(epoch: int | float) -> str:
    moment = _local_datetime(epoch)
    return f"{moment.strftime('%B')} {moment.day}, {moment.year}"


def initial_of(text: str) -> str:
    for char in (text or "").strip():
        if char.isalnum():
            return char.upper()
    return "•"


def pretty_domain(url: str) -> str:
    host = host_of(url)
    return host or pretty_url(url, 42)


# ---------------------------------------------------------------------------
# Error pages
# ---------------------------------------------------------------------------


def friendly_error(message: str, url: str = "") -> str:
    text = (message or "").strip()
    lowered = text.lower()
    if "name resolution" in lowered or "dns" in lowered or "host" in lowered:
        return "We couldn't find that site. Check the address for typos."
    if "refused" in lowered:
        return "The server refused the connection. It may be offline or blocking requests."
    if "timed out" in lowered or "timeout" in lowered:
        return "The site took too long to respond. Check your connection and try again."
    if "certificate" in lowered or "tls" in lowered or "ssl" in lowered:
        return "There's a problem with this site's security certificate."
    if "network is unreachable" in lowered or "offline" in lowered:
        return "You appear to be offline. Reconnect and try again."
    return text or f"Vela couldn't load {pretty_url(url)}."


# ---------------------------------------------------------------------------
# Linux runtime helpers
# ---------------------------------------------------------------------------


def detect_x11_display() -> str | None:
    for socket_path in sorted(glob.glob("/tmp/.X11-unix/X*")):
        number = os.path.basename(socket_path)[1:]
        if number.isdigit():
            return f":{number}"
    return None


def is_proot_or_container() -> bool:
    if any(
        os.environ.get(key)
        for key in ("PROOT_TMP_DIR", "PROOT_PID_FILE", "TERMUX_VERSION", "CONTAINER")
    ):
        return True
    if os.path.exists("/.dockerenv") or os.path.exists("/run/.containerenv"):
        return True
    try:
        status = Path("/proc/self/status").read_text(encoding="utf-8", errors="ignore")
        for line in status.splitlines():
            if line.startswith("TracerPid:") and int(line.split(":", 1)[1].strip()) > 0:
                return True
    except Exception:
        pass
    return False


def prepare_runtime_env() -> dict[str, str]:
    """Make WebKitGTK / QtWebEngine work on root, PRoot, VNC, Wayland and VMs."""
    applied: dict[str, str] = {}

    def set_default(key: str, value: str) -> None:
        if key not in os.environ:
            os.environ[key] = value
            applied[key] = value

    set_default("NO_AT_BRIDGE", "1")

    if not os.environ.get("DISPLAY") and not os.environ.get("WAYLAND_DISPLAY"):
        detected = detect_x11_display()
        if detected:
            set_default("DISPLAY", detected)

    is_root = hasattr(os, "geteuid") and os.geteuid() == 0
    restricted = is_root or is_proot_or_container()

    if restricted:
        set_default("WEBKIT_DISABLE_SANDBOX_THIS_IS_DANGEROUS", "1")
        set_default("QTWEBENGINE_DISABLE_SANDBOX", "1")
        flags = os.environ.get("QTWEBENGINE_CHROMIUM_FLAGS", "")
        if "--no-sandbox" not in flags:
            os.environ["QTWEBENGINE_CHROMIUM_FLAGS"] = (
                f"{flags} --no-sandbox --disable-dev-shm-usage --disable-gpu-sandbox"
            ).strip()
            applied["QTWEBENGINE_CHROMIUM_FLAGS"] = os.environ["QTWEBENGINE_CHROMIUM_FLAGS"]

    has_dri = os.path.exists("/dev/dri/renderD128") and os.access(
        "/dev/dri/renderD128", os.R_OK | os.W_OK
    )
    if not has_dri or restricted:
        set_default("WEBKIT_DISABLE_DMABUF_RENDERER", "1")

    return applied


def build_error_html(error_message: str, target_url: str) -> str:
    """Small standalone fallback page (the GUI also renders a richer one)."""
    safe_url = html.escape(target_url or "", quote=True)
    safe_message = html.escape(friendly_error(error_message, target_url), quote=False)
    return f"""<!DOCTYPE html>
<html lang="en"><head><meta charset="utf-8" />
<title>Vela — Page not available</title>
<style>
  body {{ margin:0; min-height:100vh; display:flex; align-items:center;
         justify-content:center; background:#07080d; color:#e7ecf5;
         font-family:system-ui,-apple-system,"Segoe UI",Ubuntu,sans-serif; }}
  .card {{ max-width:440px; padding:36px 32px; text-align:center;
          background:#0d1018; border:1px solid #1e2433; border-radius:20px; }}
  h1 {{ font-size:1.2rem; margin:0 0 12px; }}
  p {{ color:#8b95ab; line-height:1.6; font-size:.95rem; }}
  a {{ display:inline-block; margin-top:18px; padding:10px 22px; border-radius:12px;
      background:linear-gradient(135deg,#38bdf8,#6366f1); color:#fff;
      text-decoration:none; font-weight:600; }}
</style></head>
<body><div class="card"><h1>This page didn't load</h1>
<p>{safe_message}</p>
<a href="{safe_url}">Try again</a></div></body></html>"""
