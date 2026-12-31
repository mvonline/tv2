# TV2 — channel guide, scraper & stack

**[Download TV2 for Android and Android TV](https://github.com/mvonline/tv2/releases/download/android-v0.0.5DEV/TV2-0.0.5DEV.apk)**

Android 7.0+ · 0.0.5DEV preview · 13 MB · [Setup and server settings](android/README.md)

If your TV remote stops responding, try **Settings → Remote compatibility → On**. [Remote troubleshooting](android/README.md#remote-compatibility-in-005dev) explains how to check for missing button releases.

Open the [channel sidebar](android/screenshots/TV2-sidebar.png) during playback with the list icon, Guide or Menu. When controls are hidden, press Right. Use [Settings → Remote test](android/README.md#player-channel-list-and-remotes) to check which buttons reach the app.

All channels, Favorites and each category put your most watched channels first without changing their numbers. Viewing time stays on your device. Browse the [translucent category menu](android/screenshots/TV2-menu-phone.png) on mobile or TV.

Open **Last viewed** on Home to revisit up to 24 channels. Next, Prev and CH+/CH− stay in the selected category. Video stays full screen. [Translucent player controls](android/screenshots/TV2-glass.png) hide after five seconds of inactivity. Tap or press OK to bring them back without resizing the video.

Open **Movies & Series** in the web app (`/vod/`) or the Android sidebar to browse Iranian movies and series with season/episode selection and direct playback, fed by the `ispane_crawler.py` catalog.

Search the offline catalog by name or number. Live playback requires an internet connection.

[TV home and Last viewed](android/screenshots/TV2-TV.png) · [Mobile home](android/screenshots/TV2-Phone.png) · [Sports and remote focus](android/screenshots/TV2-Back.png)

Python tooling pulls live TV metadata from [aparatchii.com](https://www.aparatchii.com): stream URLs, proxy flags, and **logos stored locally** (no hotlinked URLs in JSON). The **React (Vite)** app is a channel guide with search, watch view, favorites, optional **drag-and-drop channel order** (saved in the browser), and **topic sections** driven by `ai_category` plus an optional **SQLite category admin** API.

---

## Contents

- [Repository layout](#repository-layout)
- [Quick start: Docker](#quick-start-docker)
- [Quick start without Docker](#quick-start-without-docker)
- [Backend API (`main:app`)](#backend-api-mainapp)
- [Category admin & SQLite](#category-admin--sqlite)
- [Frontend](#frontend)
- [Homepage behavior](#homepage-behavior)
- [Scrape, categorize & sync](#scrape-categorize--sync)
- [Channel JSON](#channel-json)
- [GitHub Actions](#github-actions)
- [HLS proxy (`gg.*`)](#hls-proxy-gg)
- [Edge HLS deployment](#edge-hls-deployment)
- [Complete edge/CDN setup](EDGE_CDN_SETUP.md)
- [Notes](#notes)

---

## Repository layout


| Path                            | Purpose                                                                               |
| ------------------------------- | ------------------------------------------------------------------------------------- |
| `backend/scrape.py`             | Crawls categories, writes `channels.json`, downloads logos                            |
| `backend/ispane_crawler.py`     | Crawls movies, series, episodes, and video links into `ispane_catalog.json`           |
| `backend/ai_categorize.py`      | Sets `ai_category` per channel (name/slug keywords + path hints; **no external API**) |
| `backend/sync_categories.py`    | Ensures every `ai_category` in JSON exists in SQLite                                  |
| `backend/main.py`               | **FastAPI:** HLS proxy + `/api/categories` + HTTP Basic **admin** + `/admin` UI       |
| `backend/hls_proxy.py`          | HLS proxy router; legacy `**uvicorn hls_proxy:app`** = proxy only                     |
| `backend/data/channels.json`    | Generated channel list                                                                |
| `backend/data/ispane_catalog.json` | Generated movies & series catalog (title, episodes, direct/embed links)            |
| `backend/data/categories.db`    | SQLite: section **labels**, **sort order**, **active** (optional; synced in CI)       |
| `logo/`                         | Downloaded images referenced by relative paths in JSON                                |
| `frontend/`                     | React + Vite SPA                                                                      |
| `edge-proxy/`                   | Cloudflare Worker that keeps public HLS traffic off Render                            |
| `docker-compose.yml`, `docker/` | **web** (nginx + static build) + **api** (FastAPI)                                    |


---

## Quick start: Docker

Requires [Docker](https://docs.docker.com/get-docker/) with Compose v2. From the **repository root**:

```powershell
docker compose up --build
```

Open **[http://localhost:8080](http://localhost:8080)** — the UI, `**/api`**, `**/proxy/hls**`, and `**/admin**` are served through nginx to one stack (no extra `VITE_*` needed in the image).


| Env (e.g. `.env` beside `docker-compose.yml`) | Purpose                                                                                                                                                                                                                      |
| --------------------------------------------- | ---------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| `WEB_PORT`                                    | Host port for nginx (default **8080**)                                                                                                                                                                                       |
| `ADMIN_USER` / `ADMIN_PASSWORD`               | Admin HTTP Basic (default password `**changeme`** — change it)                                                                                                                                                               |
| `ADMIN_SESSION_SECRET`                        | Optional; cookie signing for admin session                                                                                                                                                                                   |
| `CORS_ORIGINS`                                | Optional; passed to API                                                                                                                                                                                                      |
| `CHANNELS_JSON_URL`                           | Optional; HTTP(S) URL to download `channels.json` on **api** startup (takes priority over the scraper).                                                                                                                      |
| `SKIP_CHANNELS_FETCH`                         | Set to `**1`** to skip URL fetch, scraper, and seeding (volume must already contain `**channels.json**`).                                                                                                                    |
| `LOGO_DIR`                                    | On the **api** container defaults to `**/data/logos`** (persisted `**logo-data**` volume, mounted read-only under `**/logo/**` on **web**).                                                                                  |
| `SCRAPE_ON_START`                             | `**once`** (default): run `**scrape.py**` on first boot only (until `**channels-data/.tv2_scraped**` exists). `**always**`: run on every **api** start. `**never`**: never scrape; use `**CHANNELS_JSON_URL**` or seed only. |
| `SCRAPE_DELAY`                                | Delay between requests for `**scrape.py**` (default **1** second).                                                                                                                                                           |


On **first container start** (no `CHANNELS_JSON_URL`, `SKIP_CHANNELS_FETCH` not set), the **api** entrypoint runs `**python scrape.py`**, writing `**channels.json**` and logos to the named volumes (same paths as manual `docker compose exec api python scrape.py`).

**Bake a scrape into the image** (needs network during `docker build`):

```powershell
$env:SCRAPE_AT_BUILD="1"
docker compose build --no-cache api
```

Or one-off: `docker build -f docker/Dockerfile.api --build-arg SCRAPE_AT_BUILD=1 .`

Stop: `docker compose down`. The `**category-db**` volume keeps `**categories.db**`; `**channels-data**` keeps `**channels.json**` and `**.tv2_scraped**`; `**logo-data**` keeps `**logo/**` files.

---

## Quick start without Docker

You run the **FastAPI** backend and the **Vite** frontend as two processes. The UI is at **[http://localhost:5173](http://localhost:5173)**; the API (and HLS proxy for production-style testing) listens on **[http://127.0.0.1:8787](http://127.0.0.1:8787)** by default.

**Prerequisites:** Python 3.11+ (or the version your team uses), **Node.js 20+**, and a copy of `**backend/data/channels.json`** (committed in the repo) plus `**logo/**` for channel art. To refresh data, see [Scrape, categorize & sync](#scrape-categorize--sync).

### 1. Environment files


| File                      | Purpose                                                                                                                                                                                                                                                                       |
| ------------------------- | ----------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| `**backend/.env**`        | Backend settings. Copy from `**backend/.env.example**` and edit. `**main.py**` loads this automatically via `**python-dotenv**`.                                                                                                                                              |
| `**frontend/.env.local**` | Frontend-only `VITE_*` variables (optional for the default local setup). Copy from `**frontend/.env.example**`. Vite reads `**frontend/.env**` and `**frontend/.env.local**`; prefer `**.env.local**` for secrets (ignored by git when using the repo root `**.gitignore**`). |


```powershell
# From the repository root (PowerShell)
Copy-Item -Path backend\.env.example -Destination backend\.env
Copy-Item -Path frontend\.env.example -Destination frontend\.env.local
```

Set at least `**ADMIN_PASSWORD**` in `**backend/.env**` if you use `**/admin**`. Adjust `**VITE_DEV_API_PROXY**` or `**VITE_HLS_PROXY_BASE**` in `**frontend/.env.local**` only if the API runs somewhere other than `**http://127.0.0.1:8787**` or you serve a static build without a same-origin FastAPI gateway (see [HLS proxy](#hls-proxy-gg)).

### 2. Backend

```powershell
cd backend
python -m venv .venv
.\.venv\Scripts\Activate.ps1
pip install -r requirements.txt
uvicorn main:app --host 127.0.0.1 --port 8787
```

Endpoints: `**GET /api/categories**`, `**GET /proxy/hls?url=…**`, `**GET /admin**` (with admin credentials). You can still override any variable with `**$env:VAR = "value"**` in the shell before `**uvicorn**`; the process environment wins over `**backend/.env**`.

### 3. Frontend (development)

In a **second** terminal:

```powershell
cd frontend
npm install
npm run dev
```

Open [localhost:5173](http://localhost:5173). Vite forwards `/api` and `/proxy` to FastAPI at `http://127.0.0.1:8787` by default. Override the destination with `VITE_DEV_API_PROXY`.

### 4. Frontend production build (optional)

```powershell
cd frontend
npm ci
npm run build
npm run preview
```

Keep FastAPI running for both development and preview when testing provider playback.

---

## Backend API (`main:app`)

Run locally (after [Quick start without Docker](#quick-start-without-docker) or the [Python setup](#python-setup) under [Frontend](#frontend)):

```powershell
cd backend
.\.venv\Scripts\Activate.ps1
uvicorn main:app --host 127.0.0.1 --port 8787
```

Admin credentials are read from `**backend/.env**` (see `**ADMIN_USER**` / `**ADMIN_PASSWORD**`) or from the process environment if set there.


| Endpoint                                      | Auth                                 | Purpose                                        |
| --------------------------------------------- | ------------------------------------ | ---------------------------------------------- |
| `GET /api/categories`                         | None                                 | Active categories for the SPA (order + labels) |
| `GET/POST/PATCH/DELETE /api/admin/categories` | HTTP Basic or `admin_session` cookie | CRUD categories                                |
| `POST /api/admin/session`                     | HTTP Basic                           | Sets `admin_session` cookie for the admin UI   |
| `GET /admin`, `GET /api/admin`                | HTTP Basic or cookie                 | Static HTML admin                              |
| `GET /proxy/hls?url=…`                        | None                                 | HLS proxy for `gg.*` hosts (embedder headers)  |
| `GET/HEAD /healthz`                           | None                                 | Render/service health check                    |
| `GET /api/admin/runtime`                      | HTTP Basic or `admin_session` cookie | Process memory and HLS cache/request metrics   |



| Env                    | Purpose                                            |
| ---------------------- | -------------------------------------------------- |
| `ADMIN_USER`           | Default `admin`                                    |
| `ADMIN_PASSWORD`       | Required for admin to work; empty = admin disabled |
| `ADMIN_SESSION_SECRET` | HMAC for session cookie                            |
| `CATEGORY_DB_PATH`     | SQLite path (default `backend/data/categories.db`) |
| `CORS_ORIGINS`         | Comma-separated origins (default `*`)              |
| `ANALYTICS_DEDUPE_SECONDS` | Duplicate IP/channel suppression window (default `30`; `0` disables) |
| `HLS_SEGMENT_CACHE_MB` | In-memory HLS cache in MiB (default `32`; `0` disables it) |
| `HLS_MAX_SEGMENT_BUFFERS` | Concurrent HLS cache/prefetch buffers (default `2`; `0` disables them) |


---

## Category admin & SQLite

- **Homepage sections** match each channel’s `**ai_category`** slug to a row in `**categories**` (`slug`, `label`, `sort_order`, `active`).
- **Inactive** slugs are merged into **Other** on the guide.
- With **no API** (e.g. static GitHub Pages), the app uses a **built-in** topic order and labels.
- With the API (local, Docker, or `VITE_API_BASE` at build time), `**GET /api/categories`** drives order and labels.

**CI:** After each scrape, `[scrape-channels.yml](.github/workflows/scrape-channels.yml)` runs `**sync_categories.py`** so new `ai_category` values get rows; `**categories.db**` is committed when it changes.

---

## Frontend

**Requirements:** Node.js 20+.

### Python setup

```powershell
cd backend
python -m venv .venv
.\.venv\Scripts\Activate.ps1
pip install -r requirements.txt
```

### Development

```powershell
cd frontend
npm install
npm run dev
```

Default **[http://localhost:5173](http://localhost:5173)**. Vite serves `backend/data/channels.json` and `logo/` from the parent repo. `**/api`** is proxied to `**http://127.0.0.1:8787**` (override with `**VITE_DEV_API_PROXY**`).

### Production build

```powershell
cd frontend
npm ci
npm run build
npm run preview
```

`channels.json` and `logo/` are copied into `dist/` via Vite.

### Frontend environment variables


| Variable              | When                             | Purpose                                                                                                      |
| --------------------- | -------------------------------- | ------------------------------------------------------------------------------------------------------------ |
| `VITE_BASE`           | GitHub project Pages             | Subpath e.g. `/repo/` (workflow sets this)                                                                   |
| `VITE_API_BASE`       | API on another origin            | Full origin for `/api/categories` (no trailing slash). Omit if same origin (Docker or local combined stack). |
| `VITE_HLS_PROXY_BASE` | Static host **without** `/proxy` | Full URL to the **proxy base** ending with `/proxy/hls` (see [HLS](#hls-proxy-gg))                           |
| `VITE_DEV_API_PROXY`  | Local dev only                   | Where to proxy `/api` (default `http://127.0.0.1:8787`)                                                      |


### GitHub image CDN

The GitHub Pages workflow automatically sets `VITE_LOGOS_BASE_URL` to a
commit-pinned jsDelivr URL:

```text
https://cdn.jsdelivr.net/gh/<owner>/<repository>@<commit-sha>
```

Because channel logo paths already begin with `logo/`, no JSON rewrite is
needed. Pinning the commit makes every deployment immutable and avoids stale
images. When this external base is configured, Vite also skips copying the logo
directory into the frontend artifact. This requires a public GitHub repository.

Create the optional GitHub Actions repository variable `LOGOS_BASE_URL` to use
another CDN or a fixed tag instead.


### GitHub Pages

**You must turn on Pages for this repository before `deploy-pages` can succeed.** The error `Creating Pages deployment failed` / **HttpError: Not Found** means GitHub has no Pages site configured for **Actions** yet (the REST API returns 404 until this is done).

1. Open `**https://github.com/<owner>/<repo>/settings/pages`** (replace with your repo).
2. Under **Build and deployment → Source**, choose **GitHub Actions** (not “Deploy from a branch”). Save.
3. Run the workflow again (**Actions** tab → **Deploy frontend to GitHub Pages** → **Run workflow**, or push a commit that touches the workflow paths).

If the `**github-pages`** [environment](https://docs.github.com/en/actions/deployment/targeting-different-environments/using-environments-for-deployment) has **required reviewers**, approve the pending deployment for the **deploy** job.

After the first successful deploy, the site URL appears under **Settings → Pages** and in the workflow summary.

Other notes:

- Workflow: `[.github/workflows/deploy-github-pages.yml](.github/workflows/deploy-github-pages.yml)` sets `**VITE_BASE`**, builds, uploads `frontend/dist`. It does **not** use `actions/configure-pages` (that step also 404s until step 2 above is done).
- `**404.html`** duplicates `index.html` for client-side routes.

For a static Pages site **without** the API, the guide uses **fallback** topic ordering unless you build with `**VITE_API_BASE`** pointing at a hosted API.

---

## Homepage behavior

- **Sections** group channels by `**ai_category`**, ordered by the **category API** when available, otherwise by a fixed taxonomy order.
- **Favorites** block at the top (from `localStorage` `**tv2-favorites-v1`**).
- **Reorder channels** (clear search): flat list, drag-and-drop; order is **global** (CH numbers, sidebar, numpad) and stored under `**tv2-channel-order-v1`** in `localStorage`.
- **Style toolbar:** TV / Neon / Glass themes; thumbnail, list, or details layout (saved in the browser).

---

## Scrape, categorize & sync

Full crawl (paths from `backend/config.py` → `CATEGORY_PATHS`):

```powershell
python backend/scrape.py --delay 1 -o backend/data/channels.json
```

Full crawls also refresh the 37 reviewed stations in `backend/persiana_epg.py` from [final.m3u](https://raw.githubusercontent.com/Samhouston010/persiana-tv-epg/main/final.m3u). The scraper checks live HLS media or radio audio before adding a station. If a probe or the playlist fails, it retains the previous entry when available. It skips duplicate names, slugs and stream URLs. The `source_playlist` field identifies the feed, while `page_url` is a stable route ID for the web and Android channel lists.

Assign topics (name/slug heuristics):

```powershell
python backend/ai_categorize.py -i backend/data/channels.json
```

Merge `ai_category` slugs into SQLite (for admin / CI):

```powershell
python backend/sync_categories.py
```

`CHANNELS_JSON` can point at a non-default JSON path.

### Movies & Series crawler (`ispane_crawler.py`)

Crawl movies, series, episodes, and video links from `ispanechannel.it.com`:

```powershell
# Full sitemap crawl (resumable)
python backend/ispane_crawler.py --resume --output backend/data/ispane_catalog.json

# Quick crawl of featured homepage items only
python backend/ispane_crawler.py --from-home --output backend/data/ispane_catalog.json
```

The generated `backend/data/ispane_catalog.json` is copied into `dist/data/ispane_catalog.json` during frontend builds and bundled/synced by the Android app for the **Movies & Series** section.

---

## Channel JSON

Each channel includes: `name`, `stream_url`, `stream_type`, `stream_host`, `requires_proxy`, `page_url`, `category_path`, `slug`, `**logo**` (repo-relative path, e.g. `logo/...svg`), optional `**media_type**`, and after categorization `**ai_category**`, `**ai_labeled_at**`. The payload may include `**ai_taxonomy**` and `**ai_model**` (e.g. `name-heuristic-v1`).

---

## GitHub Actions


| Workflow                                                               | Role                                                                                                                                                                          |
| ---------------------------------------------------------------------- | ----------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| `[scrape-channels.yml](.github/workflows/scrape-channels.yml)`         | On a schedule and **workflow_dispatch**: scrape → `**ai_categorize.py`** → `**sync_categories.py**` → commit `**channels.json**`, `**categories.db**`, `**logo/**` if changed |
| `[scrape-movies.yml](.github/workflows/scrape-movies.yml)`             | Daily (`03:00 UTC`) and **workflow_dispatch**: crawl movies, series, and episodes → commit `**ispane_catalog.json**` if changed and trigger Pages deploy                     |
| `[deploy-github-pages.yml](.github/workflows/deploy-github-pages.yml)` | Build frontend and deploy to Pages when relevant paths change                                                                                                                 |


Workflows need **contents: write** where they push (see repo **Settings → Actions → Workflow permissions**).

---

## HLS proxy (`gg.*`)

For catalog streams on `gg.hls2.xyz`, FastAPI requests a signed master URL from the provider and supplies the playback headers. The browser receives opaque references to playlists and segments. These references live in one API process. Use a single worker or sticky routing and reload playback after an API restart. The optional edge worker does not implement this signing flow.


| Mode                                 | What to use                                                                                                                                                                                                                                                               |
| ------------------------------------ | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| **Vite dev / preview** | Vite forwards /proxy and /api to FastAPI. |
| **Docker / `main:app` behind nginx** | Browser uses **same origin**; no `VITE_HLS_PROXY_BASE` needed. The bundled `[nginx.conf](docker/nginx.conf)` forwards `**Host` with port** (`$http_host`) so rewritten playlist URLs stay on the same host:port (using `$host` alone drops the port and breaks segments). |
| **Static hosting only**              | Run `**hls_proxy.py`** or `**main:app**` somewhere and build with e.g. `VITE_HLS_PROXY_BASE=http://your-host:8787/proxy/hls`                                                                                                                                              |
| **Public edge deployment**           | Deploy `[edge-proxy/](edge-proxy/)` and build with `VITE_HLS_PROXY_BASE=https://tv2-hls-edge.<account>.workers.dev/proxy/hls`; Render then serves API traffic only.                                                                                                      |


FastAPI alone: `uvicorn hls_proxy:app --host 127.0.0.1 --port 8787` (proxy only). Full stack: `**uvicorn main:app**` (proxy + API + admin).

---

## Edge HLS deployment

For public traffic, the recommended configuration is the Worker under
`[edge-proxy/](edge-proxy/)`. It rewrites live playlists and caches immutable
segments at Cloudflare's edge, preventing Render from sending a separate video
copy to every viewer. The FastAPI proxy remains available as a local-development
and rollback path.

Deployment and GitHub Pages configuration are documented in
`[edge-proxy/README.md](edge-proxy/README.md)`. For the complete production
checklist—including Render, GitHub Actions, the image CDN, verification, and
rollback—follow `[EDGE_CDN_SETUP.md](EDGE_CDN_SETUP.md)`.

---

## Notes

- Respect the source site’s terms of use; keep scrape `**--delay**` reasonable.
- `**requires_proxy: true**` streams expect the HLS proxy path above.
- Re-running the scraper overwrites matching files under `logo/`.
