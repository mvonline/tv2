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
    page.goto("http://localhost:8080/", wait_until="domcontentloaded")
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
    press("Enter")
    expect(rows).to_have_count(7)
    press("ArrowDown")
    press("Escape")
    expect(rows).to_have_count(0)
    assert page.url.endswith("station-17")
    assert views == ["station-12", "station-17"], views
    assert not errors, errors
    page.close()


if __name__ == "__main__":
    with sync_playwright() as pw:
        chrome = pw.chromium.launch(channel="chrome")
        run(chrome)
        chrome.close()
    print("TV remote checks passed")
