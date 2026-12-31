import { useEffect, useMemo, useState } from "react"
import { Link, useSearchParams } from "react-router-dom"
import {
  ArrowLeft,
  ChevronLeft,
  ChevronRight,
  Clapperboard,
  ExternalLink,
  Film,
  Grid2X2,
  ListVideo,
  Play,
  Search,
  Tv,
  X,
} from "lucide-react"
import { publicUrl } from "@/lib/publicUrl"
import type { VodCatalog, VodEpisode, VodLink, VodMovie, VodSeries } from "@/types/vod"
import "./vod.css"

type Tab = "all" | "movies" | "series"

function normalizeSearch(value: string): string {
  return value
    .toLowerCase()
    .replace(/[۰-۹٠-٩]/g, (d) => String(d.charCodeAt(0) & 15))
    .replace(/ي/g, "ی")
    .replace(/ك/g, "ک")
    .replace(/[\s_–-]|\u200c/g, "")
}

function isEmbedLink(link: VodLink): boolean {
  if (link.type === "youtube" || link.type === "vimeo" || link.type === "embed") return true
  if (link.source === "iframe") return true
  const low = link.url.toLowerCase()
  return low.includes("youtube.com") || low.includes("youtu.be") || low.includes("vimeo.com")
}

const DEAD_OR_LEGACY_HOSTS = [
  "soltaan.com",
  "mediascatter.com",
  "cdn.farsiland.com",
  "stackpathstorage.com",
  "filebase.com",
  "cdn.farsiii.fun",
  "dl.logoworld.me",
]

function linkScore(link: VodLink): number {
  const low = link.url.toLowerCase()
  if (DEAD_OR_LEGACY_HOSTS.some((h) => low.includes(h))) return 100
  if (low.startsWith("http://")) return 90
  if (low.includes("stream.farsicdn.co")) return 1
  if (low.includes("oraclecloud.com")) return 2
  if (link.type === "mp4" || link.type === "hls") return 5
  if (isEmbedLink(link)) return 10
  return 20
}

function rankLinks(links: VodLink[]): VodLink[] {
  return [...links].sort((a, b) => linkScore(a) - linkScore(b))
}

function toEmbedUrl(url: string): string {
  const watchMatch = url.match(/(?:youtube\.com\/watch\?v=|youtu\.be\/)([A-Za-z0-9_-]{6,})/)
  if (watchMatch) return `https://www.youtube.com/embed/${watchMatch[1]}?autoplay=1`
  return url
}

function MediaPlayer({
  links,
  title,
  poster,
}: {
  links: VodLink[]
  title: string
  poster?: string | null
}) {
  const orderedLinks = useMemo(() => rankLinks(links), [links])
  const [mirrorIdx, setMirrorIdx] = useState(0)
  const [allFailed, setAllFailed] = useState(false)

  useEffect(() => {
    setMirrorIdx(0)
    setAllFailed(false)
  }, [orderedLinks])

  const active = orderedLinks[mirrorIdx] ?? null

  return (
    <>
      <div className="vod-player-shell">
        {!active ? (
          <div className="vod-player-empty">No playable stream link found for this item.</div>
        ) : allFailed ? (
          <div className="vod-player-empty">
            <div>
              <p>This video source is currently unavailable or offline.</p>
              <a
                href={active.url}
                target="_blank"
                rel="noreferrer"
                style={{ marginTop: "0.6em", background: "#ffffff18", border: "1px solid #ffffff30", padding: "0.45em 0.9em" }}
              >
                <ExternalLink size={14} /> Try opening link directly
              </a>
            </div>
          </div>
        ) : isEmbedLink(active) ? (
          <iframe
            key={active.url}
            src={toEmbedUrl(active.url)}
            title={title}
            referrerPolicy="no-referrer"
            allow="autoplay; fullscreen; picture-in-picture"
            allowFullScreen
          />
        ) : (
          <video
            key={active.url}
            src={active.url}
            poster={poster ?? undefined}
            controls
            autoPlay
            playsInline
            onError={() => {
              if (mirrorIdx + 1 < orderedLinks.length) {
                setMirrorIdx(mirrorIdx + 1)
              } else {
                setAllFailed(true)
              }
            }}
          />
        )}
      </div>

      {orderedLinks.length > 0 && (
        <div className="vod-controls-row">
          {orderedLinks.length > 1 &&
            orderedLinks.map((lnk, i) => (
              <button
                key={lnk.url}
                type="button"
                className={`vod-mirror-btn ${i === mirrorIdx ? "active" : ""}`}
                onClick={() => {
                  setAllFailed(false)
                  setMirrorIdx(i)
                }}
              >
                <Play size={14} /> Server {i + 1} ({lnk.type.toUpperCase()})
              </button>
            ))}
          {active && (
            <a
              href={active.url}
              target="_blank"
              rel="noreferrer"
              className="vod-mirror-btn"
              style={{ marginLeft: "auto", background: "#ffffff14", border: "1px solid #ffffff28", padding: "0.35em 0.75em" }}
            >
              <ExternalLink size={14} /> Open source
            </a>
          )}
        </div>
      )}
    </>
  )
}

