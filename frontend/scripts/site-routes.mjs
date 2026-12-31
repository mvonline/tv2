/**
 * Shared site URL resolution and route list for sitemap.mjs and spa-404.mjs
 * so the sitemap and pre-generated static HTML files never drift.
 */
import { readFileSync, existsSync } from "fs"
import { join } from "path"

export function resolveSiteConfig(frontendDir) {
  const [ghOwner = "", ghRepo = ""] = (process.env.GITHUB_REPOSITORY || "").split("/")
  const isUserSite = ghRepo.toLowerCase().endsWith(".github.io")

  const cnamePath = join(frontendDir, "public", "CNAME")
  const customDomain = existsSync(cnamePath)
    ? readFileSync(cnamePath, "utf-8").trim()
    : ""

  function resolveBase() {
    const explicit = (process.env.VITE_BASE || "").trim()
    if (explicit) return explicit.endsWith("/") ? explicit : `${explicit}/`
    if (customDomain) return "/"
    if (ghRepo && !isUserSite) return `/${ghRepo}/`
    return "/"
  }

  const basePath = resolveBase()

  function withBase(raw) {
    const withScheme = /^https?:\/\//i.test(raw) ? raw : `https://${raw}`
    const u = new URL(withScheme)
    const path = u.pathname.endsWith("/") ? u.pathname : `${u.pathname}/`
    const merged = path === "/" ? basePath : path
    return `${u.origin}${merged}`
  }

  function resolveSite() {
    const explicit = (process.env.SITE_URL || "").trim()
    if (explicit) return withBase(explicit)
    if (customDomain) return withBase(customDomain)
    if (ghOwner && ghRepo) {
      const host = isUserSite ? ghRepo.toLowerCase() : `${ghOwner.toLowerCase()}.github.io`
      return withBase(`https://${host}`)
    }
    return ""
  }

  const root = resolveSite()

  function loc(route) {
    const clean = route.replace(/^\//, "")
    return root ? `${root}${clean}` : `${basePath}${clean}`
  }

  return { basePath, root, loc }
}

export function channelSegmentsFromPageUrl(pageUrl) {
  try {
    return new URL(pageUrl)
      .pathname
      .replace(/^\/+|\/+$/g, "")
      .split("/")
      .filter((s) => s && s !== "." && s !== "..")
  } catch {
    return []
  }
}

/** Must match watchUrlForChannel in src/lib/paths.ts. */
export function watchRoute(channel) {
  const segments = channelSegmentsFromPageUrl(channel.page_url).map((s) =>
    encodeURIComponent(s),
  )
  return segments.length > 0 ? `watch/${segments.join("/")}/` : null
}

function isRadioChannel(channel) {
  return (
    channel.media_type === "radio" ||
    ["audio", "mp3", "aac"].includes(channel.stream_type ?? "")
  )
}

export function loadSiteRoutes(channelsJsonPath) {
  const parsed = JSON.parse(readFileSync(channelsJsonPath, "utf-8"))
  const channels = Array.isArray(parsed) ? parsed : (parsed.channels ?? [])

  // Channels without a stream are dead ends for a visitor arriving from search.
  const playable = channels.filter(
    (c) => c && c.page_url && (c.stream_url || c.raw_iframe_src),
  )

  const entries = [
    {
      route: "",
      segments: [],
      title: "Live TV",
      description: "Watch live TV and radio channels online.",
      changefreq: "daily",
      priority: "1.0",
    },
    {
      route: "guide/",
      segments: ["guide"],
      title: "Channel Guide — Live TV",
      description: "Browse all live TV and radio channels by category.",
      changefreq: "daily",
      priority: "0.8",
    },
    {
      route: "vod/",
      segments: ["vod"],
      title: "Movies & Series — TV2",
      description: "Watch Iranian movies and TV series online.",
      changefreq: "daily",
      priority: "0.9",
    },
    {
      route: "multiview/",
      segments: ["multiview"],
      title: "Multi-View — Live TV",
      description: "Watch multiple live TV channels side by side.",
      changefreq: "weekly",
      priority: "0.5",
    },
  ]

  for (const c of playable) {
    const route = watchRoute(c)
    if (!route) continue
    const rawSegments = channelSegmentsFromPageUrl(c.page_url)
    const name = c.name || c.slug || rawSegments[rawSegments.length - 1] || "Channel"
    entries.push({
      route,
      segments: ["watch", ...rawSegments],
      title: `${name} — Live TV`,
      description: isRadioChannel(c)
        ? `Listen to ${name} live online.`
        : `Watch ${name} live online.`,
      changefreq: "daily",
      priority: "0.7",
    })
  }

  // De-duplicate: several channels can share a slug path after normalisation.
  const seen = new Set()
  const unique = entries.filter((e) => {
    if (seen.has(e.route)) return false
    seen.add(e.route)
    return true
  })

  return {
    routes: unique,
    totalChannels: channels.length,
    skippedChannels: channels.length - playable.length,
  }
}
