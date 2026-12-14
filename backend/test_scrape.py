import json
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

from extract_stream import extract_channel_page
from scrape import BASE_URL, pin_hls_streams, run
from validate_channels import validate_channels


class ScraperTests(unittest.TestCase):
    path = "/farsi-entertainment-tv/persiana-sports"
    page = BASE_URL + path
    url = "https://gg.hls2.xyz/live/IR%20-%20Persiana%20Sports/playlist.m3u8"

    def test_irib_hls_overrides_glwiz_and_iframe(self):
        other = dict(page_url=self.page, stream_url=self.url)
        channels = [dict(page_url=BASE_URL + "/irib-live-tv/" + slug,
                         stream_url="https://example.glwiz.com/live.m3u8?session=temp",
                         raw_iframe_src="https://example.glwiz.com/", requires_proxy=False)
                    for slug in ("irib3-live", "irib-varzesh-live-tv")]
        pin_hls_streams([*channels, other])
        for item, path in zip(channels, ("tv33", "irib-varzesh")):
            self.assertEqual(item["stream_url"], f"https://gg.hls2.xyz/live2/{path}/playlist.m3u8")
            self.assertEqual(item["stream_host"], "gg.hls2.xyz")
            self.assertEqual(item["stream_type"], "hls")
            self.assertTrue(item["requires_proxy"])
            self.assertIsNone(item["raw_iframe_src"])
        self.assertEqual(other, dict(page_url=self.page, stream_url=self.url))

    def test_player_quotes_query_and_other_playlists(self):
        for quote in ('"', "'", "`"):
            with self.subTest(quote=quote):
                raw = self.url.replace("/", r"\/") + "?a=1&amp;b=2"
                html = f'<script>let ad="https://example.org/ad.m3u8"; const rawVideoUrl = {quote}{raw}{quote};</script>'
                item = extract_channel_page(html, self.page)
                self.assertEqual(item["stream_url"], self.url + "?a=1&b=2")
                self.assertEqual(item["stream_type"], "hls")
                self.assertTrue(item["requires_proxy"])

    def test_radio_and_html_sources(self):
        cases = [
            ('<script>play(`https://example.org/song.mp3?a=1`);</script>', 'https://example.org/song.mp3?a=1', 'mp3'),
            ('<video src="/a.m3u8?x=1"></video>', BASE_URL + '/a.m3u8?x=1', 'hls'),
            ('<script>play(`https://example.org/live.m3u8`);</script>', 'https://example.org/live.m3u8', 'hls'),
        ]
        for html, url, kind in cases:
            item = extract_channel_page(html, self.page)
            self.assertEqual((item["stream_url"], item["stream_type"]), (url, kind))

    def test_invalid_catalog_rejected(self):
        for url in (self.url + "`;", self.url + ";", self.url + "${suffix}", None):
            with self.assertRaises(ValueError):
                validate_channels({"count": 1, "channels": [{"stream_url": url}]})

    @patch("scrape.merge_epg")
    @patch("scrape.merge_iptv")
    def test_failed_scrape_keeps_previous_file(self, _merge, epg):
        with tempfile.TemporaryDirectory() as tmp:
            out = Path(tmp) / "channels.json"
            old = {"page_url": self.page, "stream_url": self.url, "stream_type": "hls"}
            out.write_text(json.dumps({"count": 1, "channels": [old]}))
            with patch("scrape.resolve_category_seeds", return_value=["/tv"]), patch(
                "scrape.discover_channel_paths", return_value={self.path}
            ), patch("scrape.fetch", return_value="<html></html>") as fetch:
                run(delay_s=0, out_path=out, categories=None, logo_dir=Path(tmp))
                epg.assert_called_once()
                self.assertEqual(json.loads(out.read_text())["channels"], [old])
                before = out.read_bytes()
                fetch.return_value = f'<video src="{self.url}`;"></video>'
                with self.assertRaises(ValueError):
                    run(delay_s=0, out_path=out, categories=None, logo_dir=Path(tmp))
                self.assertEqual(out.read_bytes(), before)
