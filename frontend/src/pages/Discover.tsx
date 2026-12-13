import { ChannelNumber } from "@/components/ChannelNumber"
import { useEffect, useMemo, useRef, useState } from "react"
import { Link, useNavigate, useSearchParams } from "react-router-dom"
import { ArrowLeft, Grid2X2, Grip, Heart, History, ListVideo, Play } from "lucide-react"
import { useCategoriesConfig } from "@/context/CategoriesContext"
import { useChannels } from "@/context/ChannelsContext"
import { useFavorites } from "@/context/FavoritesContext"
import { useRecentlyWatched } from "@/context/RecentlyWatchedContext"
import { useRemote } from "@/hooks/useRemote"
import { useTvRemote } from "@/hooks/useTvRemote"
import { DigitOverlay } from "@/components/DigitOverlay"
import { ChannelNumpad } from "@/components/ChannelNumpad"
import { groupChannelsByAiCategory, formatAiCategoryTitle } from "@/lib/groupByCategory"
import { watchUrlForChannel } from "@/lib/paths"
import { channelLogoUrl } from "@/lib/publicUrl"
import { television } from "@/lib/television"
import type { Channel } from "@/types/channel"
import "./discover.css"

import { CategoryArt, tileColor, tileAccent } from "./CategoryArt"

function ChannelGrid({ list, preview = false, start = false }: {
  list: Channel[]
  preview?: boolean
  start?: boolean
}) {
  const { isFavorite } = useFavorites()
  const [limit, setLimit] = useState(24)
  const more = useRef<HTMLButtonElement>(null)
  useEffect(() => {
    const button = more.current
    if (!button || typeof IntersectionObserver === "undefined") return
    const observer = new IntersectionObserver(([entry]) => {
      if (entry.isIntersecting) setLimit(n => n + 24)
    }, { rootMargin: "200px" })
    observer.observe(button)
    return () => observer.disconnect()
  }, [limit, list.length])

  return <div className={start ? "d-grid d-stations d-open" : "d-grid d-stations"}>
        {list.slice(0, preview ? 6 : limit).map((ch,i) => {
          const logo = channelLogoUrl(ch.logo)
          return <Link className="d-station" title={ch.name || ch.slug} key={ch.page_url} to={watchUrlForChannel(ch)} data-start={start && i === 0 || undefined}>
            <span className="d-art">
              {logo ? <img loading="lazy" decoding="async" src={logo} alt=""/> : (ch.name || ch.slug).slice(0,2)}
            </span>
            <span className="d-info">
              <ChannelNumber channel={ch}/>
              {isFavorite(ch) && <Heart aria-label="Favorite" fill="currentColor"/>}
              <b dir="auto">{ch.name || ch.slug}</b>
            </span>
          </Link>
        })}
        {!preview && limit < list.length && <button ref={more} onClick={() => setLimit(n => n + 24)}>More channels</button>}
      </div>
}

function GenreStrip({ genre, title, channels }: { genre: string; title: string; channels: Channel[] }) {
  const row = useRef<HTMLDivElement>(null)
  const [visible, setVisible] = useState(typeof IntersectionObserver === "undefined")
  useEffect(() => {
    if (visible || !row.current) return
    const observer = new IntersectionObserver(([entry]) => {
      if (entry.isIntersecting) setVisible(true)
    }, { rootMargin: "400px" })
    observer.observe(row.current)
    return () => observer.disconnect()
  }, [visible])

  return <div ref={row} role="region" aria-label={title} className="genre-strip"
    style={{ borderColor: tileAccent(genre) }} onFocus={() => setVisible(true)}>
    <Link className="genre-label" style={{ backgroundColor: tileColor(genre) }}
      to={'/?browse=' + encodeURIComponent(genre)}>
      <CategoryArt genre={genre}/>
      <b>{title}</b><span>See all {channels.length} →</span>
    </Link>
    {visible && <ChannelGrid list={channels} preview/>}
  </div>
}

