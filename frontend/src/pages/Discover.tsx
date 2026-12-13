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

const art: Record<string, number> = {
  movie: 0, music: 1, news: 2, documentary: 3, sport: 7, series: 8,
  entertainment: 9, kids: 10, education: 11, radio: 12, religious: 13,
  lifestyle: 14, international: 15, other: 15,
}

function ChannelGrid({ list, preview = false, start = false }: {
  list: Channel[]
  preview?: boolean
  start?: boolean
}) {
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

  return <div className="d-grid">
        {list.slice(0, preview ? 6 : limit).map((ch,i) => {
          const logo = channelLogoUrl(ch.logo)
          return <Link className="d-station" key={ch.page_url} to={watchUrlForChannel(ch)} data-start={start && i === 0 || undefined}>
            <span className="d-art">
              {logo ? <img loading="lazy" decoding="async" src={logo} alt=""/> : (ch.name || ch.slug).slice(0,2)}
            </span>
            <ChannelNumber channel={ch}/>
            <b dir="auto">{ch.name || ch.slug}</b>
          </Link>
        })}
        {!preview && limit < list.length && <button ref={more} onClick={() => setLimit(n => n + 24)}>More channels</button>}
      </div>
}

export default function Discover() {
  const { ordered, status, reload } = useChannels()
  const { categories, useDbCategories, channelConfig } = useCategoriesConfig()
  const db = useDbCategories ? categories : null
  const groups = useMemo(() => groupChannelsByAiCategory(ordered, db, channelConfig), [ordered, db, channelConfig])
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

  return <main className={'discover' + (!section && groups.get("sport")?.includes(hero) ? ' has-sport' : '')} ref={root}>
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
        <div className="d-meta"><strong>● LIVE</strong> CH {ordered.indexOf(hero)+1} · {formatAiCategoryTitle([...groups].find(([,cs]) => cs.includes(hero))?.[0] ?? "other", db)}</div>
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
          const tile = art[key] ?? 14
          return <Link key={key} data-section={key} to={'/?browse=' + encodeURIComponent(key)}
            style={{backgroundPosition: 'center, ' + (tile%4 * 100/3) + '% ' + (Math.floor(tile/4)*100/3) + '%'}}>
            <b>{formatAiCategoryTitle(key, db)}</b><small>{channels.length} {channels.length === 1 ? "channel" : "channels"}</small>
          </Link>
        })}
      </div>
      {[
        { id: "favorites", label: "Favorites", channels: favorites, empty: "Use the heart to save channels here." },
        { id: "recent", label: "Recently watched", channels: recent, empty: "Channels you watch will appear here." },
        { id: "all", label: "All channels", channels: ordered, empty: "No channels available." },
      ].map(({ id, label, channels, empty }) => (
        <div className="d-collection" role="region" aria-label={label} key={id}>
          <div className="d-heading">
            <h2>{label}</h2>
            {id !== "all" && channels.length > 6 && <Link to={'/?browse=' + id}>See all ({channels.length})</Link>}
          </div>
          {channels.length ? <ChannelGrid list={channels} preview={id !== "all"} /> : <p>{empty}</p>}
        </div>
      ))}
    </>}
    <DigitOverlay buffer={digitBuffer}/>
    {pad && <ChannelNumpad onClose={() => { setPad(false); root.current?.querySelector<HTMLButtonElement>(".d-pad")?.focus() }} select={ch => navigate(watchUrlForChannel(ch))}/>}
  </main>
}