export default function VodPage() {
  const [catalog, setCatalog] = useState<VodCatalog | null>(null)
  const [status, setStatus] = useState<"loading" | "ready" | "error">("loading")
  const [error, setError] = useState<string | null>(null)
  const [limit, setLimit] = useState(36)
  const [params, setParams] = useSearchParams()

  const tab = (params.get("tab") as Tab) || "all"
  const query = params.get("q") ?? ""
  const movieSlug = params.get("movie")
  const seriesSlug = params.get("series")
  const episodeUrl = params.get("ep")

  // Omit Referer header while on /vod/ so stream CDNs (e.g. stream.farsicdn.co)
  // do not reject cross-origin <video> requests with HTTP 403.
  useEffect(() => {
    let meta = document.querySelector<HTMLMetaElement>('meta[name="referrer"]')
    const created = !meta
    const prev = meta?.getAttribute("content") ?? null
    if (!meta) {
      meta = document.createElement("meta")
      meta.name = "referrer"
      document.head.appendChild(meta)
    }
    meta.content = "no-referrer"
    return () => {
      if (created) meta?.remove()
      else if (prev !== null) meta?.setAttribute("content", prev)
    }
  }, [])

  useEffect(() => {
    let cancelled = false
    setStatus("loading")
    fetch(publicUrl("data/ispane_catalog.json"), { cache: "no-cache" })
      .then((res) => {
        if (!res.ok) throw new Error(`HTTP ${res.status}`)
        return res.json() as Promise<VodCatalog>
      })
      .then((data) => {
        if (!cancelled) {
          setCatalog(data)
          setStatus("ready")
        }
      })
      .catch((err: unknown) => {
        if (!cancelled) {
          setError(err instanceof Error ? err.message : "Failed to load catalog")
          setStatus("error")
        }
      })
    return () => {
      cancelled = true
    }
  }, [])

  // Show newest items first (sitemap appends newer releases at the end).
  const movies = useMemo(() => [...(catalog?.movies ?? [])].reverse(), [catalog])
  const series = useMemo(() => [...(catalog?.series ?? [])].reverse(), [catalog])

  const selectedMovie: VodMovie | undefined = useMemo(
    () => (movieSlug ? movies.find((m) => m.slug === movieSlug) : undefined),
    [movieSlug, movies],
  )

  const selectedSeries: VodSeries | undefined = useMemo(
    () => (seriesSlug ? series.find((s) => s.slug === seriesSlug) : undefined),
    [seriesSlug, series],
  )

  const [selectedSeason, setSelectedSeason] = useState<string>("")

  const seasons = useMemo(() => {
    if (!selectedSeries) return []
    return Array.from(new Set(selectedSeries.episodes.map((e) => e.season || "Season 1")))
  }, [selectedSeries])

  useEffect(() => {
    if (seasons.length > 0 && !seasons.includes(selectedSeason)) {
      setSelectedSeason(seasons[0])
    }
  }, [seasons, selectedSeason])

  const activeEpisode: VodEpisode | undefined = useMemo(() => {
    if (!selectedSeries || selectedSeries.episodes.length === 0) return undefined
    if (episodeUrl) {
      const hit = selectedSeries.episodes.find((e) => e.url === episodeUrl)
      if (hit) return hit
    }
    return selectedSeries.episodes[0]
  }, [selectedSeries, episodeUrl])

  const activeEpisodeIdx = useMemo(() => {
    if (!selectedSeries || !activeEpisode) return -1
    return selectedSeries.episodes.findIndex((e) => e.url === activeEpisode.url)
  }, [selectedSeries, activeEpisode])

  const term = normalizeSearch(query)

  const items = useMemo(() => {
    const combined: Array<VodMovie | VodSeries> =
      tab === "movies" ? movies : tab === "series" ? series : [...series, ...movies]
    if (!term) return combined
    return combined.filter(
      (item) =>
        normalizeSearch(item.title).includes(term) ||
        normalizeSearch(item.slug).includes(term) ||
        item.genres.some((g) => normalizeSearch(g).includes(term)),
    )
  }, [tab, movies, series, term])

  function updateParam(patch: Record<string, string | null>) {
    const next = new URLSearchParams(params)
    for (const [k, v] of Object.entries(patch)) {
      if (v === null || v === "") next.delete(k)
      else next.set(k, v)
    }
    setParams(next, { preventScrollReset: false })
  }

  function openMovie(m: VodMovie) {
    updateParam({ movie: m.slug, series: null, ep: null })
  }

  function openSeries(s: VodSeries) {
    updateParam({ series: s.slug, movie: null, ep: s.episodes[0]?.url ?? null })
  }

  function backToList() {
    updateParam({ movie: null, series: null, ep: null })
  }

  const seasonEpisodes = useMemo(() => {
    if (!selectedSeries) return []
    if (!selectedSeason) return selectedSeries.episodes
    return selectedSeries.episodes.filter((e) => (e.season || "Season 1") === selectedSeason)
  }, [selectedSeries, selectedSeason])

  return (
    <main className="vod-page">
      <nav className="vod-nav">
        <Link to="/" className="d-brand">
          TV<span>2</span>
        </Link>
        <Link to="/guide/">
          <ListVideo /> Live TV
        </Link>
        <Link to="/vod/" className="active" onClick={() => backToList()}>
          <Clapperboard /> Movies &amp; Series
        </Link>
        <Link to="/multiview/">
          <Grid2X2 /> Multi View
        </Link>
        {!selectedMovie && !selectedSeries && (
          <div role="search" className="vod-search">
            <Search size={18} aria-hidden="true" />
            <input
              type="search"
              aria-label="Search movies and series"
              placeholder="Search movies & series…"
              dir="auto"
              value={query}
              onChange={(e) => {
                setLimit(36)
                updateParam({ q: e.target.value || null })
              }}
            />
            {query && (
              <button
                type="button"
                aria-label="Clear search"
                onClick={() => updateParam({ q: null })}
              >
                <X size={16} />
              </button>
            )}
          </div>
        )}
      </nav>

      {status === "loading" && <p>Loading movies &amp; series…</p>}
      {status === "error" && (
        <p>Could not load movies &amp; series catalog ({error}).</p>
      )}

      {status === "ready" && selectedMovie && (
        <div className="vod-detail">
          <div className="vod-detail-header">
            <button type="button" onClick={backToList}>
              <ArrowLeft size={18} /> Back
            </button>
            <h1 dir="auto">{selectedMovie.title}</h1>
          </div>

          <MediaPlayer
            links={selectedMovie.links}
            title={selectedMovie.title}
            poster={selectedMovie.poster}
          />

          {selectedMovie.genres.length > 0 && (
            <div className="vod-genres">
              {selectedMovie.genres.map((g) => (
                <span key={g} className="vod-genre-chip">
                  {g}
                </span>
              ))}
            </div>
          )}

          {selectedMovie.description && (
            <p className="vod-desc" dir="auto">
              {selectedMovie.description}
            </p>
          )}
        </div>
      )}

      {status === "ready" && selectedSeries && (
        <div className="vod-detail">
          <div className="vod-detail-header">
            <button type="button" onClick={backToList}>
              <ArrowLeft size={18} /> Back
            </button>
            <h1 dir="auto">
              {selectedSeries.title}
              {activeEpisode ? ` — ${activeEpisode.title}` : ""}
            </h1>
          </div>

          {activeEpisode && (
            <>
              <MediaPlayer
                links={activeEpisode.links}
                title={activeEpisode.title}
                poster={activeEpisode.poster ?? selectedSeries.poster}
              />
              <div className="vod-controls-row">
                <button
                  type="button"
                  disabled={activeEpisodeIdx <= 0}
                  onClick={() => {
                    const prev = selectedSeries.episodes[activeEpisodeIdx - 1]
                    if (prev) updateParam({ ep: prev.url })
                  }}
                >
                  <ChevronLeft size={16} /> Previous episode
                </button>
                <button
                  type="button"
                  disabled={
                    activeEpisodeIdx < 0 ||
                    activeEpisodeIdx >= selectedSeries.episodes.length - 1
                  }
                  onClick={() => {
                    const next = selectedSeries.episodes[activeEpisodeIdx + 1]
                    if (next) updateParam({ ep: next.url })
                  }}
                >
                  Next episode <ChevronRight size={16} />
                </button>
              </div>
            </>
          )}

          {selectedSeries.description && (
            <p className="vod-desc" dir="auto">
              {selectedSeries.description}
            </p>
          )}

          {seasons.length > 1 && (
            <div className="vod-tabs">
              {seasons.map((s) => (
                <button
                  key={s}
                  type="button"
                  className={`vod-tab ${s === selectedSeason ? "active" : ""}`}
                  onClick={() => setSelectedSeason(s)}
                >
                  {s}
                </button>
              ))}
            </div>
          )}

          <div className="vod-episodes">
            {seasonEpisodes.map((ep) => {
              const isCurrent = ep.url === activeEpisode?.url
              return (
                <button
                  key={ep.url}
                  type="button"
                  className={`vod-ep-card ${isCurrent ? "active" : ""}`}
                  onClick={() => updateParam({ ep: ep.url })}
                >
                  {ep.poster ? (
                    <img
                      className="vod-ep-thumb"
                      src={ep.poster}
                      alt=""
                      loading="lazy"
                    />
                  ) : (
                    <div className="vod-ep-thumb" />
                  )}
                  <div className="vod-ep-meta">
                    <strong dir="auto">{ep.title}</strong>
                    <span>
                      {ep.season}
                      {ep.episode_number ? ` · Ep ${ep.episode_number}` : ""}
                      {ep.links.length ? ` · ${ep.links[0].type.toUpperCase()}` : ""}
                    </span>
                  </div>
                </button>
              )
            })}
          </div>
        </div>
      )}

      {status === "ready" && !selectedMovie && !selectedSeries && (
        <>
          <div className="vod-toolbar">
            <div className="vod-tabs">
              <button
                type="button"
                className={`vod-tab ${tab === "all" ? "active" : ""}`}
                onClick={() => {
                  setLimit(36)
                  updateParam({ tab: null })
                }}
              >
                All ({movies.length + series.length})
              </button>
              <button
                type="button"
                className={`vod-tab ${tab === "movies" ? "active" : ""}`}
                onClick={() => {
                  setLimit(36)
                  updateParam({ tab: "movies" })
                }}
              >
                <Film size={16} /> Movies ({movies.length})
              </button>
              <button
                type="button"
                className={`vod-tab ${tab === "series" ? "active" : ""}`}
                onClick={() => {
                  setLimit(36)
                  updateParam({ tab: "series" })
                }}
              >
                <Tv size={16} /> Series ({series.length})
              </button>
            </div>
            <div className="vod-stats">
              Showing {Math.min(limit, items.length)} of {items.length}
            </div>
          </div>

          {items.length === 0 ? (
            <p>No movies or series matched your search.</p>
          ) : (
            <>
              <div className="vod-grid">
                {items.slice(0, limit).map((item) => (
                  <button
                    key={item.url}
                    type="button"
                    className="vod-card"
                    onClick={() =>
                      item.type === "movie" ? openMovie(item) : openSeries(item)
                    }
                  >
                    <div className="vod-poster">
                      {item.poster ? (
                        <img src={item.poster} alt={item.title} loading="lazy" decoding="async" />
                      ) : (
                        <div className="vod-poster-fallback">
                          {item.title.slice(0, 2).toUpperCase()}
                        </div>
                      )}
                      <span className="vod-badge">
                        {item.type === "series"
                          ? `${item.episode_count} eps`
                          : "Movie"}
                      </span>
                    </div>
                    <div className="vod-card-body">
                      <span className="vod-card-title" dir="auto">
                        {item.title}
                      </span>
                      <span className="vod-card-sub">
                        {item.genres.slice(0, 2).join(" · ") ||
                          (item.type === "series" ? "Series" : "Movie")}
                      </span>
                    </div>
                  </button>
                ))}
              </div>

              {limit < items.length && (
                <div className="vod-more-wrap">
                  <button type="button" onClick={() => setLimit((n) => n + 36)}>
                    Load more ({items.length - limit} remaining)
                  </button>
                </div>
              )}
            </>
          )}
        </>
      )}
    </main>
  )
}
