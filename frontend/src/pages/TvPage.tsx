import { lazy, memo, useCallback, Suspense, useEffect, useLayoutEffect, useMemo, useRef, useState } from "react"
import { useNavigate, useParams } from "react-router-dom"
import { ChevronLeft, ChevronRight, Heart, House, List, Pause, Play, RotateCw, Search, Volume2, VolumeX } from "lucide-react"
import { ChannelNumpad } from "@/components/ChannelNumpad"
import { useChannels } from "@/context/ChannelsContext"
import { useFavorites } from "@/context/FavoritesContext"
import { useRecentlyWatched } from "@/context/RecentlyWatchedContext"
import { useCategoriesConfig } from "@/context/CategoriesContext"
import { formatAiCategoryTitle, groupChannelsByAiCategory } from "@/lib/groupByCategory"
import { channelFromRouteKey, watchUrlForChannel } from "@/lib/paths"
import { channelLogoUrl } from "@/lib/publicUrl"
import { apiPostJson } from "@/lib/apiBase"
import type { Channel } from "@/types/channel"
import "./tv.css"

const Video = lazy(() => import("@/components/VideoPlayer").then(m => ({ default: m.VideoPlayer })))
const Radio = lazy(() => import("@/components/RadioPlayer").then(m => ({ default: m.RadioPlayer })))
const noGlow = { enabled: false, performanceMode: true, opacity: 0,
  sides: { top: false, bottom: false, left: false, right: false } }
const rows = 7
const nameOf = (c: Channel) => c.name ?? c.slug
const isRadio = (c: Channel) => c.media_type === "radio" || ["audio", "mp3", "aac"].includes(c.stream_type ?? "")
const wrap = (index: number, length: number) => length ? (index + length) % length : 0
const keyCodes: Record<number, string> = {
  13: "Enter", 37: "ArrowLeft", 38: "ArrowUp", 39: "ArrowRight", 40: "ArrowDown",
  403: "ColorF0Red", 404: "ColorF1Green", 427: "ChannelUp", 428: "ChannelDown",
  461: "Escape", 10009: "Escape", 415: "MediaPlay", 19: "MediaPause", 10252: "MediaPlayPause",
}

function useRemote(enabled: boolean, handle: (key: string, event: KeyboardEvent) => boolean) {
  const latest = useRef(handle)
  useLayoutEffect(() => { latest.current = handle })
  useEffect(() => {
    if (!enabled) return
    const onKey = (event: KeyboardEvent) => {
      if (event.altKey || event.metaKey || event.ctrlKey) return
      // Leave text editing (including Backspace and IME composition) to the keyboard.
      if (event.isComposing || (event.target instanceof HTMLInputElement && event.key === "Backspace")) return
      let key = keyCodes[event.keyCode] ?? event.key
      if (event.keyCode >= 96 && event.keyCode <= 105) key = String(event.keyCode - 96)
      if (event.keyCode >= 48 && event.keyCode <= 57) key = String(event.keyCode - 48)
      if (["GoBack", "BrowserBack", "Backspace", "Back"].includes(key)) key = "Escape"
      if (key === "Select" || key === "OK") key = "Enter"
      if (event.target instanceof HTMLInputElement && !["ArrowDown", "Enter", "Escape"].includes(key)) return
      if (latest.current(key, event)) {
        event.preventDefault()
        event.stopPropagation()
      }
    }
    window.addEventListener("keydown", onKey, true)
    return () => window.removeEventListener("keydown", onKey, true)
  }, [enabled])
}

const StationLogo = memo(function StationLogo({ channel }: { channel: Channel }) {
  const src = channelLogoUrl(channel.logo)
  return <span className="tv-logo">{src ? <img src={src} alt="" decoding="async" /> : "TV"}</span>
})

// Browsing the guide never mounts another stream or reinitializes the current one.
const Media = memo(function Media({ channel }: { channel: Channel }) {
  if (!channel.stream_url) return <p className="tv-message">No stream available</p>
  return <Suspense fallback={null}>
    {isRadio(channel) ? <>
      <div className="tv-radio-art"><StationLogo channel={channel} /><h1 dir="auto">{nameOf(channel)}</h1></div>
      <Radio channel={channel} tv />
    </> : <Video channel={channel} ambilight={noGlow} tv />}
  </Suspense>
})

type GuideProps = {
  active?: Channel
  select: (c: Channel) => void
  close: () => void
  keypad: () => void
  padOpen: boolean
  typing: boolean
  startSearch: boolean
}

