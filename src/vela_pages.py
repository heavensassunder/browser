#!/usr/bin/env python3
"""Built-in HTML pages for the Vela browser.

These pages run inside Vela's own web view (they are injected with
``load_html`` under a ``vela://`` base URI) and talk back to the browser with
``vela://`` navigation requests. They are completely self-contained: no external
fonts, scripts or images, so they work offline and load instantly.

The pages can also be rendered to disk as a static preview:

    python3 -m vela_pages --preview-dir preview
"""

from __future__ import annotations

import html
import sys
from dataclasses import dataclass, field
from pathlib import Path
from typing import Any, Iterable
from urllib.parse import quote

from vela_core import (
    ACCENTS,
    APP_NAME,
    APP_TAGLINE,
    DEFAULT_ACCENT,
    DEFAULT_SEARCH_ENGINE,
    DEFAULT_SETTINGS,
    INTERNAL_PAGE_TITLES,
    PROJECT_URL,
    SEARCH_ENGINES,
    VERSION,
    build_vela_url,
    format_day,
    format_time,
    hex_to_rgba,
    host_of,
    human_size,
    initial_of,
    pretty_url,
)

# ---------------------------------------------------------------------------
# Small helpers
# ---------------------------------------------------------------------------


def _e(value: Any) -> str:
    """Escape text for HTML content and attributes."""
    return html.escape(str(value if value is not None else ""), quote=True)


def _t(value: Any) -> str:
    return html.escape(str(value if value is not None else ""), quote=False)


def _count(value: int) -> str:
    if value >= 1000:
        return f"{value / 1000:.1f}k"
    return str(value)


def _accent_hex(value: Any) -> dict[str, str]:
    return ACCENTS.get(str(value), ACCENTS[DEFAULT_ACCENT])


_ICONS: dict[str, str] = {
    "home": '<path d="M3 10.5 12 3l9 7.5"/><path d="M5.5 9.5V21h13V9.5"/>',
    "bookmark": '<path d="M6 3.5h12v17l-6-4.5-6 4.5z"/>',
    "clock": '<circle cx="12" cy="12" r="9"/><path d="M12 7v5l3.5 2"/>',
    "download": '<path d="M12 3v12"/><path d="m7 11 5 5 5-5"/><path d="M4 20h16"/>',
    "settings": (
        '<circle cx="12" cy="12" r="3.2"/>'
        '<path d="M19.4 14.6a1.7 1.7 0 0 0 .34 1.88l.06.06a2 2 0 1 1-2.83 2.83l-.06-.06'
        'a1.7 1.7 0 0 0-1.88-.34 1.7 1.7 0 0 0-1 1.55V21a2 2 0 1 1-4 0v-.09'
        'a1.7 1.7 0 0 0-1.11-1.55 1.7 1.7 0 0 0-1.88.34l-.06.06a2 2 0 1 1-2.83-2.83l.06-.06'
        'a1.7 1.7 0 0 0 .34-1.88 1.7 1.7 0 0 0-1.55-1H3a2 2 0 1 1 0-4h.09'
        'a1.7 1.7 0 0 0 1.55-1.11 1.7 1.7 0 0 0-.34-1.88l-.06-.06a2 2 0 1 1 2.83-2.83l.06.06'
        'a1.7 1.7 0 0 0 1.88.34H9a1.7 1.7 0 0 0 1-1.55V3a2 2 0 1 1 4 0v.09'
        'a1.7 1.7 0 0 0 1 1.55 1.7 1.7 0 0 0 1.88-.34l.06-.06a2 2 0 1 1 2.83 2.83l-.06.06'
        'a1.7 1.7 0 0 0-.34 1.88V9a1.7 1.7 0 0 0 1.55 1H21a2 2 0 1 1 0 4h-.09'
        'a1.7 1.7 0 0 0-1.55 1z"/>'
    ),
    "search": '<circle cx="11" cy="11" r="7"/><path d="m20 20-3.8-3.8"/>',
    "arrow-right": '<path d="M5 12h14"/><path d="m13 6 6 6-6 6"/>',
    "arrow-left": '<path d="M19 12H5"/><path d="m11 18-6-6 6-6"/>',
    "arrow-up-right": '<path d="M7 17 17 7"/><path d="M8 7h9v9"/>',
    "trash": '<path d="M4 7h16"/><path d="M10 4h4"/><path d="m6.5 7 1 13h9l1-13"/><path d="M10 11v5M14 11v5"/>',
    "x": '<path d="m6 6 12 12M18 6 6 18"/>',
    "plus": '<path d="M12 5v14M5 12h14"/>',
    "folder": '<path d="M3 7.5A2.5 2.5 0 0 1 5.5 5H10l2 2.5h6.5A2.5 2.5 0 0 1 21 10v7.5a2.5 2.5 0 0 1-2.5 2.5h-13A2.5 2.5 0 0 1 3 17.5z"/>',
    "file": '<path d="M6 3h8l4 4v14H6z"/><path d="M14 3v5h5"/>',
    "shield": '<path d="M12 3l8 3v6c0 5-3.5 8-8 9-4.5-1-8-4-8-9V6z"/><path d="m8.5 12 2.3 2.3 4.7-5"/>',
    "keyboard": '<rect x="2.5" y="6" width="19" height="12" rx="2.5"/><path d="M6.5 10h.01M10 10h.01M13.5 10h.01M17 10h.01M6.5 13.5h.01M10 13.5h.01M13.5 13.5h.01M17 13.5h.01M8 16.5h8"/>',
    "info": '<circle cx="12" cy="12" r="9"/><path d="M12 11v6"/><path d="M12 7.5h.01"/>',
    "globe": '<circle cx="12" cy="12" r="9"/><path d="M3 12h18"/><path d="M12 3a15 15 0 0 1 0 18 15 15 0 0 1 0-18z"/>',
    "eye": '<path d="M2.5 12S6 5.5 12 5.5 21.5 12 21.5 12 18 18.5 12 18.5 2.5 12 2.5 12z"/><circle cx="12" cy="12" r="3"/>',
    "wifi-off": '<path d="M3 3l18 18"/><path d="M8.5 15.5a5 5 0 0 1 7 0"/><path d="M5 12a10 10 0 0 1 4-2.3"/><path d="M15 9.7A10 10 0 0 1 19 12"/><path d="M2 8.8A15 15 0 0 1 7 6"/><path d="M17 6a15 15 0 0 1 5 2.8"/><path d="M12 19h.01"/>',
    "palette": '<circle cx="12" cy="12" r="9"/><circle cx="8" cy="10" r="1"/><circle cx="12" cy="7.5" r="1"/><circle cx="16" cy="10" r="1"/><path d="M12 21a3 3 0 0 1 0-6c2 0 2-2 4-2a4 4 0 0 1 4 4"/>',
    "sparkles": '<path d="M12 3l1.7 4.6L18 9.3l-4.3 1.7L12 15.6l-1.7-4.6L6 9.3l4.3-1.7z"/><path d="M18.5 15.5l.8 2.2 2.2.8-2.2.8-.8 2.2-.8-2.2-2.2-.8 2.2-.8z"/>',
    "external": '<path d="M14 4h6v6"/><path d="M20 4 10 14"/><path d="M19 13.5V19a1.5 1.5 0 0 1-1.5 1.5h-13A1.5 1.5 0 0 1 3 19V6a1.5 1.5 0 0 1 1.5-1.5H10"/>',
    "lock": '<rect x="4.5" y="10" width="15" height="10.5" rx="2.5"/><path d="M8 10V7.5a4 4 0 0 1 8 0V10"/>',
    "refresh": '<path d="M20 11a8 8 0 1 0-2.3 5.7"/><path d="M20 4v7h-7"/>',
}


def _icon(name: str, size: int = 18) -> str:
    path = _ICONS.get(name, _ICONS["globe"])
    return (
        f'<svg width="{size}" height="{size}" viewBox="0 0 24 24" fill="none" '
        f'stroke="currentColor" stroke-width="1.8" stroke-linecap="round" '
        f'stroke-linejoin="round" aria-hidden="true">{path}</svg>'
    )


def _logo_svg(size: int = 32, accent: dict[str, str] | None = None) -> str:
    palette = accent or ACCENTS[DEFAULT_ACCENT]
    gradient_id = f"vela-logo-{size}"
    return f"""<svg width="{size}" height="{size}" viewBox="0 0 64 64" fill="none" xmlns="http://www.w3.org/2000/svg" aria-hidden="true">
<defs><linearGradient id="{gradient_id}" x1="6" y1="4" x2="58" y2="62" gradientUnits="userSpaceOnUse">
<stop stop-color="{palette["from"]}"/><stop offset="1" stop-color="{palette["to"]}"/></linearGradient></defs>
<rect x="2" y="2" width="60" height="60" rx="17" fill="url(#{gradient_id})"/>
<path d="M18.5 21.5 32 46l13.5-24.5" stroke="#ffffff" stroke-width="5.5" stroke-linecap="round" stroke-linejoin="round"/>
<circle cx="47" cy="16.5" r="3.2" fill="#ffffff" opacity="0.92"/>
</svg>"""


def _favicon_data_uri(accent: dict[str, str]) -> str:
    svg = (
        '<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 64 64">'
        f'<rect width="64" height="64" rx="15" fill="{accent["from"]}"/>'
        '<path d="M18 21 32 46l14-25" stroke="#fff" stroke-width="6" '
        'stroke-linecap="round" stroke-linejoin="round" fill="none"/></svg>'
    )
    return "data:image/svg+xml," + quote(svg, safe="")


SUGGESTED_LINKS: list[tuple[str, str]] = [
    ("GitHub", "https://github.com"),
    ("Wikipedia", "https://en.wikipedia.org"),
    ("DuckDuckGo", "https://duckduckgo.com"),
    ("Hacker News", "https://news.ycombinator.com"),
    ("Arena AI", "https://arena.ai"),
    ("MDN Web Docs", "https://developer.mozilla.org"),
    ("YouTube", "https://www.youtube.com"),
    ("Reddit", "https://www.reddit.com"),
]

