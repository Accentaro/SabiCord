import { ui } from '@sabicord/api'
import type { UiSelector } from '@sabicord/api'
import type { Group, Row, Surface } from './layouts'

const nativeRow = (id: string, label: string, target: UiSelector): Row => ({ id, label, target })
const exact = (id: string): UiSelector => ({ id, type: 'view' })
const settingAnchor = (value: string, parents = 0): UiSelector => ({
	id: 'settings.row.account', parents: 3, type: 'view',
	descendant: { prop: 'accessibilityId', value, parents, type: 'view' },
})
const settings = (id: string, label: string, semantic = `settings.row.${id}`) => nativeRow(id, label, settingAnchor(semantic))
const message = (id: string, label: string, semantic = id.replaceAll('-', '_')) =>
	nativeRow(id, label, exact(`message.actions.${semantic}`))

function section(id: string, label: string, anchor: UiSelector, rows: Row[]): Group {
	return { id, label, anchor, rows }
}

const parent = (id: string): UiSelector => ({ id, parents: 1, type: 'view' })
const messageActions = {
	id: 'message.actions.reply', fallbackIds: ['message.actions.forward'], type: 'view',
} as const
const dmConversation = { id: 'Close DM', fallbackIds: ['Leave Group'] } as const
const scope = ui.scope
const actionSheet = (anchorIcon: string, secondIcon: string) => scope?.(
	{
		id: 'main-screen', parents: 5, type: 'stack',
		descendant: { prop: 'uri', value: anchorIcon, parents: 7, type: 'sheet' },
	},
	{ descendant: { prop: 'uri', value: secondIcon, parents: 7, type: 'sheet' } },
)
const dmSheet = actionSheet('res://ic_mana_user_minus', 'res://ic_mana_eye')
export const dmActionScroll = scope && dmSheet && scope(dmSheet, {
	descendant: { prop: 'uri', value: 'res://ic_mana_user_minus', parents: 6, type: 'scroll' },
})
const dmAssets: Record<string, string> = {
	'Copy Channel ID': 'res://ic_mana_id',
	'Customise Group': 'res://ic_mana_pencil',
	'Invite Links': 'res://ic_mana_link',
	Profile: 'res://ic_mana_user_circle',
	Pin: 'res://ic_mana_pin',
	'Add to Favourites': 'res://ic_mana_star_outline',
	'Remove from Favourites': 'res://ic_mana_star',
	'Mark as Read': 'res://ic_mana_eye',
	'Mute Conversation': 'res://ic_mana_bell_slash',
	'Unmute Conversation': 'res://ic_mana_bell',
}
const dm = (value: string, parents = 0): UiSelector => {
	const asset = dmAssets[value]
	if (scope && dmSheet && asset) {
		return scope(dmSheet, { descendant: { prop: 'uri', value: asset, parents: parents + 2, type: 'view' } })
	}
	return {
		...dmConversation, parents: 5, type: 'sheet', descendant: { prop: 'accessibilityId', value, parents, type: 'view' },
	}
}
const dmFavorite = (parents = 0): UiSelector => ui.oneOf?.([
	dm('Add to Favourites', parents), dm('Remove from Favourites', parents),
]) ?? dm('Add to Favourites', parents)
const dmPin = (parents = 0): UiSelector => {
	const labels = { id: 'Unpin', fallbackIds: ['Pin'], parents, type: 'view' }
	return scope && dmSheet && ui.oneOf ? ui.oneOf([dm('Pin', parents), labels]) : labels
}
const dmMute = (parents = 0): UiSelector => ui.oneOf?.([
	dm('Mute Conversation', parents), dm('Unmute Conversation', parents),
]) ?? { id: 'Mute Conversation', fallbackIds: ['Unmute Conversation'], parents, type: 'view' }
const dmGroupActions = ui.oneOf?.([dm('Customise Group', 1), dm('Invite Links', 1)]) ?? dm('Invite Links', 1)
const dmConversationGroup = scope && dmSheet
	? scope(dmSheet, { descendant: { prop: 'uri', value: 'res://ic_mana_user_minus', parents: 3, type: 'view' } })
	: { ...dmConversation, parents: 1, type: 'view' }
const groupInviteSheet: UiSelector = {
	id: 'main-screen', parents: 5, type: 'stack',
	descendant: { prop: 'uri', value: 'res://ic_mana_link', parents: 7, type: 'sheet' },
}
const leaveGroup = scope && ui.oneOf
	? ui.oneOf([
		scope(groupInviteSheet, { descendant: { prop: 'uri', value: 'res://ic_mana_user_minus', parents: 2, type: 'view' } }),
		dm('Leave Group'),
	])
	: dm('Leave Group')
