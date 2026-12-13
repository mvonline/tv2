import { useCategoriesConfig } from "@/context/CategoriesContext"
import { CategoryArt, tileColor } from "@/pages/CategoryArt"
import { formatAiCategoryTitle, groupChannelsByAiCategory } from "@/lib/groupByCategory"
import {
  useEffect,
  useLayoutEffect,
  useMemo,
  useCallback,
  useRef,
  useState,
  type KeyboardEvent,
} from "react"
import { isMobileViewport } from "@/lib/mobileLayout"
import { Link, useNavigate } from "react-router-dom"
import { ChevronLeft, ChevronRight, Star } from "lucide-react"
import { SearchBar } from "@/components/SearchBar"
import { useFavorites } from "@/context/FavoritesContext"
import type { Channel } from "@/types/channel"
import { watchUrlForChannel } from "@/lib/paths"
import { channelLogoUrl } from "@/lib/publicUrl"

export const WATCH_SIDEBAR_COLLAPSED_KEY = "tv2-watch-sidebar-collapsed"
const WATCH_SEARCH_AUTO_SUBMIT_MS = 900

function SidebarChannelLink({
  ch,
  no,
  currentPageUrl,
  favorite,
}: {
  ch: Channel
  no: number
  currentPageUrl: string
  favorite?: boolean
}) {
  const active = ch.page_url === currentPageUrl
  const logo = channelLogoUrl(ch.logo)
  const to = watchUrlForChannel(ch)
  return (
    <Link
      to={to}
      className={`watch-sidebar__item ${active ? "is-active" : ""} ${favorite ? "watch-sidebar__item--favorite" : ""}`.trim()}
      title={ch.name ?? ch.slug}
    >
      <span className="watch-sidebar__ch">{favorite && <Star size={12} aria-label="Favorite" />} {no}</span>
      <span className="watch-sidebar__logo">
        {logo ? (
          <img src={logo} alt="" loading="lazy" decoding="async" />
        ) : (
          <span className="watch-sidebar__logo-ph">TV</span>
        )}
      </span>
      <span className="watch-sidebar__name">{ch.name ?? ch.slug}</span>
    </Link>
  )
}

type Props = {
  ordered: Channel[]
  currentPageUrl: string
  collapsed: boolean
  onToggleCollapsed: () => void
  onSearchFocusChange?: (focused: boolean) => void
}

