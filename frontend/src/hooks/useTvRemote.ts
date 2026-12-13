import { useCallback, useEffect, useRef, useState } from "react"

/** After this many ms without a new digit, buffer is submitted like pressing Enter. */
export const DIGIT_AUTO_SUBMIT_AFTER_MS = 2000

export type TvRemoteHandlers = {
  onDigitBuffer?: (buffer: string) => void
  onGoToChannelNumber?: (indexOneBased: number) => void
  onChannelUp?: () => void
  onChannelDown?: () => void
  digitsDisabled?: boolean
}

/** TV browsers sometimes omit `key` for digits and only set legacy key codes. */
function digitFromKeyboardEvent(e: KeyboardEvent): string | null {
  if (e.key >= "0" && e.key <= "9") return e.key
  const c = e.keyCode ?? (e as KeyboardEvent & { which?: number }).which
  if (typeof c === "number") {
    if (c >= 48 && c <= 57) return String(c - 48)
    if (c >= 96 && c <= 105) return String(c - 96)
  }
  return null
}

function isChannelUpKey(e: KeyboardEvent): boolean {
  return (
    e.key === "ArrowUp" ||
    e.key === "PageUp" ||
    e.key === "ChannelUp" ||
    e.code === "ChannelUp"
  )
}

function isChannelDownKey(e: KeyboardEvent): boolean {
  return (
    e.key === "ArrowDown" ||
    e.key === "PageDown" ||
    e.key === "ChannelDown" ||
    e.code === "ChannelDown"
  )
}

