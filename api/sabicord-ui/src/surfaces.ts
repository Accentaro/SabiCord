import { getAssetByName, ui } from '@sabicord/api'
import type { DecorationOptions, Element, MessageAction, UiElement, UiProps, UiSelector } from '@sabicord/api'
import { surfaceData } from './surface-data'

interface Anchor {
	selector: UiSelector
	type: string
}

export interface Surface<S extends Record<string, Anchor>> {
	readonly selector: Readonly<Exclude<UiSelector, string>>
	add(element: UiElement | Element, placement?: { after?: keyof S }): () => void
	patch(props: UiProps): () => void
	hide(): () => void
	decorate(options: DecorationOptions): () => void
	on(event: string, handler: (nodeId: number) => void, options?: { intercept?: boolean }): () => void
	slots: { [K in keyof S]: Surface<Record<never, Anchor>> }
}

function target(anchor: Anchor) {
	const selector = typeof anchor.selector === 'string' ? { id: anchor.selector } : anchor.selector
	return { ...selector, type: anchor.type }
}

function surface<S extends Record<string, Anchor>>(anchor: Anchor, slots: S): Surface<S> {
	const selector = target(anchor)
	return {
		selector: { ...selector },
		add(element, placement) {
			const after = placement?.after
			if (after === undefined) return ui.add(selector, element)
			const slot = slots[after]
			if (!slot) throw new Error(`Unknown surface slot ${String(after)}`)
			const native = '$' in element ? element.native : element
			if (!native) throw new Error('This component requires a settings page')
			return ui.add(target(slot), { ...native, sibling: true })
		},
		patch: props => ui.patch(selector, props),
		hide: () => ui.hide(selector),
		decorate: options => ui.decorate(selector, options),
		on: (event, handler, options) => ui.on(selector, event, handler, options),
		slots: Object.fromEntries(Object.entries(slots).map(([name, slot]) => [name, surface(slot, {})])) as Surface<S>['slots'],
	}
}

export const GuildBar = surface(surfaceData.GuildBar.match, surfaceData.GuildBar.slots)
export const YouBar = surface(surfaceData.YouBar.match, surfaceData.YouBar.slots)
export const ChatInput = surface(surfaceData.ChatInput.match, surfaceData.ChatInput.slots)
export const ChatHeader = surface(surfaceData.ChatHeader.match, surfaceData.ChatHeader.slots)
export const ChannelList = surface(surfaceData.ChannelList.match, surfaceData.ChannelList.slots)
export const ChannelDetails = surface(surfaceData.ChannelDetails.match, surfaceData.ChannelDetails.slots)
export const Settings = surface(surfaceData.Settings.match, surfaceData.Settings.slots)
export const MemberProfile = surface(surfaceData.MemberProfile.match, surfaceData.MemberProfile.slots)
export const MessageActions = {
	add(action: MessageAction) {
		return ui.addMessageAction({ ...action, icon: action.icon && getAssetByName(action.icon) })
	},
}

const ownProfile = surface(surfaceData.Profile.match, surfaceData.Profile.slots)
export const Profile = {
	...ownProfile,
	addBadge: ownProfile.slots.badges.add,
	addSection: ownProfile.slots.sections.add,
}
