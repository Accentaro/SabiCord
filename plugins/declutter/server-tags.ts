import type { UiSelector, ui } from '@sabicord/api'
import { MemberProfile, Profile } from '@sabicord/ui/surfaces'

const tagGroups = {
	messageAuthor: { selector: { id: 'message-row', path: [1, 1, 0, 0, 1], type: 'view' }, parents: 3 },
	messageReply: { selector: { id: 'message-row', path: [1, 0, 1, 2, 0, 1], type: 'view' }, parents: 1 },
	memberRow: { selector: { id: 'channel.details.member', family: true }, parents: 2 },
	dmRow: { selector: { id: 'dm.row', family: true }, parents: 1 },
	voiceSidebar: { selector: { id: 'navigation.channel', family: true, type: 'view' }, parents: 1 },
	voicePrejoin: { selector: { id: 'voice-prejoin-content' }, parents: 1 },
	youProfile: { selector: Profile.slots.content.selector, parents: 2 },
	memberProfile: { selector: MemberProfile.selector, parents: 3 },
} satisfies Record<string, { selector: UiSelector; parents: number }>

export function hideServerTags(hide: NonNullable<typeof ui.hideAssetAncestors>, includeMemberProfiles: boolean) {
	const { memberProfile, ...ordinary } = tagGroups
	const targets = includeMemberProfiles ? Object.values(tagGroups) : Object.values(ordinary)
	const remove = targets.map(({ selector, parents }) =>
		hide(selector, { includes: '/clan-badges/', parents, type: 'view' }),
	)
	return () => {
		for (const dispose of remove) dispose()
	}
}
