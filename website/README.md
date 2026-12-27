# Hoverlet website

From this directory (Node.js 20.19+ on Node 20, or 22.12+):

```sh
npm ci
npm run dev
npm run build
npm run preview
```

`dist/` is a static, pre-rendered site for [quinnqin-dev/hoverlet](https://github.com/quinnqin-dev/hoverlet). The production base path is `/hoverlet/`; open `/hoverlet/` when using `npm run preview`. The walkthroughs use bundled Android recordings and still posters. Videos play once, muted, when at least half the player is visible. Visitors can play them manually, including when reduced motion is enabled. The site uses Cloudflare Web Analytics to measure visits. Analytics does not use cookies or browser fingerprinting to identify individual visitors; GitHub Pages and Cloudflare still process technical information associated with site requests. The site does not use an AI endpoint or remote fonts.

Before publishing:

- Set **Settings → Pages → Build and deployment → Source** to **GitHub Actions** on the repository. The website workflow deploys from `main` to `https://quinnqin-dev.github.io/hoverlet/`.
- The workflow sets `HOVERLET_SITE_URL` to that full HTTPS URL, including `/hoverlet/`, for canonical, Open Graph and sitemap URLs. A local build without this setting emits `noindex`.
- Verify that the source link is accessible to the intended visitors. Add APK, release notes, privacy policy and terms URLs to `src/site.ts` only when approved and available. The footer links to the official policy in the public repository.