SHORTCUTS: list[tuple[str, list[tuple[str, str]]]] = [
    (
        "Tabs & windows",
        [
            ("Ctrl + T", "New tab"),
            ("Ctrl + W", "Close tab"),
            ("Ctrl + Shift + T", "Reopen closed tab"),
            ("Ctrl + Tab", "Next tab"),
            ("Ctrl + Shift + Tab", "Previous tab"),
            ("Alt + 1 … 9", "Jump to tab"),
            ("Ctrl + N", "New window"),
            ("Ctrl + Shift + N", "Private window"),
        ],
    ),
    (
        "Navigation",
        [
            ("Ctrl + L", "Focus address bar"),
            ("Alt + ←", "Back"),
            ("Alt + →", "Forward"),
            ("Ctrl + R", "Reload"),
            ("Ctrl + Shift + R", "Hard reload"),
            ("Alt + Home", "Go home"),
            ("Esc", "Stop loading"),
        ],
    ),
    (
        "Tools",
        [
            ("Ctrl + F", "Find in page"),
            ("Ctrl + D", "Bookmark this page"),
            ("Ctrl + S", "Save page"),
            ("Ctrl + P", "Print / save as PDF"),
            ("Ctrl + U", "View page source"),
            ("Ctrl + Shift + O", "Bookmarks"),
            ("Ctrl + H", "History"),
            ("Ctrl + J", "Downloads"),
            ("Ctrl + ,", "Settings"),
            ("Ctrl + Shift + I", "Immersive mode"),
        ],
    ),
    (
        "View",
        [
            ("Ctrl + +", "Zoom in"),
            ("Ctrl + -", "Zoom out"),
            ("Ctrl + 0", "Reset zoom for this site"),
            ("Ctrl + Shift + B", "Bookmarks bar"),
            ("F11", "Fullscreen"),
            ("Ctrl + Q", "Quit Vela"),
        ],
    ),
]

ACTIVE_PAGE_KEY = {
    "start": "home",
    "bookmarks": "bookmarks",
    "history": "history",
    "downloads": "downloads",
    "settings": "settings",
}


# ---------------------------------------------------------------------------
# Page context
# ---------------------------------------------------------------------------


@dataclass
class PageContext:
    page: str = "start"
    settings: dict[str, Any] = field(default_factory=lambda: dict(DEFAULT_SETTINGS))
    bookmarks: list[dict[str, Any]] = field(default_factory=list)
    history: list[dict[str, Any]] = field(default_factory=list)
    downloads: list[dict[str, Any]] = field(default_factory=list)
    version: str = VERSION
    toolkit: str = ""
    private: bool = False
    preview: bool = False
    error: dict[str, str] | None = None
    download_dir: str = ""
    engine: str = ""
    data_dir: str = ""
    config_dir: str = ""
    source: str = ""
    source_url: str = ""

    @property
    def search_engine(self) -> str:
        engine = str(self.settings.get("search_engine", DEFAULT_SEARCH_ENGINE))
        return engine if engine in SEARCH_ENGINES else DEFAULT_SEARCH_ENGINE

    @property
    def engine_label(self) -> str:
        return SEARCH_ENGINES[self.search_engine]["label"]

    @property
    def accent(self) -> dict[str, str]:
        return _accent_hex(self.settings.get("accent", DEFAULT_ACCENT))


# ---------------------------------------------------------------------------
# Stylesheet
# ---------------------------------------------------------------------------

