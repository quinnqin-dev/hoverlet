import { readFile, writeFile } from 'node:fs/promises'
import { build, createServer, loadEnv } from 'vite'
import { productionBase } from '../vite.config.mjs'

const { HOVERLET_SITE_URL } = loadEnv('production', process.cwd(), 'HOVERLET_')
const site = HOVERLET_SITE_URL ? new URL(HOVERLET_SITE_URL) : null
if (site && (site.protocol !== 'https:' || site.href !== `${site.origin}${productionBase}`)) {
  throw new Error(`HOVERLET_SITE_URL must be an HTTPS URL ending in ${productionBase}`)
}

await build()

const server = await createServer({ mode: 'production', server: { middlewareMode: true, watch: null, ws: false } })
let content
try {
  const { render } = await server.ssrLoadModule('/src/render.tsx')
  content = render()
} finally {
  await server.close()
}

const index = await readFile('dist/index.html', 'utf8')
const metadata = site ? [
  `<link rel="canonical" href="${site.href}" />`,
  `<meta property="og:url" content="${site.href}" />`,
  `<meta property="og:image" content="${new URL('hoverlet-mark.webp', site)}" />`,
  '<meta property="og:image:alt" content="The Hoverlet ribbon mark" />',
].join('\n    ') : '<meta name="robots" content="noindex, nofollow" />'
const sitemap = '<?xml version="1.0" encoding="UTF-8"?>\n' +
  `<urlset xmlns="http://www.sitemaps.org/schemas/sitemap/0.9">${site ? `<url><loc>${site.href}</loc></url>` : ''}</urlset>\n`

await Promise.all([
  writeFile('dist/index.html', index.replace('<!--site-content-->', () => content).replace('<!--site-metadata-->', metadata)),
  writeFile('dist/sitemap.xml', sitemap),
  writeFile('dist/robots.txt', site ? `User-agent: *\nAllow: /\nSitemap: ${new URL('sitemap.xml', site)}\n` : 'User-agent: *\nDisallow: /\n'),
])
