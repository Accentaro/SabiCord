import { plugin } from '@sabicord/api'
import { navigation } from '@sabicord/discord'
import { IconButton } from '@sabicord/ui/components'
import { GuildBar, YouBar } from '@sabicord/ui/surfaces'

export default plugin({
	start() {
		GuildBar.add(
			<IconButton
				icon="SettingsIcon"
				label="Open Settings"
				template={GuildBar.slots.messages.selector}
				layout={{ accessibilitySelected: false }}
				onPress={() => navigation.open('settings')}
			/>,
			{ after: 'messages' },
		)
		YouBar.patch({ opacity: 0.8 })
	},
})