_CSS = r"""
:root{
  --bg:#07080d; --panel:#0c0f17; --panel-2:#11151f; --panel-3:#161b27;
  --line:#1d2331; --line-strong:#2b3447; --text:#e8edf7; --muted:#8b95ab; --muted-2:#616c82;
  --a1:__A1__; --a2:__A2__; --a1-soft:__A1_SOFT__; --a2-soft:__A2_SOFT__; --a1-line:__A1_LINE__;
  --radius:16px; --shadow:0 22px 55px rgba(0,0,0,.48);
}
*{box-sizing:border-box}
html{height:100%}
body{
  margin:0;min-height:100%;color:var(--text);font-size:14px;line-height:1.5;
  font-family:system-ui,-apple-system,"Segoe UI","Inter",Ubuntu,Cantarell,"Noto Sans",sans-serif;
  background:
    radial-gradient(920px 520px at 10% -10%,var(--a1-soft),transparent 62%),
    radial-gradient(820px 480px at 102% -4%,var(--a2-soft),transparent 58%),
    var(--bg);
  -webkit-font-smoothing:antialiased;text-rendering:optimizeLegibility;
}
::selection{background:var(--a1);color:#04121c}
a{color:inherit;text-decoration:none}
button,input{font:inherit;color:inherit}
button{cursor:pointer}
svg{display:block}
::-webkit-scrollbar{width:10px;height:10px}
::-webkit-scrollbar-track{background:transparent}
::-webkit-scrollbar-thumb{background:#232c3d;border-radius:99px;border:3px solid transparent;background-clip:content-box}
::-webkit-scrollbar-thumb:hover{background:#33405a;background-clip:content-box}

.app{display:flex;min-height:100vh}

/* ---------------------------------------------------------------- sidebar */
.sidebar{
  width:236px;flex:0 0 236px;height:100vh;position:sticky;top:0;display:flex;flex-direction:column;
  gap:24px;padding:24px 16px 20px;border-right:1px solid var(--line);
  background:linear-gradient(180deg,rgba(15,19,29,.9),rgba(7,8,13,.62));
}
.brand{display:flex;align-items:center;gap:11px;padding:2px 8px}
.brand svg{width:33px;height:33px;filter:drop-shadow(0 8px 18px var(--a1-soft))}
.brand-name{font-size:16px;font-weight:700;letter-spacing:.2px;line-height:1.15}
.brand-name small{display:block;font-size:9.5px;font-weight:600;letter-spacing:.18em;text-transform:uppercase;color:var(--muted-2)}
.nav{display:flex;flex-direction:column;gap:3px}
.nav a{display:flex;align-items:center;gap:11px;padding:9px 11px;border-radius:11px;color:#a7b1c5;font-weight:520;transition:background .15s,color .15s}
.nav a svg{width:17px;height:17px;opacity:.72;flex:0 0 auto}
.nav a:hover{background:rgba(255,255,255,.045);color:#fff}
.nav a.active{color:#fff;background:linear-gradient(135deg,var(--a1-soft),var(--a2-soft));box-shadow:inset 0 0 0 1px rgba(255,255,255,.055)}
.nav a.active svg{opacity:1;color:var(--a1)}
.nav .badge{margin-left:auto;font-size:10px;font-weight:600;color:var(--muted);background:rgba(255,255,255,.06);padding:1px 7px;border-radius:20px}
.sidebar-foot{margin-top:auto;display:flex;flex-direction:column;gap:12px;padding:0 6px}
.hint-line{font-size:10.5px;line-height:1.9;color:var(--muted-2)}
.hint-line b{color:var(--muted);font-weight:600}
.private-pill{display:inline-flex;align-items:center;gap:7px;align-self:flex-start;font-size:10.5px;font-weight:600;letter-spacing:.04em;color:#c4b5fd;background:rgba(167,139,250,.12);border:1px solid rgba(167,139,250,.3);padding:4px 9px;border-radius:99px}
.private-pill svg{width:12px;height:12px}
.version-line{font-size:10px;color:var(--muted-2);letter-spacing:.04em}

/* ------------------------------------------------------------------- main */
.main{flex:1;min-width:0;width:100%;max-width:1220px;margin:0 auto;padding:32px 42px 64px}
.topline{display:flex;align-items:center;justify-content:space-between;gap:16px;color:var(--muted);font-size:12px}
.topline .date{letter-spacing:.02em}
.topline .clock{font-variant-numeric:tabular-nums;font-weight:600;color:#c5cdde;font-size:13px}
.greeting{font-size:clamp(26px,3.2vw,36px);font-weight:750;letter-spacing:-.8px;line-height:1.14;margin:14px 0 6px}
.greeting span{background:linear-gradient(115deg,var(--a1),var(--a2));-webkit-background-clip:text;background-clip:text;color:transparent}
.subline{color:var(--muted);font-size:14px}
.subline b{color:#c3cbdd;font-weight:600}

/* ----------------------------------------------------------------- search */
.search-wrap{margin:26px 0 0;max-width:780px}
.search{display:flex;align-items:center;gap:12px;padding:7px 9px 7px 18px;border-radius:18px;border:1px solid var(--line-strong);background:linear-gradient(180deg,rgba(23,28,41,.96),rgba(12,15,23,.96));box-shadow:var(--shadow);transition:border-color .18s,box-shadow .18s}
.search:focus-within{border-color:var(--a1-line);box-shadow:var(--shadow),0 0 0 4px var(--a1-soft)}
.search .search-icon{color:var(--muted-2);flex:0 0 auto}
.search input{flex:1;min-width:0;background:none;border:0;outline:0;font-size:15.5px;padding:10px 2px}
.search input::placeholder{color:#5d687e}
.search button{flex:0 0 auto;width:42px;height:42px;border:0;border-radius:13px;display:grid;place-items:center;color:#05121b;background:linear-gradient(135deg,var(--a1),var(--a2));box-shadow:0 10px 24px var(--a1-soft);transition:transform .15s,filter .15s}
.search button:hover{transform:translateY(-1px);filter:brightness(1.06)}
.search-hint{display:flex;align-items:center;gap:7px;flex-wrap:wrap;margin:10px 2px 0;font-size:11.5px;color:var(--muted-2)}
.search-hint kbd{font-size:10px}
.engine-pill{display:inline-flex;align-items:center;gap:5px;color:var(--a1);font-weight:600}
.engine-pill:hover{text-decoration:underline}

/* ---------------------------------------------------------------- sections */
.section{margin-top:34px}
.section-head{display:flex;align-items:baseline;justify-content:space-between;gap:12px;margin-bottom:13px}
.section-head h2{font-size:11px;font-weight:650;letter-spacing:.17em;text-transform:uppercase;color:var(--muted);margin:0}
.section-head a{font-size:12px;color:var(--a1);font-weight:550}
.section-head a:hover{text-decoration:underline}
.grid{display:grid;grid-template-columns:repeat(auto-fill,minmax(158px,1fr));gap:11px}
.tile{display:flex;align-items:center;gap:11px;padding:12px;border-radius:14px;border:1px solid var(--line);background:rgba(17,21,31,.72);min-width:0;transition:transform .16s,border-color .16s,background .16s,box-shadow .16s}
.tile:hover{transform:translateY(-2px);border-color:var(--line-strong);background:rgba(24,30,43,.9);box-shadow:0 16px 32px rgba(0,0,0,.34)}
.tile .favicon{width:36px;height:36px;flex:0 0 36px}
.tile .meta{min-width:0;display:block}
.tile .title{display:block;font-size:12.5px;font-weight:600;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}
.tile .host{display:block;font-size:10.5px;color:var(--muted-2);white-space:nowrap;overflow:hidden;text-overflow:ellipsis;margin-top:1px}
.favicon{display:grid;place-items:center;border-radius:11px;font-size:14px;font-weight:700;color:#05121b;background:linear-gradient(135deg,var(--a1),var(--a2));box-shadow:0 8px 18px var(--a1-soft);letter-spacing:0}
.note{font-size:11px;color:var(--muted-2);margin:11px 2px 0}

.columns{display:grid;grid-template-columns:1fr 1fr;gap:18px;margin-top:22px}
.card{border-radius:var(--radius);border:1px solid var(--line);background:rgba(13,16,24,.72);overflow:hidden}
.card-head{display:flex;align-items:center;justify-content:space-between;gap:10px;padding:14px 16px 8px}
.card-head h3{margin:0;font-size:11px;font-weight:650;letter-spacing:.14em;text-transform:uppercase;color:var(--muted)}
.card-head a{font-size:11.5px;color:var(--a1)}
.rows{display:flex;flex-direction:column;gap:1px;padding:2px 7px 9px}

.row{display:flex;align-items:center;gap:10px;padding:8px;border-radius:10px;min-width:0;transition:background .13s}
.row:hover{background:rgba(255,255,255,.045)}
.row-link{display:flex;align-items:center;gap:10px;min-width:0;flex:1}
.row .favicon{width:26px;height:26px;flex:0 0 26px;border-radius:8px;font-size:11px;box-shadow:none}
.row .meta{min-width:0;flex:1;display:block}
.row .title{display:block;font-size:12.5px;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}
.row .url{display:block;font-size:10.5px;color:var(--muted-2);white-space:nowrap;overflow:hidden;text-overflow:ellipsis}
.row .time{font-size:10.5px;color:var(--muted-2);white-space:nowrap;font-variant-numeric:tabular-nums}
.row .row-action{flex:0 0 auto;display:grid;place-items:center;width:26px;height:26px;border:0;border-radius:8px;background:none;color:var(--muted-2);opacity:0;transition:.13s}
.row:hover .row-action{opacity:1}
.row .row-action:hover{color:#fda4af;background:rgba(251,113,133,.12)}
.row .row-action.arrow:hover{color:var(--a1);background:var(--a1-soft)}

.stats{display:grid;grid-template-columns:repeat(3,1fr);gap:11px;margin-top:22px}
.stat{padding:14px 16px;border-radius:14px;border:1px solid var(--line);background:linear-gradient(135deg,rgba(20,25,37,.8),rgba(11,14,21,.7))}
.stat b{display:block;font-size:22px;font-weight:700;letter-spacing:-.4px;font-variant-numeric:tabular-nums}
.stat span{font-size:10.5px;color:var(--muted-2);letter-spacing:.1em;text-transform:uppercase}

/* --------------------------------------------------------------- subpages */
.page-head{display:flex;align-items:flex-start;justify-content:space-between;gap:18px;margin-bottom:20px}
.page-head h1{font-size:26px;font-weight:730;letter-spacing:-.5px;margin:0 0 5px}
.page-head p{margin:0;color:var(--muted);font-size:12.5px}
.page-head .actions{display:flex;gap:8px;flex-wrap:wrap;justify-content:flex-end}
.eyebrow{font-size:10px;letter-spacing:.2em;text-transform:uppercase;color:var(--muted-2);margin-bottom:7px}
.btn{display:inline-flex;align-items:center;gap:7px;padding:8px 12px;border-radius:10px;border:1px solid var(--line-strong);background:rgba(255,255,255,.03);color:#cfd7e6;font-size:12px;font-weight:550;transition:.14s;white-space:nowrap}
.btn svg{width:14px;height:14px}
.btn:hover{background:rgba(255,255,255,.07);color:#fff;border-color:#38455f}
.btn.primary{border-color:transparent;background:linear-gradient(135deg,var(--a1),var(--a2));color:#05121b;font-weight:700}
.btn.primary:hover{filter:brightness(1.05)}
.btn.danger:hover{border-color:rgba(251,113,133,.45);color:#fda4af;background:rgba(251,113,133,.1)}
.btn.ghost{background:none}

.filter{display:flex;align-items:center;gap:10px;max-width:430px;margin-bottom:16px;padding:0 13px;border-radius:11px;border:1px solid var(--line);background:rgba(17,21,31,.8)}
.filter:focus-within{border-color:var(--a1-line)}
.filter svg{width:15px;height:15px;color:var(--muted-2);flex:0 0 auto}
.filter input{flex:1;min-width:0;background:none;border:0;outline:0;padding:10px 0;font-size:13px}
.filter input::placeholder{color:#5d687e}

.list{border-radius:var(--radius);border:1px solid var(--line);background:rgba(13,16,24,.68);padding:7px}
.day{margin-bottom:16px}
.day:last-child{margin-bottom:0}
.day h3{font-size:10.5px;font-weight:650;letter-spacing:.14em;text-transform:uppercase;color:var(--muted);margin:0 0 6px;padding-left:4px}
.day .list{padding:5px}
.day .row{padding:8px 9px}

.empty{border:1px dashed var(--line-strong);border-radius:var(--radius);padding:40px 22px;text-align:center;color:var(--muted);background:rgba(13,16,24,.36)}
.empty .empty-icon{width:46px;height:46px;border-radius:14px;display:grid;place-items:center;margin:0 auto 13px;color:var(--a1);background:linear-gradient(135deg,var(--a1-soft),var(--a2-soft));border:1px solid var(--a1-line)}
.empty h3{margin:0 0 6px;font-size:14px;color:#dbe3f0}
.empty p{margin:0 auto;font-size:12.5px;line-height:1.7;max-width:380px}
.empty .btn{margin-top:15px}

/* --------------------------------------------------------------- settings */
.settings{display:flex;flex-direction:column;gap:15px;max-width:880px}
.group{border-radius:var(--radius);border:1px solid var(--line);background:rgba(13,16,24,.7);overflow:hidden}
.group-head{padding:15px 18px 3px}
.group-head h2{display:flex;align-items:center;gap:8px;margin:0;font-size:12.5px;font-weight:650;letter-spacing:.01em}
.group-head h2 svg{width:15px;height:15px;color:var(--a1)}
.group-head p{margin:4px 0 0;font-size:11px;color:var(--muted-2)}
.group-body{padding:8px 18px 15px;display:flex;flex-direction:column}
.setting{display:flex;align-items:center;justify-content:space-between;gap:22px;padding:12px 0;border-top:1px solid rgba(255,255,255,.045)}
.setting:first-child{border-top:0;padding-top:6px}
.setting .label{font-size:12.5px;font-weight:560}
.setting .desc{font-size:11px;color:var(--muted-2);margin-top:2px;line-height:1.55;max-width:460px}
.setting .control{flex:0 0 auto;display:flex;align-items:center;gap:8px}
.toggle{position:relative;width:42px;height:24px;padding:0;border-radius:99px;border:1px solid var(--line-strong);background:rgba(255,255,255,.06);transition:.18s}
.toggle::after{content:"";position:absolute;top:2px;left:2px;width:17px;height:17px;border-radius:50%;background:#8b95ab;transition:.18s}
.toggle.on{border-color:transparent;background:linear-gradient(135deg,var(--a1),var(--a2))}
.toggle.on::after{left:20px;background:#fff}
.swatches{display:flex;gap:8px}
.swatch{width:24px;height:24px;padding:0;border-radius:8px;border:2px solid transparent;transition:.15s}
.swatch:hover{transform:scale(1.08)}
.swatch.on{border-color:#fff;box-shadow:0 0 0 3px rgba(255,255,255,.1)}
.seg{display:flex;gap:2px;padding:3px;border-radius:10px;border:1px solid var(--line);background:rgba(255,255,255,.035)}
.seg button{border:0;background:none;color:var(--muted);font-size:11.5px;font-weight:550;padding:5px 11px;border-radius:7px}
.seg button.on{background:rgba(255,255,255,.09);color:#fff}
.engine-grid{display:grid;grid-template-columns:repeat(auto-fill,minmax(148px,1fr));gap:8px;width:100%;padding-top:4px}
.engine{padding:10px 11px;border-radius:11px;border:1px solid var(--line);background:rgba(255,255,255,.02);text-align:left;transition:.14s}
.engine:hover{border-color:var(--line-strong);background:rgba(255,255,255,.05)}
.engine.on{border-color:var(--a1-line);background:linear-gradient(135deg,var(--a1-soft),transparent);box-shadow:0 0 0 1px var(--a1-soft)}
.engine .name{display:flex;align-items:center;justify-content:space-between;gap:6px;font-size:12px;font-weight:650}
.engine .dot{width:6px;height:6px;border-radius:50%;background:var(--a1);opacity:0}
.engine.on .dot{opacity:1}
.engine .hint{display:block;font-size:10px;color:var(--muted-2);margin-top:2px}
.input-row{display:flex;gap:7px;align-items:center;max-width:430px;width:100%}
.text-input{flex:1;min-width:0;padding:8px 11px;border-radius:9px;border:1px solid var(--line-strong);background:rgba(255,255,255,.035);outline:0;font-size:12px}
.text-input:focus{border-color:var(--a1)}
.path{display:block;max-width:430px;padding:6px 9px;border-radius:8px;border:1px solid var(--line);background:rgba(255,255,255,.03);color:var(--muted);font-family:ui-monospace,"JetBrains Mono",Menlo,Consolas,monospace;font-size:10.5px;word-break:break-all;line-height:1.6}
.inline-actions{display:flex;gap:7px;flex-wrap:wrap;padding-top:9px}

/* -------------------------------------------------------------- shortcuts */
.shortcut-grid{display:grid;grid-template-columns:1fr 1fr;gap:15px}
.kv{margin:0;padding:4px 16px 13px;display:flex;flex-direction:column}
.kv div{display:flex;align-items:center;justify-content:space-between;gap:16px;padding:9px 0;border-top:1px solid rgba(255,255,255,.045)}
.kv div:first-child{border-top:0}
.kv dt{font-size:12px;color:#c9d2e3}
.kv dd{margin:0;display:flex;gap:4px;flex-wrap:wrap;justify-content:flex-end}
kbd{display:inline-block;padding:2px 7px;border-radius:6px;border:1px solid var(--line-strong);border-bottom-width:2px;background:rgba(255,255,255,.05);font-family:ui-monospace,"JetBrains Mono",Menlo,monospace;font-size:10.5px;color:#d4dcea;line-height:1.5;white-space:nowrap}

/* ------------------------------------------------------------------ about */
.about-hero{display:flex;align-items:center;gap:18px;padding:22px;border-radius:18px;border:1px solid var(--line);background:linear-gradient(135deg,var(--a1-soft),rgba(13,16,24,.6) 60%);margin-bottom:15px}
.about-hero svg{width:64px;height:64px;filter:drop-shadow(0 12px 28px var(--a1-soft))}
.about-hero h1{margin:0;font-size:22px;letter-spacing:-.4px}
.about-hero p{margin:3px 0 0;color:var(--muted);font-size:12.5px}
.about-hero .ver{display:inline-block;margin-top:7px;font-size:10px;letter-spacing:.1em;text-transform:uppercase;color:var(--a1);border:1px solid var(--a1-line);background:var(--a1-soft);padding:2px 8px;border-radius:99px}
.facts{display:grid;grid-template-columns:repeat(2,1fr);gap:9px;margin-top:15px}
.fact{padding:12px 13px;border-radius:12px;border:1px solid var(--line);background:rgba(255,255,255,.02)}
.fact span{display:block;font-size:9.5px;letter-spacing:.14em;text-transform:uppercase;color:var(--muted-2);margin-bottom:3px}
.fact b{font-size:12px;font-weight:600;word-break:break-all}
.fact code{font-family:ui-monospace,"JetBrains Mono",Menlo,monospace;font-size:11px;color:#c5cee0;word-break:break-all}
.about-text{padding:15px 18px;border-radius:14px;border:1px solid var(--line);background:rgba(13,16,24,.6);color:var(--muted);font-size:12px;line-height:1.75;margin-top:15px}
.about-text b{color:#d6dded}

/* ------------------------------------------------------------------ error */
.error-wrap{min-height:74vh;display:grid;place-items:center;padding:20px 0}
.error-card{max-width:520px;width:100%;text-align:center;padding:38px 32px;border-radius:22px;border:1px solid var(--line);background:linear-gradient(180deg,rgba(19,24,36,.9),rgba(10,13,20,.92));box-shadow:var(--shadow)}
.error-icon{width:56px;height:56px;border-radius:16px;margin:0 auto 18px;display:grid;place-items:center;color:#fda4af;background:rgba(251,113,133,.1);border:1px solid rgba(251,113,133,.28)}
.error-code{font-size:9.5px;letter-spacing:.24em;text-transform:uppercase;color:var(--muted-2);margin-bottom:8px}
.error-card h1{font-size:22px;letter-spacing:-.4px;margin:0 0 9px}
.error-card p{color:var(--muted);font-size:12.5px;line-height:1.75;margin:0 auto 6px;max-width:400px}
.error-url{display:inline-block;max-width:100%;margin:12px 0 4px;padding:6px 11px;border-radius:8px;border:1px solid var(--line);background:rgba(0,0,0,.3);font-family:ui-monospace,Menlo,monospace;font-size:10.5px;color:var(--muted);word-break:break-all}
.error-actions{display:flex;gap:8px;justify-content:center;flex-wrap:wrap;margin-top:20px}
.error-search{margin-top:20px;display:flex;gap:7px;max-width:360px;margin-left:auto;margin-right:auto}
.error-search input{flex:1;min-width:0;padding:9px 12px;border-radius:9px;border:1px solid var(--line-strong);background:rgba(255,255,255,.035);outline:0;font-size:12px}
.error-search input:focus{border-color:var(--a1)}

/* ----------------------------------------------------------------- source */
.source-toolbar{display:flex;align-items:center;justify-content:space-between;gap:12px;margin-bottom:14px;flex-wrap:wrap}
.source-toolbar .actions{display:flex;gap:8px;flex-wrap:wrap}
.source-meta{color:var(--muted-2);font-size:11.5px;font-family:ui-monospace,SFMono-Regular,Menlo,monospace;word-break:break-all}
.source-code{margin:0;padding:18px 20px;border:1px solid var(--line);border-radius:14px;background:#0b0f17;color:#c8d3e6;font-family:ui-monospace,SFMono-Regular,Menlo,monospace;font-size:11.5px;line-height:1.65;overflow:auto;max-height:calc(100vh - 230px);white-space:pre;tab-size:2;box-shadow:inset 0 1px 0 rgba(255,255,255,.03)}
.source-code::selection{background:var(--a1-soft)}

/* ------------------------------------------------------------------ toast */
.toast{position:fixed;left:50%;bottom:24px;transform:translate(-50%,14px);opacity:0;pointer-events:none;padding:10px 16px;border-radius:12px;border:1px solid var(--line-strong);background:#151b28;color:#e8edf7;font-size:12px;box-shadow:0 20px 44px rgba(0,0,0,.5);transition:.2s;z-index:60;max-width:82vw}
.toast.show{opacity:1;transform:translate(-50%,0)}

/* ---------------------------------------------------------------- motion */
@keyframes rise{from{opacity:0;transform:translateY(7px)}to{opacity:1;transform:none}}
.main > *{animation:rise .32s ease both}
.main > *:nth-child(2){animation-delay:.03s}
.main > *:nth-child(3){animation-delay:.06s}
.main > *:nth-child(4){animation-delay:.09s}
.main > *:nth-child(5){animation-delay:.12s}

/* -------------------------------------------------------------- responsive */
@media (max-width:940px){
  .app{flex-direction:column}
  .sidebar{width:auto;flex:0 0 auto;height:auto;position:static;flex-direction:row;align-items:center;gap:14px;padding:11px 15px;border-right:0;border-bottom:1px solid var(--line)}
  .brand{padding:0;flex:0 0 auto}
  .brand svg{width:27px;height:27px}
  .brand-name{font-size:14px}
  .brand-name small{display:none}
  .nav{flex:1;flex-direction:row;gap:2px;overflow-x:auto;padding-bottom:1px}
  .nav a{padding:7px 9px;white-space:nowrap;font-size:12px}
  .nav a svg{width:15px;height:15px}
  .nav .badge{display:none}
  .sidebar-foot{margin:0;flex-direction:row;align-items:center;gap:8px;padding:0}
  .hint-line,.version-line{display:none}
  .private-pill{white-space:nowrap}
  .main{padding:24px 20px 48px}
}
@media (max-width:660px){
  .columns,.shortcut-grid,.facts{grid-template-columns:1fr}
  .stats{grid-template-columns:1fr 1fr}
  .grid{grid-template-columns:repeat(auto-fill,minmax(136px,1fr))}
  .page-head{flex-direction:column;align-items:stretch}
  .page-head .actions{justify-content:flex-start}
  .greeting{letter-spacing:-.5px}
  .nav a span.nav-text{display:none}
  .nav a{padding:8px}
}
@media (prefers-reduced-motion:reduce){
  *{animation:none!important;transition:none!important}
}
"""

