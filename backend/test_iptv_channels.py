import unittest
from unittest.mock import patch

import requests

from iptv_channels import candidates, live, merge_iptv, PREFIX

URL = "https://95cedebd.wurl.com/live.m3u8"
ROW = '#EXTINF:-1 tvg-id="FIFAPlus.uk@English" group-title="Sports",FIFA+\r\n' + URL


class SportsFeedTests(unittest.TestCase):
    def test_only_selected_sports(self):
        for row in [ROW.replace("Sports", "News"), ROW.replace("English", "French"),
                    ROW.replace("FIFA+","FIFA+ [Geo-blocked]")]:
            self.assertEqual(list(candidates(row)), [])
        self.assertEqual(list(candidates(ROW)), [("FIFAPlus.uk@English", URL)])

    @patch("iptv_channels.requests.get")
    def test_skip_vod_and_external_host(self, fetch):
        self.assertFalse(live(URL, "other.test"))
        fetch.assert_not_called()
        response = fetch.return_value.__enter__.return_value
        response.status_code = 200
        response.headers = {"Access-Control-Allow-Origin":"*"}
        response.iter_content.return_value = iter([b"#EXTM3U\n#EXT-X-TARGETDURATION:5\n#EXTINF:5,\na.ts\n#EXT-X-ENDLIST"])
        self.assertFalse(live(URL, "95cedebd.wurl.com"))

    @patch("iptv_channels.requests.get")
    def test_merge_and_recover(self, fetch):
        fetch.return_value.content = ROW.encode()
        channels = []
        with patch("iptv_channels.live", return_value=True):
            merge_iptv(channels, {})
            merge_iptv(channels, {})
        self.assertEqual(len(channels), 1)
        self.assertFalse(channels[0]["requires_proxy"])
        fetch.side_effect = requests.Timeout()
        recovered = []
        merge_iptv(recovered, {PREFIX+"fifa-plus":channels[0]})
        self.assertEqual(recovered, channels)

    def test_direct_sports_feeds(self):
        sky = ROW.replace("FIFAPlus.uk@English", "SkySportsF1.uk@SD").replace(
            URL, "https://cdn.stmify.com/out/v1/SKY_SPORTS_F1/index.m3u8")
        self.assertEqual(list(candidates(sky))[0][0], "SkySportsF1.uk@SD")
        self.assertFalse(list(candidates(sky.replace('group-title', 'http-referrer="https://example.org/" group-title'))))
        base = "https://bein-xtra-bein.amagi.tv/"
        bein = ROW.replace("FIFAPlus.uk@English", "beINSPORTSXTRA.us@SD").replace(URL, base+"playlist.m3u8")
        self.assertEqual(list(candidates(bein)), [("beINSPORTSXTRA.us@SD", base+"playlist.m3u8")])

    def test_bein_regions_and_http_only_feeds(self):
        ids = [f"beINSports{i}.qa@MENA" for i in range(1, 9)]
        ids += [f"beINSportsEnglish{i}.qa@SD" for i in range(1, 4)]
        rows = [ROW.replace("FIFAPlus.uk@English", key)
                for key in ids + ["beINSports1.qa@France", "beINSports9.qa@MENA"]]
        self.assertEqual([key for key, _ in candidates("\n".join(rows))], ids)
        with patch("iptv_channels.requests.get") as fetch:
            self.assertFalse(live("http://27.124.71.27/beIN_Sports_1/index.m3u8", "27.124.71.27"))
            fetch.assert_not_called()

    @patch("iptv_channels.requests.get")
    def test_mena_proxy_without_cors(self, fetch):
        from bein_streams import MENA
        row = ROW.replace("FIFAPlus.uk@English", "beINSports.qa@MENA")
        fetch.return_value.content = row.replace(URL, MENA+"index.m3u8").encode()
        response = fetch.return_value.__enter__.return_value
        response.status_code = 200
        response.headers = {}
        response.iter_content.side_effect = [
            iter([b"#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=2000000\ntracks-v1a1/mono.ts.m3u8"]),
            iter([b"#EXTM3U\n#EXT-X-TARGETDURATION:10\n#EXTINF:10,\n2026/12/13/16/28/20-10000.ts"])]
        channels = []
        merge_iptv(channels, {})
        self.assertTrue(channels[0]["requires_proxy"])
        self.assertEqual(channels[0]["slug"], "bein-sports-mena")

    @patch("iptv_channels.live", return_value=True)
    @patch("iptv_channels.requests.get")
    def test_swedish_movie_and_sports_order(self, fetch, _live):
        from iptv_channels import STATIONS
        rows = []
        for key, group, flag in [
            ("AMCThrillers.us@SD", "Movies", ""),
            ("SVT1.se@HD", "Undefined", " [Geo-blocked]"),
            ("RedBullTV.at@EUMENA", "Outdoor;Sports", ""),
        ]:
            rows.append(f'#EXTINF:-1 tvg-id="{key}" group-title="{group}",Station{flag}\n'
                        f'https://{STATIONS[key].host}/index.m3u8')
        fetch.return_value.content = "\n".join(rows).encode()
        channels = []
        merge_iptv(channels, {})
        self.assertEqual([c["ai_category"] for c in channels], ["sport", "entertainment", "movie"])
        self.assertEqual(channels[-1]["category_path"], "/english-film-tv")
        self.assertTrue(all(not c["requires_proxy"] for c in channels))
