import { definePluginSettings, plugin } from '@sabicord/api'
import { chat, messages } from '@sabicord/discord'

// Port of Benjii's Valenced plugin. Valenced patches sendMessage and catches `location: 'gif_reply'`; on Sabicord the
// same message reaches messages.onBeforeSend when a GIF is picked, before Discord sends it.
export default plugin({
	settings: definePluginSettings({
		insertGif: { type: 'switch', label: 'Insert GIF in composer', description: 'Keep picked GIFs in the composer for review', default: true },
	}),
	start({ plugin: info, settings }) {
		messages.onBeforeSend(message => {
			if (!settings.insertGif || message.location !== 'gif_reply') return
			message.cancel = true
			if (!chat.insertText(message.content))
				info.reportError('Could not find the chatbox. GIF was not sent.')
		})
	},
})
