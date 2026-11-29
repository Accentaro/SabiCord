import { definePluginSettings, notifications, plugin, toast, ui } from '@sabicord/api'
import { Checkbox, MenuItem, Page, PopupMenu, Radio, SearchInput, TableRow, TableRowGroup, Text, TextInput } from '@sabicord/ui/components'
import { MessageActions } from '@sabicord/ui/surfaces'

const schema = definePluginSettings({
	text: { type: 'hidden', default: '' as string },
	query: { type: 'hidden', default: '' as string },
	checked: { type: 'switch', label: 'Sample checkbox', default: false },
	choice: { type: 'hidden', default: 'First' as string },
})

export default plugin({
	settings: schema,
	start() {
		MessageActions.add({
			label: 'Showcase message action',
			icon: 'StarIcon',
			onPress: ({ messageId }) => toast(messageId ? 'Message context received' : 'Message context unavailable'),
		})
	},
	SettingsComponent({ api: { settings, setSettings } }) {
		const results = ['Composer', 'Channel list', 'Profile'].filter(item =>
			item.toLowerCase().includes(settings.query.toLowerCase()))
		return (
			<Page>
				<TextInput label="Sample text" value={settings.text} maxLength={64}
					onSubmit={text => setSettings({ text })} />
				<Text>Saved text: {settings.text || 'Empty'}</Text>
				<SearchInput label="Filter surfaces" value={settings.query}
					onSubmit={query => setSettings({ query })} />
				<Text>{results.join(', ') || 'No matching surfaces'}</Text>
				<Checkbox label="Sample checkbox" checked={settings.checked}
					onValueChange={checked => setSettings({ checked })} />
				<Radio label="First" checked={settings.choice === 'First'}
					onValueChange={() => setSettings({ choice: 'First' })} />
				<Radio label="Second" checked={settings.choice === 'Second'}
					onValueChange={() => setSettings({ choice: 'Second' })} />
				<TableRowGroup title="Feedback">
					<PopupMenu label="Open popup menu">
						<MenuItem label="Use sample value" onPress={() => setSettings({ text: 'Selected from popup' })} />
						<MenuItem label="Disabled example" disabled onPress={() => {}} />
					</PopupMenu>
					<TableRow label="Show toast" onPress={() => toast('Sabicord API showcase')} />
					<TableRow label="Show notification" onPress={() => {
						if (!notifications.show('Sabicord showcase notification', 'Posted by the showcase plugin.'))
							toast('System notifications are disabled')
					}} />
					<TableRow label="Clear notification" onPress={() => notifications.cancel()} />
					<TableRow label="Open sheet" onPress={() => {
						const dismiss = ui.showSheet({
							title: 'Showcase sheet',
							content: <Page><Text>Hosted by Sabicord’s themed sheet renderer.</Text>
								<TableRow label="Close sheet" onPress={() => dismiss()} />
							</Page>,
						})
					}} />
					<TableRow label="Ask for confirmation" onPress={() => ui.confirm({
						title: 'Showcase confirmation',
						message: 'Confirm to display a toast.',
						onConfirm: () => toast('Confirmed'),
					})} />
				</TableRowGroup>
			</Page>
		)
	},
})
