import unittest
from unittest.mock import patch

import requests

from persiana_epg import FEEDS, PAGE, ORIGIN, candidates, merge_epg, probe, sample

URL = "https://iptv.tapesh.tv/tapeshiran/playlist.m3u8"
ROW = '#EXTINF:-1 tvg-id="" group-title="TV",تپش ایران\n' + URL
TS = (b"G" + bytes(187)) * 3


class PlaylistTests(unittest.TestCase):
    def test_only_reviewed_titles_and_hosts(self):
        self.assertEqual(list(candidates(ROW)), [("تپش ایران", URL)])
        for row in (ROW.replace("تپش ایران", "تپش"), ROW.replace("https:", "http:"),
                    ROW.replace("tapesh.tv", "tapesh.tv.invalid"), ROW + "`"):
            self.assertEqual(list(candidates(row)), [])

    @patch("persiana_epg.requests.get")
    def test_chunked_response_is_bounded(self, get):
        response = get.return_value.__enter__.return_value
        response.is_redirect = False
        response.iter_content.return_value = iter([b"#EXT", b"M3U", b"\nmore"])
        self.assertEqual(sample(URL, "iptv.tapesh.tv", 7)[2], b"#EXTM3U")

    @patch("persiana_epg.requests.get")
    def test_untrusted_redirect_is_not_fetched(self, get):
        response = get.return_value.__enter__.return_value
        response.is_redirect = True
        response.headers = {"Location": "https://unrelated.example/live"}
        with self.assertRaises(ValueError):
            sample(URL, "iptv.tapesh.tv", 1024)
        get.assert_called_once()

    @patch("persiana_epg.sample")
    def test_telewebion_master_and_segment(self, read):
        base = "https://live.telewebion.ir/live/master.m3u8"
        read.side_effect = [
            (base, {}, b"#EXTM3U\nEXT-X-VERSION:6\n#EXT-X-STREAM-INF:BANDWIDTH=2000\nlow/index.m3u8"),
            (base, {}, b"#EXTM3U\n#EXT-X-TARGETDURATION:5\n#EXTINF:5,\npart.ts"),
            (base, {}, TS),
        ]
        self.assertEqual(probe(FEEDS["حبیب"], base), "hls")
        self.assertEqual(read.call_args_list[1].args[0], "https://live.telewebion.ir/live/low/index.m3u8")

    @patch("persiana_epg.sample")
    def test_not_live_or_invalid_media(self, read):
        headers = {"Access-Control-Allow-Origin": ORIGIN}
        playlist = b"#EXTM3U\n#EXT-X-TARGETDURATION:5\n#EXTINF:5,\npart.ts"
        read.return_value = (URL, headers, playlist + b"\n#EXT-X-ENDLIST")
        self.assertIsNone(probe(FEEDS["تپش ایران"], URL))
        read.side_effect = [(URL, headers, playlist), (URL, {}, b"<html>blocked</html>")]
        self.assertIsNone(probe(FEEDS["تپش ایران"], URL))

    @patch("persiana_epg.sample")
    def test_radio_mime(self, read):
        for mime, kind in [("audio/aacp", "aac"), ("audio/mpeg", "mp3"), ("text/html", None)]:
            read.return_value = ("", {"Content-Type": mime}, bytes(1024))
            self.assertEqual(probe(FEEDS["KIRN 670"], "https://ice41.securenetsystems.net/KIRN"), kind)

    @patch("persiana_epg.requests.get")
    @patch("persiana_epg.probe")
    def test_no_duplicates_and_recover_on_outage(self, check, get):
        get.return_value.content = ROW.encode()
        check.return_value = None
        rows = []
        merge_epg(rows, {})
        self.assertEqual(rows, [])
        check.return_value = "hls"
        merge_epg(rows, {})
        merge_epg(rows, {})
        self.assertEqual(len(rows), 1)
        self.assertEqual(rows[0]["page_url"], PAGE + "tapesh-iran")
        for key in ("name", "slug", "stream_url"):
            other = [{key: rows[0][key]}]
            merge_epg(other, {})
            self.assertEqual(len(other), 1)
        previous = {rows[0]["page_url"]: rows[0]}
        for failure in (False, True):
            check.side_effect = requests.Timeout()
            if failure:
                get.side_effect = requests.Timeout()
            restored = []
            merge_epg(restored, previous)
            self.assertEqual(restored, rows)
