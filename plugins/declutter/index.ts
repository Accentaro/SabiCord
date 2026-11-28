import { chat, plugin, ui } from '@sabicord/api'
import { Profile } from '@sabicord/ui/surfaces'
import { hideAvatarDecorations } from './avatar'
import { hideChannelEmoji } from './channel-emoji'
import { hideDisplayNameStyles } from './display-name-styles'
import { installEditors } from './editor'
import { hideNameplates, hideProfileBadges, hideProfileEffects, hideProfileFrames, hideProfileTabs } from './profile'
import { hideServerTags } from './server-tags'
import SettingsComponent, { schema, youPageSettings } from './settings'

const targets = {
	youTabQuestsButton: () => Profile.slots.quests.hide(),
	youTabShopButton: () => Profile.slots.shop.hide(),
	youTabNitroButton: () => {
		const showButton = Profile.slots.nitro.hide()
		const showUpsell = ui.hide({
			id: 'you-tab-pages',
			descendant: { prop: 'accessibilityId', value: 'profile-upsell-premium', parents: 5, type: 'view' },
		})
		return () => { showUpsell(); showButton() }
	},
	youTabOrbsBalance: () => Profile.slots.orbsBalance.hide(),
}
const dmActivityCarousel = {
	id: 'dm-search', parents: 5, path: [1, 0, 0, 0, 0, 0, 0], type: 'hscroll',
} as const
const questDock = { id: 'quest-dock-layer', type: 'stack' } as const
const boostGoal = { id: 'guild.action:premium_progress_bar', parents: 1, type: 'view' } as const

export default plugin({
	settings: schema,
	SettingsComponent,
	start(api) {
		const { settings, onSettingsChange } = api
		const dmActivityRow = ui.scope?.(dmActivityCarousel, { parents: 2, type: 'view' })
		const scope = ui.scope
		const hideAssetAncestors = ui.hideAssetAncestors
		const rewriteText = ui.rewriteText
		const classicTyping = chat.useClassicTypingIndicators
		const excludeRulesWhile = ui.excludeRulesWhile
		const includeMemberProfiles = Boolean(excludeRulesWhile)
		excludeRulesWhile?.('shop-menu')
		type RuleSetting = keyof typeof targets | 'questDock' | 'boostGoal' | 'wishlist' | 'channelNameEmojis'
			| 'dmActivityCards' | 'badges' | 'profileEffects' | 'profileFrames' | 'avatarDecorations' | 'serverTags' | 'nameplates' | 'displayNameStyles' | 'useClassicTypingIndicators'
		const rules = new Map<RuleSetting, () => void>()
		const update = (key: RuleSetting, apply: () => () => void) => {
			const remove = rules.get(key)
			if (!settings[key] && remove) {
				remove()
				rules.delete(key)
			} else if (settings[key] && !remove) {
				rules.set(key, apply())
			}
		}
		const refresh = () => {
			for (const key of youPageSettings) {
				update(key, targets[key])
			}
			update('questDock', () => ui.hide(questDock))
			if (dmActivityRow) update('dmActivityCards', () => ui.hide(dmActivityRow))
			update('boostGoal', () => ui.patch(boostGoal, { height: 0, clip: true, accessibilityHidden: true, pointerEvents: 'none' }))
			if (classicTyping) update('useClassicTypingIndicators', classicTyping)
			if (scope && includeMemberProfiles) update('profileEffects', () => hideProfileEffects(scope))
			if (scope) update('wishlist', () => hideProfileTabs(scope, includeMemberProfiles))
			if (hideAssetAncestors) {
				// Phoenix paints the nameplate in a sibling stack behind the accessible member row.
				update('nameplates', () => hideNameplates(hideAssetAncestors))
				update('badges', () => hideProfileBadges(hideAssetAncestors, includeMemberProfiles))
				if (includeMemberProfiles) update('profileFrames', () => hideProfileFrames(hideAssetAncestors))
				update('avatarDecorations', () => hideAvatarDecorations(hideAssetAncestors, includeMemberProfiles))
				update('serverTags', () => hideServerTags(hideAssetAncestors, includeMemberProfiles))
			}
			if (rewriteText) {
				update('channelNameEmojis', () => hideChannelEmoji(rewriteText))
				update('displayNameStyles', () => hideDisplayNameStyles(includeMemberProfiles))
			}
		}
		refresh()
		onSettingsChange(refresh)
		installEditors(api)
	},
})
