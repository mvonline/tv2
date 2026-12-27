import { type CSSProperties, useCallback, useEffect, useMemo, useRef, useState } from "react"
import { Link, useNavigate } from "react-router-dom"
import { Grid3X3, ListChecks, RotateCcw, SlidersHorizontal } from "lucide-react"
import { ChannelCard } from "@/components/ChannelCard"
import { CinemaHero } from "@/components/CinemaHero"
import { ChannelDetailsRow } from "@/components/ChannelDetailsRow"
import { ChannelListRow } from "@/components/ChannelListRow"
import { DigitOverlay } from "@/components/DigitOverlay"
import { ReorderableHomeChannels } from "@/components/ReorderableHomeChannels"
import { SearchBar } from "@/components/SearchBar"
import { StyleToolbar } from "@/components/StyleToolbar"
import { useCategoriesConfig } from "@/context/CategoriesContext"
import { useChannels } from "@/context/ChannelsContext"
import { useFavorites } from "@/context/FavoritesContext"
import { useRecentlyWatched } from "@/context/RecentlyWatchedContext"
import { useUiStyle } from "@/context/UiStyleContext"
import { channelNumber } from "@/lib/channelNumber"
import { groupChannelsByAiCategory, formatAiCategoryTitle } from "@/lib/groupByCategory"
import { thumbHueForChannel } from "@/lib/topicAccent"
import { useTvRemote, DIGIT_AUTO_SUBMIT_AFTER_MS } from "@/hooks/useTvRemote"
import { apiGetJson } from "@/lib/apiBase"
import { watchUrlForChannel } from "@/lib/paths"
import type { Channel } from "@/types/channel"

// Defer card creation as well as image requests, including horizontal shelves.
function ChannelBatch({ channels, render }: {
  channels: Channel[]
  render: (channel: Channel) => React.ReactNode
}) {
  const [limit, setLimit] = useState(24)
  const next = useRef<HTMLButtonElement>(null)
  useEffect(() => {
    const button = next.current
    if (!button || typeof IntersectionObserver === "undefined") return
    const observer = new IntersectionObserver(([entry]) => {
      if (entry.isIntersecting) setLimit(limit + 24)
    }, { rootMargin: "360px" })
    observer.observe(button)
    return () => observer.disconnect()
  }, [limit, channels.length])
  return <>
    {channels.slice(0, limit).map(ch => render(ch))}
    {limit < channels.length && <button type="button" ref={next} className="btn-ghost"
      onClick={() => setLimit(limit + 24)}>More channels</button>}
  </>
}

function filterChannels(channels: Channel[], q: string): Channel[] {
  const s = q.trim().toLowerCase()
  if (!s) return channels
  return channels.filter((c) => {
    const n = (c.name ?? "").toLowerCase()
    return n.includes(s) || c.slug.toLowerCase().includes(s)
  })
}

type FeaturedConfig = {
  slugs: string[]
}

async function fetchFeaturedSlugs(): Promise<string[]> {
  const data = await apiGetJson<FeaturedConfig>("/api/featured-channels")
  return Array.isArray(data?.slugs) ? data.slugs : []
}

