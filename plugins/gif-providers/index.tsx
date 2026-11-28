import { chat, clipboard, definePluginSettings, getAssetByName, plugin, toast, ui } from '@sabicord/api'
import type { SettingsProps, SettingsValues } from '@sabicord/api'
import { Page, TableRadioGroup, TableRadioRow, TableRow, TableRowGroup, TableSwitchRow } from '@sabicord/ui/components'

const schema = definePluginSettings({
	klipy: { type: 'switch', label: 'Klipy', default: true },
	giphy: { type: 'switch', label: 'Giphy', default: false },
	tenor: { type: 'switch', label: 'Tenor', default: false },
	giphyKey: { type: 'hidden', default: '' },
	quality: {
		type: 'choice', label: 'GIF quality', options: [
			{ label: 'High', value: 'high' },
			{ label: 'Medium', value: 'medium' },
			{ label: 'Low', value: 'low' },
		], default: 'medium',
	},
})
type Settings = SettingsValues<typeof schema>
const providers = ['klipy', 'giphy', 'tenor'] as const
const tenorKeyboardKey = '3Z0688EVWYKH'
const picker = 'expression.search'
const gifSearch = { id: picker, descendant: { prop: 'placeholder', includes: 'Klipy', type: 'input' } } as const
const white = { $argb: 0xffffffff } as unknown as number
const translucentBlack = { $argb: 0xb3000000 } as unknown as number

const { configureGifProviders } = chat as typeof chat & {
	configureGifProviders?(settings: Settings & { tenorKey: string }): void
}

function SettingsComponent({ api: { settings, setSettings } }: SettingsProps<Settings>) {
	return (
		<Page>
			<TableRowGroup title="GIF providers">
				{providers.map(provider => (
					<TableSwitchRow label={schema[provider].label} value={settings[provider]} onValueChange={value => {
						if (value && provider === 'giphy' && !settings.giphyKey) {
							toast(`Paste a ${schema[provider].label} API key first.`)
							return
						}
						if (value || providers.some(other => other !== provider && settings[other]))
							setSettings({ [provider]: value })
					}} />
				))}
				<TableRow label="Paste Giphy API key" subLabel={settings.giphyKey ? 'Key saved' : undefined} onPress={() => {
					const key = clipboard.readText()?.trim()
					if (!key || !/^[A-Za-z0-9]{8,64}$/.test(key)) {
						toast('Copy a valid Giphy API key first.')
						return
					}
					setSettings({ giphyKey: key })
				}} />
			</TableRowGroup>
			<TableRadioGroup title="GIF quality" value={settings.quality} onChange={(quality: Settings['quality']) => setSettings({ quality })}>
				<TableRadioRow label="High" value="high" />
				<TableRadioRow label="Medium" value="medium" />
				<TableRadioRow label="Low" value="low" />
			</TableRadioGroup>
		</Page>
	)
}

export default plugin({
	settings: schema,
	SettingsComponent,
	start({ settings, setSettings, onSettingsChange, cleanup, plugin: info }) {
		const configure = configureGifProviders
		const open = ui.openSettings
		if (!configure || !open) {
			const message = 'GIF Providers needs the matching Sabicord host.'
			toast(message)
			info.reportError(message)
			return
		}
		const missingGiphyKey = settings.giphy && !settings.giphyKey
		let removePlaceholder = () => {}
		const apply = (settings: Settings) => {
			configure({ ...settings, tenorKey: tenorKeyboardKey })
			removePlaceholder()
			const names = providers.filter(provider => settings[provider]).map(provider => schema[provider].label)
			removePlaceholder = ui.patch(gifSearch, { placeholder: 'Search ' + names.join(', ') })
		}
		if (missingGiphyKey || !providers.some(provider => settings[provider])) {
			const repaired = { giphy: false, klipy: settings.klipy || !settings.tenor }
			apply({ ...settings, ...repaired })
			setSettings(repaired)
			if (missingGiphyKey) toast('Paste your Giphy API key in GIF Providers settings to re-enable Giphy.')
		} else {
			apply(settings)
		}
		onSettingsChange(apply)
		cleanup(() => removePlaceholder())
		const anchor = { scope: gifSearch, parents: 1 }
		ui.add(anchor, {
			type: 'view',
			id: 'sabicord.gif-providers.select',
			label: 'GIF providers',
			props: { width: 40, height: 40, role: 'button', align: 'center', justify: 'center' },
			children: [{ type: 'image', props: { uri: getAssetByName('ChevronSmallDownIcon'), width: 20, height: 20 } }],
			onPress: () => open(picker),
		})
		for (const [label, includes] of [['Klipy', 'static.klipy.com/'], ['Giphy', '.giphy.com/'], ['Tenor', '.tenor.com/']]) {
			const tiles = { scope: gifSearch, parents: 7, descendant: { prop: 'uri', includes, parents: 1, type: 'stack' } } as const
			ui.add(tiles, {
				type: 'text',
				props: {
					absolute: true, gravity: 'bottom-start', margin: [5, 0, 0, 5], padding: [5, 2, 5, 2],
					text: label, fontSize: 10, color: white, background: translucentBlack,
					radius: 8, pointerEvents: 'none', accessibilityHidden: true,
				},
			})
		}
	},
})
