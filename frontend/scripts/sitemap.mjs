/**
 * Generate the sitemap, crawler rules and LLM guides from the channel list.
 *
 * Two callers, one generator:
 *   - the scrape workflow, right after channels.json changes, writing into
 *     frontend/public/ so the sitemap is committed in the same commit as the
 *     channels it describes (`--channels ../backend/data/channels.json
 *     --out public`);
 *   - `npm run build`, from the channels.json already copied into dist/, so the
 *     deployed sitemap always matches the deployed channel list. Vite copies
 *     public/ into dist/ first and this overwrites it, so the build output is
 *     authoritative and the committed copy is the reviewable record.
 *
 * Usage:
 *   node scripts/sitemap.mjs [--channels <path>] [--out <dir>]
 *
 * Env:
 *   SITE_URL   Absolute origin (+ optional sub-path) the site is served from,
 *              e.g. https://user.github.io/tv2/. Optional; see site-routes.mjs.
 *   VITE_BASE  Base path the app is served under. Optional; derived from the
 *              repository name on GitHub Actions.
 */
import { readFileSync, writeFileSync, existsSync, mkdirSync } from "fs"
import { dirname, join, resolve } from "path"
import { fileURLToPath } from "url"
import { loadSiteRoutes, resolveSiteConfig } from "./site-routes.mjs"

const __dirname = dirname(fileURLToPath(import.meta.url))
const frontend = join(__dirname, "..")

function flag(name, fallback) {
  const i = process.argv.indexOf(`--${name}`)
  return i !== -1 && process.argv[i + 1] ? process.argv[i + 1] : fallback
}

const channelsJson = resolve(frontend, flag("channels", join("dist", "data", "channels.json")))
const outDir = resolve(frontend, flag("out", "dist"))

if (!existsSync(channelsJson)) {
  console.error(`sitemap: ${channelsJson} not found.`)
  process.exit(1)
}
mkdirSync(outDir, { recursive: true })

const { basePath, root, loc } = resolveSiteConfig(frontend)
if (!root) {
  // Search Console rejects every entry of a relative sitemap ("Invalid URL"), and
  // a warning here already shipped one. In CI that is a build failure; locally it
  // stays a warning so `npm run build` works without configuration.
  const message =
    "sitemap: cannot resolve the site URL. Set SITE_URL, add frontend/public/CNAME, " +
    "or run inside GitHub Actions. Sitemaps require absolute URLs."
  if (process.env.CI || process.env.GITHUB_ACTIONS) {
    console.error(message)
    process.exit(1)
  }
  console.warn(`${message} Emitting root-relative URLs for local inspection only.`)
}

function xmlEscape(s) {
  return s
    .replace(/&/g, "&amp;")
    .replace(/</g, "&lt;")
    .replace(/>/g, "&gt;")
    .replace(/"/g, "&quot;")
    .replace(/'/g, "&apos;")
}

const { routes, skippedChannels } = loadSiteRoutes(channelsJson)

// Date only: a full timestamp would rewrite every <lastmod> on each scrape and
// make the committed sitemap churn even when no channel changed.
const lastmod = new Date().toISOString().slice(0, 10)

const body = routes
  .map(
    (e) =>
      `  <url>\n` +
      `    <loc>${xmlEscape(loc(e.route))}</loc>\n` +
      `    <lastmod>${lastmod}</lastmod>\n` +
      `    <changefreq>${e.changefreq}</changefreq>\n` +
      `    <priority>${e.priority}</priority>\n` +
      `  </url>`,
  )
  .join("\n")

const xml =
  `<?xml version="1.0" encoding="UTF-8"?>\n` +
  `<urlset xmlns="http://www.sitemaps.org/schemas/sitemap/0.9">\n` +
  `${body}\n` +
  `</urlset>\n`

const sitemapPath = join(outDir, "sitemap.xml")

/**
 * Keep the existing file when only <lastmod> would change. The scrape workflow
 * commits this file, and a date-only rewrite would otherwise produce a commit —
 * and a deploy — every day even when no channel changed.
 */
function unchangedApartFromLastmod(next, path) {
  if (!existsSync(path)) return false
  const strip = (t) => t.replace(/<lastmod>[^<]*<\/lastmod>/g, "<lastmod/>")
  return strip(readFileSync(path, "utf-8")) === strip(next)
}

const kept = unchangedApartFromLastmod(xml, sitemapPath)
if (!kept) writeFileSync(sitemapPath, xml, "utf-8")

const robots = `# LLM content guide: ${loc("llms.txt")}
User-agent: GPTBot
User-agent: OAI-SearchBot
User-agent: ChatGPT-User
User-agent: ClaudeBot
User-agent: PerplexityBot
User-agent: *
# The HLS proxy serves video segments, not channel pages.
Disallow: ${basePath}proxy/
Allow: /

Sitemap: ${loc("sitemap.xml")}
`
writeFileSync(join(outDir, "robots.txt"), robots, "utf-8")

const guide = `# TV2

> TV2 is a searchable directory and player for live television and radio channels.

Use the channel directory to find a station by name and link to its public watch page. A listing does not guarantee current availability or identify the programme on air. Playback requires an internet connection and JavaScript.

## Browse

- [Home](${loc("")}): Discover live TV and radio.
- [Channel guide](${loc("guide/")}): Browse categories, search channels and manage favorites.
- [Multi-view](${loc("multiview/")}): Watch multiple channels side by side.

## Channel lookup

- [Channel directory](${loc("channels.md")}): Plain Markdown list of channel names and watch pages.
- [Sitemap](${loc("sitemap.xml")}): Public page URLs for discovery.
`
writeFileSync(join(outDir, "llms.txt"), guide, "utf-8")

const channels = routes
  .filter(({ route }) => route.startsWith("watch/"))
  .map(({ title, route }) => {
    const name = title.replace(/ — Live TV$/, "").replace(/\s+/g, " ").replace(/[\\[\]<>]/g, "\\$&")
    return `- [${name}](<${loc(route)}>)`
  })
writeFileSync(join(outDir, "channels.md"), "# TV2 channel directory\n\n" + channels.join("\n") + "\n", "utf-8")

const where = outDir.replace(`${frontend}/`, "")
console.log(
  `sitemap: ${kept ? "kept" : "wrote"} ${where}/sitemap.xml (${routes.length} urls` +
    `${skippedChannels > 0 ? `, ${skippedChannels} channels skipped as unplayable` : ""}) ` +
    `and ${where}/robots.txt${root ? ` at ${root}` : " [relative]"}`,
)