export function HomePage() {
  const [styleToolsOpen, setStyleToolsOpen] = useState(false)

  const {
    ordered,
    status,
    error,
    reload,
    setChannelOrder,
    resetChannelOrder,
    hasCustomChannelOrder,
  } = useChannels()
  const { categories: dbCategories, channelConfig, useDbCategories } = useCategoriesConfig()
  const { isFavorite, favoriteChannelsInOrder } = useFavorites()
  const { recentChannels } = useRecentlyWatched()
  const { visual, layout } = useUiStyle()
  const isCinema = visual === "cinema"
  const [query, setQuery] = useState("")
  const [reorderMode, setReorderMode] = useState(false)
  const [featuredSlugs, setFeaturedSlugs] = useState<string[]>([])
  const navigate = useNavigate()

  useEffect(() => {
    let cancelled = false
    fetchFeaturedSlugs().then((slugs) => {
      if (!cancelled) setFeaturedSlugs(slugs)
    })
    return () => {
      cancelled = true
    }
  }, [])

  const canReorder = query.trim() === ""

  const filtered = useMemo(() => filterChannels(ordered, query), [ordered, query])

  const channelNoByUrl = useMemo(() => {
    const m = new Map<string, number>()
    ordered.forEach((c, i) => m.set(c.page_url, i + 1))
    return m
  }, [ordered])

  const favoritesFiltered = useMemo(
    () => favoriteChannelsInOrder(ordered).filter((c) => filtered.some((x) => x.page_url === c.page_url)),
    [ordered, filtered, favoriteChannelsInOrder],
  )

  const recentFiltered = useMemo(
    () => recentChannels(ordered).filter((c) => filtered.some((x) => x.page_url === c.page_url)),
    [ordered, filtered, recentChannels],
  )

  const forCategories = useMemo(
    () => filtered.filter((c) => !isFavorite(c)),
    [filtered, isFavorite],
  )

  const byAiCategory = useMemo(
    () =>
      groupChannelsByAiCategory(
        forCategories,
        useDbCategories ? dbCategories : null,
        channelConfig,
      ),
    [forCategories, useDbCategories, dbCategories, channelConfig],
  )

  const { digitBuffer } = useTvRemote({
    digitsDisabled: query.length > 0,
    onGoToChannelNumber: (n) => {
      const ch = ordered[n - 1]
      if (ch) navigate(watchUrlForChannel(ch))
    },
  })

  const layoutClass =
    layout === "thumbnail" ? "channel-grid" : layout === "list" ? "channel-list" : "channel-details"

  const featuredChannels = useMemo(
    () =>
      featuredSlugs
        .map((slug) => ordered.find((ch) => ch.slug === slug))
        .filter((ch): ch is Channel => Boolean(ch)),
    [featuredSlugs, ordered],
  )

  const renderChannel = useCallback(
    (ch: Channel, opts?: { linkless?: boolean }) => {
      const no = channelNoByUrl.get(ch.page_url) ?? channelNumber(ordered, ch)
      const linkless = opts?.linkless ?? false
      if (layout === "thumbnail") {
        return (
          <ChannelCard
            key={ch.page_url}
            channel={ch}
            channelNo={no}
            linkless={linkless}
          />
        )
      }
      if (layout === "list") {
        return (
          <ChannelListRow
            key={ch.page_url}
            channel={ch}
            channelNo={no}
            linkless={linkless}
          />
        )
      }
      return (
        <ChannelDetailsRow
          key={ch.page_url}
          channel={ch}
          channelNo={no}
          linkless={linkless}
        />
      )
    },
    [channelNoByUrl, layout, ordered],
  )

  if (status === "loading") {
    return (
      <div className="page page--center">
        <p className="muted">Loading channels…</p>
      </div>
    )
  }

  if (status === "error") {
    return (
      <div className="page page--center">
        <p className="error-text">{error}</p>
        <button type="button" className="btn-primary" onClick={reload}>
          Retry
        </button>
      </div>
    )
  }

  return (
    <div className="page home home-guide">
      <header className="home-command">
        <div className="home-command__brand">
          <Link to="/" aria-label="Home" className="home-command__mark">TV2</Link>
          <div>
            <h1 className="home-title">Live TV &amp; radio</h1>
          </div>
        </div>
        <div className="home-command__actions">
          <Link to="/multiview/" className="btn-ghost home-multiview-link">
            <Grid3X3 size={18} aria-hidden />
            Multi-view
          </Link>
          <a
            className="btn-ghost home-support-link"
            href="https://buymeacoffee.com/vafaone"
            target="_blank"
            rel="noreferrer"
          >
            Support
          </a>
          <button
            type="button"
            className={`btn-ghost home-style-tools-toggle ${styleToolsOpen ? "is-active" : ""}`}
            aria-expanded={styleToolsOpen}
            onClick={() => setStyleToolsOpen((v) => !v)}
          >
            <SlidersHorizontal size={18} aria-hidden />
            Display
          </button>
        </div>
      </header>

      <section className="home-stage" aria-label="Channel guide controls">
        <div className="home-stage__controls">
          <SearchBar
            value={query}
            onChange={(v) => {
              setQuery(v)
              if (v.trim() !== "") setReorderMode(false)
            }}
            placeholder="Search channels"
            id="home-search"
          />
          <div className="home-stage__toolrow">
            <button
              type="button"
              className={`btn-ghost home-reorder-toggle ${reorderMode ? "is-active" : ""}`}
              onClick={() => setReorderMode((v) => !v)}
              disabled={!canReorder && !reorderMode}
              title={
                !canReorder
                  ? "Clear search to reorder channels"
                  : reorderMode
                    ? "Finish reordering"
                    : "Drag channels to change CH order"
              }
            >
              <ListChecks size={18} aria-hidden />
              {reorderMode ? "Done" : "Reorder"}
            </button>
            {hasCustomChannelOrder && (
              <button
                type="button"
                className="btn-ghost home-reorder-reset"
                onClick={() => resetChannelOrder()}
                title="Restore alphabetical order"
              >
                <RotateCcw size={17} aria-hidden />
                Reset
              </button>
            )}
          </div>
          {styleToolsOpen && <StyleToolbar />}
        </div>
      </section>

      <DigitOverlay
        buffer={digitBuffer}
        hint={
          ordered.length
            ? `CH 1–${ordered.length} · Enter · idle ${DIGIT_AUTO_SUBMIT_AFTER_MS / 1000}s = go`
            : undefined
        }
      />

      {isCinema && layout === "thumbnail" && !reorderMode && query.trim() === "" && (
        <CinemaHero channels={ordered} />
      )}

      <main className="home-main">
        {reorderMode && canReorder ? (
          <section className="cat-section" aria-labelledby="cat-reorder">
            <h2 id="cat-reorder" className="cat-section__title">
              Channel order
            </h2>
            <p className="muted reorder-hint">
              Drag any row to change CH numbers app-wide. Order is saved in this
              browser.
            </p>
            <ReorderableHomeChannels
              channels={ordered}
              layout={layout}
              onReorder={setChannelOrder}
              renderChannel={(ch, _channelNo, { linkless }) =>
                renderChannel(ch, { linkless })
              }
            />
          </section>
        ) : (
          <>
            {!query.trim() && featuredChannels.length > 0 && (
              <section className="cat-section" aria-labelledby="cat-featured">
                <h2 className="cat-section__title" id="cat-featured">Featured</h2>
                <div className={layoutClass}><ChannelBatch channels={featuredChannels} render={renderChannel} /></div>
              </section>
            )}
            {recentFiltered.length > 0 && (
              <section
                className="cat-section cat-section--recent"
                aria-labelledby="cat-recent"
              >
                <h2
                  id="cat-recent"
                  className="cat-section__title cat-section__title--recent"
                >
                  Recently watched
                </h2>
                {isCinema && layout === "thumbnail" ? (
                  <div className="cinema-shelf"><div className={layoutClass}><ChannelBatch channels={recentFiltered} render={renderChannel} /></div></div>
                ) : (
                  <div className={layoutClass}><ChannelBatch channels={recentFiltered} render={renderChannel} /></div>
                )}
              </section>
            )}

            {favoritesFiltered.length > 0 && (
              <section
                className="cat-section cat-section--favorites"
                aria-labelledby="cat-favorites"
              >
                <h2
                  id="cat-favorites"
                  className="cat-section__title cat-section__title--favorites"
                >
                  Favorites
                </h2>
                {isCinema && layout === "thumbnail" ? (
                  <div className="cinema-shelf"><div className={layoutClass}><ChannelBatch channels={favoritesFiltered} render={renderChannel} /></div></div>
                ) : (
                  <div className={layoutClass}><ChannelBatch channels={favoritesFiltered} render={renderChannel} /></div>
                )}
              </section>
            )}

            {[...byAiCategory.entries()].map(([aiKey, list]) => {
              const catId = `cat-ai-${aiKey.replace(/[^\w-]+/g, "-").slice(0, 48)}`
              const sectionHue = thumbHueForChannel(aiKey)
              return (
                <section
                  key={aiKey}
                  className="cat-section"
                  aria-labelledby={catId}
                  style={{ "--section-hue": String(sectionHue) } as CSSProperties}
                >
                  <h2 id={catId} className="cat-section__title">
                    {formatAiCategoryTitle(aiKey, useDbCategories ? dbCategories : null)}
                  </h2>
                  {isCinema && layout === "thumbnail" ? (
                    <div className="cinema-shelf"><div className={layoutClass}><ChannelBatch channels={list} render={renderChannel} /></div></div>
                  ) : (
                    <div className={layoutClass}><ChannelBatch channels={list} render={renderChannel} /></div>
                  )}
                </section>
              )
            })}
          </>
        )}
      </main>

      {filtered.length === 0 && (
        <p className="muted home-empty">No channels match your search.</p>
      )}

    </div>
  )
}
