import { Animation, chatbox, plugin } from '@sabicord/api'
import SettingsComponent, { defaults } from './settings'
import type { Settings } from './settings'

// Port of LampDelivery's Valenced plugin. Valenced patches the chatbox's React tree; Phoenix draws it in Rust, so the
// avatar and the background are drawn by Sabicord from what this plugin asks for. Not ported: "Invert icons and text"
// (Phoenix resolves colours in Rust) and the avatar's press and long-press choices (tap opens your profile, hold your
// status).
const options = (settings: Settings) => ({
	avatar: {
		show: settings.showAvatar,
		status: settings.showStatus,
		collapseWhileTyping: settings.collapseWhileTyping,
		animation: settings.animate ? Animation.standard : Animation.none,
	},
	background:
		settings.background === 'colour'
			? ({ kind: 'colour', colour: settings.backgroundColour, dim: settings.dim } as const)
			: settings.background === 'image' && settings.backgroundImage
				? ({ kind: 'image', image: settings.backgroundImage, dim: settings.dim, blur: settings.blur } as const)
				: ({ kind: 'none' } as const),
})

export default plugin<Settings>({
	jsonStorage: { default: defaults },
	SettingsComponent,
	start({ jsonStorage, cleanup }) {
		chatbox.configure(options(jsonStorage.get()))
		cleanup(jsonStorage.subscribe(settings => chatbox.configure(options(settings))))
		cleanup(() => chatbox.configure(null))
	},
})