export function useTvRemote(handlers: TvRemoteHandlers) {
  const digitsDisabled = handlers.digitsDisabled ?? false
  const [digitBuffer, setDigitBuffer] = useState("")
  const bufferRef = useRef("")
  const timerRef = useRef<ReturnType<typeof setTimeout> | null>(null)
  const handlersRef = useRef(handlers)
  handlersRef.current = handlers

  const clearTimer = useCallback(() => {
    if (timerRef.current) {
      clearTimeout(timerRef.current)
      timerRef.current = null
    }
  }, [])

  const flushDigitsAsChannel = useCallback(() => {
    if (handlersRef.current.digitsDisabled) return
    if (bufferRef.current.length === 0) return
    const n = parseInt(bufferRef.current, 10)
    bufferRef.current = ""
    setDigitBuffer("")
    handlersRef.current.onDigitBuffer?.("")
    if (!Number.isNaN(n) && n >= 1) {
      handlersRef.current.onGoToChannelNumber?.(n)
    }
  }, [])

  const clearBuffer = useCallback(() => {
    clearTimer()
    bufferRef.current = ""
    setDigitBuffer("")
    handlersRef.current.onDigitBuffer?.("")
  }, [clearTimer])

  const scheduleAutoSubmit = useCallback(() => {
    clearTimer()
    timerRef.current = setTimeout(() => {
      timerRef.current = null
      flushDigitsAsChannel()
    }, DIGIT_AUTO_SUBMIT_AFTER_MS)
  }, [clearTimer, flushDigitsAsChannel])

  useEffect(() => {
    if (digitsDisabled) clearTimer()
  }, [digitsDisabled, clearTimer])

  const appendDigit = useCallback(
    (d: string) => {
      if (handlersRef.current.digitsDisabled) return
      if (d.length !== 1 || d < "0" || d > "9") return
      const next =
        bufferRef.current.length >= 4 ? d : bufferRef.current + d
      bufferRef.current = next
      setDigitBuffer(next)
      handlersRef.current.onDigitBuffer?.(next)
      scheduleAutoSubmit()
    },
    [scheduleAutoSubmit],
  )

  const submitDigits = useCallback(() => {
    clearTimer()
    flushDigitsAsChannel()
  }, [clearTimer, flushDigitsAsChannel])

  const backspaceDigit = useCallback(() => {
    if (handlersRef.current.digitsDisabled) return
    if (bufferRef.current.length === 0) return
    const next = bufferRef.current.slice(0, -1)
    bufferRef.current = next
    setDigitBuffer(next)
    handlersRef.current.onDigitBuffer?.(next)
    if (next.length === 0) clearTimer()
    else scheduleAutoSubmit()
  }, [scheduleAutoSubmit, clearTimer])

  useEffect(() => {
    const onKey = (e: KeyboardEvent) => {
      const t = e.target as HTMLElement | null
      if (t?.matches("input[type=search]") && e.key === "ArrowDown") {
        const scope = t.closest(".watch-sidebar") ?? document.querySelector(".home-main")
        if (scope && moveChannelFocus(scope, t, e.key)) e.preventDefault()
        return
      }
      if (
        t &&
        (t.tagName === "INPUT" || t.tagName === "TEXTAREA" || t.isContentEditable)
      ) {
        return
      }

      const h = handlersRef.current
      if (e.defaultPrevented || e.altKey || e.ctrlKey || e.metaKey) return
      if (e.key.startsWith("Arrow") && !e.shiftKey) {
        const scope = t?.closest(".home-main, .watch-sidebar") ??
          (t === document.body ? document.querySelector(".home-main") : null)
        if (scope && moveChannelFocus(scope, t, e.key)) {
          e.preventDefault()
          return
        }
      }
      if (e.key === "Enter" && !bufferRef.current && t === document.body) {
        const first = document.querySelector<HTMLAnchorElement>(".home-main a[href*='/watch/']")
        if (first) {
          e.preventDefault()
          first.click()
          return
        }
      }

      if (h.onChannelUp && isChannelUpKey(e)) {
        e.preventDefault()
        h.onChannelUp?.()
        clearBuffer()
        return
      }
      if (h.onChannelDown && isChannelDownKey(e)) {
        e.preventDefault()
        h.onChannelDown?.()
        clearBuffer()
        return
      }

      if (h.digitsDisabled) return

      const digit = digitFromKeyboardEvent(e)
      if (digit) {
        e.preventDefault()
        const next =
          bufferRef.current.length >= 4 ? digit : bufferRef.current + digit
        bufferRef.current = next
        setDigitBuffer(next)
        h.onDigitBuffer?.(next)
        scheduleAutoSubmit()
        return
      }

      if (e.key === "Enter" && bufferRef.current.length > 0) {
        e.preventDefault()
        clearTimer()
        flushDigitsAsChannel()
        return
      }

      if (e.key === "Backspace" && bufferRef.current.length > 0) {
        e.preventDefault()
        const next = bufferRef.current.slice(0, -1)
        bufferRef.current = next
        setDigitBuffer(next)
        h.onDigitBuffer?.(next)
        if (next.length === 0) clearTimer()
        else scheduleAutoSubmit()
      }
    }

    window.addEventListener("keydown", onKey)
    return () => window.removeEventListener("keydown", onKey)
  }, [
    clearBuffer,
    scheduleAutoSubmit,
    clearTimer,
    flushDigitsAsChannel,
  ])

  return {
    digitBuffer,
    resetBuffer: clearBuffer,
    appendDigit,
    submitDigits,
    backspaceDigit,
  }
}

// Use the rendered card positions so the same D-pad works across grid widths,
// list layouts, and partially filled rows at category boundaries.
function moveChannelFocus(scope: Element, current: HTMLElement | null, key: string) {
  const links = Array.from(scope.querySelectorAll<HTMLAnchorElement>("a[href*='/watch/']"))
  if (!links.length) return false
  let next = links[0]
  if (current && links.includes(current as HTMLAnchorElement)) {
    const rect = current.getBoundingClientRect()
    const vertical = key === "ArrowDown" || key === "ArrowUp"
    const sign = key === "ArrowDown" || key === "ArrowRight" ? 1 : -1
    let best = Infinity
    next = current as HTMLAnchorElement
    for (const link of links) {
      const r = link.getBoundingClientRect()
      const dx = r.left - rect.left
      const dy = r.top - rect.top
      const forward = sign * (vertical ? dy : dx)
      if (forward < 2 || (!vertical && Math.abs(dy) > rect.height / 2)) continue
      const score = forward + Math.abs(vertical ? dx : dy)
      if (score < best) {
        best = score
        next = link
      }
    }
    if (next === current && key === "ArrowUp") {
      const search = scope.closest(".home-guide, .watch-sidebar")?.querySelector<HTMLInputElement>("input[type=search]")
      if (search) { search.focus(); return true }
    }
  }
  next.focus({ preventScroll: true })
  next.scrollIntoView({ block: "nearest", inline: "nearest" })
  return true
}
