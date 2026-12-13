import rules from "../../../backend/topic_rules.json"
import { compareChannels } from "./channelOrderStorage"
import type { ChannelConfig } from "@/context/CategoriesContext"
import type { CategoryConfig } from "@/types/categoryConfig"
import type { Channel } from "@/types/channel"

/** Section order on the homepage (aligned with backend `ai_taxonomy`). */
export const AI_CATEGORY_SECTION_ORDER: readonly string[] = [
  "sport",
  "movie",
  "news",
  "music",
  "kids",
  "documentary",
  "religious",
  "entertainment",
  "education",
  "series",
  "lifestyle",
  "international",
  "radio",
  "national",
  "regional",
  "other",
]

const AI_CATEGORY_LABELS: Record<string, string> = {
  sport: "Sport",
  movie: "Movies",
  news: "News",
  music: "Music",
  kids: "Kids",
  documentary: "Documentary",
  religious: "Religious",
  entertainment: "Entertainment",
  education: "Education",
  series: "Series & drama",
  lifestyle: "Lifestyle",
  international: "International",
  radio: "Radio",
  other: "Other",
}

function mergeInactiveIntoOther(
  map: Map<string, Channel[]>,
  dbCategories: CategoryConfig[] | null,
): void {
  if (!dbCategories?.length) return
  const inactive = new Set(
    dbCategories.filter((c) => !c.active).map((c) => c.slug.trim().toLowerCase()),
  )
  if (inactive.size === 0) return
  const acc: Channel[] = []
  for (const slug of [...map.keys()]) {
    if (!inactive.has(slug) || slug === "other") continue
    const list = map.get(slug)
    if (list) {
      acc.push(...list)
      map.delete(slug)
    }
  }
  if (acc.length === 0) return
  const other = [...(map.get("other") ?? []), ...acc]
  other.sort(compareChannels)
  map.set("other", other)
}

// Also repair older catalogs and unlabeled Docker volumes before applying admin overrides.
const stations: Record<string,string> = rules.stations
const topics: Record<string,string> = rules.topics
function sourceCategory(channel: Channel): string {
  const path = (channel.category_path ?? "").toLowerCase().replace(/^\/|\/$/g, "")
  const slug = channel.slug.toLowerCase()
  if (channel.media_type === "radio" || path.includes("radio") ||
      ["audio","aac","mp3"].includes(channel.stream_type ?? "")) return "radio"
  if (Object.prototype.hasOwnProperty.call(stations, slug)) return stations[slug]
  if (path === "irib-ostani-live-tv") return "regional"
  if (path === "irib-live-tv") return slug.startsWith("ifilm") ? "movie" : "national"
  if (slug.includes("radio")) return "radio"
  const label = channel.ai_category?.trim().toLowerCase()
  if (label && label !== "other") return label
  if (/sport|varzesh|varzish|football/.test(slug)) return "sport"
  if (/documentary|national-geographic|gem-nature/.test(slug)) return "documentary"
  if (/movie|cinema|ifilm/.test(slug)) return "movie"
  for (const token of path.split("-")) {
    if (Object.prototype.hasOwnProperty.call(topics, token)) return topics[token]
  }
  return "other"
}

/**
 * Group by `ai_category` (with optional overrides from channel-config).
 * If `dbCategories` is set (from API), section order and inactive handling follow the DB;
 * otherwise use built-in `AI_CATEGORY_SECTION_ORDER`.
 */
