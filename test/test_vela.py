#!/usr/bin/env python3
"""Unit tests for Vela's core, pages and launcher (no GUI required)."""

from __future__ import annotations

import ast
import os
import re
import subprocess
import sys
import tempfile
import time
import unittest
from html.parser import HTMLParser
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
SRC = ROOT / "src"
sys.path.insert(0, str(SRC))

import vela_core as core  # noqa: E402
import vela_pages as pages  # noqa: E402

VOID_TAGS = {
    "area", "base", "br", "col", "embed", "hr", "img", "input",
    "link", "meta", "param", "source", "track", "wbr",
}


class BalanceChecker(HTMLParser):
    def __init__(self) -> None:
        super().__init__(convert_charrefs=True)
        self.stack: list[tuple[str, tuple[int, int]]] = []
        self.errors: list[str] = []

    def handle_starttag(self, tag: str, attrs: list[tuple[str, str | None]]) -> None:
        if tag not in VOID_TAGS:
            self.stack.append((tag, self.getpos()))

    def handle_endtag(self, tag: str) -> None:
        if tag in VOID_TAGS:
            return
        if not self.stack:
            self.errors.append(f"unexpected </{tag}>")
            return
        open_tag, pos = self.stack.pop()
        if open_tag != tag:
            self.errors.append(f"<{open_tag}> at {pos} closed by </{tag}>")


def sample_data(**overrides: object) -> dict[str, object]:
    now = int(time.time())
    data: dict[str, object] = {
        "settings": dict(core.DEFAULT_SETTINGS),
        "bookmarks": [
            {"url": "https://github.com", "title": "GitHub", "added_at": now},
            {"url": "https://arena.ai", "title": "Arena AI", "added_at": now - 60},
        ],
        "history": [
            {"url": "https://github.com/x", "title": "Repo", "visited_at": now, "count": 3},
            {"url": "https://news.ycombinator.com", "title": "HN", "visited_at": now - 86400, "count": 1},
        ],
        "downloads": [
            {
                "id": 1,
                "url": "https://example.com/a.zip",
                "filename": "a.zip",
                "path": "/tmp/a.zip",
                "state": "completed",
                "received": 100,
                "total": 100,
                "started_at": now,
                "finished_at": now,
            },
            {
                "id": 2,
                "url": "https://example.com/b.iso",
                "filename": "b.iso",
                "path": "/tmp/b.iso",
                "state": "in_progress",
                "received": 500,
                "total": 1000,
                "started_at": now,
                "finished_at": 0,
            },
        ],
        "download_dir": "/home/user/Downloads",
        "engine": "WebKitGTK 2.48.0",
        "data_dir": "/home/user/.local/share/vela",
        "config_dir": "/home/user/.config/vela",
    }
    data.update(overrides)
    return data


