import { useChannels } from "@/context/ChannelsContext"
import type { Channel } from "@/types/channel"

export function ChannelNumber({ channel }: { channel: Channel }) {
  const { numbers } = useChannels()
  const number = numbers.get(channel.page_url)
  return number ? <span className="station-number">CH {number}</span> : null
}
