import { chat, definePluginSettings, ui } from '@sabicord/api'
import type { SettingsProps, SettingsValues } from '@sabicord/api'
import { Page, TableRowGroup, TableSwitchRow } from '@sabicord/ui/components'
import { canEditLayouts, renderEditor } from './editor'

export const schema = definePluginSettings({
	customizeMessageActions: { type: 'switch', label: 'Customize long-press actions', default: false },
	customizeSettings: { type: 'switch', label: 'Customize settings', default: false },
	avatarDecorations: { type: 'switch', label: 'Avatar Decorations', default: true },
	nameplates: { type: 'switch', label: 'Nameplates', default: true },
	profileEffects: { type: 'switch', label: 'Profile Effects', default: true },
	profileFrames: { type: 'switch', label: 'Profile Frames', default: true },
	serverTags: { type: 'switch', label: 'Server Tags', default: true },
	badges: { type: 'switch', label: 'Profile Badges', default: true },
	questDock: { type: 'switch', label: 'Quest Dock', default: true },
	youTabQuestsButton: { type: 'switch', label: 'Hide Quests button', default: true },
	youTabShopButton: { type: 'switch', label: 'Hide Shop button', default: true },
	youTabNitroButton: { type: 'switch', label: 'Hide Nitro button and upsells', default: true },
	youTabOrbsBalance: { type: 'switch', label: 'Hide Orbs balance', default: true },
	wishlist: { type: 'switch', label: 'Wishlist & Board', default: true },
	boostGoal: { type: 'switch', label: 'Boost Goal', default: true },
	channelNameEmojis: { type: 'switch', label: 'Channel Name Emojis', default: false },
	dmActivityCards: { type: 'switch', label: 'DM Activity Cards', default: true },
	displayNameStyles: { type: 'switch', label: 'Display-name Styles', default: true },
	useClassicTypingIndicators: { type: 'switch', label: 'Use classic typing indicators', default: true },
})

export type Settings = SettingsValues<typeof schema>

export const youPageSettings = [
	'youTabQuestsButton',
	'youTabShopButton',
	'youTabNitroButton',
	'youTabOrbsBalance',
] as const

const editorSettings = ['customizeSettings', 'customizeMessageActions'] as const

export default function SettingsComponent({ api: { settings, setSettings }, fromSurface }: SettingsProps<Settings>) {
	const editor = fromSurface === false ? undefined : renderEditor()
	if (editor) return editor
	return (
		<Page>
			{canEditLayouts && <TableRowGroup title="Customize">
				{editorSettings.map(key => (
					<TableSwitchRow label={schema[key].label} value={settings[key]}
						onValueChange={value => setSettings({ [key]: value })} />
				))}
			</TableRowGroup>}
			<TableRowGroup title="You page">
				{youPageSettings.map(key => (
					<TableSwitchRow
						label={schema[key].label}
						value={settings[key]}
						onValueChange={value => setSettings({ [key]: value })}
					/>
				))}
			</TableRowGroup>
			<TableRowGroup title="Quests">
				<TableSwitchRow label="Hide Quest Dock" value={settings.questDock}
					onValueChange={questDock => setSettings({ questDock })} />
			</TableRowGroup>
			{chat.useClassicTypingIndicators && (
				<TableRowGroup title="Chat">
					<TableSwitchRow label={schema.useClassicTypingIndicators.label} value={settings.useClassicTypingIndicators}
						onValueChange={useClassicTypingIndicators => setSettings({ useClassicTypingIndicators })} />
				</TableRowGroup>
			)}
			{(ui.scope || ui.hideAssetAncestors || ui.rewriteText) && (
				<TableRowGroup title="Profile">
					{ui.scope && <TableSwitchRow label="Hide Wishlist & Board"
						value={settings.wishlist} onValueChange={wishlist => setSettings({ wishlist })} />}
					{ui.hideAssetAncestors && <TableSwitchRow label="Hide profile badges" value={settings.badges}
						onValueChange={badges => setSettings({ badges })} />}
					{ui.scope && ui.excludeRulesWhile && <TableSwitchRow label="Hide profile effects" value={settings.profileEffects}
						onValueChange={profileEffects => setSettings({ profileEffects })} />}
					{ui.hideAssetAncestors && ui.excludeRulesWhile && <TableSwitchRow label="Hide profile frames" value={settings.profileFrames}
						onValueChange={profileFrames => setSettings({ profileFrames })} />}
					{ui.hideAssetAncestors && <TableSwitchRow label="Hide avatar decorations" value={settings.avatarDecorations}
						onValueChange={avatarDecorations => setSettings({ avatarDecorations })} />}
					{ui.hideAssetAncestors && <TableSwitchRow label="Hide nameplate artwork" value={settings.nameplates}
						onValueChange={nameplates => setSettings({ nameplates })} />}
					{ui.hideAssetAncestors && <TableSwitchRow label="Hide server tags" value={settings.serverTags}
						onValueChange={serverTags => setSettings({ serverTags })} />}
					{ui.rewriteText && <TableSwitchRow label="Hide display-name fonts and effects" value={settings.displayNameStyles}
						onValueChange={displayNameStyles => setSettings({ displayNameStyles })} />}
				</TableRowGroup>
			)}
			{ui.scope && (
				<TableRowGroup title="Messages">
					<TableSwitchRow label="Hide DM activity cards" value={settings.dmActivityCards}
						onValueChange={dmActivityCards => setSettings({ dmActivityCards })} />
				</TableRowGroup>
			)}
			<TableRowGroup title="Channels">
				<TableSwitchRow label="Hide boost goal" value={settings.boostGoal}
					onValueChange={boostGoal => setSettings({ boostGoal })} />
				{ui.rewriteText && <TableSwitchRow label="Hide channel-name emoji" value={settings.channelNameEmojis}
					onValueChange={channelNameEmojis => setSettings({ channelNameEmojis })} />}
			</TableRowGroup>
		</Page>
	)
}
