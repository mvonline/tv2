"""Reviewed live feeds from persiana-tv-epg. Never crawl arbitrary playlist URLs."""
from concurrent.futures import ThreadPoolExecutor
from typing import NamedTuple
from urllib.parse import urljoin, urlsplit

import requests

from ai_categorize import categorize_channel
from config import stream_requires_proxy
from iptv_channels import BASE

PLAYLIST = "https://raw.githubusercontent.com/Samhouston010/persiana-tv-epg/main/final.m3u"
# Synthetic route IDs use the existing supplemental namespace recognized by
# installed clients. The actual source is recorded separately in source_playlist.
PAGE = BASE + "/persiana-epg/"
ORIGIN = "https://tv2.vafa.one"


class Feed(NamedTuple):
    slug: str
    host: str
    category: str
    logo: str


# Most entries have no tvg-id. Match the exact playlist title and reviewed host.
# Insertion order determines the order of new channels.
FEEDS = {
    "اکو ۲۰۲۶ - تهران": Feed("eco-2026-tehran", "ncdn.telewebion.ir", "irib-live-tv", "logo/epg-eco-2026-tehran.webp"),
    "حبیب": Feed("habib-tv", "ncdn.telewebion.ir", "farsi-religious-tv", "logo/epg-habib-tv.png"),
    "گلخانه": Feed("golkhane-tv", "ncdn.telewebion.ir", "farsi-entertainment-tv", "logo/epg-golkhane-tv.png"),
    "لبیک": Feed("labbayk-tv", "ncdn.telewebion.ir", "farsi-religious-tv", "logo/epg-labbayk-tv.png"),
    "رویا": Feed("roya-tv", "ncdn.telewebion.ir", "farsi-entertainment-tv", "logo/epg-roya-tv.png"),
    "رضوی": Feed("razavi-tv", "ncdn.telewebion.ir", "farsi-religious-tv", "logo/epg-razavi-tv.png"),
    "کارون": Feed("karoon-tv", "ncdn.telewebion.ir", "irib-ostani-live-tv", "logo/epg-karoon-tv.png"),
    "بسیج": Feed("basij-tv", "ncdn.telewebion.ir", "irib-live-tv", "logo/epg-basij-tv.png"),
    "نصف جهان": Feed("nesfe-jahan", "ncdn.telewebion.ir", "irib-ostani-live-tv", "logo/epg-nesfe-jahan.png"),
    "زعفران": Feed("zaferan-tv", "ncdn.telewebion.ir", "irib-ostani-live-tv", "logo/epg-zaferan-tv.png"),
    "نگارستان": Feed("negarestan-tv", "ncdn.telewebion.ir", "irib-ostani-live-tv", "logo/epg-negarestan-tv.png"),
    "مکران": Feed("makran-tv", "ncdn.telewebion.ir", "irib-ostani-live-tv", "logo/epg-makran-tv.png"),
    "کاسپین": Feed("caspian-tv", "ncdn.telewebion.ir", "irib-ostani-live-tv", "logo/epg-caspian-tv.png"),
    "English Club TV": Feed("english-club-tv", "dash2.antik.sk", "english-education-tv", "logo/epg-english-club-tv.svg"),
    "تپش ایران": Feed("tapesh-iran", "iptv.tapesh.tv", "farsi-entertainment-tv", "logo/epg-tapesh-iran.svg"),
    "KIRN 670": Feed("kirn-670", "ice41.securenetsystems.net", "iranian-live-radio", "logo/epg-kirn-670.jpg"),
    "رادیو شما": Feed("radio-shoma", "stream.radiojar.com", "iranian-live-radio", "logo/epg-radio-shoma.png"),
    "رادیو بامداد": Feed("radio-bamdad", "s3.radio.co", "iranian-live-radio", "logo/epg-radio-bamdad.jpg"),
    "کنگره ایرانیان": Feed("iranian-congress", "stream.zenolive.com", "iranian-live-radio", "logo/epg-iranian-congress.jpg"),
    "RFI فارسی": Feed("rfi-farsi", "rfipersan96k.ice.infomaniak.ch", "iranian-live-radio", "logo/epg-rfi-farsi.png"),
    "PMC Select": Feed("pmc-select", "s5.radio.co", "iranian-live-radio", "logo/epg-pmc-select.svg"),
    "رادیو میهن": Feed("radio-mihan", "radio.mihantv.com", "iranian-live-radio", "logo/epg-radio-mihan.jpg"),
    "الجزیره انگلیسی": Feed("al-jazeera-english", "live-hls-web-aje-gcp.thehlive.com", "international-news-tv", "logo/epg-al-jazeera-english.svg"),
    "France 24 EN": Feed("france-24-en", "a-cdn.klowdtv.com", "international-news-tv", "logo/epg-france-24-en.svg"),
    "DW News": Feed("dw-news", "dwamdstream102.akamaized.net", "international-news-tv", "logo/epg-dw-news.svg"),
    "CBS News": Feed("cbs-news", "cbsn-us.cbsnstream.cbsnews.com", "international-news-tv", "logo/epg-cbs-news.svg"),
    "Bloomberg": Feed("bloomberg", "liveproduseast.global.ssl.fastly.net", "international-news-tv", "logo/epg-bloomberg.svg"),
    "Newsmax": Feed("newsmax", "nmxlive.akamaized.net", "international-news-tv", "logo/epg-newsmax.svg"),
    "WION": Feed("wion", "d7x8z4yuq42qn.cloudfront.net", "international-news-tv", "logo/epg-wion.svg"),
    "NHK World": Feed("nhk-world", "nhk.lls.pbs.org", "international-news-tv", "logo/epg-nhk-world.svg"),
    "CGTN English": Feed("cgtn-english", "english-livetx.cgtn.com", "international-news-tv", "logo/epg-cgtn-english.svg"),
    "Kan 11": Feed("kan-11", "kancdn.medonecdn.net", "international-entertainment-tv", "logo/epg-kan-11.svg"),
    "Fashion TV": Feed("fashion-tv", "ftv1.b-cdn.net", "lifestyle-live-tv", "logo/epg-fashion-tv.svg"),
    "Al Jazeera Arabic": Feed("al-jazeera-arabic", "live-hls-web-aja.getaj.net", "international-news-tv", "logo/epg-al-jazeera-english.svg"),
    "Al Arabiya": Feed("al-arabiya", "av.alarabiya.net", "international-news-tv", "logo/epg-al-arabiya.svg"),
    "Travelxp": Feed("travelxp", "27c980761ff9437d929e64647afe183a.mediatailor.us-east-1.amazonaws.com", "lifestyle-live-tv", "logo/epg-travelxp.svg"),
    "True-Crime": Feed("true-crime", "amg00376-magellan-amg00376c11-rakuten-us-1700.playouts.now.amagi.tv", "english-scientific-tv", "logo/epg-true-crime.svg"),
}

