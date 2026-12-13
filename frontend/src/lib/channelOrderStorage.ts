import type { Channel } from "@/types/channel"

// Constructing a collator per comparison is expensive on embedded browsers.
const nameOrder = new Intl.Collator(undefined, { sensitivity: "base" })

export function compareChannels(a: Channel, b: Channel) {
  return nameOrder.compare(a.name ?? "", b.name ?? "")
}

export const CHANNEL_ORDER_STORAGE_KEY = "tv2-channel-order-v1"

export function loadChannelOrder(): string[] | null {
  try {
    const raw = localStorage.getItem(CHANNEL_ORDER_STORAGE_KEY)
    if (raw === null) return null
    const arr = JSON.parse(raw) as unknown
    if (!Array.isArray(arr)) return null
    const urls = arr.filter((x): x is string => typeof x === "string")
    return urls.length > 0 ? urls : null
  } catch {
    return null
  }
}

export function saveChannelOrder(pageUrls: string[]) {
  try {
    localStorage.setItem(CHANNEL_ORDER_STORAGE_KEY, JSON.stringify(pageUrls))
  } catch {
    /* quota */
  }
}

export function clearChannelOrder() {
  try {
    localStorage.removeItem(CHANNEL_ORDER_STORAGE_KEY)
  } catch {
    /* ignore */
  }
}

/** Merge JSON channels with a saved `page_url` sequence; unknown channels append sorted by name. */
export function applyChannelOrder(
  channels: Channel[],
  savedOrder: string[] | null,
): Channel[] {
  if (!savedOrder?.length) {
    // Append supplemental streams so the established remote numbers stay stable.
    const extra = (c: Channel) => c.page_url.startsWith("https://iptv-org.github.io/iptv/")
    return [...channels.filter(c => !extra(c)).sort(compareChannels), ...channels.filter(extra)]
  }
  const byUrl = new Map(channels.map((c) => [c.page_url, c]))
  const seen = new Set<string>()
  const result: Channel[] = []
  for (const url of savedOrder) {
    const ch = byUrl.get(url)
    if (ch) {
      result.push(ch)
      seen.add(url)
    }
  }
  const rest = channels.filter((c) => !seen.has(c.page_url))
  rest.sort(compareChannels)
  result.push(...rest)
  return result
}
