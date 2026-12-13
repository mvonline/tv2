import json
import unittest
from unittest.mock import patch
from urllib.parse import parse_qs, urlparse

import httpx

import aparatchii
import hls_proxy
from extract_stream import extract_channel_page


class PlaybackTests(unittest.IsolatedAsyncioTestCase):
    master = "https://gg.hls2.xyz/live/Persiana%20Sports/playlist.m3u8"
    page = "https://www.aparatchii.com/sports/persiana"

    def test_javascript_template(self):
        url = self.master + "?language=en&view=1"
        html = f"<script>const rawVideoUrl = `{url}`;</script>"
        self.assertEqual(extract_channel_page(html, self.page)["stream_url"], url)

    async def test_signed_playback(self):
        signed = self.master.replace("%20", " ") + "?wmsAuthSign=test"
        child = "chunks.m3u8?nimblesessionid=7&wmsAuthSign=test"
        calls = []

        def upstream(request):
            calls.append(request)
            if request.method == "POST":
                self.assertEqual(str(request.url), aparatchii.ORIGIN + "/token.php")
                self.assertEqual(request.headers["Referer"], self.page)
                self.assertEqual(parse_qs(request.content.decode()), {"video_url": [self.master]})
                return httpx.Response(200, json={"url": signed})
            self.assertEqual(request.headers["Origin"], aparatchii.ORIGIN)
            return httpx.Response(200, text="#EXTM3U\n" + child)

        catalog = {"channels": [{"stream_url": self.master, "page_url": self.page}]}
        async with httpx.AsyncClient(transport=httpx.MockTransport(upstream)) as client:
            with patch("aparatchii.channels_json_path") as path, patch.object(
                hls_proxy, "get_client", return_value=client
            ), patch.object(hls_proxy, "_manifest_cache", {}), patch.object(aparatchii, "_links", aparatchii.OrderedDict()):
                path.return_value.read_bytes.return_value = json.dumps(catalog).encode()
                body, base = await hls_proxy._fetch_upstream_manifest(self.master)
                self.assertEqual(str(calls[1].url), self.master + "?wmsAuthSign=test")
                result = hls_proxy.rewrite_playlist(body, base, "/proxy/hls")
                self.assertNotIn("wmsAuthSign", result)
                ref = parse_qs(urlparse(result.splitlines()[1]).query)["ref"][0]
                await hls_proxy._fetch_upstream_manifest(aparatchii.lookup(ref))
                self.assertEqual(str(calls[2].url), self.master.replace("playlist.m3u8", child))
                with patch("aparatchii.time.monotonic", return_value=float("inf")):
                    self.assertIsNone(aparatchii.lookup(ref))
                with self.assertRaises(httpx.RequestError):
                    await aparatchii.resolve_master(client, self.master + "?unknown")
                self.assertEqual(len(calls), 3)
