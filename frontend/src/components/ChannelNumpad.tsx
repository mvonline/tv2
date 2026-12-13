import "./ChannelNumpad.css"
import { useEffect, useRef, useState } from "react"
import { useChannels } from "@/context/ChannelsContext"
import type { Channel } from "@/types/channel"

const keys = ["1", "2", "3", "4", "5", "6", "7", "8", "9", "⌫", "0", "OK"]

export function ChannelNumpad({ onClose, select }: { onClose: () => void; select: (c: Channel) => void }) {
  const { ordered } = useChannels()
  const [digits, setDigits] = useState("")
  const panel = useRef<HTMLDivElement>(null)
  const selected = ordered[Number(digits) - 1]

  function press(key: string) {
    if (key === "OK") {
      if (!selected) return
      select(selected)
    } else if (key === "⌫") {
      setDigits(value => value.slice(0, -1))
    } else {
      setDigits(value => value.length >= 4 ? key : value + key)
    }
  }

  useEffect(() => {
    panel.current?.querySelector("button")?.focus()
  }, [])

  useEffect(() => {
    function remote(e: KeyboardEvent) {
      const target = e.target as HTMLElement
      if (e.altKey || e.ctrlKey || e.metaKey || target.closest("input,textarea,[contenteditable=true]")) return
      const buttons = Array.from(panel.current?.querySelectorAll<HTMLButtonElement>("button:not(.pad-close)") ?? [])
      const i = Math.max(0, buttons.indexOf(target as HTMLButtonElement))
      if (["Escape", "GoBack", "BrowserBack"].includes(e.key) || [10009, 461].includes(e.keyCode)) onClose()
      else if (e.key === "Backspace" && digits) press("⌫")
      else if (e.key === "Backspace") onClose()
      else if (/^[0-9]$/.test(e.key)) press(e.key)
      else if (e.key === "Enter" || e.key === "Select" || e.keyCode === 13) press(keys[i])
      else if (e.key === "ArrowRight" || e.key === "ArrowLeft") {
        buttons[i - i % 3 + (i % 3 + (e.key === "ArrowRight" ? 1 : 2)) % 3]?.focus()
      } else if (e.key === "ArrowUp" || e.key === "ArrowDown") {
        buttons[(i + (e.key === "ArrowUp" ? 9 : 3)) % 12]?.focus()
      } else if (e.key === "Tab") buttons[(i + (e.shiftKey ? 11 : 1)) % 12]?.focus()
      else return
      e.preventDefault()
      e.stopPropagation()
    }
    window.addEventListener("keydown", remote, true)
    return () => window.removeEventListener("keydown", remote, true)
  })

  return (
    <div ref={panel} aria-modal="true" role="dialog" aria-label="Channel number" className="channel-numpad">
      <output aria-live="polite">
        {digits ? digits + " · " + (selected?.name ?? selected?.slug ?? "Invalid channel") : "Channel 1–" + ordered.length}
      </output>
      {keys.map(key => (
        <button type="button" key={key} onClick={() => press(key)}
          aria-label={key === "⌫" ? "Backspace" : key === "OK" ? "Go to channel" : "Digit " + key}>
          {key}
        </button>
      ))}
      <button className="pad-close" onClick={onClose}>Back</button>
    </div>
  )
}
