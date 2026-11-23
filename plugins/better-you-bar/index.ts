/// <reference types="@sabicord/themes-api" />

// Port of Benjii's Valenced plugin. Valenced wraps the You bar's notifications button in React; on Sabicord the
// buttons are cloned from it (so they match the theme) and placed after it. Local favorites patched Discord's JS
// favourites store, which Phoenix keeps in Rust, so that part is not ported.
export default plugin({
	settings: {
		showFavorites: { type: 'switch', label: 'Favorites', description: 'A shortcut to your Favorites', default: true },
		showSettings: { type: 'switch', label: 'Settings', description: "A shortcut to Discord's Settings", default: true },
	},
	start({ settings, ui, navigation, plugin }) {
		if (settings.showFavorites)
			ui.addButton({
				after: 'you_bar_notifications_button',
				icon: 'StarIcon',
				label: 'Favorites',
				onPress: () => {
					if (!navigation.openGuild('@favorites')) plugin.reportError('Favorites is not on the server list.')
				},
			})
		if (settings.showSettings)
			ui.addButton({
				after: 'you_bar_notifications_button',
				icon: 'SettingsIcon',
				label: 'Settings',
				onPress: () => {
					if (!navigation.openSettings()) plugin.reportError('Settings could not be opened.')
				},
			})
	},
})