class URLTests(unittest.TestCase):
    def test_normalize_web_address(self) -> None:
        self.assertEqual(
            core.normalize_navigation_input("example.com"), "https://example.com"
        )
        self.assertEqual(
            core.normalize_navigation_input("https://a.example/b?c=1"),
            "https://a.example/b?c=1",
        )
        self.assertEqual(
            core.normalize_navigation_input("localhost:3000"),
            "https://localhost:3000",
        )
        self.assertEqual(
            core.normalize_navigation_input("192.168.1.4/admin"),
            "https://192.168.1.4/admin",
        )
        self.assertEqual(
            core.normalize_navigation_input("file:///tmp/x.html"),
            "file:///tmp/x.html",
        )

    def test_normalize_search(self) -> None:
        result = core.normalize_navigation_input("linux window manager")
        self.assertIn("duckduckgo.com", result)
        self.assertIn("linux+window+manager", result)
        google = core.normalize_navigation_input("rust", engine="google")
        self.assertIn("google.com/search", google)

    def test_normalize_empty_uses_homepage(self) -> None:
        self.assertEqual(core.normalize_navigation_input(""), core.START_PAGE)
        self.assertEqual(
            core.normalize_navigation_input("   ", homepage="https://example.com"),
            "https://example.com",
        )

    def test_internal_urls_are_preserved(self) -> None:
        for url in ("vela://start", "vela://bookmarks", "vela://settings"):
            self.assertTrue(core.is_internal_url(url))
            self.assertEqual(core.normalize_navigation_input(url), url)

    def test_is_web_url(self) -> None:
        self.assertTrue(core.is_web_url("https://example.com"))
        self.assertTrue(core.is_web_url("http://localhost:8080/x"))
        self.assertFalse(core.is_web_url("vela://start"))
        self.assertFalse(core.is_web_url("file:///tmp/x"))
        self.assertFalse(core.is_web_url(""))
        self.assertFalse(core.is_web_url(None))

    def test_search_url_and_label(self) -> None:
        url = core.search_url("a b&c", "duckduckgo")
        self.assertIn("a+b%26c", url)
        self.assertEqual(core.search_engine_label("google"), "Google")
        self.assertEqual(core.search_engine_label("nope"), "DuckDuckGo")

    def test_vela_url_round_trip(self) -> None:
        target = core.build_vela_url("go", q="hello world & co")
        name, params = core.parse_vela_url(target)
        self.assertEqual(name, "go")
        self.assertEqual(params["q"], "hello world & co")

    def test_parse_vela_edges(self) -> None:
        self.assertEqual(core.parse_vela_url("https://example.com"), ("", {}))
        self.assertEqual(core.parse_vela_url(""), ("", {}))
        self.assertEqual(core.parse_vela_url("vela://bookmarks")[0], "bookmarks")
        self.assertEqual(
            core.parse_vela_url("vela://open?url=https%3A%2F%2Fexample.com")[1]["url"],
            "https://example.com",
        )

    def test_host_and_pretty(self) -> None:
        self.assertEqual(core.host_of("https://www.example.com/a"), "example.com")
        self.assertEqual(core.pretty_url("https://www.example.com/"), "example.com")
        self.assertEqual(core.pretty_url("vela://start"), "Vela · New Tab")
        self.assertEqual(core.initial_of("Arena"), "A")
        self.assertEqual(core.initial_of("  "), "•")

    def test_site_zoom_helpers(self) -> None:
        settings = {"zoom_level": 1.1, "site_zoom": {}}
        self.assertEqual(core.site_zoom_for(settings, "https://example.com/a"), 1.1)
        mapping = core.with_site_zoom(settings, "https://www.example.com/a", 1.6)
        self.assertEqual(mapping["example.com"], 1.6)
        settings["site_zoom"] = mapping
        self.assertEqual(core.site_zoom_for(settings, "https://example.com/b"), 1.6)
        self.assertEqual(core.site_zoom_for(settings, "https://other.test"), 1.1)
        cleared = core.without_site_zoom(settings, "https://example.com/b")
        self.assertEqual(cleared, {})
        self.assertEqual(
            core.clean_site_zoom({"WWW.Example.com/x": 9, "bad": "nope", "ok.test": 0.1}),
            {"example.com": 3.0, "ok.test": 0.5},
        )

    def test_safe_filename(self) -> None:
        self.assertEqual(core.safe_filename("My: page / draft?"), "My_ page _ draft_")
        self.assertEqual(core.safe_filename(""), "page")
        self.assertEqual(core.safe_filename("   "), "page")

    def test_local_paths_become_file_urls(self) -> None:
        with tempfile.NamedTemporaryFile(suffix=".html") as handle:
            result = core.normalize_navigation_input(handle.name)
            self.assertTrue(result.startswith("file://"))
        self.assertTrue(core.is_restorable_url("file:///tmp/x.html"))
        self.assertTrue(core.is_restorable_url("vela://start"))
        self.assertTrue(core.is_restorable_url("https://example.com"))
        self.assertFalse(core.is_restorable_url("about:blank"))

    def test_normalize_homepage(self) -> None:
        self.assertEqual(core.normalize_homepage(None), core.START_PAGE)
        self.assertEqual(core.normalize_homepage("vela://history"), "vela://history")
        self.assertEqual(core.normalize_homepage("vela://nope"), core.START_PAGE)
        self.assertEqual(
            core.normalize_homepage("example.org"), "https://example.org"
        )

    def test_human_size(self) -> None:
        self.assertEqual(core.human_size(0), "0 B")
        self.assertEqual(core.human_size(512), "512 B")
        self.assertEqual(core.human_size(2048), "2.0 KB")
        self.assertEqual(core.human_size(1024 * 1024), "1.0 MB")

    def test_format_day(self) -> None:
        now = time.time()
        self.assertEqual(core.format_day(now), "Today")
        self.assertEqual(core.format_day(now - 86400), "Yesterday")
        self.assertRegex(core.format_time(now), r"^\d{2}:\d{2}$")

    def test_friendly_error(self) -> None:
        self.assertIn(
            "couldn't find", core.friendly_error("Name resolution failed", "https://x.y")
        )
        self.assertIn("offline", core.friendly_error("network is unreachable"))
        self.assertIn("certificate", core.friendly_error("TLS certificate invalid"))


