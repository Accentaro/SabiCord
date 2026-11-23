/// <reference types="@sabicord/themes-api" />

// Port of Benjii's Valenced plugin. Valenced patches sendMessage and catches `location: 'gif_reply'`; on Sabicord the
// same message reaches messages.onBeforeSend when a GIF is picked, before Discord sends it.
export default plugin({
	start({ messages, chat, plugin }) {
		messages.onBeforeSend(message => {
			if (message.location !== 'gif_reply') return
			message.cancel = true
			if (!chat.insertText(message.content))
				plugin.reportError('Could not find the chatbox. GIF was not sent.')
		})
	},
})