_SHARED_JS = r"""
(function(){
  "use strict";
  var PREVIEW = __PREVIEW__;
  var toastEl = document.getElementById("toast");
  var toastTimer = null;

  function toast(message){
    if(!toastEl){ return; }
    toastEl.textContent = message;
    toastEl.classList.add("show");
    clearTimeout(toastTimer);
    toastTimer = setTimeout(function(){ toastEl.classList.remove("show"); }, 2200);
  }

  var PREVIEW_PAGES = {
    "vela://start":"index.html",
    "vela://bookmarks":"bookmarks.html",
    "vela://history":"history.html",
    "vela://downloads":"downloads.html",
    "vela://settings":"settings.html",
    "vela://shortcuts":"shortcuts.html",
    "vela://about":"about.html",
    "vela://source":"source.html",
    "vela://error":"error.html"
  };

  function go(target){
    if(!target){ return; }
    if(PREVIEW){
      var page = target.split("?")[0];
      if(PREVIEW_PAGES[page]){ window.location.href = PREVIEW_PAGES[page]; return; }
      toast("Preview only — Vela would run " + target);
      return;
    }
    window.location.href = target;
  }
  window.velaGo = go;

  document.addEventListener("click", function(event){
    var confirmButton = event.target.closest("[data-vela-confirm]");
    if(confirmButton){
      event.preventDefault();
      if(confirmButton.dataset.armed === "1"){
        confirmButton.dataset.armed = "0";
        go(confirmButton.dataset.velaConfirm);
        return;
      }
      confirmButton.dataset.armed = "1";
      confirmButton.dataset.original = confirmButton.textContent;
      confirmButton.textContent = confirmButton.dataset.confirmLabel || "Click again to confirm";
      setTimeout(function(){
        if(confirmButton.dataset.armed === "1"){
          confirmButton.dataset.armed = "0";
          confirmButton.textContent = confirmButton.dataset.original || "Confirm";
        }
      }, 4000);
      return;
    }
    var link = event.target.closest("[data-vela]");
    if(link){
      event.preventDefault();
      go(link.dataset.vela);
    }
  });

  document.querySelectorAll("form[data-vela-search]").forEach(function(form){
    form.addEventListener("submit", function(event){
      event.preventDefault();
      var input = form.querySelector("input");
      var value = input ? (input.value || "").trim() : "";
      if(!value){ return; }
      go("vela://go?q=" + encodeURIComponent(value));
    });
  });

  document.querySelectorAll("[data-setting-save]").forEach(function(button){
    button.addEventListener("click", function(){
      var key = button.dataset.settingSave;
      var input = document.querySelector('[data-setting-input="' + key + '"]');
      var value = input ? (input.value || "").trim() : "";
      go("vela://set-setting?key=" + encodeURIComponent(key) + "&value=" + encodeURIComponent(value));
    });
  });

  document.querySelectorAll("[data-setting-input]").forEach(function(input){
    input.addEventListener("keydown", function(event){
      if(event.key !== "Enter"){ return; }
      event.preventDefault();
      var button = document.querySelector('[data-setting-save="' + input.dataset.settingInput + '"]');
      if(button){ button.click(); }
    });
  });

  document.querySelectorAll("[data-filter]").forEach(function(input){
    var root = document.querySelector(input.dataset.filter);
    if(!root){ return; }
    input.addEventListener("input", function(){
      var query = (input.value || "").trim().toLowerCase();
      var visible = 0;
      root.querySelectorAll("[data-searchable]").forEach(function(row){
        var match = row.dataset.searchable.toLowerCase().indexOf(query) !== -1;
        row.hidden = !match;
        if(match){ visible += 1; }
      });
      root.querySelectorAll("[data-day-group]").forEach(function(group){
        group.hidden = !group.querySelector("[data-searchable]:not([hidden])");
      });
      var empty = root.querySelector("[data-filter-empty]");
      if(empty){ empty.hidden = visible > 0; }
    });
  });

  function updateClock(){
    var now = new Date();
    var clock = document.getElementById("clock");
    if(clock){
      clock.textContent = now.toLocaleTimeString([], {hour:"2-digit", minute:"2-digit"});
    }
    var greeting = document.getElementById("greeting");
    if(greeting && greeting.dataset.greeting === "auto"){
      var hour = now.getHours();
      var text = "Good evening";
      if(hour < 5){ text = "Still up"; }
      else if(hour < 12){ text = "Good morning"; }
      else if(hour < 17){ text = "Good afternoon"; }
      greeting.textContent = text;
    }
    var date = document.getElementById("today");
    if(date){
      date.textContent = now.toLocaleDateString([], {weekday:"long", month:"long", day:"numeric"});
    }
  }
  updateClock();
  setInterval(updateClock, 15000);

  var sourceBlock = document.getElementById("page-source");
  if(sourceBlock){
    sourceBlock.addEventListener("click", function(){
      var range = document.createRange();
      range.selectNodeContents(sourceBlock);
      var selection = window.getSelection();
      if(selection){
        selection.removeAllRanges();
        selection.addRange(range);
      }
    });
  }

  if(!PREVIEW){
    var focusTarget = document.querySelector("[data-autofocus]");
    if(focusTarget){ setTimeout(function(){ focusTarget.focus(); }, 60); }
  }
})();
"""


