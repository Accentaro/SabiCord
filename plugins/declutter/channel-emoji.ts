import type { UiTextRewrite, ui } from '@sabicord/api'
import { ChannelDetails, ChannelList, ChatHeader, ChatInput } from '@sabicord/ui/surfaces'

type RewriteText = NonNullable<typeof ui.rewriteText>

const emoji: UiTextRewrite = {
	removeLeading: '[[:Emoji_Presentation:]]',
	removeContaining: '[\\uFE0F\\u20E3]',
	trim: '[[:White_Space:]・·•|│┃\\-]',
}

function titlePrefix(path: readonly number[], allowInterior = false): UiTextRewrite {
	return { ...emoji, source: { path, at: 'prefix', allowInterior } }
}

export function hideChannelEmoji(rewrite: RewriteText) {
	const headerSlot = ChatHeader.slots.channelName.selector
	const header = { ...headerSlot, requirePath: headerSlot.path }
	const channel = ChannelList.slots.channel.selector
	const row = ChannelList.slots.channelName.selector
	const rowPath = row.path ?? []
	const expandedVoiceTitlePath = [0, 0, 1, 0] as const
	const expandedVoiceTitle = { ...row, path: expandedVoiceTitlePath, requirePath: expandedVoiceTitlePath }
	const voicePrejoinTitle = { id: 'prejoin-header', path: [0, 1, 0, 0], type: 'text' } as const
	const remove = [
		rewrite({ ...row, requirePath: rowPath }, { text: emoji }),
		rewrite(expandedVoiceTitle, { text: emoji }),
		rewrite({ ...channel, requirePath: rowPath }, { accessibilityLabel: titlePrefix(rowPath, true) }),
		rewrite({ ...channel, requirePath: expandedVoiceTitlePath, type: 'view' }, {
			accessibilityLabel: titlePrefix(expandedVoiceTitlePath, true),
		}),
		rewrite(ChannelList.slots.categoryName.selector, { text: emoji }),
		rewrite(header, { text: emoji, accessibilityLabel: titlePrefix([]) }),
		rewrite(ChatHeader.slots.channel.selector, { accessibilityLabel: titlePrefix(header.path ?? []) }),
		rewrite(ChatInput.slots.composer.selector, {
			placeholder: { ...emoji, source: { selector: header, at: 'suffix' } },
		}),
		rewrite(ChannelDetails.slots.channelName.selector, { text: emoji }),
		rewrite(voicePrejoinTitle, { text: emoji }),
	]
	return () => {
		for (const dispose of remove) dispose()
	}
}
