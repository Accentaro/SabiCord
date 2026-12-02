import { ui } from '@sabicord/api'
import type { UiSelector } from '@sabicord/api'
import { MemberProfile, Profile } from '@sabicord/ui/surfaces'

const profilePagers = ['you-tab-pages', 'profile-tab-pages']
const tabStripPath = [2, 0, 0, 0, 0, 0] as const
const youBar = { id: 'you_bar_profile_button', parents: 2 }

export function hideProfileEffects(scope: NonNullable<typeof ui.scope>) {
	// Timed effect images share a clipped stack above the profile content.
	const firstLayer = { ...MemberProfile.selector, path: [0, 0, 0, 0, 0], type: 'image' } as const
	const removeMember = ui.hide(scope(firstLayer, { parents: 1, type: 'stack' }))
	const effect = { prop: 'timeline', value: 'present', type: 'image' } as const
	const youEffect = { id: 'you-root', descendant: effect }
	const barEffect = { ...youBar, descendant: effect }
	const removeYou = ui.hide(youEffect)
	const removeBar = ui.hide(barEffect)
	return () => { removeBar(); removeYou(); removeMember() }
}

export function hideNameplates(hide: NonNullable<typeof ui.hideAssetAncestors>) {
	const removeMembers = ui.hide({ id: 'channel.details.member', family: true, parents: 1, path: [0], type: 'stack' })
	const removeYouBar = hide(youBar, { includes: '/nameplates/', parents: 0, type: 'image' })
	// The selected DM's artwork is drawn in a sibling behind the accessible row.
	const removeDmRows = hide({ id: 'dm.row', family: true, previousSibling: true, type: 'stack' },
		{ includes: '/collectibles-shop/', parents: 1, type: 'stack' })
	return () => { removeDmRows(); removeYouBar(); removeMembers() }
}

export function hideProfileFrames(hide: NonNullable<typeof ui.hideAssetAncestors>) {
	const frame = { includes: '/collectibles-shop/', parents: 0, type: 'image' }
	const sheet = { ...MemberProfile.selector, parents: 3, type: 'image' }
	const removeBehind = hide({ ...sheet, path: [1, 0, 0, 0] }, frame)
	const removeFront = hide({ ...sheet, path: [2, 0, 0, 0] }, frame)
	return () => {
		removeFront()
		removeBehind()
	}
}

export function hideProfileBadges(hide: NonNullable<typeof ui.hideAssetAncestors>, includeMemberProfiles: boolean) {
	const badge = { includes: '/badge-icons/', parents: 4, type: 'stack' }
	const removeYou = hide(Profile.slots.content.selector, badge)
	const removeMember = includeMemberProfiles ? hide(MemberProfile.selector, badge) : undefined
	return () => {
		removeMember?.()
		removeYou()
	}
}

export function hideProfileTabs(scope: NonNullable<typeof ui.scope>, includeMemberProfiles: boolean) {
	const remove: (() => void)[] = []
	for (const id of includeMemberProfiles ? profilePagers : ['you-tab-pages']) {
		for (const index of [1, 2, 3]) {
			const tab = (title: string): UiSelector => ({
				id,
				parents: 2,
				path: [...tabStripPath, index],
				type: 'view',
				descendant: { prop: 'accessibilityLabel', value: title, type: 'view' },
			})
			const target = { alternatives: [tab('Wishlist'), tab('Board')] }
			remove.push(
				ui.hide(target),
				ui.hide(scope(target, { parents: 7, path: [3, 0, 0, index], type: 'view' })),
			)
		}
		const collapseStrip = ui.hideIfChildCountAtMost
		if (collapseStrip) {
			remove.push(collapseStrip(
				{ id, parents: 2, path: [2], type: 'view' },
				{ id, parents: 2, path: tabStripPath, type: 'view' },
				{ maximum: 1, childType: 'view' },
			))
		}
	}
	return () => {
		for (const dispose of remove.reverse()) dispose()
	}
}
