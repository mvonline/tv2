/** Direct streams stay on their CDN. Vite and Docker forward /proxy to FastAPI.
 * Static deployments can specify a separate gateway with VITE_HLS_PROXY_BASE.
 */
export function hlsPlaybackUrl(
  streamUrl: string | null,
  requiresProxy: boolean,
  streamType: string | null,
): string | null {
  if (!streamUrl) return null
  const lower = streamUrl.toLowerCase()
  const isHls =
    streamType === "hls" ||
    lower.includes(".m3u8") ||
    lower.includes("playlist.m3u")
  if (!requiresProxy || !isHls) return streamUrl

  const external = import.meta.env.VITE_HLS_PROXY_BASE?.trim()
  if (external) {
    const sep = external.includes("?") ? "&" : "?"
    return `${external}${sep}url=${encodeURIComponent(streamUrl)}`
  }

  if (typeof window === "undefined") return streamUrl
  const base = import.meta.env.BASE_URL || "/"
  const prefix = base === "/" ? "" : base.replace(/\/$/, "")
  const path = `${prefix}/proxy/hls`.replace(/\/+/g, "/")
  return `${window.location.origin}${path}?url=${encodeURIComponent(streamUrl)}`
}
