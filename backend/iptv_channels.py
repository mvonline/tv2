"""Small, opt-in-by-ID set of public live channels from IPTV-org."""
import re
from concurrent.futures import ThreadPoolExecutor
from typing import NamedTuple
from urllib.parse import urljoin, urlsplit

import requests
from bein_streams import MASTERS, is_bein_url

INDEX = "https://iptv-org.github.io/iptv/index.m3u"
BASE = "https://iptv-org.github.io/iptv"
PREFIX = BASE + "/sport-live-tv/"


class Station(NamedTuple):
    slug: str
    name: str
    host: str
    group: str = "Sports"
    limited: bool = False


# Keep the order stable. Only fetch manifests from these known CDN hosts.
STATIONS = {
    "FIFAPlus.uk@English": Station("fifa-plus", "FIFA+", "95cedebd.wurl.com"),
    "FIFAPlusWomen.uk@English": Station("fifa-plus-women", "FIFA+ Women", "cffda8ff.wurl.com"),
    "AlIraqiaSport.iq@SD": Station("al-iraqia-sport", "Al Iraqia Sport", "imn-live.esite-lab.com"),
    "ACISportTV.it@SD": Station("aci-sport-tv", "ACI Sport TV", "webstream.multistream.it"),
    "beINSPORTSXTRA.us@SD": Station("bein-xtra", "beIN SPORTS XTRA", "bein-xtra-bein.amagi.tv"),
    "beINSPORTSXTRAenEspanol.us@SD": Station("bein-xtra-es", "beIN SPORTS XTRA en Español", "dc1644a9jazgj.cloudfront.net"),
    "beINSports.qa@MENA": Station("bein-sports-mena", "beIN SPORTS MENA", "edge01.cdn.omxx.net"),
    "SkySportsF1.uk@SD": Station("sky-sports-f1-uk", "Sky Sports F1 UK", "cdn.stmify.com"),
    "SkySportF1.de@SD": Station("sky-sport-f1-de", "Sky Sport F1 DE", "94.130.48.67:8042"),
    "SkySportF1.it@SD": Station("sky-sport-f1-it", "Sky Sport F1 IT", "vuvuu-geil-m3u8.yaskar661.workers.dev"),
}

# Use exact regional IDs. The France feed shares the MENA channel ID.
for number in range(1, 9):
    STATIONS[f"beINSports{number}.qa@MENA"] = Station(
        f"bein-sports-{number}", f"beIN SPORTS {number}", "edge01.cdn.omxx.net")
for number in range(1, 4):
    STATIONS[f"beINSportsEnglish{number}.qa@SD"] = Station(
        f"bein-sports-english-{number}", f"beIN SPORTS English {number}", "27.124.71.27")

STATIONS.update({
    "BahrainSports1.bh@SD": Station("bahrain-sports-1", "Bahrain Sports 1", "5c7b683162943.streamlock.net", limited=True),
    "BahrainSports2.bh@SD": Station("bahrain-sports-2", "Bahrain Sports 2", "5c7b683162943.streamlock.net", limited=True),
    "KTVSport.kw@SD": Station("ktv-sport", "Kuwait Sport", "kwtspta.cdn.mangomolo.com"),
    "KTVSportPlus.kw@SD": Station("ktv-sport-plus", "Kuwait Sport Plus", "kwtsplta.cdn.mangomolo.com"),
    "OmanSportsTV.om@SD": Station("oman-sports", "Oman Sports TV", "partneta.cdn.mgmlcdn.com", limited=True),
    "JordanSport.jo@SD": Station("jordan-sport", "Jordan Sport", "jrtv-live.ercdn.net", limited=True),
    "RedBullTV.at@EUMENA": Station("red-bull-tv", "Red Bull TV", "3ea22335.wurl.com"),
    "ATGLive.se@SD": Station("atg-live", "ATG Live", "kanal75xto-llhls.akamaized.net"),
    "SVT1.se@HD": Station("svt1", "SVT1", "svt-live-channel.akamaized.net", "Undefined", limited=True),
    "SVT2.se@HD": Station("svt2", "SVT2", "svt-live-channel.akamaized.net", "Undefined", limited=True),
    "Kunskapskanalen.se@HD": Station("kunskapskanalen", "Kunskapskanalen", "svt-live-channel.akamaized.net", "Education", limited=True),
    "AMCThrillers.us@SD": Station("amc-thrillers", "AMC Thrillers", "amc-rushbyamc-1-us.vizio.wurl.tv", "Movies"),
    "GravitasMovies.us@SD": Station("gravitas-movies", "Gravitas Movies", "d6dg3ebeih71x.cloudfront.net", "Movies"),
    "MovieSphere.us@UK": Station("moviesphere-uk", "MovieSphere UK", "moviesphereuk-samsunguk.amagi.tv", "Movies"),
    "30ATVClassicMovies.us@SD": Station("30a-classic-movies", "30A TV Classic Movies", "30a-tv.com", "Movies"),
    "24HourFreeMovies.us@SD": Station("24-hour-free-movies", "24 Hour Free Movies", "d1j2u714xk898n.cloudfront.net", "Movies"),
    "SonyMovies.us@SD": Station("sony-movies-us", "Sony Movies US", "a-cdn.klowdtv.com", "Movies"),
    "NOST.us@SD": Station("nost", "NOST", "a-cdn.klowdtv.com", "Movies"),
})