export function groupChannelsByAiCategory(
  channels: Channel[],
  dbCategories: CategoryConfig[] | null,
  channelConfig?: ChannelConfig | null,
): Map<string, Channel[]> {
  const overrides = channelConfig?.category_overrides ?? {}
  const channelOrder = channelConfig?.channel_order ?? {}

  const map = new Map<string, Channel[]>()
  const sportEnabled = !dbCategories?.some(cat => cat.slug.toLowerCase() === "sport" && !cat.active)
  for (const c of channels) {
    const base = sourceCategory(c)
    const key = (overrides[c.slug] ?? base).toLowerCase()
    const list = map.get(key) ?? []
    list.push(c)
    map.set(key, list)
    // IRIB 3 also broadcasts live sport. Reuse its global channel number.
    if (c.slug === "irib3-live" && key === "national" && sportEnabled) {
      const sports = map.get("sport") ?? []
      sports.push(c)
      map.set("sport", sports)
    }
  }

  // Sort channels within each category: respect custom order first, then alphabetical
  for (const [cat, list] of map.entries()) {
    const order = channelOrder[cat]
    if (order && order.length > 0) {
      const idx = Object.fromEntries(order.map((s, i) => [s, i]))
      list.sort((a, b) => {
        const ia = idx[a.slug] ?? order.length
        const ib = idx[b.slug] ?? order.length
        if (ia !== ib) return ia - ib
        return compareChannels(a, b)
      })
    } else {
      list.sort(compareChannels)
    }
  }

  mergeInactiveIntoOther(map, dbCategories)

  const keys = [...map.keys()].filter((k) => (map.get(k)?.length ?? 0) > 0)
  let orderedKeys: string[]

  if (dbCategories && dbCategories.length > 0) {
    const activeSlugs = [...dbCategories]
      .filter((c) => c.active)
      .sort((a, b) => a.sort_order - b.sort_order || a.slug.localeCompare(b.slug))
      .map((c) => c.slug.trim().toLowerCase())
    const seen = new Set<string>()
    orderedKeys = []
    for (const s of activeSlugs) {
      if (map.has(s) && (map.get(s)?.length ?? 0) > 0) {
        orderedKeys.push(s)
        seen.add(s)
      }
    }
    const rest = keys.filter((k) => !seen.has(k)).sort((a, b) => a.localeCompare(b))
    orderedKeys.push(...rest)
  } else {
    orderedKeys = keys.sort((a, b) => {
      const ia = AI_CATEGORY_SECTION_ORDER.indexOf(a)
      const ib = AI_CATEGORY_SECTION_ORDER.indexOf(b)
      const aUn = ia === -1
      const bUn = ib === -1
      if (aUn && bUn) return a.localeCompare(b)
      if (aUn) return 1
      if (bUn) return -1
      return ia - ib
    })
  }

  const out = new Map<string, Channel[]>()
  for (const k of orderedKeys) {
    const list = map.get(k)
    if (list?.length) out.set(k, list)
  }
  return out
}

export function formatAiCategoryTitle(
  aiCategoryKey: string,
  dbCategories: CategoryConfig[] | null,
): string {
  const k = aiCategoryKey.trim().toLowerCase()
  if (dbCategories?.length) {
    const row = dbCategories.find((c) => c.slug.trim().toLowerCase() === k)
    if (row) return row.label
  }
  if (AI_CATEGORY_LABELS[k]) return AI_CATEGORY_LABELS[k]
  return k.replace(/-/g, " ").replace(/\b\w/g, (ch) => ch.toUpperCase())
}

export function groupChannelsByCategory(channels: Channel[]): Map<string, Channel[]> {
  const map = new Map<string, Channel[]>()
  for (const c of channels) {
    const key = c.category_path || "/uncategorized"
    const list = map.get(key) ?? []
    list.push(c)
    map.set(key, list)
  }
  for (const list of map.values()) {
    list.sort(compareChannels)
  }
  return new Map([...map.entries()].sort((a, b) => a[0].localeCompare(b[0])))
}

export function formatCategoryTitle(categoryPath: string): string {
  const raw = categoryPath.replace(/^\//, "").replace(/-live-tv$/i, "").replace(/-/g, " ")
  if (categoryPath.includes("iranian-live-radio")) return "Radio"
  return raw.replace(/\b\w/g, (ch) => ch.toUpperCase())
}