# Only these providers use cross-host redirects or segment URLs.
CDNS = {
    "ncdn.telewebion.ir": ".telewebion.ir",
    "stream.radiojar.com": ".radiojar.com",
    "stream.zenolive.com": ".surfernetwork.com",
    "kancdn.medonecdn.net": ".cdn.avcom-bezeq.tv",
    FEEDS["Travelxp"].host: ".wurl.tv",
}


def candidates(text):
    name = None
    for line in text.splitlines():
        line = line.strip()
        if line.startswith("#EXTINF:"):
            name = line.partition(",")[2].split(" group-title=")[0].strip()
        elif line and not line.startswith("#"):
            feed = FEEDS.get(name)
            if (feed and line.startswith(f"https://{feed.host}/")
                    and not any(c.isspace() or c in r"""<>'"\`{}""" for c in line)):
                yield name, line
            name = None


def sample(url, host, size):
    for _ in range(4):
        parsed = urlsplit(url)
        if parsed.scheme != "https" or (parsed.netloc != host and
                not (host in CDNS and parsed.netloc.endswith(CDNS[host]))):
            raise ValueError("unapproved stream host")
        with requests.get(url, stream=True, allow_redirects=False, timeout=8,
                          headers={"Origin": ORIGIN}) as response:
            if response.is_redirect:
                url = urljoin(url, response.headers["Location"])
                continue
            response.raise_for_status()
            # A single HTTP chunk can end halfway through an HLS tag.
            data = bytearray()
            for chunk in response.iter_content(min(size, 8192)):
                data.extend(chunk)
                if len(data) >= size:
                    break
            return url, response.headers, bytes(data[:size])
    raise ValueError("too many redirects")