# ---------------------------------------------------------------------------
# Shell
# ---------------------------------------------------------------------------


def _nav_item(page: str, active: str, label: str, icon: str, badge: str = "") -> str:
    classes = "active" if page == active else ""
    badge_html = f'<span class="badge">{_e(badge)}</span>' if badge else ""
    return (
        f'<a class="{classes}" data-vela="vela://{page}" href="#">'
        f'{_icon(icon)}<span class="nav-text">{_e(label)}</span>{badge_html}</a>'
    )


def _sidebar(ctx: PageContext) -> str:
    active = ACTIVE_PAGE_KEY.get(ctx.page, "")
    history_count = _count(len(ctx.history))
    badges = {
        "bookmarks": _count(len(ctx.bookmarks)) if ctx.bookmarks else "",
        "history": history_count if ctx.history else "",
        "downloads": _count(len([d for d in ctx.downloads if d.get("state") == "in_progress"])) or "",
    }
    private_pill = (
        '<span class="private-pill">' + _icon("eye", 12) + "Private session</span>"
        if ctx.private
        else ""
    )
    return f"""<aside class="sidebar">
  <a class="brand" data-vela="vela://start" href="#" aria-label="Vela home">
    <span class="brand-logo">{_logo_svg(33, ctx.accent)}</span>
    <span class="brand-name">Vela<small>Browser</small></span>
  </a>
  <nav class="nav">
    {_nav_item("start", active, "Home", "home")}
    {_nav_item("bookmarks", active, "Bookmarks", "bookmark", badges["bookmarks"])}
    {_nav_item("history", active, "History", "clock", badges["history"])}
    {_nav_item("downloads", active, "Downloads", "download", badges["downloads"])}
    {_nav_item("settings", active, "Settings", "settings")}
  </nav>
  <div class="sidebar-foot">
    {private_pill}
    <div class="hint-line">
      <b>Ctrl + T</b> new tab<br />
      <b>Ctrl + L</b> address bar<br />
      <b>Ctrl + F</b> find in page
    </div>
    <div class="version-line">Vela {_e(ctx.version)} · Linux</div>
  </div>
</aside>"""


def _shell(ctx: PageContext, title: str, content: str) -> str:
    accent = ctx.accent
    css = (
        _CSS.replace("__A1__", accent["from"])
        .replace("__A2__", accent["to"])
        .replace("__A1_SOFT__", hex_to_rgba(accent["from"], 0.12))
        .replace("__A2_SOFT__", hex_to_rgba(accent["to"], 0.12))
        .replace("__A1_LINE__", hex_to_rgba(accent["from"], 0.55))
    )
    js = _SHARED_JS.replace("__PREVIEW__", "true" if ctx.preview else "false")
    favicon = _favicon_data_uri(accent)
    content = content.replace("__A1__", accent["from"]).replace("__A2__", accent["to"])
    return f"""<!DOCTYPE html>
<html lang="en">
<head>
<meta charset="utf-8" />
<meta name="viewport" content="width=device-width, initial-scale=1" />
<meta name="color-scheme" content="dark" />
<title>{_t(title)}</title>
<link rel="icon" href="{_e(favicon)}" />
<style>{css}</style>
</head>
<body class="page-{_e(ctx.page)}">
<div class="app">
{_sidebar(ctx)}
<main class="main">
{content}
</main>
</div>
<div id="toast" class="toast" role="status" aria-live="polite"></div>
<script>{js}</script>
</body>
</html>"""


# ---------------------------------------------------------------------------
# Building blocks
# ---------------------------------------------------------------------------


def _favicon(item: dict[str, Any]) -> str:
    title = str(item.get("title") or item.get("url") or "?")
    return f'<span class="favicon">{_t(initial_of(title))}</span>'


def _bookmark_row(item: dict[str, Any], *, show_remove: bool = True) -> str:
    url = str(item.get("url", ""))
    title = str(item.get("title") or url)
    searchable = _e(f"{title} {url}")
    remove = (
        f'<button class="row-action" data-vela="{_e(build_vela_url("remove-bookmark", url=url))}" '
        f'title="Remove bookmark" aria-label="Remove bookmark">{_icon("x", 14)}</button>'
        if show_remove
        else ""
    )
    return f"""<div class="row" data-searchable="{searchable}">
  <a class="row-link" data-vela="{_e(build_vela_url("open", url=url))}" href="{_e(url)}">
    {_favicon(item)}
    <span class="meta"><span class="title">{_t(title)}</span><span class="url">{_t(pretty_url(url))}</span></span>
  </a>
  {remove}
</div>"""


def _history_row(item: dict[str, Any], *, show_remove: bool = True) -> str:
    url = str(item.get("url", ""))
    title = str(item.get("title") or url)
    searchable = _e(f"{title} {url}")
    remove = (
        f'<button class="row-action" data-vela="{_e(build_vela_url("delete-history", url=url))}" '
        f'title="Remove from history" aria-label="Remove from history">{_icon("x", 14)}</button>'
        if show_remove
        else ""
    )
    return f"""<div class="row" data-searchable="{searchable}">
  <a class="row-link" data-vela="{_e(build_vela_url("open", url=url))}" href="{_e(url)}">
    {_favicon(item)}
    <span class="meta"><span class="title">{_t(title)}</span><span class="url">{_t(pretty_url(url))}</span></span>
  </a>
  <span class="time">{_t(format_time(int(item.get("visited_at", 0))))}</span>
  {remove}
</div>"""