# Match the upstream group separately from the site's topic and watch path.
CATEGORIES = {
    "Sports": ("/sport-live-tv", "sport"),
    "Movies": ("/english-film-tv", "movie"),
    "Education": ("/swedish-education-tv", "education"),
    "Undefined": ("/swedish-entertainment-tv", "entertainment"),
}


def candidates(text):
    station = None
    for line in text.splitlines():
        line = line.strip()
        if line.startswith("#EXTINF:"):
            match = re.search(r'\btvg-id="([^"]+)"', line)
            station = match[1] if match else None
            entry = STATIONS.get(station)
            groups = re.search(r'\bgroup-title="([^"]+)"', line)
            if not entry or not groups or entry.group not in groups[1].split(";"):
                station = None
            elif ("[" in line and not entry.limited) or "http-user-agent=" in line or "http-referrer=" in line:
                station = None
        elif line and not line.startswith("#"):
            if station in STATIONS:
                yield station, line
            station = None


def live(url, host, *, proxy=False):
    for _ in range(2):
        parsed = urlsplit(url)
        permitted = is_bein_url(url) if proxy else parsed.scheme == "https"
        if not permitted or parsed.netloc != host or not parsed.path.endswith(".m3u8"):
            return False
        with requests.get(url, timeout=8, allow_redirects=False, stream=True,
                          headers={} if proxy else {"Origin": "https://tv2.vafa.one"}) as response:
            if response.status_code != 200 or (not proxy and response.headers.get("Access-Control-Allow-Origin") != "*"):
                return False
            text = next(response.iter_content(512_000), b"").decode("utf-8-sig")
        if not text.startswith("#EXTM3U") or "#EXT-X-ENDLIST" in text:
            return False
        if "#EXTINF:" in text and "#EXT-X-TARGETDURATION:" in text:
            return True
        lines = text.splitlines()
        child = next((lines[i+1] for i, line in enumerate(lines[:-1])
                      if line.startswith("#EXT-X-STREAM-INF:")), None)
        if not child:
            return False
        url = urljoin(url, child.strip())
    return False


def merge_iptv(channels, previous):
    """Refresh full catalogs without breaking a scrape on an upstream outage."""
    try:
        response = requests.get(INDEX, timeout=15)
        response.raise_for_status()
        urls = dict(candidates(response.content.decode("utf-8-sig")))
    except (requests.RequestException, UnicodeError) as error:
        print(f"[iptv] index unavailable: {error}")
        urls = {}

    def refresh(station):
        entry = STATIONS[station]
        slug, name, host = entry.slug, entry.name, entry.host
        path, topic = CATEGORIES[entry.group]
        page = f"{BASE}{path}/{slug}"
        item = previous.get(page)
        url = urls.get(station)
        proxy = bool(url and url == MASTERS.get(station))
        try:
            if url and urlsplit(url).netloc != host:
                print(f"[iptv] {name}: review new source host {urlsplit(url).hostname}")
            elif url and live(url, host, proxy=proxy):
                logo = "bein-sports" if slug.startswith("bein-sports-") else slug
                ext = "png" if slug == "red-bull-tv" else "svg"
                item = dict(page_url=page, name=name, stream_url=url, stream_type="hls",
                            stream_host=host, requires_proxy=proxy, raw_iframe_src=None,
                            logo=f"logo/iptv-{logo}.{ext}", category_path=path,
                            slug=slug, media_type="tv", ai_category=topic)
            else:
                print(f"[iptv] no verified live playlist for {name}, keeping previous if available")
        except (requests.RequestException, ValueError, OSError) as error:
            print(f"[iptv] {name}: {error}")
        return item

    seen = {c.get("stream_url") for c in channels}
    slugs = {c.get("slug") for c in channels}
    # Probe independently, then append in catalog order to keep TV numbers stable.
    with ThreadPoolExecutor(max_workers=4) as pool:
        results = list(pool.map(refresh, STATIONS))
    for item in results:
        if item and item["slug"] not in slugs and item["stream_url"] not in seen:
            channels.append(item)
            slugs.add(item["slug"])
            seen.add(item["stream_url"])
