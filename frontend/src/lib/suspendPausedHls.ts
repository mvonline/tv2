import type Hls from "hls.js"

/** Stop live playlist polling and segment downloads while paused. */
export function suspendPausedHls(media: HTMLMediaElement, hls: Hls) {
  let timer = 0
  let suspended = false
  const pause = () => {
    window.clearTimeout(timer)
    // Ignore brief pauses caused by seeking or switching audio tracks.
    timer = window.setTimeout(() => {
      if (!media.paused || media.ended) return
      suspended = true
      hls.stopLoad()
    }, 1000)
  }
  const resume = () => {
    window.clearTimeout(timer)
    if (!suspended) return
    suspended = false
    hls.startLoad(-1)
  }
  media.addEventListener("pause", pause)
  media.addEventListener("play", resume)
  return () => {
    window.clearTimeout(timer)
    media.removeEventListener("pause", pause)
    media.removeEventListener("play", resume)
  }
}