def _download_row(item: dict[str, Any]) -> str:
    download_id = int(item.get("id", 0))
    state = str(item.get("state", "completed"))
    state_labels = {
        "in_progress": "Downloading",
        "completed": "Completed",
        "interrupted": "Interrupted",
        "failed": "Failed",
        "cancelled": "Cancelled",
    }
    state_class = {"completed": "ok", "failed": "fail", "interrupted": "fail"}.get(state, "")
    received = int(item.get("received", 0) or 0)
    total = int(item.get("total", 0) or 0)
    percent = min(100, int(received / total * 100)) if total > 0 else 0
    size_text = human_size(received)
    if total > 0:
        size_text = f"{human_size(min(received, total))} of {human_size(total)}"
    progress = (
        f'<div class="progress"><span style="width:{percent}%"></span></div>'
        if state == "in_progress"
        else ""
    )
    path = str(item.get("path", ""))
    open_button = (
        f'<a class="btn ghost" data-vela="{_e(build_vela_url("open-download", path=path))}" href="#">'
        f'{_icon("arrow-up-right", 13)}Open</a>'
        if state == "completed"
        else ""
    )
    folder_button = (
        f'<a class="btn ghost" data-vela="{_e(build_vela_url("show-download", path=path))}" href="#" '
        f'title="Show in folder">{_icon("folder", 13)}</a>'
    )
    remove_button = (
        f'<button class="row-action" data-vela="{_e(build_vela_url("remove-download", id=download_id))}" '
        f'title="Remove from list" aria-label="Remove from list">{_icon("x", 14)}</button>'
    )
    return f"""<div class="dl" data-searchable="{_e(path)}">
  <span class="file-icon">{_icon("file", 18)}</span>
  <span class="meta">
    <span class="title">{_t(item.get("filename", "download"))}</span>
    <span class="url">{_t(size_text)}{(" · " + _t(pretty_url(str(item.get("url", ""))))) if item.get("url") else ""}</span>
    {progress}
  </span>
  <span class="state {state_class}">{_t(state_labels.get(state, state.title()))}</span>
  <span class="row-actions">{open_button}{folder_button}{remove_button}</span>
</div>"""


def _empty(icon: str, title: str, body: str, action: str = "") -> str:
    return f"""<div class="empty">
  <div class="empty-icon">{_icon(icon, 22)}</div>
  <h3>{_t(title)}</h3>
  <p>{_t(body)}</p>
  {action}
</div>"""


def _search_box(ctx: PageContext, *, placeholder: str = "", autofocus: bool = True) -> str:
    placeholder = placeholder or f"Search the web with {ctx.engine_label} or enter an address"
    focus = " data-autofocus" if autofocus else ""
    return f"""<div class="search-wrap">
  <form class="search" data-vela-search autocomplete="off">
    <span class="search-icon">{_icon("search", 19)}</span>
    <input type="text" name="q" placeholder="{_e(placeholder)}" spellcheck="false"{focus} aria-label="Search or enter address" />
    <button type="submit" aria-label="Search">{_icon("arrow-right", 19)}</button>
  </form>
  <div class="search-hint">
    <span>Press <kbd>Enter</kbd> to search with</span>
    <a class="engine-pill" data-vela="vela://settings" href="#">{_t(ctx.engine_label)} {_icon("arrow-up-right", 12)}</a>
  </div>
</div>"""


# ---------------------------------------------------------------------------
# Pages
# ---------------------------------------------------------------------------


def _start_page(ctx: PageContext) -> str:
    bookmarks = ctx.bookmarks[:8]
    if bookmarks:
        tiles = "".join(
            f"""<a class="tile" data-vela="{_e(build_vela_url("open", url=item.get("url", "")))}" href="{_e(item.get("url", ""))}">
  {_favicon(item)}
  <span class="meta"><span class="title">{_t(item.get("title") or item.get("url", ""))}</span>
  <span class="host">{_t(pretty_url(str(item.get("url", "")), 38))}</span></span>
</a>"""
            for item in bookmarks
        )
        grid_note = '<div class="note">Your quick links come from bookmarks — <b>Ctrl + D</b> adds the page you are on.</div>'
    else:
        tiles = "".join(
            f"""<a class="tile" data-vela="{_e(build_vela_url("open", url=url))}" href="{_e(url)}">
  <span class="favicon">{_t(initial_of(title))}</span>
  <span class="meta"><span class="title">{_t(title)}</span><span class="host">{_t(host_of(url))}</span></span>
</a>"""
            for title, url in SUGGESTED_LINKS
        )
        grid_note = '<div class="note">Popular places to get you started. Bookmark a page (<b>Ctrl + D</b>) to make this row yours.</div>'

    recent_bookmarks = ctx.bookmarks[:5]
    bookmark_rows = (
        "".join(_bookmark_row(item, show_remove=False) for item in recent_bookmarks)
        or '<div class="note" style="padding:6px 8px">No bookmarks yet. Press Ctrl + D on any page.</div>'
    )
    history_rows = (
        "".join(_history_row(item, show_remove=False) for item in ctx.history[:6])
        or '<div class="note" style="padding:6px 8px">Pages you visit will show up here.</div>'
    )
    completed = [d for d in ctx.downloads if d.get("state") == "completed"]
    visits = sum(int(item.get("count", 1)) for item in ctx.history)

    private_banner = (
        """<div class="page-head" style="margin-bottom:16px">
  <div><h1 style="font-size:21px">Private window</h1>
  <p>Pages you open here won't be added to history, and cookies disappear when the window closes.</p></div>
</div>"""
        if ctx.private
        else ""
    )

    return f"""{private_banner}
<div class="topline">
  <span class="date" id="today">Today</span>
  <span class="clock" id="clock">--:--</span>
</div>
<h1 class="greeting"><span id="greeting" data-greeting="auto">Welcome back</span></h1>
<div class="subline">Where to next{", quietly" if ctx.private else ""}?</div>

{_search_box(ctx)}

<div class="section">
  <div class="section-head">
    <h2>Quick links</h2>
    <a data-vela="vela://bookmarks" href="#">Manage bookmarks {_icon("arrow-right", 12)}</a>
  </div>
  <div class="grid">{tiles}</div>
  {grid_note}
</div>

<div class="columns">
  <section class="card">
    <div class="card-head"><h3>Recent bookmarks</h3><a data-vela="vela://bookmarks" href="#">View all</a></div>
    <div class="rows">{bookmark_rows}</div>
  </section>
  <section class="card">
    <div class="card-head"><h3>Recently visited</h3><a data-vela="vela://history" href="#">History</a></div>
    <div class="rows">{history_rows}</div>
  </section>
</div>

<div class="stats">
  <div class="stat"><b>{_t(_count(visits))}</b><span>Pages visited</span></div>
  <div class="stat"><b>{_t(_count(len(ctx.bookmarks)))}</b><span>Bookmarks</span></div>
  <div class="stat"><b>{_t(_count(len(completed)))}</b><span>Downloads</span></div>
</div>"""


def _bookmarks_page(ctx: PageContext) -> str:
    items = ctx.bookmarks
    rows = "".join(_bookmark_row(item) for item in items)
    body = (
        f'<div class="list" data-bookmark-list>{rows}</div>'
        if items
        else _empty(
            "bookmark",
            "No bookmarks yet",
            "Press Ctrl + D on any page to keep it here, or use the star in the address bar.",
            f'<a class="btn primary" data-vela="vela://start" href="#">{_icon("home", 14)}Go to start page</a>',
        )
    )
    filter_box = (
        f"""<div class="filter">{_icon("search", 15)}
  <input type="text" placeholder="Filter {len(items)} bookmarks" data-filter="#bookmark-region" aria-label="Filter bookmarks" />
</div>"""
        if items
        else ""
    )
    return f"""<div class="page-head">
  <div><div class="eyebrow">Library</div><h1>Bookmarks</h1>
  <p>{len(items)} saved {("page" if len(items) == 1 else "pages")} · saved locally on this machine</p></div>
  <div class="actions">
    <a class="btn" data-vela="vela://export-bookmarks" href="#">{_icon("download", 14)}Export</a>
    <a class="btn" data-vela="vela://start" href="#">{_icon("plus", 14)}Add</a>
  </div>
</div>
{filter_box}
<div id="bookmark-region">{body}</div>"""


def _history_page(ctx: PageContext) -> str:
    groups = _history_groups(ctx.history)
    if groups:
        rendered = "".join(
            f"""<section class="day" data-day-group>
  <h3>{_t(label)}</h3>
  <div class="list">{''.join(_history_row(item) for item in items)}</div>
</section>"""
            for label, items in groups
        )
        empty_note = '<div class="empty" data-filter-empty hidden><h3>No matches</h3><p>Try a different word.</p></div>'
        body = rendered + empty_note
    else:
        body = _empty(
            "clock",
            "Nothing here yet",
            "Pages you visit will be listed here so you can find them again. Private windows are never recorded.",
            f'<a class="btn primary" data-vela="vela://start" href="#">{_icon("home", 14)}Start browsing</a>',
        )
    filter_box = (
        f"""<div class="filter">{_icon("search", 15)}
  <input type="text" placeholder="Search your history" data-filter="#history-region" aria-label="Search history" />
</div>"""
        if groups
        else ""
    )
    clear = (
        f'<button type="button" class="btn danger" data-vela-confirm="{_e(build_vela_url("clear-history"))}" '
        f'data-confirm-label="Click again to clear">'
        f'{_icon("trash", 14)}Clear history</button>'
        if groups and not ctx.private
        else ""
    )
    total = sum(int(item.get("count", 1)) for item in ctx.history)
    return f"""<div class="page-head">
  <div><div class="eyebrow">Activity</div><h1>History</h1>
  <p>{_t(_count(total))} visits across {len(ctx.history)} {("page" if len(ctx.history) == 1 else "pages")}</p></div>
  <div class="actions">{clear}</div>
</div>
{filter_box}
<div id="history-region">{body}</div>"""


def _history_groups(items: Iterable[dict[str, Any]]) -> list[tuple[str, list[dict[str, Any]]]]:
    groups: dict[str, list[dict[str, Any]]] = {}
    for item in sorted(items, key=lambda row: int(row.get("visited_at", 0)), reverse=True)[:400]:
        groups.setdefault(format_day(int(item.get("visited_at", 0))), []).append(item)
    return list(groups.items())