function Guide({ active, select, close, keypad, padOpen, typing, startSearch }: GuideProps) {
  const { ordered } = useChannels()
  const { isFavorite, toggleFavorite, favoriteChannelsInOrder } = useFavorites()
  const { recentChannels } = useRecentlyWatched()
  const { categories, channelConfig } = useCategoriesConfig()
  const [query, setQuery] = useState("")
  const [group, setGroup] = useState(0)
  const [cursor, setCursor] = useState(() => active ? ordered.indexOf(active) : 0)
  const search = useRef<HTMLInputElement>(null)
  const rowList = useRef<HTMLElement>(null)
  const numbers = useMemo(() => new Map(ordered.map((c, i) => [c, i + 1])), [ordered])
  const topics = useMemo(() => Array.from(groupChannelsByAiCategory(ordered, categories, channelConfig))
    .filter(([slug]) => slug !== "radio" && slug !== "other")
    .map(([slug, items]) => ({ title: formatAiCategoryTitle(slug, categories), items })),
    [ordered, categories, channelConfig])
  const groups = useMemo(() => [
    { title: "All channels", items: ordered },
    { title: "Favorites", items: favoriteChannelsInOrder(ordered) },
    { title: "Recent", items: recentChannels(ordered) },
    { title: "Radio", items: ordered.filter(isRadio) },
    ...topics,
  ], [ordered, favoriteChannelsInOrder, recentChannels, topics])
  const current = groups[group] ?? groups[0]
  const results = useMemo(() => {
    const term = query.trim().toLowerCase()
    return term ? ordered.filter(c => nameOf(c).toLowerCase().includes(term) || String(numbers.get(c)) === term) : current.items
  }, [query, ordered, numbers, current])
  const pos = Math.max(0, Math.min(cursor, results.length - 1))
  const first = Math.floor(pos / rows) * rows
  const chosen = results[pos]
  const changeGroup = (step: number) => {
    setQuery("")
    setGroup(wrap(group + step, groups.length))
    setCursor(0)
  }
  useLayoutEffect(() => {
    if (startSearch) search.current?.focus()
  }, [startSearch])
  useLayoutEffect(() => {
    if (!padOpen && document.activeElement !== search.current) {
      const row = rowList.current?.children[pos % rows] as HTMLButtonElement | undefined
      row?.focus({ preventScroll: true })
    }
  }, [pos, group, padOpen, chosen])
  useRemote(!padOpen, (key, e) => {
    if (typing) return false
    if (e.target === search.current) {
      search.current?.blur()
      rowList.current?.querySelector<HTMLButtonElement>('[data-selected="true"]')?.focus()
      if (key === "Escape") setQuery("")
      return true
    }
    if (key === "Escape") {
      if (query) { setQuery(""); setCursor(0) }
      else if (active) close()
      else if (group) { setGroup(0); setCursor(0) }
      else return false
    } else if (key === "ArrowDown" || key === "ArrowUp") {
      if (key === "ArrowUp" && !pos) search.current?.focus()
      else setCursor(wrap(pos + (key === "ArrowDown" ? 1 : -1), results.length))
    } else if (["PageUp", "ChannelUp", "PageDown", "ChannelDown"].includes(key)) {
      setCursor(Math.max(0, Math.min(results.length - 1, pos + (key.endsWith("Up") ? -rows : rows))))
    } else if (key === "ArrowLeft" && !group && !query) keypad()
    else if (key === "ArrowLeft" || key === "ArrowRight") changeGroup(key === "ArrowRight" ? 1 : -1)
    else if (key === "Enter") { if (chosen && !e.repeat) select(chosen) }
    else if (key === "ColorF1Green" || key === "f") { if (chosen && !e.repeat) toggleFavorite(chosen) }
    else if (key === "Search" || key === "/") search.current?.focus()
    else return false
    return true
  })

  return <>
    <aside className="tv-guide" aria-label="Channel guide">
      <header><strong className="tv-brand">TV<span>2</span></strong>
        <button onClick={keypad} aria-label="Channel number pad">123</button>
        {active && <button onClick={close}>Back</button>}
      </header>
      <label className="tv-find"><Search aria-hidden /><input ref={search} type="search" placeholder="Search channels"
        aria-label="Search channels" value={query} onChange={e => { setQuery(e.target.value); setCursor(0) }} /></label>
      <div className="tv-group">
        <button aria-label="Previous group" onClick={() => changeGroup(-1)}><ChevronLeft /></button>
        <strong>{query ? "Search results" : current.title}</strong>
        <span>{results.length ? pos + 1 : 0} / {results.length}</span>
        <button aria-label="Next group" onClick={() => changeGroup(1)}><ChevronRight /></button>
      </div>
      <nav ref={rowList} aria-label="Channels">
        {results.slice(first, first + rows).map((c, i) =>
          <button key={i} className="tv-row"
            tabIndex={first + i === pos ? 0 : -1} aria-current={c === active ? "true" : undefined}
            data-selected={first + i === pos} onClick={() => select(c)}>
            <span className="tv-no">{numbers.get(c)}</span><StationLogo channel={c} />
            <strong dir="auto">{nameOf(c)}</strong>
            {c === active ? <i className="tv-dot" /> : isFavorite(c) && <Heart fill="currentColor" />}
          </button>)}
        {!results.length && <p>{query ? "No channels found" : "No channels yet. Press → to change group."}</p>}
      </nav>
      <footer><span>↕ Browse</span><span>← → Groups</span><span>OK Play</span></footer>
    </aside>
    {!active && <section className="tv-preview">
      {chosen && <>
        <StationLogo channel={chosen} />
        <p>CH {numbers.get(chosen)} &nbsp; / &nbsp; {isRadio(chosen) ? "RADIO" : "LIVE TV"}</p>
        <h1 dir="auto">{nameOf(chosen)}</h1>
        <div><button onClick={() => select(chosen)}><Play fill="currentColor" /> Play</button>
          <button onClick={() => toggleFavorite(chosen)}><Heart fill={isFavorite(chosen) ? "currentColor" : "none"} />
            {isFavorite(chosen) ? "Saved" : "Favorite"}</button></div>
      </>}
      <footer><span>← 123</span><span>CH ± Page</span><span><i className="tv-dot" /> Favorite</span></footer>
    </section>}
  </>
}