class ConfigTests(unittest.TestCase):
    def setUp(self) -> None:
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.directory = Path(self.tmp.name)

    def test_defaults(self) -> None:
        store = core.ConfigStore(self.directory)
        self.assertEqual(store.get("search_engine"), core.DEFAULT_SEARCH_ENGINE)
        self.assertEqual(store.get("accent"), core.DEFAULT_ACCENT)
        self.assertEqual(store.zoom(), 1.0)
        self.assertEqual(store.homepage, core.START_PAGE)
        self.assertEqual(store.last_tabs(), [core.START_PAGE])

    def test_validation(self) -> None:
        store = core.ConfigStore(self.directory)
        self.assertTrue(store.set_validated("search_engine", "google"))
        self.assertEqual(store.get("search_engine"), "google")
        self.assertTrue(store.set_validated("search_engine", "not-an-engine"))
        self.assertEqual(store.get("search_engine"), core.DEFAULT_SEARCH_ENGINE)
        self.assertTrue(store.set_validated("accent", "rose"))
        self.assertEqual(store.get("accent"), "rose")
        self.assertFalse(store.set_validated("width", 400))
        self.assertFalse(store.set_validated("nonsense", "x"))

    def test_boolean_coercion_and_toggle(self) -> None:
        store = core.ConfigStore(self.directory)
        self.assertTrue(store.set_validated("show_bookmarks_bar", "1"))
        self.assertTrue(store.get("show_bookmarks_bar"))
        self.assertTrue(store.toggle("show_bookmarks_bar"))
        self.assertFalse(store.get("show_bookmarks_bar"))
        self.assertFalse(store.toggle("search_engine"))

    def test_persistence_and_corruption(self) -> None:
        store = core.ConfigStore(self.directory)
        store.set_validated("search_engine", "brave")
        store.set("width", 1500)
        reopened = core.ConfigStore(self.directory)
        self.assertEqual(reopened.get("search_engine"), "brave")
        self.assertEqual(reopened.get("width"), 1500)

        (self.directory / "settings.json").write_text("{not json", encoding="utf-8")
        recovered = core.ConfigStore(self.directory)
        self.assertEqual(recovered.get("width"), core.DEFAULT_SETTINGS["width"])

    def test_zoom_clamp(self) -> None:
        store = core.ConfigStore(self.directory)
        store.set("zoom_level", 9.0)
        self.assertEqual(store.zoom(), 3.0)
        store.set("zoom_level", 0.1)
        self.assertEqual(store.zoom(), 0.5)
        store.set("zoom_level", "nonsense")
        self.assertEqual(store.zoom(), 1.0)

    def test_reset(self) -> None:
        store = core.ConfigStore(self.directory)
        store.set_validated("accent", "amber")
        store.reset()
        self.assertEqual(store.get("accent"), core.DEFAULT_ACCENT)


