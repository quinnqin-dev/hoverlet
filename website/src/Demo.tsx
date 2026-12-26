import { useEffect, useRef, useState, type KeyboardEvent } from 'react'
import { Icon, type IconName } from './Icon'

type Clip = {
  id: string
  app: string
  label: string
  title: string
  description: string
  seconds: number
  icon: IconName
}

const everyday: Clip[] = [
  { id: 'word', app: 'Gemini', label: 'Look up a word', title: 'Get unstuck on a single word.', description: 'Switch to Word mode and drag over “could” in a Gemini response. The Korean meaning appears on the same screen, so you can keep reading.', seconds: 8, icon: 'translate' },
  { id: 'reply', app: 'Telegram', label: 'Draft a reply', title: 'Get past the blank reply box.', description: 'Drag Reply onto a Telegram message. Hoverlet uses the nearby conversation to draft a response and put it in the reply box. You still decide whether to send it.', seconds: 7, icon: 'reply' },
  { id: 'polish', app: 'Telegram', label: 'Rewrite a draft', title: 'Fix the draft without starting over.', description: 'Open Polish from a draft you’ve already written and choose Rewrite. Check the updated text right there in the Telegram composer.', seconds: 7, icon: 'polish' },
  { id: 'paragraph', app: 'Chrome', label: 'Translate a paragraph', title: 'Read the whole paragraph in context.', description: 'Switch to Paragraph mode in a Spanish news article. The Korean translation opens over the page instead of taking you to another app.', seconds: 9, icon: 'translate' },
  { id: 'language', app: 'Gemini', label: 'Change the target language', title: 'Translate into the language you need.', description: 'Open Target language, choose Japanese instead of Korean, and run Translate again to see the new result.', seconds: 7, icon: 'translate' },
]

const setup: Clip[] = [
  { id: 'provider', app: 'Hoverlet settings', label: 'Connect a provider', title: 'Choose the AI Hoverlet uses.', description: 'Open AI Provider and choose a connection. This recording shows where to enter an OpenAI API key and model, without entering any credentials.', seconds: 7, icon: 'key' },
  { id: 'appearance', app: 'Hoverlet settings', label: 'Adjust the floating button', title: 'Make the button less distracting.', description: 'Open Appearance to choose a theme and adjust the floating button’s size and opacity.', seconds: 7, icon: 'spark' },
  { id: 'actions', app: 'Hoverlet settings', label: 'Explore custom actions', title: 'Find the shortcut you keep wishing for.', description: 'Open Actions, then Add Action. The recording shows the options to start from scratch or use a template; it stops before creating or saving an action.', seconds: 7, icon: 'plus' },
]

function Recording({ clip }: { clip: Clip }) {
  const [started, setStarted] = useState(false)
  const [failed, setFailed] = useState(false)
  const poster = `${import.meta.env.BASE_URL}media/${clip.id}.jpg`
  const source = `${import.meta.env.BASE_URL}media/${clip.id}.mp4`

  const media = useRef<HTMLDivElement>(null)
  useEffect(() => {
    if (started || !media.current || !('IntersectionObserver' in window) || window.matchMedia('(prefers-reduced-motion: reduce)').matches) return
    const observer = new IntersectionObserver(([entry]) => {
      if (entry.intersectionRatio >= 0.5) setStarted(true)
    }, { threshold: 0.5 })
    observer.observe(media.current)
    return () => observer.disconnect()
  }, [started])

  return <div className="recording-stage">
    <div className="recording-media" ref={media}>
      {started && !failed ? <video src={source} poster={poster} width={720} height={1602} controls autoPlay muted playsInline aria-label={`${clip.label} in ${clip.app}`} aria-describedby={`${clip.id}-description`} onError={() => setFailed(true)} /> : <>
        <img src={poster} alt="" width={360} height={801} loading="lazy" />
        {failed ? <a className="recording-play" href={source}>Open video <Icon name="external" size={16} /></a> : <button type="button" className="recording-play" aria-label={`Play: ${clip.label} in ${clip.app}`} onClick={() => setStarted(true)}><Icon name="play" size={19} /> Play</button>}
      </>}
    </div>
  </div>
}

function ClipGallery({ clips, id }: { clips: Clip[]; id: string }) {
  const [selected, setSelected] = useState(0)
  const clip = clips[selected]
  const panel = `${id}-panel`

  function moveTab(event: KeyboardEvent<HTMLButtonElement>) {
    const length = clips.length
    const next = { ArrowUp: (selected + length - 1) % length, ArrowDown: (selected + 1) % length, Home: 0, End: length - 1 }[event.key]
    if (next === undefined) return
    event.preventDefault()
    setSelected(next)
    document.getElementById(`${id}-tab-${clips[next].id}`)?.focus()
  }

  return <div className="clip-gallery">
    <div className="clip-tabs" role="tablist" aria-label={id === 'demo' ? 'Things to try' : 'Setup recordings'} aria-orientation="vertical">
      {clips.map((item, index) => <button type="button" key={item.id} role="tab" id={`${id}-tab-${item.id}`} aria-selected={selected === index} aria-controls={panel} tabIndex={selected === index ? 0 : -1} onClick={() => setSelected(index)} onKeyDown={moveTab}>
        <span className="feature-icon"><Icon name={item.icon} size={19} /></span><span><strong>{item.label}</strong><small>{item.app}</small></span><Icon name="chevron" size={16} />
      </button>)}
    </div>
    <div id={panel} className="clip-panel" role="tabpanel" aria-labelledby={`${id}-tab-${clip.id}`}>
      <div className="clip-copy"><p className="clip-caption">{clip.app} <span aria-hidden="true">·</span> {clip.seconds}s <span aria-hidden="true">·</span> Silent</p><h3>{clip.title}</h3><p id={`${clip.id}-description`}>{clip.description}</p></div>
      <Recording key={clip.id} clip={clip} />
    </div>
  </div>
}

export function Demo() {
  return <section className="section wrap" id="demo" aria-labelledby="demo-title">
    <div className="section-heading"><h2 id="demo-title">See it in a real app.</h2><p>Pick something you’d do on your phone. These are short recordings from an Android device.</p></div>
    <ClipGallery clips={everyday} id="demo" />
  </section>
}

export function Setup() {
  return <section className="section wrap" id="how-it-works" aria-labelledby="setup-title">
    <div className="section-heading"><h2 id="setup-title">Get it working on your phone.</h2><p>Enable Hoverlet’s Accessibility service, then connect the AI provider you want to use. Open a supported app and use the floating button when you need it.</p></div>
    <ClipGallery clips={setup} id="setup" />
    <p className="setup-note">Not every screen exposes its text to Android Accessibility. <a className="text-link" href="#support">Check compatibility and permissions <Icon name="arrow" size={16} /></a></p>
  </section>
}
