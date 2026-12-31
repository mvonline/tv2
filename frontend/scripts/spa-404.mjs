/**
 * Post-build SPA static route generator.
 *
 * 1. Copies dist/index.html -> dist/404.html so unknown client-side paths
 *    still boot the SPA on static hosts (GitHub Pages, Render Static Sites).
 * 2. Emits a real static index.html for every route in sitemap.xml
 *    (/guide/, /multiview/, and /watch/<category>/<slug>/) with unique
 *    <title>, <meta name="description">, OpenGraph tags, and <link rel="canonical">.
 *    Static hosts then respond with HTTP 200 (not 404) and crawlers see
 *    distinct metadata for every channel page before JavaScript runs.
 */
import { copyFileSync, existsSync, mkdirSync, readFileSync, writeFileSync } from "fs"
import { dirname, join } from "path"
import { fileURLToPath } from "url"
import { loadSiteRoutes, resolveSiteConfig } from "./site-routes.mjs"

const __dirname = dirname(fileURLToPath(import.meta.url))
const frontend = join(__dirname, "..")
const dist = join(frontend, "dist")
const indexHtmlPath = join(dist, "index.html")
const notFoundPath = join(dist, "404.html")
const channelsJsonPath = join(dist, "data", "channels.json")

if (!existsSync(indexHtmlPath)) {
  console.error("spa-404: dist/index.html not found. Run vite build first.")
  process.exit(1)
}

function escapeHtml(value) {
  return String(value)
    .replace(/&/g, "&amp;")
    .replace(/</g, "&lt;")
    .replace(/>/g, "&gt;")
    .replace(/"/g, "&quot;")
}

function renderRouteHtml(template, { title, description, canonicalUrl }) {
  let html = template.replace(
    /<title>[\s\S]*?<\/title>/i,
    `<title>${escapeHtml(title)}</title>`,
  )
  html = html.replace(
    /<meta\s+name="description"[\s\S]*?\/>/i,
    `<meta name="description" content="${escapeHtml(description)}" />`,
  )

  const extraTags = [
    canonicalUrl ? `    <link rel="canonical" href="${escapeHtml(canonicalUrl)}" />` : null,
    canonicalUrl && canonicalUrl.includes("/vod") ? `    <meta name="referrer" content="no-referrer" />` : null,
    `    <meta property="og:type" content="website" />`,
    `    <meta property="og:title" content="${escapeHtml(title)}" />`,
    `    <meta property="og:description" content="${escapeHtml(description)}" />`,
    canonicalUrl ? `    <meta property="og:url" content="${escapeHtml(canonicalUrl)}" />` : null,
  ]
    .filter(Boolean)
    .join("\n")

  return html.replace(/<\/head>/i, `${extraTags}\n  </head>`)
}

// Keep 404.html as the clean SPA fallback shell (without a homepage canonical).
copyFileSync(indexHtmlPath, notFoundPath)

const template = readFileSync(indexHtmlPath, "utf-8")
const { root, loc } = resolveSiteConfig(frontend)

if (!existsSync(channelsJsonPath)) {
  console.log("spa-404: wrote dist/404.html (no dist/data/channels.json found, skipped route stubs)")
  process.exit(0)
}

const { routes } = loadSiteRoutes(channelsJsonPath)
let generated = 0

for (const entry of routes) {
  const canonicalUrl = root ? loc(entry.route) : ""
  const html = renderRouteHtml(template, {
    title: entry.title,
    description: entry.description,
    canonicalUrl,
  })

  if (entry.segments.length === 0) {
    writeFileSync(indexHtmlPath, html, "utf-8")
    continue
  }

  const routeDir = join(dist, ...entry.segments)
  mkdirSync(routeDir, { recursive: true })
  writeFileSync(join(routeDir, "index.html"), html, "utf-8")
  generated += 1
}

console.log(`spa-404: wrote dist/404.html and ${generated} static route index.html files`)
