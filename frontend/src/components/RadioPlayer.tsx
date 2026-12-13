import { channelLogoUrl } from "@/lib/publicUrl"
import { ChannelNumber } from "./ChannelNumber"
import { suspendPausedHls } from "@/lib/suspendPausedHls"
import Hls from "hls.js"
import { Pause, Play, Radio } from "lucide-react"
import { useCallback, useEffect, useMemo, useRef, useState } from "react"
import type { Channel } from "@/types/channel"
import {
  AudioVisualizer,
  RESUME_AUDIO_VISUALIZER_EVENT,
} from "@/components/AudioVisualizer"
import { RadioNameArt } from "@/components/RadioNameArt"
import { hlsPlaybackUrl } from "@/lib/hlsProxyUrl"
import type { AmbilightSettings } from "@/components/VideoPlayer"

type Props = {
  channel: Channel
  className?: string
  /** Multi-view: only one pane unmuted. */
  muted?: boolean
  tv?: boolean
  ambilight?: AmbilightSettings
}

const appleMobile = /iPhone|iPad|iPod/.test(navigator.userAgent) ||
  (navigator.platform === "MacIntel" && navigator.maxTouchPoints > 1)

function resetMedia(media: HTMLMediaElement) {
  media.pause()
  media.removeAttribute("src")
  media.load()
}

