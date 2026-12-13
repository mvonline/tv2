import { ChannelNumber } from "@/components/ChannelNumber"
import { useEffect, useMemo, useState } from "react"
import { Link, useNavigate } from "react-router-dom"
import { ArrowLeft, Columns2, Grid2X2, Grid3X3, Maximize2, Plus, Repeat2, Minimize2, Volume2, VolumeX, X } from "lucide-react"
import {
  StreamPlayer,
  channelSupportsMultiViewStream,
} from "@/components/StreamPlayer"
import { useChannels } from "@/context/ChannelsContext"
import { useRemote } from "@/hooks/useRemote"
import { television } from "@/lib/television"
import { useFavorites } from "@/context/FavoritesContext"
import { useRecentlyWatched } from "@/context/RecentlyWatchedContext"
import "./player.css"
import "./multi.css"
import { watchUrlForChannel } from "@/lib/paths"
import { channelLogoUrl } from "@/lib/publicUrl"

const STORAGE_KEY = "tv2_multiview_v1"
const SLOT_COUNT = 9
const noGlow = { enabled: false, performanceMode: true, opacity: 0,
  sides: { top: false, bottom: false, left: false, right: false } }

type LayoutMode = 2 | 4 | 9

type Persisted = {
  layout: LayoutMode
  slots: (string | null)[]
  audioSlot: number
}

function loadPersisted(): Persisted | null {
  try {
    const raw = localStorage.getItem(STORAGE_KEY)
    if (!raw) return null
    const p = JSON.parse(raw) as Persisted
    if (![2, 4, 9].includes(p.layout)) return null
    if (!Array.isArray(p.slots) || p.slots.length !== SLOT_COUNT) return null
    if (
      typeof p.audioSlot !== "number" ||
      p.audioSlot < 0 ||
      p.audioSlot >= SLOT_COUNT
    ) {
      return null
    }
    return p
  } catch {
    return null
  }
}

function savePersisted(p: Persisted) {
  try {
    localStorage.setItem(STORAGE_KEY, JSON.stringify(p))
  } catch {
    /* ignore */
  }
}

function visibleSlots(layout: LayoutMode): number {
  return layout === 2 ? 2 : layout === 4 ? 4 : 9
}

