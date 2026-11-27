import { ui } from '@sabicord/api'
import type { UiProps, UiSelector } from '@sabicord/api'
import { MemberProfile, Profile } from '@sabicord/ui/surfaces'

const dmTitle = { id: 'dm.row', family: true } as const
const youTitle = {
	...Profile.slots.content.selector,
	path: [0, 0, 1, 0, 0, 0, 0],
	type: 'text',
} as const

const displayNames = {
	messageAuthor: { id: 'message.author', family: true },
	memberRow: { id: 'channel.details.member', family: true, path: [1, 0, 0] },
	dmPlain: { ...dmTitle, path: [1, 0, 0] },
	dmFont: { ...dmTitle, path: [1, 0, 0, 0] },
	dmLayered: { ...dmTitle, path: [1, 0, 0, 0, 0, 0, 1] },
} satisfies Record<string, UiSelector>

const plain = {
	fontFamily: null,
	textGradient: null,
	textGradientShape: null,
	textStroke: null,
	textShadow: null,
} satisfies UiProps

export function hideDisplayNameStyles(includeMemberProfiles: boolean) {
	const remove = Object.values(displayNames).map(selector => ui.patch({
		...selector,
		// DM titles use different child paths for plain, custom-font and layered text.
		...(selector.id === dmTitle.id && 'path' in selector ? { requirePath: selector.path } : {}),
		type: 'text',
	}, plain))
	// Phoenix uses white for the unstyled title on the You profile.
	remove.push(ui.patch(youTitle, { ...plain, color: 0xffffffff }))
	if (includeMemberProfiles) {
		for (const section of [2, 3]) {
			const title = { ...MemberProfile.selector, path: [0, 0, section, 1, 0, 0], type: 'text' } as const
			remove.push(ui.patch(title, plain))
			if (ui.copyColor) remove.push(ui.copyColor(title, {
				from: { ...MemberProfile.selector, path: [0, 0, section, 1, 1, 0, 0, 0], type: 'text' },
				whenPresent: ['fontFamily', 'textGradient', 'textGradientShape', 'textStroke'],
			}))
		}
	}
	remove.push(ui.hide({
		...dmTitle,
		path: [1, 0, 0, 0, 0, 0, 0],
		requirePath: displayNames.dmLayered.path,
		type: 'view',
	}))
	return () => {
		for (const dispose of remove) dispose()
	}
}