def probe(feed, url):
    if feed.category == "iranian-live-radio":
        _, headers, data = sample(url, feed.host, 1024)
        mime = headers.get("Content-Type", "").split(";")[0].lower()
        if len(data) >= 128 and mime.startswith("audio/"):
            return "aac" if "aac" in mime else "mp3"
        return None

    for _ in range(3):
        base, headers, data = sample(url, feed.host, 128_000)
        if not stream_requires_proxy(url) and headers.get("Access-Control-Allow-Origin") not in ("*", ORIGIN):
            return None
        text = data.decode("utf-8-sig")
        if not text.startswith("#EXTM3U") or "#EXT-X-ENDLIST" in text:
            return None
        # Some Telewebion masters omit the # before EXT-X-VERSION.
        lines = [line.strip() for line in text.splitlines()]
        target = next((line for line in lines if line and not line.startswith(("#", "EXT-X-"))), None)
        if not target:
            return None
        url = urljoin(base, target)
        if "#EXTINF:" in text and "#EXT-X-TARGETDURATION:" in text:
            _, _, media = sample(url, feed.host, 1024)
            if media[:377:188] == b"GGG" or media[4:8] in (b"styp", b"moof", b"sidx", b"ftyp"):
                return "hls"
            return None
        if "#EXT-X-STREAM-INF:" not in text:
            return None
    return None


def merge_epg(channels, previous):
    try:
        response = requests.get(PLAYLIST, timeout=15)
        response.raise_for_status()
        urls = dict(candidates(response.content.decode("utf-8-sig")))
    except (requests.RequestException, UnicodeError) as error:
        print(f"[epg] playlist unavailable: {error}")
        urls = {}

    def refresh(name):
        feed = FEEDS[name]
        page = PAGE + feed.slug
        url = urls.get(name)
        try:
            kind = probe(feed, url) if url else None
        except (requests.RequestException, ValueError, OSError) as error:
            print(f"[epg] {name}: {type(error).__name__}")
            kind = None
        if not kind:
            return previous.get(page)
        item = dict(page_url=page, source_playlist=PLAYLIST, name=name, slug=feed.slug, stream_url=url, stream_type=kind,
                    stream_host=feed.host, requires_proxy=stream_requires_proxy(url),
                    raw_iframe_src=None, logo=feed.logo, category_path="/" + feed.category,
                    media_type="tv" if kind == "hls" else "radio")
        item["ai_category"] = categorize_channel(item)
        return item

    with ThreadPoolExecutor(max_workers=5) as pool:
        append_unique(channels, pool.map(refresh, FEEDS))


def append_unique(channels, items):
    streams = {c.get("stream_url") for c in channels}
    slugs = {c.get("slug") for c in channels}
    names = {(c.get("name") or "").strip().casefold() for c in channels}
    for item in items:
        if not item:
            continue
        name = item["name"].strip().casefold()
        if item["slug"] in slugs or item["stream_url"] in streams or name in names:
            continue
        channels.append(item)
        slugs.add(item["slug"])
        streams.add(item["stream_url"])
        names.add(name)