def _downloads_page(ctx: PageContext) -> str:
    items = ctx.downloads
    active = [item for item in items if item.get("state") == "in_progress"]
    finished = [item for item in items if item.get("state") != "in_progress"]
    if items:
        active_block = (
            f"""<div class="section" style="margin-top:0">
  <div class="section-head"><h2>In progress</h2></div>
  <div class="list">{''.join(_download_row(item) for item in active)}</div>
</div>"""
            if active
            else ""
        )
        finished_block = (
            f"""<div class="section" style="margin-top:{'22px' if active else '0'}">
  <div class="section-head"><h2>Recent</h2><a data-vela="vela://clear-downloads" href="#">Clear list</a></div>
  <div class="list">{''.join(_download_row(item) for item in finished)}</div>
</div>"""
            if finished
            else ""
        )
        body = active_block + finished_block
    else:
        body = _empty(
            "download",
            "No downloads yet",
            "Files you download with Vela land in your Downloads folder and show up here.",
            f'<a class="btn primary" data-vela="vela://start" href="#">{_icon("home", 14)}Browse the web</a>',
        )
    return f"""<div class="page-head">
  <div><div class="eyebrow">Files</div><h1>Downloads</h1>
  <p>Saving to <code style="color:#c5cee0">{_t(ctx.download_dir or "~/Downloads")}</code></p></div>
  <div class="actions">
    <a class="btn" data-vela="vela://open-downloads-folder" href="#">{_icon("folder", 14)}Open folder</a>
  </div>
</div>
{body}"""


def _settings_page(ctx: PageContext) -> str:
    settings = ctx.settings
    engine = ctx.search_engine
    accent_key = str(settings.get("accent", DEFAULT_ACCENT))
    homepage = str(settings.get("homepage", "vela://start"))
    custom_home = homepage if homepage not in ("vela://start", "") else ""

    engine_cards = "".join(
        f"""<button type="button" class="engine {("on" if key == engine else "")}" data-vela="{_e(build_vela_url("set-setting", key="search_engine", value=key))}" >
  <span class="name">{_t(spec["label"])} <span class="dot"></span></span>
  <span class="hint">{_t(spec["hint"])}</span>
</button>"""
        for key, spec in SEARCH_ENGINES.items()
    )

    swatches = "".join(
        f"""<button type="button" class="swatch {("on" if key == accent_key else "")}"
  style="background:linear-gradient(135deg,{_e(spec["from"])},{_e(spec["to"])})"
  data-vela="{_e(build_vela_url("set-setting", key="accent", value=key))}"
  title="{_e(spec["label"])}" aria-label="{_e(spec["label"])} accent"></button>"""
        for key, spec in ACCENTS.items()
    )

    def toggle(key: str, label: str, description: str) -> str:
        enabled = bool(settings.get(key, False))
        return f"""<div class="setting">
  <div><div class="label">{_t(label)}</div><div class="desc">{_t(description)}</div></div>
  <div class="control">
    <button type="button" class="toggle {("on" if enabled else "")}"  aria-pressed="{("true" if enabled else "false")}"
      data-vela="{_e(build_vela_url("toggle-setting", key=key))}" aria-label="{_e(label)}"></button>
  </div>
</div>"""

    start_on = homepage in ("vela://start", "vela://")
    return f"""<div class="page-head">
  <div><div class="eyebrow">Preferences</div><h1>Settings</h1>
  <p>Everything is stored locally in <code style="color:#c5cee0">{_t(ctx.config_dir or "~/.config/vela")}</code></p></div>
</div>
<div class="settings">

  <section class="group">
    <div class="group-head"><h2>{_icon("palette")}Appearance</h2><p>Make Vela feel like yours.</p></div>
    <div class="group-body">
      <div class="setting">
        <div><div class="label">Accent colour</div><div class="desc">Tints the browser toolbar and these built-in pages.</div></div>
        <div class="control"><div class="swatches">{swatches}</div></div>
      </div>
      <div class="setting">
        <div><div class="label">Per-site zoom</div><div class="desc">Vela remembers zoom changes for each website. Reset them all here.</div></div>
        <div class="control">
          <button class="btn" type="button" data-vela="vela://reset-site-zoom">Reset all sites</button>
        </div>
      </div>
      {toggle("show_bookmarks_bar", "Show bookmarks bar", "A one-click row of bookmarks under the address bar.")}
      {toggle("restore_session", "Restore tabs on launch", "Reopen the tabs you had open when you last quit.")}
    </div>
  </section>

  <section class="group">
    <div class="group-head"><h2>{_icon("search")}Search</h2><p>Used for the address bar and the start page.</p></div>
    <div class="group-body">
      <div class="engine-grid">{engine_cards}</div>
    </div>
  </section>

  <section class="group">
    <div class="group-head"><h2>{_icon("home")}Home page</h2><p>Where new tabs and the Home button take you.</p></div>
    <div class="group-body">
      <div class="setting">
        <div><div class="label">New tab page</div><div class="desc">Use Vela's own start page, or load a site you love.</div></div>
        <div class="control">
          <div class="seg">
            <button type="button" class="{("on" if start_on else "")}" data-vela="{_e(build_vela_url("set-setting", key="homepage", value="vela://start"))}">Vela Start</button>
          </div>
        </div>
      </div>
      <div class="setting">
        <div><div class="label">Custom home page</div><div class="desc">Leave empty to use Vela Start. Accepts any https:// address.</div></div>
        <div class="control">
          <div class="input-row">
            <input class="text-input" type="text" data-setting-input="homepage" placeholder="https://example.com" value="{_e(custom_home)}" spellcheck="false" />
            <button class="btn" type="button" data-setting-save="homepage">Save</button>
          </div>
        </div>
      </div>
    </div>
  </section>

  <section class="group">
    <div class="group-head"><h2>{_icon("shield")}Privacy &amp; data</h2><p>Your history and settings never leave this machine.</p></div>
    <div class="group-body">
      {toggle("remember_history", "Remember browsing history", "Turn off to stop recording pages you visit.")}
      <div class="setting">
        <div><div class="label">Browsing data</div><div class="desc">Cookies, local storage and the page cache for all sites.</div></div>
        <div class="control">
          <button class="btn danger" type="button" data-vela-confirm="{_e(build_vela_url("clear-data"))}" data-confirm-label="Click again to clear">Clear browsing data</button>
        </div>
      </div>
      <div class="setting">
        <div><div class="label">Private window</div><div class="desc">Browse without saving history or cookies. Nothing is written to disk.</div></div>
        <div class="control">
          <button class="btn" type="button" data-vela="{_e(build_vela_url("private-window"))}">{_icon("eye", 14)}Open private window</button>
        </div>
      </div>
    </div>
  </section>

  <section class="group">
    <div class="group-head"><h2>{_icon("download")}Downloads</h2><p>Where Vela saves files from the web.</p></div>
    <div class="group-body">
      <div class="setting">
        <div><div class="label">Download folder</div><div class="desc"><span class="path">{_t(ctx.download_dir or "~/Downloads")}</span></div></div>
        <div class="control">
          <button class="btn" type="button" data-vela="{_e(build_vela_url("choose-download-dir"))}">{_icon("folder", 14)}Change</button>
        </div>
      </div>
      <div class="setting">
        <div><div class="label">Download list</div><div class="desc">Hide finished downloads from the Downloads page.</div></div>
        <div class="control">
          <button class="btn" type="button" data-vela-confirm="{_e(build_vela_url("clear-downloads"))}" data-confirm-label="Click again to clear">Clear list</button>
        </div>
      </div>
    </div>
  </section>

  <section class="group">
    <div class="group-head"><h2>{_icon("info")}About</h2><p>Vela {_e(ctx.version)} · native Linux build</p></div>
    <div class="group-body">
      <div class="setting">
        <div><div class="label">Keyboard shortcuts</div><div class="desc">Every shortcut in the app, in one place.</div></div>
        <div class="control"><a class="btn" data-vela="vela://shortcuts" href="#">View {_icon("arrow-right", 13)}</a></div>
      </div>
      <div class="setting">
        <div><div class="label">Reset preferences</div><div class="desc">Restore every setting to its default. Bookmarks and history are kept.</div></div>
        <div class="control">
          <button class="btn danger" type="button" data-vela-confirm="{_e(build_vela_url("reset-settings"))}" data-confirm-label="Click again to reset">Reset settings</button>
        </div>
      </div>
      <div class="inline-actions">
        <a class="btn" data-vela="vela://about" href="#">{_icon("info", 13)}About Vela</a>
        <a class="btn" data-vela="vela://start" href="#">{_icon("home", 13)}Start page</a>
      </div>
    </div>
  </section>
</div>"""


def _shortcuts_page(ctx: PageContext) -> str:
    cards = "".join(
        f"""<section class="group">
  <div class="group-head"><h2>{_icon("keyboard")}{_t(group)}</h2></div>
  <dl class="kv">
    {''.join(f'<div><dt>{_t(label)}</dt><dd><kbd>{_t(keys)}</kbd></dd></div>' for keys, label in rows)}
  </dl>
</section>"""
        for group, rows in SHORTCUTS
    )
    return f"""<div class="page-head">
  <div><div class="eyebrow">Reference</div><h1>Keyboard shortcuts</h1>
  <p>Vela is built to be driven from the keyboard.</p></div>
</div>
<div class="shortcut-grid">{cards}</div>"""


def _source_page(ctx: PageContext) -> str:
    source = ctx.source or ""
    url = ctx.source_url or ""
    size = len(source.encode("utf-8", "ignore"))
    copy_button = (
        '<button class="btn" type="button" data-vela="vela://copy-source">Copy source</button>'
        if source
        else ""
    )
    body = (
        f'<pre class="source-code" id="page-source" tabindex="0" aria-label="Page source">{_t(source)}</pre>'
        if source
        else '<div class="note">There is no source to show for this page.</div>'
    )
    return f"""<div class="page-head">
  <div><div class="eyebrow">Developer</div><h1>Page source</h1>
  <p>The live DOM exactly as the rendering engine sees it.</p></div>
</div>
<div class="source-toolbar">
  <span class="source-meta">{_t(url)} · {size:,} bytes</span>
  <div class="actions">
    {copy_button}
    {f'<a class="btn" data-vela="{_e(build_vela_url("open", url=url))}" href="#">{_icon("arrow-up-right", 14)}Open page</a>' if url else ""}
  </div>
</div>
{body}"""


