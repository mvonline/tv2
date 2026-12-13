import { useLayoutEffect } from "react"
import type { Channel } from "@/types/channel"
import { RadioPlayer } from "@/components/RadioPlayer"
import { VideoPlayer, type AmbilightSettings } from "@/components/VideoPlayer"

type Props = {
  channel: Channel
  className?: string
  onVideoRef?: (el: HTMLVideoElement | null) => void
  muted?: boolean
  tv?: boolean
  maxVideoHeight?: number
  ambilight?: AmbilightSettings
}

export function isRadioChannel(channel: Channel): boolean {
  if (channel.media_type === "radio") return true
  if (channel.stream_type && ["aac", "audio", "mp3"].includes(channel.stream_type.toLowerCase())) {
    return true
  }
  return false
}

/** Native video PiP is only for direct / HLS video, not iframe embeds or radio. */
export function channelSupportsPictureInPicture(channel: Channel): boolean {
  if (isRadioChannel(channel)) return false
  if (channel.stream_type === "iframe") return false
  return Boolean(channel.stream_url)
}

/** Multi-view: iframe embeds cannot isolate audio — exclude from picker. */
export function channelSupportsMultiViewStream(channel: Channel): boolean {
  if (!channel.stream_url && !channel.raw_iframe_src) return false
  if (channel.stream_type === "iframe") return false
  return true
}

export function StreamPlayer({
  channel,
  className,
  onVideoRef,
  muted,
  tv,
  maxVideoHeight,
  ambilight,
}: Props) {
  useLayoutEffect(() => {
    if (isRadioChannel(channel)) {
      onVideoRef?.(null)
    }
  }, [channel, onVideoRef])

  if (isRadioChannel(channel)) {
    return (
      <RadioPlayer
        tv={tv}
        channel={channel}
        className={className}
        muted={muted}
        ambilight={ambilight}
      />
    )
  }
  return (
    <VideoPlayer
      tv={tv}
      maxVideoHeight={maxVideoHeight}
      channel={channel}
      className={className}
      onVideoRef={onVideoRef}
      muted={muted}
      ambilight={ambilight}
    />
  )
}