class HistoryTests(unittest.TestCase):
    def setUp(self) -> None:
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.store = core.HistoryStore(Path(self.tmp.name))

    def test_record_and_dedupe(self) -> None:
        self.assertTrue(self.store.record("https://a.example", "A"))
        self.assertTrue(self.store.record("https://b.example", "B"))
        self.assertTrue(self.store.record("https://a.example", "A again"))
        self.assertEqual(len(self.store), 2)
        entry = self.store.find("https://a.example")
        assert entry is not None
        self.assertEqual(entry["count"], 2)
        self.assertEqual(entry["title"], "A again")
        self.assertEqual(self.store.total_visits(), 3)

    def test_ignores_non_web(self) -> None:
        self.assertFalse(self.store.record("vela://start", "Start"))
        self.assertFalse(self.store.record("file:///tmp/x", "File"))
        self.assertEqual(len(self.store), 0)

    def test_order_and_search(self) -> None:
        now = int(time.time())
        self.store.record("https://one.example", "First", when=now - 100)
        self.store.record("https://two.example", "Second", when=now)
        self.assertEqual(self.store.recent(1)[0]["url"], "https://two.example")
        self.assertEqual(len(self.store.search("first")), 1)
        self.assertEqual(len(self.store.search("example")), 2)
        self.assertEqual(len(self.store.search("")), 2)

    def test_suggestions(self) -> None:
        self.store.record("https://github.com/a", "Alpha")
        self.store.record("https://github.com/b", "Beta")
        results = self.store.suggestions("git")
        self.assertEqual(len(results), 2)

    def test_remove_and_clear(self) -> None:
        self.store.record("https://a.example", "A")
        self.assertTrue(self.store.remove_url("https://a.example"))
        self.assertFalse(self.store.remove_url("https://a.example"))
        self.store.record("https://b.example", "B")
        self.store.clear()
        self.assertEqual(len(self.store), 0)

    def test_groups(self) -> None:
        now = int(time.time())
        self.store.record("https://a.example", "A", when=now)
        groups = self.store.groups()
        self.assertEqual(groups[0][0], "Today")
        self.assertEqual(groups[0][1][0]["url"], "https://a.example")

    def test_persistence(self) -> None:
        self.store.record("https://a.example", "A")
        reopened = core.HistoryStore(Path(self.tmp.name))
        self.assertIsNotNone(reopened.find("https://a.example"))


class BookmarkTests(unittest.TestCase):
    def setUp(self) -> None:
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.store = core.BookmarkStore(Path(self.tmp.name))

    def test_add_and_contains(self) -> None:
        self.assertTrue(self.store.add("https://example.com", "Example"))
        self.assertFalse(self.store.add("https://example.com", "Again"))
        self.assertTrue(self.store.contains("https://example.com"))
        self.assertEqual(len(self.store), 1)

    def test_rejects_invalid(self) -> None:
        self.assertFalse(self.store.add("vela://start", "Start"))
        self.assertEqual(len(self.store), 0)

    def test_toggle(self) -> None:
        self.assertTrue(self.store.toggle("https://example.com", "Example"))
        self.assertFalse(self.store.toggle("https://example.com"))
        self.assertFalse(self.store.contains("https://example.com"))

    def test_search_and_recent(self) -> None:
        self.store.add("https://github.com", "GitHub")
        self.store.add("https://arena.ai", "Arena")
        self.assertEqual(len(self.store.search("git")), 1)
        self.assertEqual(len(self.store.recent(1)), 1)
        self.assertEqual({item["title"] for item in self.store.search("")}, {"GitHub", "Arena"})

    def test_persistence(self) -> None:
        self.store.add("https://example.com", "Example")
        reopened = core.BookmarkStore(Path(self.tmp.name))
        self.assertTrue(reopened.contains("https://example.com"))


