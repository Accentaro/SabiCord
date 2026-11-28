import { plugin, ui } from '@sabicord/api'
import type { UiElement, UiReference, UiSelector, UiValue } from '@sabicord/api'
import { Animation, animate } from '@sabicord/ui/motion'
import { ChatInput } from '@sabicord/ui/surfaces'
import SettingsComponent, { schema } from './settings'
import type { Settings } from './settings'

// Port of LampDelivery's BetterChatbox. The paths follow the composer and You bar on Phoenix 357200.
const avatarSize = 60
const statusSize = 14
// Phoenix stacks place absolute children from the top-start edge.
const statusOffset = avatarSize - statusSize - 2

const profile = 'you_bar_profile_button'
const profileImages: UiSelector = { id: profile, parents: 1, path: [2] }
const avatarLayer: UiSelector = { id: 'composer', parents: 7 }
const row: UiSelector = { id: 'composer', parents: 4 }
const typing: UiReference = { from: 'composer', prop: 'value', nonEmpty: true }

const avatar: UiReference = { from: profileImages, prop: 'uri', descendants: true, startsWith: 'https://', includes: '/avatars/' }
const avatarDecoration = { from: profileImages, prop: 'uri', descendants: true, includes: '/avatar-decoration-presets/', visibleOnly: true } as const
const collectibleDecoration = { ...avatarDecoration, includes: '/collectibles-shop/' }
const decoration: UiValue = { when: avatarDecoration, then: avatarDecoration, else: collectibleDecoration }
const status: UiReference = { from: profileImages, prop: 'uri', descendants: true, startsWith: 'res://rn_status_' }

function avatarNode(settings: Settings, visible: UiValue): UiElement {
	const children: UiElement[] = [
		{ type: 'image', props: { uri: avatar, width: avatarSize, height: avatarSize, radius: 9999 } },
		{
			type: 'image',
			props: {
				absolute: true,
				paddingBox: true,
				gravity: 'top-start',
				margin: [-6, -6, 0, 0],
				uri: { when: decoration, then: decoration, else: avatar },
				width: 72,
				height: 72,
				opacity: { when: decoration, then: 1, else: 0 },
			},
		},
	]
	if (settings.showStatus)
		children.push({
			type: 'image',
			props: {
				absolute: true,
				paddingBox: true,
				gravity: 'top-start',
				margin: [statusOffset, statusOffset, 0, 0],
				uri: { when: status, then: status, else: 'res://rn_status_online' },
				width: statusSize,
				height: statusSize,
				opacity: { when: status, then: 1, else: 0 },
			},
		})
	return {
		type: 'stack',
		id: 'sabicord.chatbox.avatar',
		label: 'Your avatar',
		...animate(visible, settings.animate ? Animation.standard : Animation.none),
		props: { margin: [-7, 0, 0, -2], width: avatarSize, height: avatarSize, role: 'button' },
		onPress: () => ui.emit(profile, 'press'),
		onLongPress: () => ui.emit(profile, 'longPress'),
		children,
	}
}

export default plugin({
	settings: schema,
	SettingsComponent,
	start({ settings, onSettingsChange }) {
		const rules: Array<() => void> = []
		const clear = () => {
			for (const remove of rules.splice(0)) remove()
		}
		const update = (settings: Settings) => {
			clear()
			if (settings.background === 'colour')
				rules.push(ChatInput.decorate({ color: settings.backgroundColour, dim: settings.dim }))
			if (settings.background === 'image' && settings.backgroundImage)
				rules.push(ChatInput.decorate({ image: settings.backgroundImage, dim: settings.dim, blur: settings.blur }))
			if (!settings.showAvatar) return
			const visible: UiValue = settings.collapseWhileTyping ? { when: typing, then: false, else: true } : true
			rules.push(
				ui.patch(
					row,
					{ padding: { offsetLeft: { when: avatar, then: { when: visible, then: 50, else: 0 }, else: 0 } } },
					{ slide: { prop: 'padding', children: [[0, 0], [0, 1]], motion: settings.animate ? Animation.standard : Animation.none } },
				),
				// The host stack top-aligns absolute children. Keep the avatar at the bottom inside the overlay.
				ui.add(avatarLayer, {
					type: 'view',
					required: avatar,
					props: {
						absolute: true, paddingBox: true, width: '100%', height: '100%',
						direction: 'column', justify: 'end', align: 'start', pointerEvents: 'box-none',
					},
					children: [avatarNode(settings, visible)],
				}),
			)
		}
		update(settings)
		onSettingsChange(update)
	},
})