const channelSheet = actionSheet('res://ic_mana_channel_notification', 'res://ic_mana_link')
const channelAssets: Record<string, string> = {
	'Add to Favourites': 'res://ic_mana_star_outline',
	'Remove from Favourites': 'res://ic_mana_star',
	Invite: 'res://ic_mana_group_plus',
	'Pin Channel to Top': 'res://ic_mana_pin',
	'Copy Link': 'res://ic_mana_link',
	'Edit Channel': 'res://ic_mana_settings',
	'Duplicate Channel': 'res://ic_mana_copy',
	'Copy Channel ID': 'res://ic_mana_id',
	'Mark as Read': 'res://ic_mana_eye',
	'Notification Settings': 'res://ic_mana_channel_notification',
}
const channel = (value: string, parents = 0): UiSelector => {
	const asset = channelAssets[value]
	if (scope && channelSheet && asset) {
		return scope(channelSheet, { descendant: { prop: 'uri', value: asset, parents: parents + 2, type: 'view' } })
	}
	return {
		id: 'Notification Settings', parents: 5, type: 'sheet', descendant: { prop: 'accessibilityId', value, parents, type: 'view' },
	}
}
const channelFavorite = (parents = 0): UiSelector => ui.oneOf?.([
	channel('Add to Favourites', parents), channel('Remove from Favourites', parents),
]) ?? channel('Add to Favourites', parents)
const channelManagement = ui.oneOf?.([
	channel('Edit Channel', 1),
	channel('Duplicate Channel', 1),
	channel('Copy Channel ID', 1),
]) ?? channel('Copy Channel ID', 1)
const channelMute = scope && channelSheet && ui.oneOf
	? ui.oneOf([
		scope(channelSheet, { descendant: { prop: 'uri', value: 'res://ic_mana_bell_slash', parents: 2, type: 'view' } }),
		scope(channelSheet, { descendant: { prop: 'uri', value: 'res://ic_mana_bell', parents: 2, type: 'view' } }),
	])
	: { id: 'Mute Channel', fallbackIds: ['Unmute Channel'], type: 'view' }
const dmRow = (id: string, label: string) => nativeRow(id, label, dm(label))
const channelRow = (id: string, label: string) => nativeRow(id, label, channel(label))