class DownloadTests(unittest.TestCase):
    def setUp(self) -> None:
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.store = core.DownloadStore(Path(self.tmp.name))

    def test_lifecycle(self) -> None:
        first = self.store.begin("https://x/a.zip", "a.zip", "/tmp/a.zip")
        self.assertEqual(first, 1)
        self.store.progress(first, 10, 20)
        self.assertEqual(len(self.store.active()), 1)
        self.store.finish(first, "completed")
        self.assertEqual(len(self.store.active()), 0)
        self.assertEqual(self.store.recent()[0]["state"], "completed")
        second = self.store.begin("https://x/b.zip", "b.zip", "/tmp/b.zip")
        self.assertEqual(second, 2)

    def test_interrupted_and_remove(self) -> None:
        download_id = self.store.begin("https://x/a.zip", "a.zip", "/tmp/a.zip")
        self.store.mark_interrupted()
        self.assertEqual(self.store.recent()[0]["state"], "interrupted")
        self.assertTrue(self.store.remove_id(download_id))
        self.assertFalse(self.store.remove_id(download_id))
        self.assertEqual(len(self.store), 0)

    def test_unique_download_path(self) -> None:
        folder = Path(self.tmp.name) / "downloads"
        first = core.unique_download_path(folder, "file.txt")
        self.assertEqual(first.name, "file.txt")
        first.write_text("x", encoding="utf-8")
        second = core.unique_download_path(folder, "file.txt")
        self.assertEqual(second.name, "file (1).txt")
        second.write_text("x", encoding="utf-8")
        third = core.unique_download_path(folder, "file.txt")
        self.assertEqual(third.name, "file (2).txt")

    def test_unsafe_filename(self) -> None:
        path = core.unique_download_path(Path(self.tmp.name), "../../evil?.txt")
        self.assertNotIn("/", path.name)
        self.assertTrue(path.name.endswith(".txt"))


class LaunchArgsTests(unittest.TestCase):
    def test_plain_urls(self) -> None:
        options, action = core.parse_launch_args(["example.com", "https://a.b"])
        self.assertEqual(action, "run")
        self.assertEqual(options.urls, ["example.com", "https://a.b"])
        self.assertFalse(options.private)

    def test_flags(self) -> None:
        options, action = core.parse_launch_args(
            ["--private", "--new-window", "--search", "linux", "extra.com"]
        )
        self.assertEqual(action, "run")
        self.assertTrue(options.private)
        self.assertTrue(options.new_window)
        self.assertEqual(options.search, "linux")
        self.assertEqual(options.urls, ["extra.com"])

    def test_actions(self) -> None:
        self.assertEqual(core.parse_launch_args(["--help"])[1], "help")
        self.assertEqual(core.parse_launch_args(["--version"])[1], "version")
        self.assertEqual(core.parse_launch_args(["--check-engine"])[1], "engine")
        self.assertEqual(core.parse_launch_args(["--print-start-page"])[1], "start-page")

    def test_terminator(self) -> None:
        options, _ = core.parse_launch_args(["--", "--not-a-flag"])
        self.assertEqual(options.urls, ["--not-a-flag"])


