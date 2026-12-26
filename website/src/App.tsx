import { useRef, useState } from 'react'
import { Demo, Setup } from './Demo'
import { Icon } from './Icon'
import { android, faq, links, version } from './site'

const nav = [['Demos', '#demo'], ['Setup', '#how-it-works'], ['FAQ', '#support']] as const
const availability = links.apk ? 'Download for Android' : 'Android availability'

function Brand() {
  return <a className="brand" href="#top"><img src={`${import.meta.env.BASE_URL}hoverlet-mark.webp`} width="33" height="33" alt="" /><span>Hoverlet</span></a>
}

function Header() {
  const [open, setOpen] = useState(false)
  const toggle = useRef<HTMLButtonElement>(null)
  return <header className="site-header" onKeyDown={(event) => {
    if (open && event.key === 'Escape') {
      setOpen(false)
      toggle.current?.focus()
    }
  }}>
    <div className="wrap nav-bar"><Brand />
      <nav aria-label="Main navigation" className="desktop-nav">{nav.map(([text, url]) => <a href={url} key={url}>{text}</a>)}</nav>
      <a className="nav-cta" href={links.apk ?? '#download'}>{links.apk ? 'Get Hoverlet' : 'Availability'} <Icon name="down" size={15} /></a>
      <button type="button" ref={toggle} className="nav-toggle" aria-label={open ? 'Close navigation' : 'Open navigation'} aria-expanded={open} aria-controls="mobile-nav" onClick={() => setOpen(!open)}><Icon name={open ? 'close' : 'menu'} /></button>
    </div>
    <nav className="mobile-nav" id="mobile-nav" aria-label="Mobile navigation" data-open={open} inert={!open}><div className="wrap">{nav.map(([text, url]) => <a href={url} key={url} onClick={() => setOpen(false)}>{text}<Icon name="chevron" size={16} /></a>)}</div></nav>
  </header>
}

function Orb() {
  const [paused, setPaused] = useState(false)
  const stage = useRef<HTMLDivElement>(null)
  const reset = () => {
    stage.current?.style.setProperty('--orb-x', '0px')
    stage.current?.style.setProperty('--orb-y', '0px')
  }
  return <div className="orb-stage" data-paused={paused} ref={stage} onPointerLeave={reset} onPointerMove={(event) => {
    if (paused || event.pointerType !== 'mouse' || window.matchMedia('(prefers-reduced-motion: reduce)').matches) return
    const bounds = event.currentTarget.getBoundingClientRect()
    event.currentTarget.style.setProperty('--orb-x', `${((event.clientX - bounds.x) / bounds.width - .5) * 28}px`)
    event.currentTarget.style.setProperty('--orb-y', `${((event.clientY - bounds.y) / bounds.height - .5) * 28}px`)
  }}>
    <div className="orb-grid" aria-hidden="true" /><div className="orb-aura" aria-hidden="true" />
    <div className="orbit orbit-one" aria-hidden="true" /><div className="orbit orbit-two" aria-hidden="true" /><div className="orbit orbit-three" aria-hidden="true" />
    <i className="orb-star star-one" aria-hidden="true" /><i className="orb-star star-two" aria-hidden="true" /><i className="orb-star star-three" aria-hidden="true" />
    <div className="orb-float"><a className="orb" href="#demo" aria-label="Watch Hoverlet in a real app"><span className="orb-liquid" /><img src={`${import.meta.env.BASE_URL}hoverlet-mark.webp`} width="384" height="384" alt="" /></a></div>
    <div className="orb-chip orb-chip-top" aria-hidden="true"><Icon name="translate" size={15} /> Translate</div>
    <div className="orb-chip orb-chip-bottom" aria-hidden="true"><Icon name="reply" size={15} /> Reply</div>
    <div className="orb-chip orb-chip-side" aria-hidden="true"><Icon name="polish" size={15} /> Polish</div>
    <button type="button" className="orb-motion" aria-label={paused ? 'Play orb animation' : 'Pause orb animation'} onClick={() => { reset(); setPaused(!paused) }}><Icon name={paused ? 'play' : 'pause'} size={16} /></button>
  </div>
}

function Hero() {
  return <section className="hero wrap" aria-labelledby="hero-title">
    <div className="hero-copy"><p className="hero-kicker"><Icon name="android" size={17} /> A floating shortcut for Android</p>
      <h1 id="hero-title"><span>Find the words.</span><span>Stay in the chat.</span></h1>
      <p className="hero-description">Look up a word, draft a reply, or rewrite what you’re typing without bouncing between apps. Just open Hoverlet’s floating button when you need it.</p>
      <div className="hero-actions"><a className="button primary" href={links.apk ?? '#download'}>{availability} <Icon name="down" size={16} /></a><a className="button secondary" href="#demo">Watch it in action <Icon name="play" size={17} /></a></div>
      <p className="hero-meta">{android}<span aria-hidden="true" /> Uses the AI provider you choose</p>
    </div><Orb />
  </section>
}

function Download() {
  return <section className="section wrap" id="download" aria-labelledby="download-title"><div className="download-panel">
    <img src={`${import.meta.env.BASE_URL}hoverlet-mark.webp`} width="84" height="84" loading="lazy" alt="" />
    <h2 id="download-title">{links.apk ? 'Get Hoverlet for Android.' : 'Want to try it on Android?'}</h2><p>{links.apk ? `Version ${version} · ${android}` : `The public APK isn’t available yet. When it is, you’ll need ${android}.`}</p>
    <div className="download-actions">{links.apk && <a className="button primary" href={links.apk}><Icon name="down" size={18} /> Download APK</a>}<a className={`button ${links.apk ? 'secondary' : 'primary'}`} href={links.source}><Icon name="code" size={18} /> View the project on GitHub <Icon name="external" size={15} /></a></div>
    {links.releaseNotes && <a className="text-link" href={links.releaseNotes}>Release notes <Icon name="external" size={15} /></a>}
  </div></section>
}

function Support() {
  return <section className="section wrap faq-section" id="support" aria-labelledby="faq-title"><div className="section-heading"><h2 id="faq-title">Before you install.</h2><p>What works, what you need, and what gets shared.</p><a className="text-link" href={links.support}>Contact support <Icon name="external" size={15} /></a></div>
    <div className="faq">{faq.map(([question, answer]) => <details key={question}><summary><span>{question}</span><Icon name="plus" size={19} /></summary><div className="faq-answer"><p>{answer}</p></div></details>)}</div>
  </section>
}

function Footer() {
  return <footer className="site-footer"><div className="wrap footer-inner"><div><Brand /><p>{android}</p></div><nav aria-label="Footer navigation"><a href={links.source}>GitHub <Icon name="external" size={14} /></a>{links.privacy && <a href={links.privacy}>Privacy Policy</a>}{links.terms && <a href={links.terms}>Terms of Service</a>}<a href={links.support}>Support</a></nav></div></footer>
}

export function App() {
  return <><a className="skip-link" href="#content">Skip to content</a><div id="top"><Header /><main id="content" tabIndex={-1}><Hero /><Demo /><Setup /><Support /><Download /></main><Footer /></div></>
}
