import { Page, TableRowGroup, TableSwitchRow, Text } from '@sabicord/api/components'
import type { SettingsProps } from '@sabicord/api'

export interface Settings {
	showFavorites: boolean
	showSettings: boolean
}

export const defaults: Settings = { showFavorites: true, showSettings: true }

export default function SettingsComponent({ api: { jsonStorage } }: SettingsProps<Settings>) {
	const settings = jsonStorage.get()
	return (
		<Page>
			<Text color="text-feedback-critical" variant="text-md/semibold" align="center">
				Changes are only applied when you restart the app
			</Text>
			<TableRowGroup title="You bar buttons">
				<TableSwitchRow
					icon="StarIcon"
					label="Favorites"
					subLabel="A shortcut to your Favorites"
					value={settings.showFavorites}
					onValueChange={showFavorites => jsonStorage.set({ showFavorites })}
				/>
				<TableSwitchRow
					icon="SettingsIcon"
					label="Settings"
					subLabel="A shortcut to Discord's Settings"
					value={settings.showSettings}
					onValueChange={showSettings => jsonStorage.set({ showSettings })}
				/>
			</TableRowGroup>
		</Page>
	)
}
