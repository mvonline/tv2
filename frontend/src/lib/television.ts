// Some Android boxes identify as ordinary Chrome. Allow an explicit mode
// for the current browser session without guessing from desktop screen size.
function televisionMode() {
  const mode = new URLSearchParams(location.search).get("tv")
  const automatic = /smart[- ]?tv|tizen|web[o0]s|netcast|hbbtv|bravia|android[ _-]?tv|google[ _-]?tv|\baft[a-z0-9]+\b|viera|vidaa|roku|crkey|nexus player|shield android|mibox|mi box|\batv\b/i.test(navigator.userAgent)
    || window.matchMedia("tv").matches
  try {
    if (mode === "1" || mode === "0") sessionStorage.setItem("tv2-mode", mode)
    const override = sessionStorage.getItem("tv2-mode")
    if (override !== null) return override === "1"
  } catch { /* Private browsing can block storage. */ }
  return mode === "1" || (mode !== "0" && automatic)
}

export const television = televisionMode()
