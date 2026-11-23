import { getAssetByName, navigation, plugin, ui } from '@sabicord/api'
import SettingsComponent, { defaults } from './settings'
import type { Settings } from './settings'

// Port of Benjii's Valenced plugin. Valenced wraps the You bar's notifications button in React; on Sabicord the
// buttons are cloned from it (so they match the theme) and placed after it. Local favorites patched Discord's JS
// favourites store, which Phoenix keeps in Rust, so that part is not ported.
export default plugin<Settings>({
	jsonStorage: { default: defaults },
	SettingsComponent,
	start({ jsonStorage, plugin: info }) {
		const settings = jsonStorage.get()
		if (settings.showFavorites)
			ui.addButton({
				after: 'you_bar_notifications_button',
				icon: getAssetByName('StarIcon'),
				label: 'Favorites',
				onPress: () => {
					if (!navigation.openGuild('@favorites')) info.reportError('Favorites is not on the server list.')
				},
			})
		if (settings.showSettings)
			ui.addButton({
				after: 'you_bar_notifications_button',
				icon: getAssetByName('SettingsIcon'),
				label: 'Settings',
				onPress: () => {
					if (!navigation.openSettings()) info.reportError('Settings could not be opened.')
				},
			})
	},
})
