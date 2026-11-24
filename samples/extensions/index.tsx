import { log, plugin } from '@sabicord/api'
import { gateway, stores, user } from '@sabicord/discord'
import { Profile } from '@sabicord/ui/surfaces'

export default plugin({
	start() {
		Profile.addBadge({
			type: 'image',
			id: 'sabicord.profile.sample.badge',
			label: 'Sample profile badge',
			props: {
				uri: 'res://ic_mana_star',
				width: 24,
				height: 24,
				absolute: true,
				paddingBox: true,
				gravity: 'top-start',
				margin: [24, 78, 0, 0],
			},
		})
		Profile.addSection({
			type: 'view',
			id: 'sabicord.profile.sample.section',
			label: 'Sample profile section',
			props: { direction: 'column', height: 64 },
			children: [{ type: 'text', props: { text: 'Sample profile section', fontSize: 16 } }],
		})
		const showCache = () => log(`Cached guild IDs available: ${stores.guildIds().length > 0}`)
		if (user.current()) showCache()
		else gateway.on('READY', showCache)
	},
})
