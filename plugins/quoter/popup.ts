import { buildFileName, buildPayload } from './lib/quote'
import { buildRendererHtml } from './lib/renderer'
import type { QuoteMessage, QuoterSettings } from './types'

declare const quoteInput: { message: QuoteMessage; settings: QuoterSettings }
const image = document.createElement('img')
image.alt = 'Generated quote'
const status = document.createElement('div')
document.body.append(image, status)
let frame: HTMLIFrameElement
let attachment: { filename: string; dataUrl: string } | undefined

function render(settings: QuoterSettings) {
	attachment = undefined
	document.title = 'Preparing'
	status.textContent = 'Preparing quote.'
	frame?.remove()
	frame = document.createElement('iframe')
	frame.hidden = true
	frame.setAttribute('sandbox', 'allow-scripts')
	frame.srcdoc = buildRendererHtml(buildPayload(quoteInput.message, settings, settings.allowReplies))
	document.body.append(frame)
}
window.addEventListener('message', event => {
	if (event.source !== frame?.contentWindow || !event.data) return
	const { type, dataUrl, message } = event.data
	if (type === 'error' || type === 'progress') { status.textContent = String(message); return }
	if ((type !== 'result' && type !== 'preview') || typeof dataUrl !== 'string' ||
		!/^data:image\/(png|gif);base64,/.test(dataUrl)) return
	image.src = dataUrl
	status.textContent = ''
	if (type === 'result') {
		const filename = buildFileName(quoteInput.message).replace(/\.png$/, dataUrl.startsWith('data:image/gif;') ? '.gif' : '.png')
		attachment = { filename, dataUrl }
		document.title = 'Ready'
	}
})
Object.assign(window, { renderQuote: render, quoteAttachment: () => attachment ?? null })
render(quoteInput.settings)