export function WatchSidebar({
  ordered,
  currentPageUrl,
  collapsed,
  onToggleCollapsed,
  onSearchFocusChange,
}: Props) {
  const navigate = useNavigate()
  const numbers = useMemo(() => new Map(ordered.map((ch, i) => [ch, i + 1])), [ordered])
  const listRef = useRef<HTMLElement | null>(null)
  const [query, setQuery] = useState("")
  const { favoriteChannelsInOrder } = useFavorites()

  const { categories, channelConfig } = useCategoriesConfig()
  const groups = useMemo(() => groupChannelsByAiCategory(ordered, categories, channelConfig),
    [ordered, categories, channelConfig])
  const [genre, setGenre] = useState("")
  const source = groups.get(genre) ?? ordered
  const favoritesOrdered = useMemo(
    () => favoriteChannelsInOrder(source),
    [source, favoriteChannelsInOrder],
  )

  const matchesFilter = useMemo(() => {
    const q = query.trim().toLowerCase()
    return (ch: Channel) => {
      if (!q) return true
      const name = (ch.name ?? ch.slug).toLowerCase()
      const slug = ch.slug.toLowerCase()
      const no = String(numbers.get(ch))
      return (
        name.includes(q) || slug.includes(q) || no === q || no.includes(q)
      )
    }
  }, [numbers, query])

  const { favoriteRows, restRows } = useMemo(() => {
    const fav = favoritesOrdered.filter(matchesFilter)
    const favUrls = new Set(fav.map((c) => c.page_url))
    const rest = source.filter(
      (ch) => matchesFilter(ch) && !favUrls.has(ch.page_url),
    )
    return { favoriteRows: fav, restRows: rest }
  }, [source, favoritesOrdered, matchesFilter])

  const visibleRows = useMemo(
    () => [...favoriteRows, ...restRows],
    [favoriteRows, restRows],
  )

  const autoSubmitTarget = useMemo(() => {
    const q = query.trim().toLowerCase()
    if (!q) return null
    const exactNumber = source.find(
      (ch) => String(numbers.get(ch)) === q,
    )
    if (exactNumber) return exactNumber
    return visibleRows.length === 1 ? visibleRows[0] : null
  }, [source, numbers, query, visibleRows])

  const filtering = query.trim().length > 0

  // Keep the full scrollbar while mounting just the viewport and a few
  // adjacent links. The spacer also lets us jump straight to a high CH number.
  const rowHeight = 56
  const [offset, setOffset] = useState(0)
  const [height, setHeight] = useState(720)
  useLayoutEffect(() => {
    const list = listRef.current
    if (!list) return
    const resize = () => setHeight(list.clientHeight)
    resize()
    if (typeof ResizeObserver === "undefined") {
      window.addEventListener("resize", resize)
      return () => window.removeEventListener("resize", resize)
    }
    const observer = new ResizeObserver(resize)
    observer.observe(list)
    return () => observer.disconnect()
  }, [collapsed])
  useLayoutEffect(() => {
    const list = listRef.current
    if (!list) return
    const index = visibleRows.findIndex(ch => ch.page_url === currentPageUrl)
    const top = index * rowHeight
    if (filtering || index < 0) list.scrollTop = 0
    else if (top < list.scrollTop || top + rowHeight + 16 > list.scrollTop + list.clientHeight) {
      list.scrollTop = Math.max(0, top - (list.clientHeight - rowHeight) / 2)
    }
    setOffset(Math.floor(list.scrollTop / rowHeight))
  }, [visibleRows, currentPageUrl, filtering, collapsed])
  const start = Math.max(0, offset - 5)
  const end = offset + Math.ceil(height / rowHeight) + 6

  useEffect(() => {
    if (!autoSubmitTarget || autoSubmitTarget.page_url === currentPageUrl) return
    const timer = window.setTimeout(() => {
      if (document.activeElement instanceof HTMLElement) {
        document.activeElement.blur()
      }
      navigate(watchUrlForChannel(autoSubmitTarget))
    }, WATCH_SEARCH_AUTO_SUBMIT_MS)
    return () => window.clearTimeout(timer)
  }, [autoSubmitTarget, currentPageUrl, navigate])

  const submitFirstMatch = useCallback(() => {
    const first = autoSubmitTarget ?? visibleRows[0]
    if (!first || first.page_url === currentPageUrl) return
    if (document.activeElement instanceof HTMLElement) {
      document.activeElement.blur()
    }
    navigate(watchUrlForChannel(first))
  }, [autoSubmitTarget, currentPageUrl, navigate, visibleRows])

  const handleSearchKeyDown = useCallback(
    (e: KeyboardEvent<HTMLInputElement>) => {
      if (e.key === "Enter") {
        e.preventDefault()
        submitFirstMatch()
      }
    },
    [submitFirstMatch],
  )

  return (
    <aside
      className={`watch-sidebar watch-sidebar--end ${collapsed ? "watch-sidebar--collapsed" : ""}`}
      aria-label="Channels"
    >
      <div className="watch-sidebar__head">
        <button
          type="button"
          className="watch-sidebar__collapse icon-btn"
          onClick={onToggleCollapsed}
          aria-expanded={!collapsed}
          aria-label={collapsed ? "Expand channel list" : "Collapse channel list"}
          title={collapsed ? "Show channels" : "Hide channels"}
        >
          {collapsed ? (
            <ChevronLeft size={22} strokeWidth={2} aria-hidden />
          ) : (
            <ChevronRight size={22} strokeWidth={2} aria-hidden />
          )}
        </button>
        {!collapsed && <span className="watch-sidebar__title">Channels</span>}
      </div>
      {!collapsed && (
        <>
          <div className="watch-sidebar__search">
            <SearchBar
              id="watch-sidebar-search"
              value={query}
              onChange={setQuery}
              onFocus={() => onSearchFocusChange?.(true)}
              onBlur={() => onSearchFocusChange?.(false)}
              onKeyDown={handleSearchKeyDown}
              placeholder="Filter channels…"
            />
            {filtering && (
              <div className="watch-sidebar__count" role="status">
                <span>
                  {visibleRows.length}{" "}
                  {visibleRows.length === 1 ? "match" : "matches"}
                </span>
                <button
                  type="button"
                  className="watch-sidebar__clear"
                  onClick={() => setQuery("")}
                >
                  Clear
                </button>
              </div>
            )}
          </div>
          <div className="station-filters" role="group" aria-label="Channel categories">
            {["", ...groups.keys()].map(key => (
              <button key={key} aria-pressed={key === genre} style={{backgroundColor:key ? tileColor(key) : "#273142"}}
                onClick={event => {
                  setQuery("")
                  setGenre(key)
                  event.currentTarget.scrollIntoView({block:"nearest", inline:"nearest"})
                }}>
                {key && <CategoryArt genre={key}/>}
                {key ? formatAiCategoryTitle(key, categories) : "All"}
              </button>
            ))}
          </div>
          <nav
            className="watch-sidebar__list"
            aria-label="Channel list"
            ref={listRef}
            onScroll={e => setOffset(Math.floor(e.currentTarget.scrollTop / rowHeight))}
          >
            {visibleRows.length === 0 ? <p className="watch-sidebar__empty muted">No matches</p> : (
              <div style={{ height: visibleRows.length * rowHeight, paddingTop: start * rowHeight }}>
                {visibleRows.slice(start, end).map((ch, i) => (
                  <SidebarChannelLink
                    key={ch.page_url}
                    ch={ch}
                    no={numbers.get(ch)!}
                    currentPageUrl={currentPageUrl}
                    favorite={start + i < favoriteRows.length}
                  />
                ))}
              </div>
            )}
          </nav>
        </>
      )}
    </aside>
  )
}

export function readSidebarCollapsed(): boolean {
  try {
    return localStorage.getItem(WATCH_SIDEBAR_COLLAPSED_KEY) === "1"
  } catch {
    return false
  }
}

/** Desktop: stored preference. Mobile: always start collapsed for small screens. */
export function readSidebarCollapsedForViewport(): boolean {
  if (!isMobileViewport()) return readSidebarCollapsed()
  return true
}

export function writeSidebarCollapsed(collapsed: boolean) {
  try {
    localStorage.setItem(WATCH_SIDEBAR_COLLAPSED_KEY, collapsed ? "1" : "0")
  } catch {
    /* ignore */
  }
}
