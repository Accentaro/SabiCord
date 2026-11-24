import { log, plugin } from '@sabicord/api'
import { IconButton } from '@sabicord/ui/components'
import { GuildBar, YouBar } from '@sabicord/ui/surfaces'

export default plugin({
	start() {
		GuildBar.add(
			<IconButton
				icon="StarIcon"
				label="Surface sample"
				layout={{ absolute: true, paddingBox: true, gravity: 'top-start', margin: [18, 120, 0, 0] }}
				onPress={() => log('GuildBar sample pressed')}
			/>,
		)
		YouBar.patch({ opacity: 0.8 })
	},
})
