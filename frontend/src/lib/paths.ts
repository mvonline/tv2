import type { Channel } from "@/types/channel"

export function channelPathFromPageUrl(pageUrl: string): string {
  try {
    const u = new URL(pageUrl)
    return u.pathname.replace(/\/$/, "") || "/"
  } catch {
    return "/"
  }
}

export function watchUrlForChannel(c: Channel): string {
  const segments = channelPathFromPageUrl(c.page_url)
    .replace(/^\//, "")
    .split("/")
    .filter(Boolean)
    .map((s) => encodeURIComponent(s))
  return `/watch/${segments.join("/")}/`
}

export function channelFromRouteKey(
  channels: Channel[],
  key: string | undefined,
): Channel | undefined {
  if (!key) return undefined
  let path: string
  try {
    path = decodeURIComponent(key)
  } catch {
    path = key
  }
  const normalized = path.replace(/^\/+|\/+$/g, "")
  if (!normalized) return undefined
  const full = `/${normalized}`
  return channels.find((c) => channelPathFromPageUrl(c.page_url) === full)
}