class PageTests(unittest.TestCase):
    def render(self, page: str, **overrides: object) -> str:
        return pages.render_page(page, **sample_data(**overrides))

    def test_all_pages_are_complete_documents(self) -> None:
        for page in ("start", "bookmarks", "history", "downloads", "settings", "shortcuts", "about"):
            html_text = self.render(page)
            self.assertTrue(html_text.startswith("<!DOCTYPE html>"), page)
            self.assertIn("<title>", html_text)
            self.assertNotIn("__A1__", html_text)
            self.assertNotIn("__A2__", html_text)
            self.assertNotIn("__PREVIEW__", html_text)

    def test_pages_are_balanced(self) -> None:
        for page in ("start", "bookmarks", "history", "downloads", "settings", "shortcuts", "about", "error"):
            checker = BalanceChecker()
            checker.feed(self.render(page))
            self.assertEqual(checker.errors, [], page)
            self.assertEqual(checker.stack, [], page)

    def test_accent_is_applied(self) -> None:
        settings = dict(core.DEFAULT_SETTINGS)
        settings["accent"] = "rose"
        html_text = self.render("start", settings=settings)
        self.assertIn(core.ACCENTS["rose"]["from"], html_text)
        self.assertIn(core.ACCENTS["rose"]["to"], html_text)

    def test_xss_is_escaped(self) -> None:
        bookmarks = [
            {
                "url": "https://evil.example",
                "title": '<script>alert("x")</script>',
                "added_at": int(time.time()),
            }
        ]
        html_text = self.render("bookmarks", bookmarks=bookmarks)
        self.assertNotIn('<script>alert("x")</script>', html_text)
        self.assertIn("&lt;script&gt;", html_text)

    def test_start_page_content(self) -> None:
        html_text = self.render("start")
        self.assertIn("Quick links", html_text)
        self.assertIn("GitHub", html_text)
        self.assertIn("DuckDuckGo", html_text)
        self.assertIn("data-vela-search", html_text)
        self.assertIn("Recently visited", html_text)

    def test_start_page_suggestions_when_empty(self) -> None:
        html_text = self.render("start", bookmarks=[], history=[], downloads=[])
        self.assertIn(pages.SUGGESTED_LINKS[0][0], html_text)
        self.assertIn("Popular places", html_text)

    def test_private_banner(self) -> None:
        self.assertIn("Private window", self.render("start", private=True))

    def test_active_navigation(self) -> None:
        html_text = self.render("bookmarks")
        self.assertIn('class="active" data-vela="vela://bookmarks"', html_text)

    def test_bookmarks_page(self) -> None:
        html_text = self.render("bookmarks")
        self.assertIn("2 saved pages", html_text)
        self.assertIn("Arena AI", html_text)
        self.assertIn("data-filter", html_text)

    def test_bookmarks_empty_state(self) -> None:
        html_text = self.render("bookmarks", bookmarks=[])
        self.assertIn("No bookmarks yet", html_text)

    def test_history_page(self) -> None:
        html_text = self.render("history")
        self.assertIn("Today", html_text)
        self.assertIn("Yesterday", html_text)
        self.assertIn("Clear history", html_text)

    def test_history_empty_state(self) -> None:
        html_text = self.render("history", history=[])
        self.assertIn("Nothing here yet", html_text)

    def test_downloads_page(self) -> None:
        html_text = self.render("downloads")
        self.assertIn("a.zip", html_text)
        self.assertIn("b.iso", html_text)
        self.assertIn("In progress", html_text)
        self.assertIn('style="width:50%"', html_text)

    def test_settings_page(self) -> None:
        settings = dict(core.DEFAULT_SETTINGS)
        settings.update({"search_engine": "google", "accent": "emerald"})
        html_text = self.render("settings", settings=settings)
        self.assertIn("DuckDuckGo", html_text)
        self.assertIn('class="engine on"', html_text)
        self.assertIn(core.ACCENTS["emerald"]["from"], html_text)
        self.assertIn("Custom home page", html_text)
        self.assertIn("Download folder", html_text)

    def test_shortcuts_page(self) -> None:
        html_text = self.render("shortcuts")
        self.assertIn("Ctrl + T", html_text)
        self.assertIn("F11", html_text)
        for shortcut in ("Ctrl + S", "Ctrl + P", "Ctrl + U"):
            self.assertIn(shortcut, html_text)

    def test_source_page_escapes_markup(self) -> None:
        html_text = self.render(
            "source",
            source='<h1>Hello & goodbye</h1><script>alert("x")</script>',
            source_url="https://example.com/a?b=1&c=2",
        )
        self.assertIn("&lt;script&gt;", html_text)
        self.assertNotIn('<script>alert("x")</script>', html_text)
        self.assertIn("https://example.com/a?b=1&amp;c=2", html_text)
        self.assertIn("Copy source", html_text)
        self.assertIn('id="page-source"', html_text)

    def test_about_page(self) -> None:
        html_text = self.render("about")
        self.assertIn("WebKitGTK 2.48.0", html_text)
        self.assertIn(core.PROJECT_URL, html_text)

    def test_error_page(self) -> None:
        error = {
            "title": "Can't reach this site",
            "message": "Connection refused",
            "url": "https://down.example/<x>",
            "code": "Error 2",
        }
        html_text = self.render("error", error=error)
        self.assertIn("Can't reach this site", html_text)
        self.assertIn("https://down.example/&lt;x&gt;", html_text)
        self.assertIn("Try again", html_text)

    def test_no_external_resources(self) -> None:
        html_text = self.render("start")
        self.assertNotIn("<script src=", html_text)
        self.assertNotIn('rel="stylesheet" href="http', html_text)

    def test_write_preview(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            written = pages.write_preview(tmp)
            self.assertEqual(len(written), 9)
            for path in written:
                self.assertTrue(path.is_file())
                self.assertGreater(path.stat().st_size, 5000)
            index = (Path(tmp) / "index.html").read_text(encoding="utf-8")
            self.assertIn("Preview", index)


class TemplateTests(unittest.TestCase):
    @staticmethod
    def _function_source(path: Path, name: str) -> str:
        source = path.read_text(encoding="utf-8")
        tree = ast.parse(source)
        for node in tree.body:
            if isinstance(node, ast.FunctionDef) and node.name == name:
                segment = ast.get_source_segment(source, node)
                assert segment is not None
                return segment
        raise AssertionError(f"{name} not found in {path}")

    @staticmethod
    def _assignment_source(path: Path, name: str) -> str:
        text = path.read_text(encoding="utf-8")
        tree = ast.parse(text)
        for node in tree.body:
            if isinstance(node, ast.Assign) and any(
                isinstance(target, ast.Name) and target.id == name for target in node.targets
            ):
                segment = ast.get_source_segment(text, node)
                assert segment is not None
                return segment
        raise AssertionError(f"{name} not found in {path}")

    def test_gtk_stylesheet_tokens_are_replaced(self) -> None:
        path = SRC / "vela_browser.py"
        namespace: dict[str, object] = {"hex_to_rgba": core.hex_to_rgba}
        exec(self._assignment_source(path, "_CHROME_CSS"), namespace)  # noqa: S102
        exec(self._function_source(path, "build_chrome_css"), namespace)  # noqa: S102
        css = namespace["build_chrome_css"](core.ACCENTS["sky"])
        assert isinstance(css, bytes)
        text = css.decode("utf-8")
        for token in ("__A1__", "__A2__", "__A1_LINE__", "__A1_SOFT__"):
            self.assertNotIn(token, text)
        self.assertIn("#38bdf8", text)
        self.assertEqual(text.count("{"), text.count("}"))

    def test_qt_stylesheet_is_valid(self) -> None:
        source = self._function_source(SRC / "vela_qt_browser.py", "_qt_stylesheet")
        namespace: dict[str, object] = {}
        exec(source, namespace)  # noqa: S102 - template unit test
        css = namespace["_qt_stylesheet"](core.ACCENTS["violet"])
        assert isinstance(css, str)
        self.assertIn("#a78bfa", css)
        self.assertEqual(css.count("{"), css.count("}"))
        self.assertNotIn("{{", css)
        self.assertNotIn("}}", css)


class ConsistencyTests(unittest.TestCase):
    def test_every_page_action_is_handled_by_both_engines(self) -> None:
        pages_source = (SRC / "vela_pages.py").read_text(encoding="utf-8")
        gtk_source = (SRC / "vela_browser.py").read_text(encoding="utf-8")
        qt_source = (SRC / "vela_qt_browser.py").read_text(encoding="utf-8")
        actions = set(re.findall(r"vela://([a-z][a-z-]*)", pages_source))
        actions |= set(re.findall(r'build_vela_url\(\s*"([a-z-]+)"', pages_source))
        internal_pages = {
            "start", "bookmarks", "history", "downloads",
            "settings", "shortcuts", "about", "blank", "error",
        }
        commands = sorted(actions - internal_pages)
        self.assertGreater(len(commands), 10)
        for command in commands:
            self.assertIn(f'"{command}"', gtk_source, f"GTK does not handle {command}")
            self.assertIn(f'"{command}"', qt_source, f"Qt does not handle {command}")

    def test_internal_pages_never_load_with_a_vela_base_uri(self) -> None:
        """Regression: a vela:// base URI made some WebKit builds reload in a loop."""
        gtk_source = (SRC / "vela_browser.py").read_text(encoding="utf-8")
        self.assertNotIn("load_html(html_text, internal_url", gtk_source)
        self.assertNotIn('load_html("<!DOCTYPE html><title>New Tab</title>", internal_url', gtk_source)
        self.assertIn("view.load_html(html_text)", gtk_source)
        self.assertIn("_display_url", gtk_source)
        self.assertIn("_render_stamps", gtk_source)

    def test_internal_pages_exist(self) -> None:
        for page in core.INTERNAL_PAGES:
            html_text = pages.render_page(page, **sample_data())
            self.assertIn("<!DOCTYPE html>", html_text)

    def test_xdg_download_dir(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            config = Path(tmp) / "config"
            config.mkdir(parents=True)
            target = Path(tmp) / "Telechargements"
            (config / "user-dirs.dirs").write_text(
                f'XDG_DOWNLOAD_DIR="{target}"\n', encoding="utf-8"
            )
            old = os.environ.get("XDG_CONFIG_HOME")
            os.environ["XDG_CONFIG_HOME"] = str(config)
            core._xdg_download_dir.cache_clear()
            try:
                self.assertEqual(core.get_download_dir(), target)
                self.assertEqual(
                    core.get_download_dir({"download_dir": str(config)}), config
                )
            finally:
                if old is None:
                    os.environ.pop("XDG_CONFIG_HOME", None)
                else:
                    os.environ["XDG_CONFIG_HOME"] = old
                core._xdg_download_dir.cache_clear()


class LauncherTests(unittest.TestCase):
    def run_launcher(self, *args: str) -> subprocess.CompletedProcess[str]:
        env = dict(os.environ)
        env.pop("DISPLAY", None)
        env.pop("WAYLAND_DISPLAY", None)
        return subprocess.run(
            [str(ROOT / "bin" / "vela"), *args],
            capture_output=True,
            text=True,
            timeout=30,
            env=env,
        )

    def test_help(self) -> None:
        result = self.run_launcher("--help")
        self.assertEqual(result.returncode, 0)
        self.assertIn("Usage: vela", result.stdout)

    def test_version(self) -> None:
        result = self.run_launcher("--version")
        self.assertEqual(result.returncode, 0)
        self.assertIn(core.VERSION, result.stdout)

    def test_check_engine(self) -> None:
        result = self.run_launcher("--check-engine")
        self.assertIn("engine=", result.stdout)
        self.assertIn(result.returncode, (0, 1))

    def test_print_start_page(self) -> None:
        result = self.run_launcher("--print-start-page")
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertIn("<!DOCTYPE html>", result.stdout)
        self.assertIn("Vela", result.stdout)

    def test_no_display_is_reported_cleanly(self) -> None:
        result = self.run_launcher("example.com")
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("graphical session", result.stderr)


class ModuleCLITests(unittest.TestCase):
    def test_pages_module_preview(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            result = subprocess.run(
                [sys.executable, "-m", "vela_pages", "--preview-dir", tmp],
                cwd=str(ROOT),
                env={**os.environ, "PYTHONPATH": str(SRC)},
                capture_output=True,
                text=True,
                timeout=30,
            )
            self.assertEqual(result.returncode, 0, result.stderr)
            self.assertTrue((Path(tmp) / "index.html").is_file())

    def test_pages_module_print(self) -> None:
        result = subprocess.run(
            [sys.executable, "-m", "vela_pages", "history"],
            cwd=str(ROOT),
            env={**os.environ, "PYTHONPATH": str(SRC)},
            capture_output=True,
            text=True,
            timeout=30,
        )
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertIn("History", result.stdout)


if __name__ == "__main__":
    unittest.main(verbosity=2)