export default function TvPage() {
  const { channelKey } = useParams()
  const { ordered, status, reload } = useChannels()
  const { recordVisit } = useRecentlyWatched()
  const { isFavorite, toggleFavorite } = useFavorites()
  const navigate = useNavigate()
  const active = useMemo(() => channelFromRouteKey(ordered, channelKey), [ordered, channelKey])
  const index = active ? ordered.indexOf(active) : -1
  const [view, setView] = useState<"watch" | "guide" | "search" | "actions">("watch")
  const [action, setAction] = useState(0)
  const [pad, setPad] = useState(false)
  const [intro, setIntro] = useState(true)
  const [digits, setDigits] = useState("")
  const [pending, setPending] = useState<number | null>(null)
  const [paused, setPaused] = useState(false)
  const [muted, setMuted] = useState(false)
  const [retry, setRetry] = useState(0)
  const stage = useRef<HTMLDivElement>(null)
  const guide = !active || view === "guide" || view === "search"
  const radio = active && isRadio(active)

  useEffect(() => {
    if (!active) return
    setView("watch")
    setPaused(false)
    setMuted(false)
    setIntro(true)
    recordVisit(active)
    apiPostJson("/api/analytics/view", { channel_slug: active.slug, channel_name: active.name })
    const timer = window.setTimeout(() => setIntro(false), 4200)
    return () => clearTimeout(timer)
  }, [active, recordVisit])

  const select = useCallback((channel: Channel) => {
    setPending(null)
    setView("watch")
    setPad(false)
    setDigits("")
    if (channel !== active) navigate(watchUrlForChannel(channel), { replace: true })
  }, [active, navigate])

  // Give immediate visual feedback for CH +/- while tuning only the final
  // station. Keep the existing decoder alive until the viewer settles.
  useEffect(() => {
    if (pending === null) return
    const timer = window.setTimeout(() => select(ordered[pending]), 260)
    return () => window.clearTimeout(timer)
  }, [pending, ordered, select])
  useEffect(() => {
    setPending(null)
    setDigits("")
  }, [channelKey])
  useEffect(() => {
    if (!digits) return
    const timer = window.setTimeout(() => {
      const match = ordered[Number(digits) - 1]
      if (match) select(match)
      else setDigits("")
    }, 2000)
    return () => clearTimeout(timer)
  }, [digits, ordered, select])

  const media = () => stage.current?.querySelector<HTMLMediaElement>("video,audio")
  const playPause = () => {
    if (radio) { stage.current?.querySelector<HTMLButtonElement>(".radio-play-btn")?.click(); return }
    const el = media()
    if (!el) return
    if (el.paused) void el.play()?.catch(() => setPaused(true))
    else el.pause()
  }
  const sound = () => {
    const unlock = stage.current?.querySelector<HTMLButtonElement>(".video-unmute-btn")
    const el = media()
    if (unlock) unlock.click()
    else if (el) el.muted = !el.muted
  }
  const openPad = () => { setPending(null); setDigits(""); setPad(true) }
  const actions = [
    { title: "Channels", Icon: List, run: () => setView("guide") },
    { title: paused ? "Play" : "Pause", Icon: paused ? Play : Pause, run: playPause },
    { title: muted ? "Sound on" : "Mute", Icon: muted ? VolumeX : Volume2, run: sound },
    { title: "123", Icon: null, run: openPad },
    { title: active && isFavorite(active) ? "Saved" : "Favorite", Icon: Heart, run: () => active && toggleFavorite(active) },
    { title: "Search", Icon: Search, run: () => setView("search") },
    { title: "Retry", Icon: RotateCw, run: () => setRetry(n => n + 1) },
    { title: "Home", Icon: House, run: () => navigate("/", { replace: true }) },
  ]
  useRemote(!pad, (key, e) => {
    if (active && !guide && view === "watch" &&
        ["ArrowUp", "ArrowDown", "ChannelUp", "ChannelDown", "PageUp", "PageDown"].includes(key)) {
      setDigits("")
      setPending(previous => wrap((previous ?? index) + (key.endsWith("Up") ? -1 : 1), ordered.length))
      return true
    }
    if (pending !== null) {
      setPending(null)
      if (key === "Escape") return true
      if (key === "Enter") { select(ordered[pending]); return true }
    }
    if (key === "ColorF0Red") openPad()
    else if (/^[0-9]$/.test(key)) setDigits(d => d.length < 4 ? d + key : key)
    else if (digits && key === "Enter") {
      const match = ordered[Number(digits) - 1]
      if (match) select(match)
      setDigits("")
    } else if (digits && key === "Escape") setDigits("")
    else if (!active || guide) return false
    else if (key === "Escape") {
      if (view === "actions") setView("watch")
      else navigate("/", { replace: true })
    } else if (key === "MediaPlayPause" || key === " " ||
        (key === "MediaPlay" && media()?.paused) || (key === "MediaPause" && !media()?.paused)) playPause()
    else if (key === "ColorF1Green") toggleFavorite(active)
    else if (view === "actions") {
      if (key === "ArrowRight" || key === "ArrowLeft") setAction(wrap(action + (key === "ArrowRight" ? 1 : -1), actions.length))
      else if (key === "Enter" && !e.repeat) actions[action].run()
      else if (key === "ArrowUp" || key === "ArrowDown") setView("watch")
      else return false
    } else if (key === "Enter") {
      if (muted) sound()
      if (!e.repeat) setView("guide")
    } else if (key === "ArrowLeft") openPad()
    else if (key === "ArrowRight") { setAction(0); setView("actions") }
    else return false
    return true
  })

  if (status === "loading") return <main className="tv-root"><p className="tv-message">Loading channels…</p></main>
  if (status === "error" || !ordered.length) return <main className="tv-root"><button autoFocus className="tv-message" onClick={reload}>Reload channels</button></main>
  return <main className={'tv-root' + (!active ? ' tv-home' : '')}>
    {active && <div className="tv-stage" ref={stage}
      onPlayingCapture={() => setPaused(false)} onPauseCapture={() => setPaused(true)}
      onVolumeChangeCapture={() => setMuted(Boolean(media()?.muted))}
      onClick={e => {
        if ((e.target as Element).closest("button")) return
        setPending(null)
        setView(view === "watch" ? "actions" : "watch")
      }}>
      <Media channel={active} key={active.page_url + retry} />
    </div>}
    {guide && <Guide active={active} select={select} close={() => setView("watch")}
      keypad={openPad} padOpen={pad} typing={Boolean(digits)} startSearch={view === "search"} />}
    {active && !guide && !pad && (intro || view === "actions" || paused || muted) &&
      <section className="tv-hud">
        <div className="tv-station">
          <StationLogo channel={active} />
          <div><small>{paused ? "PAUSED" : radio ? "RADIO" : "LIVE TV"} · CH {index + 1}</small>
            <h2 dir="auto">{nameOf(active)}</h2></div>
          {isFavorite(active) && <Heart fill="currentColor" />}
          {view === "watch" && <div className="tv-shortcuts">
            <button onClick={openPad}>← 123</button>
            <button onClick={() => setView("guide")}>OK Channels</button>
            <button onClick={() => setView("actions")}>Controls →</button>
          </div>}
        </div>
        {view === "actions" && <nav aria-label="Playback controls">
          {actions.map(({ title, Icon, run }, i) => <button key={i} onClick={run}
            data-selected={i === action} aria-label={title}>
            {Icon && <Icon />} {title}
          </button>)}
        </nav>}
      </section>}
    {pad && <ChannelNumpad select={select} onClose={() => setPad(false)} />}
    {pending !== null && <output className="tv-digits">CH {pending + 1} · <bdi>{nameOf(ordered[pending])}</bdi></output>}
    {digits && <output className="tv-digits">{digits} · {ordered[Number(digits)-1]?.name ?? "—"}</output>}
  </main>
}