def _about_page(ctx: PageContext) -> str:
    return f"""<div class="page-head">
  <div><div class="eyebrow">About</div><h1>About Vela</h1>
  <p>Version {_e(ctx.version)}</p></div>
</div>
<div class="about-hero">
  {_logo_svg(64, ctx.accent)}
  <div>
    <h1>Vela</h1>
    <p>{_t(APP_TAGLINE)}.</p>
    <span class="ver">Version {_e(ctx.version)}</span>
  </div>
</div>
<div class="facts">
  <div class="fact"><span>Rendering engine</span><b>{_t(ctx.engine or "WebKitGTK")}</b></div>
  <div class="fact"><span>Toolkit</span><b>{_t(ctx.toolkit or "GTK 3 + WebKit2GTK")}</b></div>
  <div class="fact"><span>Profile data</span><code>{_t(ctx.data_dir or "~/.local/share/vela")}</code></div>
  <div class="fact"><span>Settings</span><code>{_t(ctx.config_dir or "~/.config/vela")}</code></div>
  <div class="fact"><span>Downloads</span><code>{_t(ctx.download_dir or "~/Downloads")}</code></div>
  <div class="fact"><span>Source code</span><code>{_t(PROJECT_URL)}</code></div>
</div>
<div class="about-text">
  <b>No Electron. No bundled Chrome.</b> Vela is a Python + GTK3 application that uses the
  native WebKit2GTK engine already present on your Linux system. That keeps it small, quick to
  start and respectful of your desktop's look and feel.<br /><br />
  Cookies, localStorage and site data persist in a private profile, so you stay signed in between
  launches. History, bookmarks and preferences live in plain JSON files you can read, copy or
  delete at any time. Private windows keep everything in memory only.<br /><br />
  Vela is free software. Built for Linux, with care.
</div>"""


def _error_page(ctx: PageContext) -> str:
    error = ctx.error or {}
    title = str(error.get("title") or "This page didn't load")
    message = str(error.get("message") or "Something went wrong while loading the page.")
    url = str(error.get("url") or "")
    code = str(error.get("code") or "")
    return f"""<div class="error-wrap">
  <div class="error-card">
    <div class="error-icon">{_icon("wifi-off", 26)}</div>
    {"<div class='error-code'>" + _t(code) + "</div>" if code else ""}
    <h1>{_t(title)}</h1>
    <p>{_t(message)}</p>
    {"<div class='error-url'>" + _t(url) + "</div>" if url else ""}
    <div class="error-actions">
      <a class="btn primary" data-vela="{_e(build_vela_url("retry", url=url))}" href="#">{_icon("refresh", 14)}Try again</a>
      <a class="btn" data-vela="vela://start" href="#">{_icon("home", 14)}Start page</a>
      <a class="btn" data-vela="{_e(build_vela_url("back"))}" href="#">{_icon("arrow-left", 14)}Go back</a>
    </div>
    <form class="error-search" data-vela-search>
      <input type="text" name="q" placeholder="Search instead" aria-label="Search the web" />
      <button class="btn primary" type="submit">{_icon("search", 14)}Search</button>
    </form>
  </div>
</div>"""


def _blank_page(ctx: PageContext) -> str:
    return ""


_BUILDERS = {
    "start": _start_page,
    "bookmarks": _bookmarks_page,
    "history": _history_page,
    "downloads": _downloads_page,
    "settings": _settings_page,
    "shortcuts": _shortcuts_page,
    "about": _about_page,
    "source": _source_page,
    "error": _error_page,
    "blank": _blank_page,
}


def render_page(page: str, **kwargs: Any) -> str:
    """Render one built-in page.

    Keyword arguments are applied to :class:`PageContext` (settings, bookmarks,
    history, downloads, private, preview, error, ...).
    """
    page = page if page in _BUILDERS else "start"
    ctx = PageContext(page=page, **kwargs)
    title = INTERNAL_PAGE_TITLES.get(page, "Vela")
    content = _BUILDERS[page](ctx)
    if page == "blank":
        return "<!DOCTYPE html><html><head><title>New Tab</title></head><body></body></html>"
    if page == "error":
        title = str((ctx.error or {}).get("title") or "Page not available")
    return _shell(ctx, f"{title} · {APP_NAME}", content)


# ---------------------------------------------------------------------------
# Static preview / CLI
# ---------------------------------------------------------------------------


def _demo_context() -> dict[str, Any]:
    bookmarks = [
        {"url": "https://github.com", "title": "GitHub", "added_at": 1},
        {"url": "https://arena.ai", "title": "Arena AI", "added_at": 2},
        {"url": "https://developer.mozilla.org", "title": "MDN Web Docs", "added_at": 3},
        {"url": "https://news.ycombinator.com", "title": "Hacker News", "added_at": 4},
        {"url": "https://en.wikipedia.org", "title": "Wikipedia", "added_at": 5},
        {"url": "https://duckduckgo.com", "title": "DuckDuckGo", "added_at": 6},
    ]
    history = [
        {"url": "https://arena.ai", "title": "Arena — compare AI models", "visited_at": 1764500000, "count": 4},
        {"url": "https://github.com/heavensassunder/browser", "title": "heavensassunder/browser", "visited_at": 1764490000, "count": 2},
        {"url": "https://developer.mozilla.org/en-US/docs/Web/CSS", "title": "CSS: Cascading Style Sheets — MDN", "visited_at": 1764480000, "count": 7},
        {"url": "https://news.ycombinator.com", "title": "Hacker News", "visited_at": 1764470000, "count": 11},
        {"url": "https://en.wikipedia.org/wiki/Vela_(constellation)", "title": "Vela (constellation) — Wikipedia", "visited_at": 1764460000, "count": 1},
    ]
    downloads = [
        {"id": 3, "url": "https://example.com/vela-1.0.0.tar.gz", "filename": "vela-1.0.0.tar.gz",
         "path": "/home/user/Downloads/vela-1.0.0.tar.gz", "state": "completed",
         "received": 4_812_442, "total": 4_812_442, "started_at": 1764500000, "finished_at": 1764500060},
        {"id": 2, "url": "https://example.com/linux-kernel-6.12.iso", "filename": "linux-kernel-6.12.iso",
         "path": "/home/user/Downloads/linux-kernel-6.12.iso", "state": "in_progress",
         "received": 482_000_000, "total": 1_284_000_000, "started_at": 1764500100, "finished_at": 0},
        {"id": 1, "url": "https://example.com/wallpaper.png", "filename": "wallpaper.png",
         "path": "/home/user/Downloads/wallpaper.png", "state": "completed",
         "received": 2_204_004, "total": 2_204_004, "started_at": 1764490000, "finished_at": 1764490040},
    ]
    settings = dict(DEFAULT_SETTINGS)
    settings.update({"search_engine": "duckduckgo", "accent": "sky", "show_bookmarks_bar": True})
    return {
        "settings": settings,
        "bookmarks": bookmarks,
        "history": history,
        "downloads": downloads,
        "download_dir": "/home/user/Downloads",
        "engine": "WebKitGTK 4.1 (WebKit 2.48)",
        "data_dir": "/home/user/.local/share/vela",
        "config_dir": "/home/user/.config/vela",
        "preview": True,
    }


def write_preview(directory: Path | str) -> list[Path]:
    target = Path(directory)
    target.mkdir(parents=True, exist_ok=True)
    demo = _demo_context()
    written: list[Path] = []
    for page in ("start", "bookmarks", "history", "downloads", "settings", "shortcuts", "about"):
        html_text = render_page(page, **demo)
        path = target / ("index.html" if page == "start" else f"{page}.html")
        path.write_text(html_text, encoding="utf-8")
        written.append(path)
    source_demo = dict(demo)
    source_demo.update(
        {
            "source": (
                "<!DOCTYPE html>\n<html lang=\"en\">\n<head>\n"
                "  <title>Vela — demo source</title>\n</head>\n<body>\n"
                "  <main class=\"hero\">\n    <h1>Hello from the demo page</h1>\n"
                "    <p>This is how Vela shows the live DOM behind <code>Ctrl + U</code>.</p>\n"
                "  </main>\n</body>\n</html>"
            ),
            "source_url": "https://example.com/demo",
        }
    )
    source_html = render_page("source", **source_demo)
    source_path = target / "source.html"
    source_path.write_text(source_html, encoding="utf-8")
    written.append(source_path)

    error_demo = dict(demo)
    error_demo["error"] = {
        "title": "Can't reach this site",
        "message": "The server refused the connection. It may be offline or blocking requests.",
        "url": "https://offline.example.com/docs",
        "code": "ERR_CONNECTION_REFUSED",
    }
    path = target / "error.html"
    path.write_text(render_page("error", **error_demo), encoding="utf-8")
    written.append(path)
    return written


def main(argv: list[str] | None = None) -> int:
    args = list(argv if argv is not None else sys.argv[1:])
    if not args or "--preview-dir" in args:
        if "--preview-dir" in args:
            index = args.index("--preview-dir")
            directory = args[index + 1] if len(args) > index + 1 else "preview"
        else:
            directory = "preview"
        written = write_preview(directory)
        for path in written:
            print(path)
        return 0
    if args[0] in ("-h", "--help"):
        print("usage: python3 -m vela_pages [--preview-dir DIR] [PAGE]")
        print("       PAGE is one of:", ", ".join(sorted(_BUILDERS)))
        return 0
    page = args[0]
    if page not in _BUILDERS:
        print(f"unknown page: {page}", file=sys.stderr)
        return 2
    print(render_page(page, **_demo_context()))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
