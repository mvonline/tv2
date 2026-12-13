"""TV smoke test for local Docker. Requires Python Playwright and Google Chrome.

Start Docker Compose and run python tests/tv_remote.py. The catalog is synthetic
and all stream, logo and analytics traffic is intercepted in the browser.
"""
from urllib.parse import urlsplit

from playwright.sync_api import expect, sync_playwright


def station(number):
    return {
        "name": f"Station {number:03}",
        "slug": f"station-{number}",
        "page_url": f"https://example.org/tv/station-{number}",
        "stream_url": f"https://example.org/{number}.m3u8",
        "logo": f"logo/station-{number}.svg",
        "stream_type": "hls",
        "media_type": "tv",
        "category_path": "/farsi-film-tv",
        "ai_category": "sport" if number % 2 else None,
        "requires_proxy": True,
    }


def run(browser):
    page = browser.new_page(user_agent="Android TV", viewport={"width": 1280, "height": 720})
    channels = [station(n) for n in range(1, 317)]
    logos, views, errors = set(), [], []
    page.on("pageerror", lambda error: errors.append(str(error)))

    def respond(route):
        url = urlsplit(route.request.url)
        path = url.path
        if url.hostname != "localhost":
            route.abort()
        elif path == "/data/channels.json":
            route.fulfill(json={"channels": channels, "count": len(channels)})
        elif path.startswith("/logo/"):
            logos.add(path)
            route.fulfill(content_type="image/svg+xml", body='<svg xmlns="http://www.w3.org/2000/svg"/>')
        elif path == "/api/analytics/view":
            views.append(route.request.post_data_json["channel_slug"])
            route.fulfill(status=204)
        elif path.startswith("/api/"):
            route.fulfill(json=[] if path == "/api/categories" else {})
        elif path.startswith("/proxy/"):
            route.fulfill(status=404)
        else:
            route.continue_()

    page.route("**/*", respond)
    page.goto("http://localhost:8080/guide", wait_until="domcontentloaded")
    rows = page.locator(".tv-row")
    expect(rows).to_have_count(7)
    expect(rows.first).to_be_focused()
    assert len(logos) <= 7
    press = page.keyboard.press
    press("PageDown")
    expect(rows.first).to_contain_text("Station 008")
    expect(rows.first).to_be_focused()
    assert len(logos) <= 14
    press("ArrowLeft")
    expect(page.locator(".channel-numpad")).to_be_visible()
    press("Escape")
    expect(rows.first).to_be_focused()
    search = page.get_by_role("searchbox")
    search.fill("Station 0123")
    press("Backspace")
    expect(search).to_have_value("Station 012")
    expect(rows).to_have_count(1)
    press("ArrowDown")
    press("Enter")
    page.wait_for_url("**/*station-12")
    expect(page.locator("video")).to_have_count(1)
    expect(rows).to_have_count(0)
    press("ArrowDown")
    press("Escape")
    page.wait_for_timeout(400)
    assert page.url.endswith("station-12")
    page.evaluate("""async () => {
      for (let i = 0; i < 5; i++) {
        document.body.dispatchEvent(new KeyboardEvent('keydown', {
          key: 'ArrowDown', bubbles: true, cancelable: true, repeat: i > 0
        }))
        await new Promise(resolve => setTimeout(resolve, 60))
      }
    }""")
    page.wait_for_url("**/*station-17")
    expect(page.locator(".tv-station h2")).to_have_text("Station 017")
    press("Enter")
    expect(rows).to_have_count(7)
    press("ArrowDown")
    press("Escape")
    expect(rows).to_have_count(0)
    assert page.url.endswith("station-17")
    assert views == ["station-12", "station-17"], views
    assert not errors, errors
    page.goto("http://localhost:8080/")
    expect(page.locator(".d-genres a")).to_have_count(2)
    expect(page.locator(".d-actions a")).to_be_focused()
    press("ArrowUp")
    home_search = page.get_by_role("searchbox", name="Search channels")
    expect(home_search).to_be_focused()
    home_search.fill("station 012")
    results = page.locator(".d-station")
    expect(results).to_have_count(1)
    number = results.locator(".station-number").inner_text()
    home_search.fill(number.translate(str.maketrans("0123456789", "۰۱۲۳۴۵۶۷۸۹")))
    expect(results).to_have_text([number + "Station 012"])
    press("ArrowDown")
    expect(results).to_be_focused()
    press("ArrowUp")
    expect(home_search).to_be_focused()
    home_search.fill("missing station")
    expect(page.get_by_text("No channels found.", exact=False)).to_be_visible()
    press("Escape")
    expect(page.locator(".d-actions a")).to_be_focused()
    press("ArrowDown")
    press("ArrowRight")
    movies = page.locator('[data-section="movie"]')
    expect(movies).to_be_focused()
    expect(movies).to_contain_text("158 channels")
    press("Enter")
    expect(page.locator(".d-grid a").first).to_contain_text("Station 002")
    assert page.locator(".d-grid a").count() < 158
    press("Escape")
    expect(movies).to_be_focused()
    expect(page.locator(".d-collection h2")).to_have_text(["Favorites", "Recently watched", "All channels"])
    favorites = page.get_by_role("region", name="Favorites")
    recent = page.get_by_role("region", name="Recently watched")
    catalog = page.get_by_role("region", name="All channels")
    expect(favorites).to_contain_text("Use the heart")
    expect(recent.locator("a").first).to_contain_text("Station 017")
    page.locator(".d-actions button").click()
    expect(favorites.locator("a")).to_contain_text("Station 017")
    page.locator(".d-genres a").first.focus()
    press("ArrowDown")
    expect(favorites.locator("a")).to_be_focused()
    press("ArrowDown")
    expect(recent.locator("a").first).to_be_focused()
    press("ArrowDown")
    sport = page.get_by_role("region", name="Sport", exact=True)
    movies_row = page.get_by_role("region", name="Movies", exact=True)
    expect(sport.locator(".genre-label")).to_be_focused()
    expect(sport.locator(".station-number")).to_have_text(["1","3","5","7","9","11"])
    press("ArrowDown")
    expect(movies_row.locator(".genre-label")).to_be_focused()
    expect(movies_row.locator(".station-number")).to_have_text(["2","4","6","8","10","12"])
    press("ArrowDown")
    expect(catalog.locator("a").first).to_be_focused()
    assert catalog.locator("a").count() < len(channels)
    catalog.get_by_role("button").scroll_into_view_if_needed()
    expect(catalog.locator("a").nth(24)).to_be_attached()
    pad_button = page.get_by_role("button", name="Channel number pad")
    pad_button.click()
    pad = page.get_by_role("dialog")
    expect(pad).to_have_css("display", "grid")
    expect(pad).to_have_css("position", "fixed")
    press("ArrowRight")
    expect(pad.get_by_role("button", name="Digit 2")).to_have_css("background-color", "rgb(183, 250, 88)")
    press("Enter")
    expect(pad.locator("output")).to_contain_text("Station 002")
    press("Escape")
    expect(pad_button).to_be_focused()
    expect(favorites.locator(".station-number")).to_have_text("17")
    expect(recent.locator(".station-number").first).to_have_text("17")
    expect(catalog.locator(".station-number").nth(16)).to_have_text("17")
    assert catalog.locator(".d-art img").first.evaluate("""img =>
        img.clientWidth === img.parentElement.clientWidth &&
        img.clientHeight === img.parentElement.clientHeight &&
        img.clientWidth === img.closest("a").clientWidth
    """)
    page.get_by_text("Multi View", exact=True).click()
    expect(page.locator(".mv-add").first).to_be_focused()
    press("Enter")
    expect(page.locator(".mv-results .station-number")).to_have_count(16)
    page.get_by_role("searchbox").fill("17")
    result = page.locator(".mv-results button").first
    expect(result.locator(".station-number")).to_contain_text("17")
    result.click()
    expect(page.locator(".mv-tools .station-number")).to_contain_text("17")
    page.get_by_role("button", name="Expand", exact=True).click()
    expect(page.locator(".mv-expanded")).to_have_count(1)
    press("Escape")
    expect(page.locator(".mv-expanded")).to_have_count(0)
    page.get_by_role("button", name="Remove", exact=True).click()
    expect(page.locator(".mv-add")).to_have_count(2)
    for count in (2, 4, 9):
        page.evaluate("""({count,urls})=>localStorage.setItem("tv2_multiview_v1",
          JSON.stringify({layout:count, slots:urls, audioSlot:0}))""",
          {"count":count, "urls":[c["page_url"] for c in channels[:9]]})
        page.reload()
        expect(page.locator("video")).to_have_count(count)
        expect(page.locator(".video-shell--ambilight")).to_have_count(0)
        page.evaluate("window.original = document.querySelector('video')")
        page.get_by_role("button", name="Expand", exact=True).first.click()
        expect(page.locator("video")).to_have_count(1)
        assert page.evaluate("window.original === document.querySelector('video')")
        press("Escape")
        expect(page.locator("video")).to_have_count(count)
        assert page.evaluate("window.original === document.querySelector('video')")
    assert not errors, errors
    page.close()


if __name__ == "__main__":
    with sync_playwright() as pw:
        chrome = pw.chromium.launch(channel="chrome")
        run(chrome)
        chrome.close()
    print("TV remote checks passed")
