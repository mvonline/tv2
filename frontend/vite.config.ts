import fs from "fs"
import path from "path"
import { fileURLToPath } from "url"
import legacy from "@vitejs/plugin-legacy"
import react from "@vitejs/plugin-react"
import type { ViteDevServer } from "vite"
import { defineConfig, loadEnv } from "vite"
import { viteStaticCopy } from "vite-plugin-static-copy"

const __dirname = path.dirname(fileURLToPath(import.meta.url))
const rootDir = path.resolve(__dirname, "..")

function devAssetsMiddleware() {
  return {
    name: "dev-parent-assets",
    configureServer(server: ViteDevServer) {
      server.middlewares.use((req, res, next) => {
        const raw = req.url?.split("?")[0] ?? ""
        if (raw === "/data/channels.json" || raw.startsWith("/data/channels.json")) {
          const file = path.join(rootDir, "backend", "data", "channels.json")
          if (fs.existsSync(file)) {
            res.setHeader("Content-Type", "application/json; charset=utf-8")
            fs.createReadStream(file).pipe(res)
            return
          }
        }
        if (raw === "/data/ispane_catalog.json" || raw.startsWith("/data/ispane_catalog.json")) {
          const file = path.join(rootDir, "backend", "data", "ispane_catalog.json")
          if (fs.existsSync(file)) {
            res.setHeader("Content-Type", "application/json; charset=utf-8")
            fs.createReadStream(file).pipe(res)
            return
          }
        }
        if (raw.startsWith("/logo/")) {
          const rel = decodeURIComponent(raw.slice("/logo/".length))
          const safe = path.normalize(rel).replace(/^(\.\.(\/|\\|$))+/, "")
          const file = path.join(rootDir, "logo", safe)
          if (fs.existsSync(file) && fs.statSync(file).isFile()) {
            const lower = safe.toLowerCase()
            const ct = lower.endsWith(".svg")
              ? "image/svg+xml"
              : lower.endsWith(".png")
                ? "image/png"
                : lower.endsWith(".jpg") || lower.endsWith(".jpeg")
                  ? "image/jpeg"
                  : lower.endsWith(".webp")
                    ? "image/webp"
                    : "application/octet-stream"
            res.setHeader("Content-Type", ct)
            fs.createReadStream(file).pipe(res)
            return
          }
        }
        next()
      })
    },
  }
}

// `.env` / `.env.local` are not merged into `process.env` while this file runs — use `loadEnv`.
// See https://vite.dev/config/#using-environment-variables-in-config
export default defineConfig(({ mode }) => {
  const env = loadEnv(mode, __dirname, "")
  const base = env.VITE_BASE ?? "/"
  const externalLogosBase = (
    env.VITE_LOGOS_BASE_URL ?? env.LOGOS_BASE_URL ?? ""
  ).trim()

  return {
    base,
    build: {
      // Published so production stack traces are readable (and Lighthouse can
      // attribute bundle weight). The repository is public, so the sources are
      // not secret; maps are fetched only when devtools is open.
      sourcemap: true,
      rollupOptions: {
        output: {
          // The framework changes far less often than the app, so keeping it in
          // its own chunk means an app deploy does not re-download it.
          // Function form: this project builds with rolldown-vite, which types
          // manualChunks as a function only.
          manualChunks(id: string) {
            if (
              id.includes("node_modules/react/") ||
              id.includes("node_modules/react-dom/") ||
              id.includes("node_modules/react-router") ||
              id.includes("node_modules/scheduler/")
            ) {
              return "vendor"
            }
            return null
          },
        },
      },
    },
    // Allow `LOGOS_BASE_URL` in frontend `.env` (same name as backend) alongside `VITE_*`.
    envPrefix: ["VITE_", "LOGOS_"],
    server: {
      proxy: {
        "^/(api|proxy)/": {
          target: env.VITE_DEV_API_PROXY ?? "http://127.0.0.1:8787",
          changeOrigin: true,
          xfwd: true,
        },
      },
    },
    plugins: [
      react(),
      // Generates a <script nomodule> fallback bundle for Chrome 56–60 (Tizen 2018 early models,
      // WebOS 4.0) which predate ES module support. Modern browsers ignore the nomodule bundle.
      legacy({
        targets: ["chrome >= 56", "safari >= 11"],
      }),
      devAssetsMiddleware(),
      viteStaticCopy({
        targets: [
          // Flatten backend/data/... under dest "data" → dist/data/channels.json (stripBase: see plugin source).
          {
            src: "../backend/data/channels.json",
            dest: "data",
            rename: { stripBase: 2 },
          },
          {
            src: "../backend/data/ispane_catalog.json",
            dest: "data",
            rename: { stripBase: 2 },
          },
          // An external logo CDN makes these hundreds of files unnecessary in
          // the frontend artifact. Local/Docker builds retain the fallback.
          ...(externalLogosBase
            ? []
            : [{ src: "../logo/*", dest: "logo" }]),
        ],
      }),
    ],
    resolve: {
      alias: {
        "@": path.resolve(__dirname, "./src"),
      },
    },
  }
})
