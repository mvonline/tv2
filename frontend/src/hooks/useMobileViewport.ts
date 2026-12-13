import { useEffect, useState } from "react"
import { MOBILE_BREAKPOINT } from "@/lib/mobileLayout"

/** Tracks viewport ≤768px; updates on resize/orientation. */
export function useMobileViewport(query = MOBILE_BREAKPOINT): boolean {
  const [mobile, setMobile] = useState(() =>
    typeof window !== "undefined"
      ? window.matchMedia(query).matches
      : false,
  )

  useEffect(() => {
    const mq = window.matchMedia(query)
    const sync = () => setMobile(mq.matches)
    sync()
    if (!mq.addEventListener) {
      mq.addListener(sync)
      return () => mq.removeListener(sync)
    }
    mq.addEventListener("change", sync)
    return () => mq.removeEventListener("change", sync)
  }, [query])

  return mobile
}
