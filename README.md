# Vela — a fast, native web browser for Linux

<p align="center">
  <img src="assets/icons/256x256.png" width="120" height="120" alt="Vela browser icon" />
</p>

<p align="center">
  <strong>A real, general-purpose web browser built for the Linux desktop.</strong><br />
  No Electron. No bundled Chrome. Just GTK 3 + WebKit2GTK — the engine already on your system.
</p>

Vela is a complete, standalone browser: tabs, bookmarks, history, downloads, find-in-page,
private windows, session restore, zoom, fullscreen and a beautiful built-in start page that
works offline. It installs like a normal Linux application, ships a `.deb`, registers a desktop
launcher and an icon, and opens websites, `http(s)://` links and its own `vela://` pages.

It was built in the same spirit as the [Arena desktop app](https://github.com/heavensassunder/arena):
a native Linux application with its own browser engine, an installer, a desktop icon and no
external browser dependency — but Vela browses the whole web rather than a single site.

---

## Features

### Browsing

- **Tabbed browsing** — new/close/reorder tabs, `Ctrl+Tab`, `Alt+1…9`, reopen closed tab.
- **Smart address bar** — paste URLs, type bare domains (`example.com`), or type words to search.
  Local autocomplete from your bookmarks and history (nothing is sent anywhere).
- **Tabs that behave** — favicons, titles, background tab opening for `target=_blank` links,
  popup handling, per-tab back/forward state.
- **Find in page** with match count, next/previous and `Esc` to close.
- **Zoom** (50 %–300 %) remembered **per site**, with a click-to-reset indicator.
- **Save page** as a single `.mhtml` file, **print / print to PDF** (`Ctrl+P` opens the native
  GTK or Qt print dialog), and **view the live DOM** in a readable source view.
- **Rich right-click menu** — open links in a tab/window/private window, copy the link, open or
  save images, and search for the selected text.
- **Fullscreen** (`F11`) and **immersive mode** (`Ctrl+Shift+I`) that hides all chrome.
- **Always on top**, **bookmarks bar**, and a keyboard-first menu.
- **Downloads** with collision-safe filenames, progress, and a downloads manager.
- **Private windows** with an ephemeral profile: no history, no cookies left behind.
- **Session restore** — reopen the tabs you had open last time.
- **Persistent profile** — cookies, localStorage and site data survive restarts, so you stay
  signed in to the sites you use.
- **Offline error page** with retry, back, and a search fallback.
- **External scheme handoff** — `mailto:`, `tel:` and friends go to your desktop's default apps.

### The built-in start page

A self-contained dashboard, rendered by Vela itself and fully usable offline:

- Live greeting, date and clock.
- Search box wired to your chosen engine (DuckDuckGo by default; Google, Bing, Brave Search,
  Startpage and Wikipedia are one click away).
- Quick links drawn from your bookmarks (with friendly suggestions on first run).
- Recent bookmarks and recently visited pages side by side.
- Lifetime stats: pages visited, bookmarks, downloads.
- **Bookmarks**, **History**, **Downloads**, **Settings**, **Shortcuts** and **About** pages with
  the same visual language — filterable lists, empty states, confirmations and real controls.
- Five accent colours (**Sky**, **Violet**, **Emerald**, **Amber**, **Rose**) that tint both the
  browser chrome and every built-in page.

### Native and lean

- **GTK 3 + WebKit2GTK 4.1 / 4.0** as the primary engine.
- **QtWebEngine** (PyQt5/PyQt6) as an automatic fallback engine.
- No Node, Electron, Chromium, Chrome or Firefox required.
- Auto-installs a native engine on first run if none is present.
- Works on `x86_64` and `aarch64`/ARM64, as a normal user or `root`, on X11 and Wayland, inside
  PRoot/containers, VNC sessions and VMs (sensible WebKit sandbox/DMABUF defaults).
- Plain JSON storage you can read, back up or delete.

---

## Install

```bash
git clone https://github.com/heavensassunder/browser.git
cd browser
./install.sh
vela
```

`install.sh` copies Vela into `/opt/vela-browser` (root) or `~/.local/share/vela-browser`
(normal user), links the `vela` command into your `PATH`, installs icons and an application-menu
entry, creates a Desktop shortcut, registers the `vela://` scheme, and installs a native
rendering engine if one is missing.

Useful flags:

```bash
./install.sh --skip-deps        # don't touch the package manager
./install.sh --no-desktop-icon  # skip the Desktop shortcut
```

You can also run straight from the checkout without installing:

```bash
./bin/vela
```

On first launch, if no engine is available, the launcher offers to install WebKit2GTK (or
QtWebEngine) using your distribution's package manager.

### Run

```bash
vela                        # start page
vela example.com            # visit a site
vela https://arena.ai       # full URLs work too
vela --search "linux tui"   # search immediately
vela --private              # private window
vela --new-window           # explicit new window (also the default)
vela vela://bookmarks       # open a built-in page
vela --help                 # all options
```

### Build a `.deb`

```bash
./build.sh
sudo apt install ./dist/vela-browser_1.1.1_all.deb
```

The package depends on `python3-gi`, `gir1.2-gtk-3.0` and WebKit2GTK (or QtWebEngine), creates
the `/usr/bin/vela` launcher, installs hicolor icons, the desktop entry and the Desktop shortcut.

### Make Vela your default browser

```bash
xdg-settings set default-web-browser vela-browser.desktop
```

---

## Keyboard shortcuts

| Shortcut | Action | Shortcut | Action |
| :--- | :--- | :--- | :--- |
| `Ctrl + T` | New tab | `Ctrl + L` | Focus address bar |
| `Ctrl + W` | Close tab | `Ctrl + F` | Find in page |
| `Ctrl + Shift + T` | Reopen closed tab | `Ctrl + D` | Bookmark page |
| `Ctrl + Tab` | Next tab | `Ctrl + Shift + O` | Bookmarks page |
| `Ctrl + Shift + Tab` | Previous tab | `Ctrl + H` | History page |
| `Alt + 1…9` | Jump to tab | `Ctrl + J` | Downloads page |
| `Ctrl + N` | New window | `Ctrl + ,` | Settings |
| `Ctrl + Shift + N` | Private window | `Ctrl + Shift + B` | Bookmarks bar |
| `Alt + ← / →` | Back / forward | `Ctrl + Shift + I` | Immersive mode |
| `Ctrl + R` | Reload | `F11` | Fullscreen |
| `Ctrl + Shift + R` | Hard reload | `Ctrl + + / - / 0` | Zoom in / out / reset (per site) |
| `Ctrl + S` | Save page | `Ctrl + P` | Print / save as PDF |
| `Ctrl + U` | View page source | | |
| `Alt + Home` | Home | `Ctrl + Q` | Quit |
| `Esc` | Stop loading / close find / leave immersive | | |

The same table lives inside the browser at `vela://shortcuts`.

---

## Built-in pages

| Address | Page |
| :--- | :--- |
| `vela://start` | Start page / new tab |
| `vela://bookmarks` | Bookmark manager (filter, remove, export) |
| `vela://history` | History, grouped by day (filter, remove, clear) |
| `vela://downloads` | Downloads in progress and recent files |
| `vela://settings` | Appearance, search, home page, privacy, downloads |
| `vela://shortcuts` | Keyboard reference |
| `vela://about` | Version, engine and data locations |
| `vela://source` | Live page source (opened with `Ctrl+U`) |

The pages are generated locally by `src/vela_pages.py` and talk to the browser through
`vela://` actions. They are fully offline and contain no external scripts, fonts or images.

---

## Where Vela keeps your data

| Path | Contents |
| :--- | :--- |
| `~/.config/vela/settings.json` | Preferences, window size, zoom, session |
| `~/.config/vela/bookmarks.json` | Bookmarks |
| `~/.config/vela/history.json` | Browsing history |
| `~/.config/vela/downloads.json` | Download list |
| `~/.local/share/vela/profile/` | WebKit cookies, localStorage, cache |
| `~/Downloads/` | Downloaded files (configurable in Settings) |

Everything is local. Vela has no telemetry, no accounts and makes no background requests.

Delete everything, including the profile:

```bash
./uninstall.sh --purge
```

---

## Requirements

- Linux with a graphical session (X11 or Wayland), Python 3.8+.
- A rendering engine:
  - **WebKit2GTK** (`python3-gi`, `gir1.2-gtk-3.0`, `gir1.2-webkit2-4.1` or `4.0`) — preferred; or
  - **QtWebEngine** (`PyQt5` / `PyQt6` with `QtWebEngine`).
- `ca-certificates` and standard font packages recommended.

Vela is tested against WebKitGTK 4.1 (`gir1.2-webkit2-4.1`) and 4.0, and PyQt5/PyQt6 on
Debian/Ubuntu, Fedora, Arch, Alpine and openSUSE package names.

### Rendering-engine notes

The GTK front-end (`src/vela_browser.py`) is the primary UI. If WebKit2GTK cannot be loaded,
`bin/vela` automatically runs `src/vela_qt_browser.py`, a QtWebEngine build of the same browser
(tabs, bookmarks, history, downloads, settings, private windows, find-in-page and the start page).

---

## Troubleshooting

**“Vela needs a graphical session”** — launch it from your desktop session, or run
`xvfb-run vela` on a headless machine.

**A tab or the start page keeps flashing / reloading** — Vela now loads its built-in pages
without a custom-scheme base URI, which used to make some WebKitGTK builds retry the page in a
loop. If anything still flickers, launch with diagnostics:

```bash
VELA_DEBUG=1 vela
```

and, for GPU/compositing artefacts (common on VMs, NVIDIA and Wayland):

```bash
WEBKIT_DISABLE_COMPOSITING_MODE=1 vela
```

**Blank window on a VM / VNC / Termux-PRoot** — Vela sets `WEBKIT_DISABLE_DMABUF_RENDERER=1`
and the WebKit sandbox override automatically in those environments. You can also start it with:

```bash
LIBGL_ALWAYS_SOFTWARE=1 vela
```

**No engine found** — install one manually:

```bash
# Debian / Ubuntu
sudo apt install python3-gi gir1.2-gtk-3.0 gir1.2-webkit2-4.1
# Fedora
sudo dnf install python3-gobject gtk3 webkit2gtk4.1
# Arch
sudo pacman -S python-gobject gtk3 webkit2gtk-4.1
```

**Wrong engine** — check what Vela will use:

```bash
vela --check-engine
```

**Reset preferences** — delete `~/.config/vela/settings.json`, or use *Settings → Reset
preferences* inside the browser. History and bookmarks are kept.

---

## Development

```bash
# run all unit tests (no GUI required)
python3 -m unittest discover -s test -v

# lint
ruff check src test

# render the built-in pages to static HTML for a quick design preview
python3 -m vela_pages --preview-dir preview
python3 -m http.server 8000 --directory preview

# print the start page exactly as the browser builds it
./bin/vela --print-start-page

# regenerate the app icons (requires Pillow)
python3 tools/make_icons.py
```

### Project layout

```
browser/
├── bin/vela                 # launcher: engine detection + first-run bootstrap
├── src/
│   ├── vela_core.py         # settings, stores, URL logic, CLI, Linux env helpers
│   ├── vela_pages.py        # every built-in page (HTML/CSS/JS, offline)
│   ├── vela_browser.py      # GTK 3 + WebKit2GTK browser
│   └── vela_qt_browser.py   # QtWebEngine fallback browser
├── assets/icons/            # multi-resolution PNGs + SVG
├── desktop/vela.desktop.in  # application menu entry
├── test/test_vela.py        # 70+ unit tests for core, pages, templates and CLI
├── tools/make_icons.py      # icon generator (development only)
├── install.sh / uninstall.sh / build.sh
└── pyproject.toml           # lint configuration
```

The GUI layers are deliberately thin: all state, validation and URL handling live in
`vela_core.py`, and all internal HTML is produced by `vela_pages.py`, which is why the whole
browser can be reasoned about and tested without a display.

---

## License

MIT — see [LICENSE](LICENSE).

Vela is an independent project. WebKitGTK, GTK, Qt and QtWebEngine are the property of their
respective projects and are used through your distribution's system packages.
