import type { UiSelector, ui } from '@sabicord/api'
import { ChatHeader, Profile } from '@sabicord/ui/surfaces'

const listAvatarPath = [0, 0, 1, 0] as const
const decorationLayers = {
	memberProfileAvatar: { id: 'Avatar', path: [0, 1] },
	youAvatar: { ...Profile.slots.content.selector, path: [0, 0, 0, 2, 0, 1, 0, 0, 1] },
	youBarAvatar: { id: 'you_bar_profile_button', parents: 1, path: [2] },
	messageAvatar: { id: 'message.avatar', family: true, path: [0, 1] },
	memberListAvatar: { id: 'channel.details.member', family: true, path: listAvatarPath },
	dmListAvatar: { id: 'dm.row', family: true, path: listAvatarPath },
	dmHeaderAvatar: { ...ChatHeader.slots.channel.selector, path: [0, 1, 0] },
} satisfies Record<string, UiSelector>

export function hideAvatarDecorations(hide: NonNullable<typeof ui.hideAssetAncestors>, includeMemberProfiles: boolean) {
	const asset = { includes: '/collectibles-shop/', parents: 0, type: 'image' }
	const { memberProfileAvatar, ...ordinary } = decorationLayers
	const layers = includeMemberProfiles ? Object.values(decorationLayers) : Object.values(ordinary)
	const remove = layers.flatMap(selector => [
		hide(selector, asset),
		hide(selector, { ...asset, includes: '/avatar-decoration-presets/' }),
	])
	return () => {
		for (const dispose of remove) dispose()
	}
}
