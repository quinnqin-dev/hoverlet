import { useState, type KeyboardEvent } from 'react'
import { Icon, type IconName } from './Icon'

type Guide = {
  id: string
  label: string
  title: string
  description: string
  steps: readonly string[]
  icon: IconName
}

const everyday: Guide[] = [
  { id: 'word', label: 'Look up a word', title: 'Get unstuck on a single word.', description: 'Look up a word without leaving the page you’re reading.', steps: ['Open Translate from the floating button.', 'Switch to Word mode.', 'Drag over the word to see its meaning.'], icon: 'translate' },
  { id: 'reply', label: 'Draft a reply', title: 'Get past the blank reply box.', description: 'Hoverlet can use nearby accessible messages for context. You decide whether to send the draft.', steps: ['Select Reply from the floating button.', 'Drag Reply onto the message you want to answer.', 'Review the draft and choose Use or Copy.'], icon: 'reply' },
  { id: 'polish', label: 'Rewrite a draft', title: 'Fix the draft without starting over.', description: 'Review a revised version before inserting it into your message box.', steps: ['Write a draft in an accessible editor.', 'Open Polish and choose Rewrite.', 'Review the result and choose Use or Copy.'], icon: 'polish' },
  { id: 'paragraph', label: 'Translate a paragraph', title: 'Read the paragraph in context.', description: 'Open a translation over the page you’re reading.', steps: ['Open Translate from the floating button.', 'Switch to Paragraph mode.', 'Drag over the paragraph you want to translate.'], icon: 'translate' },
  { id: 'language', label: 'Change the target language', title: 'Translate into the language you need.', description: 'Set the language for your next translation.', steps: ['Open Target language.', 'Choose the language you want to read.', 'Run Translate again.'], icon: 'translate' },
]

const setup: Guide[] = [
  { id: 'provider', label: 'Connect a provider', title: 'Choose the AI Hoverlet uses.', description: 'Use your own provider account or configure a supported local endpoint.', steps: ['Open AI Provider in Hoverlet.', 'Choose a provider and model.', 'Enter an API key if required, then save.'], icon: 'key' },
  { id: 'appearance', label: 'Adjust the floating button', title: 'Make the button less distracting.', description: 'Set the appearance and visibility of the floating button.', steps: ['Open Appearance in Hoverlet.', 'Choose a theme.', 'Adjust button size and opacity.'], icon: 'spark' },
  { id: 'actions', label: 'Explore custom actions', title: 'Set up a shortcut you’ll use again.', description: 'Add a shortcut for a task you do often.', steps: ['Open Actions in Hoverlet.', 'Choose Add custom action.', 'Start from scratch or use a template.'], icon: 'plus' },
]

function ClipGallery({ clips, id }: { clips: Guide[]; id: string }) {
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
    <div className="clip-tabs" role="tablist" aria-label={id === 'demo' ? 'Things to try' : 'Setup guides'} aria-orientation="vertical">
      {clips.map((item, index) => <button type="button" key={item.id} role="tab" id={`${id}-tab-${item.id}`} aria-selected={selected === index} aria-controls={panel} tabIndex={selected === index ? 0 : -1} onClick={() => setSelected(index)} onKeyDown={moveTab}>
        <span className="feature-icon"><Icon name={item.icon} size={19} /></span><strong>{item.label}</strong><Icon name="chevron" size={16} />
      </button>)}
    </div>
    <div id={panel} className="clip-panel" role="tabpanel" aria-labelledby={`${id}-tab-${clip.id}`}>
      <div className="clip-copy"><h3>{clip.title}</h3><p>{clip.description}</p></div>
      <ol className="guide-steps">{clip.steps.map((step) => <li key={step}>{step}</li>)}</ol>
    </div>
  </div>
}

export function Demo() {
  return <section className="section wrap" id="demo" aria-labelledby="demo-title">
    <div className="section-heading"><h2 id="demo-title">Try it on your phone.</h2><p>Choose a task for step-by-step instructions.</p></div>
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