export function MultiViewPage() {
  const { ordered, status, numbers } = useChannels()
  const persisted = useMemo(() => loadPersisted(), [])
  const [layout, setLayout] = useState<LayoutMode>(persisted?.layout ?? (television ? 2 : 4))
  const [slots, setSlots] = useState<(string | null)[]>(
    () => persisted?.slots ?? Array(SLOT_COUNT).fill(null),
  )
  const [audioSlot, setAudioSlot] = useState(persisted?.audioSlot ?? 0)
  const [pickerIndex, setPickerIndex] = useState<number | null>(null)
  const [filter, setFilter] = useState("")
  const [maximizedSlot, setMaximizedSlot] = useState<number | null>(null)

  useEffect(() => {
    savePersisted({ layout, slots, audioSlot })
  }, [layout, slots, audioSlot])

  const n = visibleSlots(layout)

  useEffect(() => {
    const inRange = audioSlot < n && slots[audioSlot] !== null
    if (inRange) return
    const idx = slots.slice(0, n).findIndex((s) => s !== null)
    setAudioSlot(idx >= 0 ? idx : 0)
  }, [layout, n, slots, audioSlot])

  useEffect(() => {
    if (maximizedSlot === null) return
    if (maximizedSlot >= n || !slots[maximizedSlot]) {
      setMaximizedSlot(null)
    }
  }, [layout, n, slots, maximizedSlot])

  const navigate = useNavigate()
  const { favoriteChannelsInOrder } = useFavorites()
  const { recentChannels } = useRecentlyWatched()
  const [tab, setTab] = useState("All")
  const [limit, setLimit] = useState(16)
  const channels = useMemo(() => new Map(ordered.map(c => [c.page_url, c])), [ordered])
  const pickable = useMemo(() => {
    if (pickerIndex === null) return []
    const source = tab === "Favorites" ? favoriteChannelsInOrder(ordered)
      : tab === "Recent" ? recentChannels(ordered) : ordered
    const q = filter.trim().toLowerCase()
    return source.filter(c => channelSupportsMultiViewStream(c) &&
      (!q || String(numbers.get(c.page_url)) === q || (c.name ?? "").toLowerCase().includes(q) || c.slug.toLowerCase().includes(q)))
  }, [pickerIndex, ordered, numbers, tab, filter, favoriteChannelsInOrder, recentChannels])

  function focusPane(i: number) {
    requestAnimationFrame(() => document.querySelector<HTMLElement>('[data-pane="' + i + '"] button')?.focus())
  }
  function closePicker() {
    if (pickerIndex !== null) focusPane(pickerIndex)
    setPickerIndex(null)
    setFilter("")
    setLimit(16)
    setTab("All")
  }
  function assign(i: number, url: string | null) {
    setSlots(prev => prev.map((value, index) => index === i ? url : value))
    if (url) setAudioSlot(i)
    else { setMaximizedSlot(null); focusPane(i) }
    closePicker()
  }

  useEffect(() => {
    if (status === "ready" && television) focusPane(0)
  }, [status])
  useEffect(() => {
    if (pickerIndex !== null) {
      document.querySelector<HTMLElement>(television ? ".mv-tabs button" : ".mv-picker input")?.focus()
    }
  }, [pickerIndex])

  useRemote(true, (key, e) => {
    if (key === "Escape") {
      if (pickerIndex !== null) closePicker()
      else if (maximizedSlot !== null) setMaximizedSlot(null)
      else navigate("/")
      return true
    }
    const scope = document.querySelector(pickerIndex !== null ? ".mv-picker" :
      maximizedSlot !== null ? ".mv-expanded" : ".mv")
    if (!scope) return false
    const items = Array.from(scope.querySelectorAll<HTMLElement>("button,a,input")).filter(el => el.offsetWidth)
    const current = document.activeElement as HTMLElement
    if (key === "Tab" && (pickerIndex !== null || maximizedSlot !== null)) {
      items[(items.indexOf(current) + (e.shiftKey ? -1 : 1) + items.length) % items.length]?.focus()
      return true
    }
    if (key === "Enter" && !(current instanceof HTMLInputElement)) {
      if (!e.repeat && items.includes(current)) current.click()
      return true
    }
    if (!key.startsWith("Arrow") && key !== "Enter") return false
    if (!items.includes(current)) { items[0]?.focus(); return true }
    const vertical = !["ArrowLeft","ArrowRight"].includes(key)
    const sign = ["ArrowUp","ArrowLeft"].includes(key) ? -1 : 1
    const r = current.getBoundingClientRect()
    let best = Infinity
    let next: HTMLElement | undefined
    for (const item of items) {
      const t = item.getBoundingClientRect()
      const x = t.left + t.width/2 - r.left - r.width/2
      const y = t.top + t.height/2 - r.top - r.height/2
      const forward = sign * (vertical ? y : x)
      const cross = Math.abs(vertical ? x : y)
      if (forward < 3 || (!vertical && cross > 20)) continue
      const score = forward + cross * .65
      if (score < best) { best = score; next = item }
    }
    next?.focus()
    return true
  })

  const audio = channels.get(slots[audioSlot] ?? "")
  if (status !== "ready") return <div className="page"><Link to="/">Home</Link> {status === "error" ? "Channels unavailable" : "Loading…"}</div>
  return <main className="mv">
    <header>
      <Link to="/" aria-label="Home"><ArrowLeft/></Link>
      <h1>Multi View</h1>
      <div className="mv-layouts" role="group" aria-label="Grid size">
        {([2,4,9] as const).map(size => {
          const Icon = size === 2 ? Columns2 : size === 4 ? Grid2X2 : Grid3X3
          return <button key={size} aria-pressed={layout === size} onClick={() => setLayout(size)}>
            <Icon/>{size}
          </button>
        })}
      </div>
      {audio && <Link className="mv-audio" to={watchUrlForChannel(audio)} title="Open full player">
        <Volume2/><ChannelNumber channel={audio}/><bdi>{audio.name || audio.slug}</bdi>
      </Link>}
    </header>
    <div className={'mv-grid mv-' + layout}>
      {slots.slice(0,n).map((url,i) => {
        if (television && maximizedSlot !== null && maximizedSlot !== i) return null
        const ch = channels.get(url ?? "")
        const expanded = maximizedSlot === i
        const active = audioSlot === i && !!ch
        const expand = () => { setAudioSlot(i); setMaximizedSlot(expanded ? null : i) }
        return <section key={i} data-pane={i} data-audio={active} className={expanded ? "mv-expanded" : ""}>
          {!ch ? <button className="mv-add" onClick={() => setPickerIndex(i)}>
            <small>{String(i+1).padStart(2,"0")}</small><Plus/>Add channel
          </button> : <>
            <div className="mv-tools">
              <button aria-label="Play sound" aria-pressed={active} onClick={() => setAudioSlot(i)}>
                {active ? <Volume2/> : <VolumeX/>}
              </button>
              <ChannelNumber channel={ch}/>
              <bdi>{ch.name || ch.slug}</bdi>
              <button aria-label="Change channel" onClick={() => setPickerIndex(i)}><Repeat2/></button>
              <button aria-label={expanded ? "Back to grid" : "Expand"} onClick={expand}>
                {expanded ? <Minimize2/> : <Maximize2/>}
              </button>
              <button aria-label="Remove" onClick={() => assign(i,null)}><X/></button>
            </div>
            {channelSupportsMultiViewStream(ch) ?
              <div className="multiview-pane__player" onClick={expand}>
                <StreamPlayer channel={ch} className="multiview-player" muted={!active}
                  tv={television} ambilight={television ? noGlow : undefined}
                  maxVideoHeight={television ? (expanded ? Infinity : n === 2 ? 540 : 360) : undefined}/>
              </div> : <Link to={watchUrlForChannel(ch)}>Open full player</Link>}
          </>}
        </section>
      })}
    </div>
    {pickerIndex !== null && <div className="mv-shade" onClick={closePicker}>
      <div className="mv-picker" role="dialog" aria-modal="true" aria-label="Choose channel" onClick={e => e.stopPropagation()}>
        <header><h2>Screen {pickerIndex+1}</h2><button aria-label="Close" onClick={closePicker}><X/></button></header>
        <input type="search" placeholder="Search channels" aria-label="Search channels" value={filter}
          onChange={e => { setFilter(e.target.value); setLimit(16) }}/>
        <div className="mv-tabs">{["All","Favorites","Recent"].map(label =>
          <button key={label} aria-pressed={tab === label} onClick={() => {setTab(label); setLimit(16)}}>{label}</button>)}</div>
        <div className="mv-results" key={tab + filter}>
          {pickable.slice(0,limit).map(c => <button key={c.page_url} onClick={() => assign(pickerIndex,c.page_url)}>
            {c.logo && <img loading="lazy" decoding="async" src={channelLogoUrl(c.logo) ?? ""} alt=""/>}
            <ChannelNumber channel={c}/>
            <bdi>{c.name || c.slug}</bdi>
          </button>)}
          {!pickable.length && <p>No matching channels</p>}
          {pickable.length > limit && <button onClick={() => {
            setLimit(limit + 16)
            requestAnimationFrame(() => document.querySelectorAll<HTMLElement>(".mv-results button")[limit]?.focus())
          }}>More channels</button>}
        </div>
      </div>
    </div>}
  </main>
}