export default function Discover() {
  const { ordered, status, reload } = useChannels()
  const { categories, useDbCategories, channelConfig } = useCategoriesConfig()
  const db = useDbCategories ? categories : null
  const groups = useMemo(() => groupChannelsByAiCategory(ordered, db, channelConfig), [ordered, db, channelConfig])
  const genres = useMemo(() => {
    const index = new Map<Channel,string>()
    groups.forEach((items, genre) => items.forEach(item => index.set(item, genre)))
    return index
  }, [groups])
  const { favoriteChannelsInOrder, isFavorite, toggleFavorite } = useFavorites()
  const { recentChannels } = useRecentlyWatched()
  const [params] = useSearchParams()
  const section = params.get("browse")
  const navigate = useNavigate()
  const [pad, setPad] = useState(false)
  const root = useRef<HTMLElement>(null)
  const last = useRef<string | null>(null)
  const hero = ordered.find(c => c.slug === "persiana-sports") ?? groups.get("sport")?.[0] ?? ordered[0]
  const favorites = useMemo(() => favoriteChannelsInOrder(ordered), [favoriteChannelsInOrder, ordered])
  const recent = useMemo(() => recentChannels(ordered), [recentChannels, ordered])
  const list = section === "favorites" ? favorites
    : section === "recent" ? recent : groups.get(section ?? "") ?? []
  const title = section === "favorites" ? "Favorites" : section === "recent" ? "Recently watched"
    : formatAiCategoryTitle(section ?? "", db)
  const { digitBuffer } = useTvRemote({
    digitsDisabled: pad,
    onGoToChannelNumber(n) {
      if (ordered[n - 1]) navigate(watchUrlForChannel(ordered[n - 1]))
    },
  })

  useEffect(() => {
    if (status !== "ready") return
    window.scrollTo(0, 0)
    const previous = last.current
    last.current = section
    const links = Array.from(root.current!.querySelectorAll<HTMLElement>("[data-section]"))
    const restore = !section && previous && links.find(el => el.dataset.section === previous)
    if (restore) restore.focus()
    else if (television) root.current?.querySelector<HTMLElement>("[data-start]")?.focus({ preventScroll: true })
  }, [section, status])

  useRemote(!pad, (key, event) => {
    if (key === "ColorF0Red" && television) { setPad(true); return true }
    if (key === "Escape" && section && !digitBuffer) { navigate("/", { replace: true }); return true }
    const current = document.activeElement as HTMLElement
    if (key === "Enter" && !digitBuffer && root.current?.contains(current)) {
      if (!event.repeat) current.click()
      return true
    }
    if (!key.startsWith("Arrow")) return false
    const items = Array.from(root.current!.querySelectorAll<HTMLElement>("a,button"))
    const index = items.indexOf(current)
    const step = key === "ArrowLeft" || key === "ArrowUp" ? -1 : 1
    let next = items[index + step]
    if (index >= 0 && (key === "ArrowUp" || key === "ArrowDown")) {
      const row = current.offsetTop
      let distance = Infinity
      for (let i = index + step; items[i]; i += step) {
        const item = items[i]
        if (Math.abs(item.offsetTop - row) < 12) continue
        if (distance < Infinity && Math.abs(item.offsetTop - next.offsetTop) > 12) break
        const dx = Math.abs(item.offsetLeft - current.offsetLeft)
        if (dx < distance) { next = item; distance = dx }
      }
      if (distance === Infinity) return true
    }
    next?.focus()
    return true
  })

  return <main className="discover" ref={root}>
    <nav>
      <Link to="/" className="d-brand">TV<span>2</span></Link>
      <Link to="/guide"><ListVideo/>All channels</Link>
      <Link to="/?browse=favorites" data-section="favorites"><Heart/>Favorites</Link>
      <Link to="/?browse=recent" data-section="recent"><History/>Recent</Link>
      <Link to="/multiview"><Grid2X2/>Multi View</Link>
      {television && <button className="d-pad" aria-label="Channel number pad" onClick={() => setPad(true)}><Grip/>123</button>}
    </nav>
    {status === "loading" ? <p>Loading…</p> : status === "error" ? <button onClick={reload}>Retry</button> :
    section ? <>
      <h1><Link to="/" aria-label="Back to categories" data-start={!list.length || undefined}><ArrowLeft/></Link>{title} <small>{list.length}</small></h1>
      {!list.length && <p>{section === "favorites" ? "Use the heart to save channels here." : "No channels yet."}</p>}
      <ChannelGrid key={section} list={list} start />
    </> : <>
      {hero && <section>
        <div className="broadcast" aria-hidden="true">
          <svg viewBox="0 0 500 180" preserveAspectRatio="xMaxYMid slice">
            <path fill="#90db42" d="M0 180L140 0h32L32 180zm60 0L200 0h70L130 180zm110 0L310 0h190v180z"/>
            <g fill="#132616" transform="rotate(-18 340 90)">
              <circle cx="340" cy="90" r="115"/>
              <path fill="#c1ff58" d="M316 46l75 44-75 44z"/>
              <circle cx="340" cy="90" r="88" fill="none" stroke="#90db42" strokeWidth="3" strokeDasharray="160 50 40 30"/>
            </g>
          </svg>
        </div>
        <div className="d-meta"><strong>● LIVE</strong> {ordered.indexOf(hero)+1} · {formatAiCategoryTitle(genres.get(hero) ?? "other", db)}</div>
        <h1>{hero.name || hero.slug}</h1>
        <div className="d-actions">
          <Link to={watchUrlForChannel(hero)} data-start><Play fill="currentColor"/>Watch live</Link>
          <button onClick={() => toggleFavorite(hero)} aria-label="Favorite" aria-pressed={isFavorite(hero)}>
            <Heart fill={isFavorite(hero) ? "currentColor" : "none"}/>
          </button>
        </div>
      </section>}
      <h2>Browse by category</h2>
      <div className="d-grid d-genres">
        {[...groups].map(([key, channels]) => {
          return <Link key={key} data-section={key} to={'/?browse=' + encodeURIComponent(key)}
            style={{backgroundColor: tileColor(key)}}>
            <CategoryArt genre={key}/>
            <b>{formatAiCategoryTitle(key, db)}</b><small>{channels.length} {channels.length === 1 ? "channel" : "channels"}</small>
          </Link>
        })}
      </div>
      {[
        { id: "favorites", label: "Favorites", channels: favorites, empty: "Use the heart to save channels here." },
        { id: "recent", label: "Recently watched", channels: recent, empty: "Channels you watch will appear here." },
      ].map(({ id, label, channels, empty }) => (
        <div className="d-collection" role="region" aria-label={label} key={id}>
          <div className="d-heading">
            <h2>{label}</h2>
            {channels.length > 6 && <Link to={'/?browse=' + id}>See all ({channels.length})</Link>}
          </div>
          {channels.length ? <ChannelGrid list={channels} preview /> : <p>{empty}</p>}
        </div>
      ))}
      <div className="d-by-genre">
        <h2>Channels by category</h2>
        {[...groups].map(([key, channels]) => <GenreStrip key={key} genre={key}
          title={formatAiCategoryTitle(key, db)} channels={channels}/>)}
      </div>
      <div className="d-collection" role="region" aria-label="All channels">
        <h2>All channels</h2>
        <ChannelGrid list={ordered}/>
      </div>
    </>}
    <DigitOverlay buffer={digitBuffer}/>
    {pad && <ChannelNumpad onClose={() => { setPad(false); root.current?.querySelector<HTMLButtonElement>(".d-pad")?.focus() }} select={ch => navigate(watchUrlForChannel(ch))}/>}
  </main>
}