export const groups: Record<Surface, Group[]> = {
	settings: [
		section('account', 'Account Settings', settingAnchor('settings.row.account', 1), [
			settings('get_nitro', 'Get Nitro', 'Get Nitro'),
			settings('account', 'Account'),
			settings('social', 'Content & Social'),
			settings('privacy', 'Data & Privacy'),
			settings('family_center', 'Family Center', 'Family Center'),
			settings('devices', 'Devices', 'Devices'),
			settings('connections', 'Connected Apps', 'Connected Apps'),
			settings('clips', 'Clips', 'Clips'),
			settings('qr_scanner', 'Scan QR Code', 'Scan QR Code'),
		]),
		section('shop', 'Billing Settings', settingAnchor('Shop', 1), [
			settings('shop', 'Shop', 'Shop'),
			settings('quests', 'Quests', 'Quests'),
			settings('subscriptions', 'My Subscriptions', 'My Subscriptions'),
			settings('boosts', 'Server Boost', 'Server Boost'),
			settings('gift_inventory', 'Gift Inventory', 'Gift Inventory'),
		]),
		section('voice', 'App Settings', settingAnchor('settings.row.appearance', 1), [
			settings('voice', 'Voice & Video', 'Voice & Video'),
			settings('appearance', 'Appearance'),
			settings('accessibility', 'Accessibility'),
			settings('language', 'Language', 'Language'),
			settings('chat', 'Chat', 'Chat'),
			settings('typing_indicator', 'Typing Indicator', 'Typing Indicator'),
			settings('web_browser', 'Web Browser', 'Web Browser'),
			settings('notifications', 'Notifications'),
			settings('app_icon', 'App Icon', 'App Icon'),
			settings('advanced', 'Advanced', 'Advanced'),
		]),
		section('support', 'Support', settingAnchor('Support', 1), [
			settings('support', 'Support', 'Support'),
			settings('debug_logs', 'Upload debug logs to Discord Support', 'Upload debug logs to Discord Support'),
			settings('acknowledgements', 'Acknowledgements', 'Acknowledgements'),
		]),
		section('whats_new', 'What’s New', settingAnchor("What's New", 1), [settings('whats_new', 'What’s New', "What's New")]),
		section('logout', 'Account Actions', settingAnchor('settings.row.logout', 1), [settings('logout', 'Log Out')]),
	],
	message: [
		section('actions:reply', 'Message Actions', { ...messageActions, parents: 1 }, [
			message('edit', 'Edit Message'),
			message('reply', 'Reply'),
			message('forward', 'Forward'),
			message('thread', 'Create Thread', 'create_thread'),
		]),
		section('actions:copy-text', 'More Actions', parent('message.actions.copy_link'), [
			message('copy-text', 'Copy Text'),
			message('mark-unread', 'Mark Unread'),
			message('view-reactions', 'Reactions', 'reactions'),
			message('pin', 'Pin Message'),
			message('unpin', 'Unpin Message'),
			nativeRow('bookmark', 'Save Message', {
				alternatives: [exact('message.actions.bookmark_save'), exact('message.actions.bookmark_remove')],
			}),
			message('reminder', 'Create Reminder', 'reminder_create'),
			message('apps', 'Apps'),
			message('send-dm', 'Message', 'send_dm'),
			message('mention', 'Mention'),
			nativeRow('save-media', 'Save Media', {
				id: 'message.actions.root',
				descendant: { prop: 'uri', value: 'res://ic_mana_download', parents: 2, type: 'view' },
			}),
			message('copy-link', 'Copy Message Link'),
			message('copy-id', 'Copy Message ID'),
		]),
		section('actions:delete', 'Reporting and Deleting', {
			id: 'message.actions.delete', fallbackIds: ['message.actions.report', 'message.actions.report_to_mods'],
			parents: 1, type: 'view',
		}, [
			message('delete', 'Delete Message'),
			message('report', 'Report Message'),
			message('report-to-mods', 'Report to Moderators'),
		]),
	],
	dm: [
		section('actions:profile', 'Conversation', dmConversationGroup, [
			dmRow('profile', 'Profile'), dmRow('close', 'Close DM'), nativeRow('leave-group', 'Leave Group', leaveGroup),
		]),
		section('actions:favorite', 'Favourites', dmFavorite(1), [nativeRow('favorite', 'Add to Favourites', dmFavorite())]),
		section('actions:pin', 'Pinned Conversations', dmPin(1), [nativeRow('unpin', 'Pin or Unpin', dmPin())]),
		section('actions:mark-read', 'Notifications', dmMute(1), [
			dmRow('mark-read', 'Mark as Read'), nativeRow('mute', 'Mute or Unmute Conversation', dmMute()),
		]),
		section('actions:group-invites', 'Group Actions', dmGroupActions, [
			dmRow('customise-group', 'Customise Group'), dmRow('invite-links', 'Invite Links'),
		]),
		section('actions:copy-id', 'Developer', dm('Copy Channel ID', 1), [dmRow('copy-id', 'Copy Channel ID')]),
	],
	channel: [
		section('actions:favorite', 'Favourites', channelFavorite(1), [nativeRow('favorite', 'Add to Favourites', channelFavorite())]),
		section('actions:invite', 'Channel', channel('Copy Link', 1), [
			channelRow('invite', 'Invite'), channelRow('pin', 'Pin Channel to Top'), channelRow('copy-link', 'Copy Link'),
		]),
		section('actions:mark-read', 'Notifications', channel('Notification Settings', 1), [
			channelRow('mark-read', 'Mark as Read'),
			nativeRow('mute', 'Mute or Unmute Channel', channelMute),
			channelRow('notifications', 'Notification Settings'),
		]),
		section('actions:edit', 'Channel Management', channelManagement, [
			channelRow('edit', 'Edit Channel'), channelRow('duplicate', 'Duplicate Channel'), channelRow('copy-id', 'Copy Channel ID'),
		]),
	],
}

export const messageReactionStrip = {
	id: 'message.actions.quick_reaction', family: true, parents: 1, type: 'view',
} as const satisfies UiSelector

export const editorButtons = {
	settings: { from: exact('settings.row.account'), into: parent('settings.row.account') },
	message: { from: messageActions, into: { ...messageActions, parents: 1 } },
	dm: { from: dm('Mark as Read'), into: dm('Mark as Read', 1) },
	channel: { from: channel('Notification Settings'), into: channel('Notification Settings', 1) },
} satisfies Record<Surface, { from: UiSelector; into: UiSelector }>
