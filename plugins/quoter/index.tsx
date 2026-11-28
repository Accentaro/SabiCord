import { definePluginSettings, plugin, ui } from '@sabicord/api'
import { Page, TableRowGroup, TableSwitchRow, TableTextRow } from '@sabicord/ui/components'

const schema = definePluginSettings({
	quotationMarks: { type: 'switch', label: 'Quotation marks', default: false },
	allowMedia: { type: 'switch', label: 'Allow media', default: false },
	allowReplies: { type: 'switch', label: 'Allow replies', default: false },
	grayscale: { type: 'switch', label: 'Grayscale', default: false },
	showWatermark: { type: 'switch', label: 'Show Watermark', default: false },
	watermark: { type: 'hidden', default: '' },
})

export default plugin({
	settings: schema,
	start({ settings, setSettings }) {
		const quote = ui as typeof ui & {
			quoteEnable?(): boolean
			quoteOpen(values: typeof settings, save: typeof setSettings): void
		}
		if (!quote.quoteEnable?.()) throw new Error('Update SabiCord for quote previews.')
		const row = { id: 'message.actions.reply', fallbackIds: ['message.actions.forward', 'message.actions.copy_text'] }
		ui.add({ ...row, parents: 1, type: 'view' }, {
			id: 'sabicord.quoter.quote',
			template: row,
			replaceText: 'Quote',
			label: 'Quote',
			icon: 'res://ic_mana_quote',
			onPress: () => quote.quoteOpen({ ...settings }, setSettings),
		})
	},
	SettingsComponent({ api: { settings, setSettings } }) {
		return <Page><TableRowGroup title="Quoter">
			{(['quotationMarks', 'allowMedia', 'allowReplies', 'grayscale', 'showWatermark'] as const).map(key =>
				<TableSwitchRow label={schema[key].label} value={settings[key]} onValueChange={value => setSettings({ [key]: value })} />
			)}
			{settings.showWatermark && <TableTextRow label="Watermark Text" subLabel={settings.watermark}
				maxLength={32} value={settings.watermark} onValueChange={watermark => setSettings({ watermark })} />}
		</TableRowGroup></Page>
	},
})