export function RadioPlayer({
  channel,
  className,
  muted = false,
  tv = false,
  ambilight,
}: Props) {
  const [audioEl, setAudioEl] = useState<HTMLAudioElement | null>(null)
  const playRef = useRef<(() => void) | null>(null)
  const shellRef = useRef<HTMLDivElement>(null)
  const levelsRef = useRef<Float32Array | null>(null)
  const [error, setError] = useState<string | null>(null)
  const [isPlaying, setIsPlaying] = useState(false)
  const [buffering, setBuffering] = useState(false)

  const url = channel.stream_url
  const isHls =
    channel.stream_type === "hls" ||
    (url?.toLowerCase().includes(".m3u8") ?? false)
  const isIframe = channel.stream_type === "iframe" && url

  const hlsUrl = useMemo(
    () => hlsPlaybackUrl(url, channel.requires_proxy, channel.stream_type),
    [url, channel.requires_proxy, channel.stream_type],
  )

  useEffect(() => {
    const audio = audioEl
    if (!audio || !url || isIframe) return
    const source = isHls ? (hlsUrl ?? url) : url
    const nativeHls = audio.canPlayType("application/vnd.apple.mpegurl")
    const useHlsJs = isHls && !(appleMobile && nativeHls) && Hls.isSupported()
    let hls: Hls | undefined
    let detachPause: (() => void) | undefined
    let disposed = false
    let failed = false
    let timeout = 0

    const stopWaiting = () => {
      window.clearTimeout(timeout)
      setBuffering(false)
    }
    const fail = () => {
      failed = true
      stopWaiting()
      audio.pause()
      hls?.stopLoad()
      setIsPlaying(false)
      setError("Station unavailable. Tap Retry to reconnect.")
    }
    const wait = () => {
      if (failed || disposed || audio.paused) return
      setBuffering(true)
      window.clearTimeout(timeout)
      timeout = window.setTimeout(fail, 20000)
    }
    const playing = () => {
      stopWaiting()
      setIsPlaying(true)
      setError(null)
    }
    const paused = () => {
      stopWaiting()
      setIsPlaying(false)
    }
    const play = () => {
      if (disposed) return
      setError(null)
      if (failed || audio.error || audio.ended) {
        failed = false
        if (hls) {
          hls.loadSource(source)
          hls.startLoad(-1)
        } else audio.load()
      }
      // Keep play() on the gesture call stack. Muted autoplay is useless for radio.
      const started = audio.play()
      wait()
      started?.catch((reason: DOMException) => {
        if (disposed || failed || reason.name === "AbortError") return
        if (reason.name === "NotAllowedError") paused()
        else fail()
      })
    }

    paused()
    setError(null)
    playRef.current = play
    audio.addEventListener("playing", playing)
    audio.addEventListener("waiting", wait)
    audio.addEventListener("pause", paused)
    audio.addEventListener("ended", paused)
    audio.addEventListener("error", fail)
    if (useHlsJs) {
      hls = new Hls({ enableWorker: tv && typeof Worker !== "undefined", maxBufferLength: 15, maxBufferSize: 8 * 1024 * 1024 })
      detachPause = suspendPausedHls(audio, hls)
      hls.on(Hls.Events.ERROR, (_, data) => {
        if (data.fatal) fail()
      })
      hls.loadSource(source)
      hls.attachMedia(audio)
    } else {
      audio.src = source
    }
    play()
    return () => {
      disposed = true
      window.clearTimeout(timeout)
      playRef.current = null
      audio.removeEventListener("playing", playing)
      audio.removeEventListener("waiting", wait)
      audio.removeEventListener("pause", paused)
      audio.removeEventListener("ended", paused)
      audio.removeEventListener("error", fail)
      detachPause?.()
      hls?.destroy()
      resetMedia(audio)
    }
  }, [url, hlsUrl, isHls, isIframe, audioEl, tv])

  const streamKey = `${channel.page_url}|${url ?? ""}`
  const ambilightEnabled = Boolean(ambilight?.enabled)

  const togglePlayback = useCallback(() => {
    const audio = audioEl
    if (!audio) return
    if (audio.paused || error) {
      audio.muted = muted
      window.dispatchEvent(new Event(RESUME_AUDIO_VISUALIZER_EVENT))
      playRef.current?.()
    } else {
      audio.pause()
    }
  }, [audioEl, muted, error])

  const syncAmbilightLevels = useCallback(
    (levels: ArrayLike<number>) => {
      const shell = shellRef.current
      const len = levels.length
      if (!len) return

      if (!levelsRef.current || levelsRef.current.length !== len) {
        levelsRef.current = new Float32Array(len)
      }
      for (let i = 0; i < len; i += 1) {
        levelsRef.current[i] = levels[i] ?? 0
      }

      if (!shell || !ambilight?.enabled) return

      const avgRange = (start: number, end: number) => {
        let total = 0
        let count = 0
        for (let i = start; i < end && i < len; i += 1) {
          total += levels[i] ?? 0
          count += 1
        }
        return count ? total / count : 0
      }

      const bass = avgRange(0, Math.max(1, Math.floor(len * 0.22)))
      const mid = avgRange(Math.floor(len * 0.22), Math.floor(len * 0.62))
      const high = avgRange(Math.floor(len * 0.62), len)
      const pulse = Math.min(1, Math.max(0.08, bass * 1.15 + mid * 0.35))
      const settingOpacity = Math.max(0, Math.min(2, ambilight.opacity))
      const opacity = Math.min(1, settingOpacity * (0.22 + pulse * 0.78))
      const intensity = ambilight.performanceMode
        ? Math.min(1.25, settingOpacity * (0.65 + pulse * 0.45))
        : Math.min(2, settingOpacity * (0.75 + pulse * 0.65))
      const topPulse = Math.min(1, high * 1.35 + mid * 0.28)
      const rightPulse = Math.min(1, mid * 1.15 + high * 0.35)
      const bottomPulse = Math.min(1, bass * 1.35 + mid * 0.2)
      const leftPulse = Math.min(1, bass * 0.75 + high * 0.75 + mid * 0.2)
      const sideAlpha = (side: "top" | "right" | "bottom" | "left", value: number) =>
        ambilight.sides[side] ? Math.max(0.22, value * 0.78) : 0
      const sideScale = (side: "top" | "right" | "bottom" | "left", value: number) =>
        ambilight.sides[side] ? Math.max(0.08, Math.min(1, value)) : 0

      shell.style.setProperty("--radio-ambilight-opacity", String(opacity))
      shell.style.setProperty("--radio-ambilight-intensity", String(intensity))
      shell.style.setProperty("--radio-ambilight-top", `rgba(${Math.round(120 + high * 110)}, ${Math.round(90 + mid * 120)}, 255, ${sideAlpha("top", topPulse)})`)
      shell.style.setProperty("--radio-ambilight-right", `rgba(255, ${Math.round(76 + high * 120)}, ${Math.round(120 + mid * 90)}, ${sideAlpha("right", rightPulse)})`)
      shell.style.setProperty("--radio-ambilight-bottom", `rgba(${Math.round(38 + mid * 110)}, ${Math.round(190 + bass * 55)}, ${Math.round(135 + high * 80)}, ${sideAlpha("bottom", bottomPulse)})`)
      shell.style.setProperty("--radio-ambilight-left", `rgba(${Math.round(70 + bass * 120)}, ${Math.round(120 + mid * 80)}, 255, ${sideAlpha("left", leftPulse)})`)
      shell.style.setProperty("--radio-eq-top", String(sideScale("top", topPulse)))
      shell.style.setProperty("--radio-eq-right", String(sideScale("right", rightPulse)))
      shell.style.setProperty("--radio-eq-bottom", String(sideScale("bottom", bottomPulse)))
      shell.style.setProperty("--radio-eq-left", String(sideScale("left", leftPulse)))
    },
    [ambilight],
  )

  if (isIframe && url) {
    return (
      <div className={`radio-shell radio-shell--iframe ${className ?? ""}`}>
        {!tv && <div className="radio-shell__viz">
          <AudioVisualizer
            decorative
            audio={null}
            streamKey={streamKey}
          />
        </div>}
        <div className="radio-shell__iframe-wrap">
          <iframe
            title={channel.name ?? "Radio"}
            src={url}
            className="radio-iframe"
            allow="autoplay; fullscreen; encrypted-media"
            allowFullScreen
          />
        </div>
        <p className="radio-shell__hint muted">
          <Radio size={16} strokeWidth={2} aria-hidden /> Embedded player
        </p>
      </div>
    )
  }

  return (
    <div
      ref={shellRef}
      className={`radio-shell ${
        ambilightEnabled ? "radio-shell--ambilight" : ""
      } ${
        ambilight?.performanceMode ? "radio-shell--ambilight-performance" : ""
      } ${className ?? ""}`}
    >
      {ambilightEnabled && (
        <div className="radio-eq-edges" aria-hidden>
          <span className="radio-eq-edge radio-eq-edge--top" />
          <span className="radio-eq-edge radio-eq-edge--right" />
          <span className="radio-eq-edge radio-eq-edge--bottom" />
          <span className="radio-eq-edge radio-eq-edge--left" />
        </div>
      )}
      {tv || className === "watch-player" ? <div className="station-poster">
        <div className="station-disc">
          {channel.logo ? <img src={channelLogoUrl(channel.logo) ?? ""} alt=""/> : <Radio/>}
        </div>
        <div className="station-copy">
          <div><ChannelNumber channel={channel}/> <span>RADIO</span></div>
          <strong dir="auto">{channel.name || channel.slug}</strong>
          <div className="station-wave" data-playing={isPlaying && !buffering} aria-hidden="true">
            {[3,6,9,4,7,10,6,3,7,5,8,4,2].map((level,i) =>
              <i key={i} style={{height:level*10+"%", animationDelay:-(i%5)*.16+"s"}}/>)}
          </div>
        </div>
        {ambilightEnabled && !tv && <AudioVisualizer audio={audioEl} decorative={appleMobile || !isHls}
          streamKey={streamKey} onLevels={syncAmbilightLevels}/>}
      </div> : <div className="radio-shell__viz">
        <RadioNameArt
          name={channel.name ?? channel.slug}
          levelsRef={levelsRef}
          streamKey={streamKey}
        />
        <AudioVisualizer
          audio={audioEl}
          decorative={appleMobile || !isHls}
          streamKey={streamKey}
          onLevels={syncAmbilightLevels}
        />
      </div>}
      <div className="radio-shell__controls">
        <button
          type="button"
          className="radio-play-btn"
          onClick={togglePlayback}
          aria-label={error ? "Retry radio" : isPlaying || buffering ? "Pause radio" : "Play radio"}
          title={error ? "Retry" : isPlaying || buffering ? "Pause" : "Play"}
        >
          {isPlaying || buffering ? (
            <Pause size={20} strokeWidth={2.4} aria-hidden />
          ) : (
            <Play size={20} strokeWidth={2.4} aria-hidden />
          )}
          <span>{error ? "Retry" : buffering ? "Connecting…" : isPlaying ? "Pause" : "Play"}</span>
        </button>
        <audio
          key={appleMobile ? "native" : streamKey}
          ref={setAudioEl}
          className="radio-audio-el"
          preload="none"
          muted={muted}
        />
      </div>
      {error && <p role="status" className="radio-shell__error">{error}</p>}
    </div>
  )
}
