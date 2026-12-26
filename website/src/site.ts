type SiteLinks = {
  source: string
  support: string
  apk: string | null
  releaseNotes: string | null
  privacy: string | null
  terms: string | null
}

export const links: SiteLinks = {
  source: 'https://github.com/quinnqin-dev/hoverlet',
  support: 'mailto:hello.quinnbuild@gmail.com',
  apk: 'https://github.com/quinnqin-dev/hoverlet/releases/download/v1.0.0/Hoverlet-1.0.0-final.apk',
  releaseNotes: 'https://github.com/quinnqin-dev/hoverlet/releases/tag/v1.0.0',
  privacy: 'https://github.com/quinnqin-dev/hoverlet/blob/main/PRIVACY.md',
  terms: null,
}

export const version = '1.0.0'
export const android = 'Android 12 or later'

export const providers = {
  'API key': ['OpenAI', 'DeepSeek', 'OpenRouter', 'Anthropic', 'Google Gemini', 'NVIDIA NIM', 'Groq', 'xAI', 'Kilo Gateway', 'Custom OpenAI-compatible'],
  Local: ['Ollama', 'LM Studio'],
}

export const faq = [
  ['Will it work in my apps?', 'Hoverlet needs the text or input field to be readable through Android Accessibility. The recordings show specific screens in Gemini, Telegram, and Chrome, not a guarantee that every screen in those apps works. Some apps hide text or block access on sensitive screens.'],
  ['Does it send messages for me?', 'No. Hoverlet can put a draft in your message box on supported screens. You can read, edit, or discard it before you choose whether to send it.'],
  ['Do I need an API key?', 'It depends on which provider you choose. For an API-key connection, bring your own key; the provider’s usage limits and charges apply. Local Ollama and LM Studio endpoints can work without a key.'],
  ['Which providers can I use?', `Options include ${providers['API key'].join(', ')}, plus local Ollama and LM Studio endpoints. What works depends on your provider, model, and setup.`],
  ['What happens to my messages?', 'Hoverlet reads accessible text on your device. When you run an AI action, it sends the text and instructions needed for that action to the provider you chose. Reply can include nearby messages for context. Your provider’s privacy terms apply. The website recordings do not run AI actions or collect your text.'],
  ['How do I report an issue?', 'Contact support with your Android version, Hoverlet version, and the steps that led to the issue. Remove API keys and personal messages from anything you share.'],
] as const
