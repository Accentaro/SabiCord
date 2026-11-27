import { definePluginSettings, plugin } from '@sabicord/api'
import { messages } from '@sabicord/discord'
import { Page, TableRadioGroup, TableRadioRow, TableRow, TableRowGroup } from '@sabicord/ui/components'
import { platforms, replaceLinks } from './providers'

const schema = definePluginSettings({
	platform: { type: 'hidden', default: 'youtube' },
	youtube: { type: 'hidden', default: '' },
	twitter: { type: 'hidden', default: 'FxEmbed' },
	tiktok: { type: 'hidden', default: 'fxTikTok' },
	instagram: { type: 'hidden', default: 'InstaFix' },
	reddit: { type: 'hidden', default: 'FixReddit' },
})

let expanded = false

export default plugin({
	settings: schema,
	SettingsComponent({ api: { settings, setSettings } }) {
		const platform = platforms.find(item => item.id === settings.platform) ?? platforms[0]
		return (
			<Page>
				<TableRowGroup title="Platform">
					<TableRow label={`${platform.label}  ${expanded ? '▴' : '▾'}`} onPress={() => { expanded = !expanded }} />
					{expanded && platforms.filter(item => item !== platform).map(item =>
						<TableRow label={item.label} onPress={() => {
							expanded = false
							setSettings({ platform: item.id })
						}} />
					)}
				</TableRowGroup>
				<TableRadioGroup title="Embed provider" value={settings[platform.id]} onChange={value => setSettings({ [platform.id]: value })}>
					<TableRadioRow label="Original link" value="" />
					{Object.entries(platform.providers).map(([label, domain]) =>
						<TableRadioRow label={label} subLabel={domain} value={label} />
					)}
				</TableRadioGroup>
			</Page>
		)
	},
	start({ settings }) {
		messages.onBeforeSend(message => {
			if (message.location === 'chat_input') message.content = replaceLinks(message.content, settings)
		})
	},
})
