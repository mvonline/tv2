import { useEffect, useLayoutEffect, useRef } from "react"

const keyCodes: Record<number, string> = {
  13: "Enter", 37: "ArrowLeft", 38: "ArrowUp", 39: "ArrowRight", 40: "ArrowDown",
  403: "ColorF0Red", 404: "ColorF1Green", 427: "ChannelUp", 428: "ChannelDown",
  461: "Escape", 10009: "Escape", 415: "MediaPlay", 19: "MediaPause", 10252: "MediaPlayPause",
}

export function useRemote(enabled: boolean, handle: (key: string, event: KeyboardEvent) => boolean) {
  const latest = useRef(handle)
  useLayoutEffect(() => { latest.current = handle })
  useEffect(() => {
    if (!enabled) return
    const onKey = (event: KeyboardEvent) => {
      if (event.altKey || event.metaKey || event.ctrlKey) return
      // Leave text editing (including Backspace and IME composition) to the keyboard.
      if (event.isComposing || (event.target instanceof HTMLInputElement && event.key === "Backspace")) return
      let key = keyCodes[event.keyCode] ?? event.key
      if (event.keyCode >= 96 && event.keyCode <= 105) key = String(event.keyCode - 96)
      if (event.keyCode >= 48 && event.keyCode <= 57) key = String(event.keyCode - 48)
      if (["GoBack", "BrowserBack", "Backspace", "Back"].includes(key)) key = "Escape"
      if (key === "Select" || key === "OK") key = "Enter"
      if (event.target instanceof HTMLInputElement && !["ArrowDown", "Enter", "Escape"].includes(key)) return
      if (latest.current(key, event)) {
        event.preventDefault()
        event.stopPropagation()
      }
    }
    window.addEventListener("keydown", onKey, true)
    return () => window.removeEventListener("keydown", onKey, true)
  }, [enabled])
}
