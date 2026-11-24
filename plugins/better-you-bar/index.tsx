import { definePluginSettings, plugin } from '@sabicord/api'
import { navigation } from '@sabicord/discord'
import { IconButton } from '@sabicord/ui/components'
import { YouBar } from '@sabicord/ui/surfaces'

// Port of Benjii's Valenced plugin. Valenced wraps the You bar's notifications button in React; on Sabicord the
// buttons are cloned from it (so they match the theme) and placed after it. Local favorites patched Discord's JS
// favourites store, which Phoenix keeps in Rust, so that part is not ported.
export default plugin({
	settings: definePluginSettings({
		showFavorites: { type: 'switch', label: 'Favorites', description: 'A shortcut to your Favorites', icon: 'StarIcon', default: true },
		showSettings: { type: 'switch', label: 'Settings', description: "A shortcut to Discord's Settings", icon: 'SettingsIcon', default: true },
	}),
	start({ settings, onSettingsChange, plugin: info }) {
		const buttons: (() => void)[] = []
		const refresh = () => {
			for (const remove of buttons.splice(0)) remove()
			if (settings.showFavorites)
				buttons.push(YouBar.add(
					<IconButton icon="StarIcon" label="Favorites" onPress={() => {
						if (!navigation.open('@favorites')) info.reportError('Favorites is not on the server list.')
					}} />,
					{ after: 'notifications' },
				))
			if (settings.showSettings)
				buttons.push(YouBar.add(
					<IconButton icon="SettingsIcon" label="Settings" onPress={() => {
						if (!navigation.open('settings')) info.reportError('Settings could not be opened.')
					}} />,
					{ after: 'notifications' },
				))
		}
		refresh()
		onSettingsChange(refresh)
	},
})
