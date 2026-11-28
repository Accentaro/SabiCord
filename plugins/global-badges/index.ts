import { definePluginSettings, defer, log, net, plugin, storage, toast, ui, user } from '@sabicord/api'
import type { UiElement, UiSelector } from '@sabicord/api'

const services = {
	badgevault: 'BadgeVault', nekocord: 'Nekocord', reviewdb: 'ReviewDB', aero: 'Aero', aliucord: 'Aliucord',
	velocity: 'Velocity', enmity: 'Enmity', paicord: 'Paicord', vencord: 'Vencord', equicord: 'Equicord',
	bunny: 'Bunny', goosemod: 'GooseMod', replugged: 'Replugged', betterdiscord: 'BetterDiscord',
	vendroidenhanced: 'VendroidEnhanced', revenge: 'Revenge', record: 'ReCord',
} as const
const providers = Object.fromEntries(Object.entries(services).map(([id, label]) =>
	[id, { type: 'switch' as const, label, default: true }])) as Record<keyof typeof services, { type: 'switch'; label: string; default: true }>
const schema = definePluginSettings({
	showChat: { type: 'switch', label: 'Show badges in chat', description: 'Beside the author and timestamp', default: false },
	left: { type: 'switch', label: 'Keep badges close to the display name', default: true },
	modStyle: { type: 'choice', label: 'Provider in badge labels', default: 'none', options: [
		{ label: 'None', value: 'none' }, { label: 'Prefix', value: 'prefix' }, { label: 'Suffix', value: 'suffix' },
	] },
	...providers,
})

interface Badge { mod: string; badge: string; tooltip: string }
const memberAvatar: UiSelector = { id: 'profile-scroll', descendant: { prop: 'accessibilityId', value: 'Avatar' } }
// Both profile screens label the name row for accessibility. Styled names can wrap the leading text.
const displayNameRow = {
	type: 'view', withProps: ['on', 'direction', 'accessibilityHint', 'accessibilityLabel', 'gap', 'role'],
	leadingTextProps: ['fontWeight', 'maxLines', 'shrink'],
} as const
const profileName = (id: string): UiSelector => ({ scope: { id, descendant: displayNameRow } })
const ownHeader = profileName('you-scroll')
const memberHeader = profileName('profile-scroll')
const chatAvatar: UiSelector = { id: 'message.avatar', family: true }

export default plugin({
	settings: schema,
	start({ settings, onSettingsChange }) {
		const observeAvatars = ui.observeAvatars
		const watchText = net.watchText
		if (!observeAvatars || !watchText) throw new Error('Update Sabicord to use Global Badges.')
		let feed: Record<string, Badge[]> = {}
		let messages: Record<string, string> = {}
		let member: Record<string, string> = {}
		let ownAvatar: string | undefined
		let stopChat: (() => void) | undefined
		const offsets = new Map<string, number>()
		const mounted = new Map<string, { userId: string; remove: () => void }>()
		function render(reset = false) {
			const wanted = new Map<string, string>()
			const self = ownAvatar ?? user.current()?.id
			if (self) wanted.set('you-scroll', self)
			if (member.Avatar) wanted.set('Avatar', member.Avatar)
			for (const [anchor, id] of Object.entries(messages)) {
				if (anchor.startsWith('message.avatar:')) wanted.set(anchor.replace('message.avatar:', 'message.timestamp:'), id)
			}
			for (const [key, row] of mounted) {
				if (reset || wanted.get(key) !== row.userId) {
					row.remove()
					mounted.delete(key)
					offsets.delete(key)
				}
			}
			for (const [key, id] of wanted) {
				if (mounted.has(key) || !Array.isArray(feed[id])) continue
				const badges = feed[id].filter(b => b && typeof b.badge === 'string' && b.badge.startsWith('https://') &&
					typeof b.tooltip === 'string' && typeof b.mod === 'string' && b.mod !== 'raincord' &&
					(!Object.hasOwn(services, b.mod) || settings[b.mod as keyof typeof services]))
				if (!badges.length) continue
				const chat = key.startsWith('message.timestamp:')
				const limit = chat ? 3 : 8
				const offset = offsets.get(key) ?? 0
				const shown = badges.slice(offset, offset + limit)
				const size = chat ? 14 : 20
				const children: UiElement[] = shown.map(b => {
					const mod = services[b.mod as keyof typeof services] ?? b.mod
					const label = settings.modStyle === 'prefix' ? mod + ' - ' + b.tooltip :
						settings.modStyle === 'suffix' ? b.tooltip + ' - ' + mod : b.tooltip
					return { type: 'image', label, props: { uri: b.badge, width: size, height: size }, onPress: () => toast(label) }
				})
				if (badges.length > limit) children.push({
					type: 'text', label: 'Show next badges', props: {
						text: offset ? 'Next' : '+' + (badges.length - limit), role: 'button',
						color: 0xffffffff, background: 0xff313338, radius: 6, fontSize: 11, padding: [4, 0, 4, 0],
					},
					onPress() {
						const row = mounted.get(key)
						if (row?.userId !== id) return
						offsets.set(key, offset + limit < badges.length ? offset + limit : 0)
						row.remove()
						mounted.delete(key)
						render()
					},
				})
				const target = chat ? key : key === 'Avatar' ? memberHeader : ownHeader
				const remove = ui.add(target, {
					type: 'view', id: chat ? 'sabicord.global-badges.chat' : 'sabicord.global-badges.profile',
					sibling: chat,
					required: key === 'Avatar' ? { from: memberAvatar, prop: 'uri', descendants: true, includes: '/' + id + '/' } : undefined,
					props: {
						direction: 'row', align: 'center', gap: 3, margin: [4, 0, 0, 0],
						...(!chat && !settings.left ? { flex: 1, justify: 'end' } : {}),
					},
					children,
				})
				mounted.set(key, { userId: id, remove })
			}
		}
		const syncChat = () => {
			if (settings.showChat && !stopChat) stopChat = observeAvatars(chatAvatar, users => { messages = users; render() })
			if (!settings.showChat && stopChat) { stopChat(); stopChat = undefined; messages = {} }
		}
		observeAvatars(memberAvatar, users => { member = users; render() })
		observeAvatars('you_bar_profile_button', users => { ownAvatar = users.you_bar_profile_button; render() })
		syncChat()
		onSettingsChange(() => { syncChat(); render(true) })
		defer(() => {
			const cached = storage.get('feed') as { updated: number; users: typeof feed } | undefined
			const interval = 30 * 60_000
			let delay = 0
			if (cached?.users && typeof cached.users === 'object' && !Array.isArray(cached.users)) {
				feed = cached.users
				render(true)
				if (Number.isFinite(cached.updated)) delay = Math.max(0, Math.min(interval, cached.updated + interval - Date.now()))
			}
			watchText('https://badges.equicord.org/users', interval, delay, text => {
				let users
				try { users = JSON.parse(text)?.users } catch { log('Global Badges received invalid JSON.'); return }
				if (!users || typeof users !== 'object' || Array.isArray(users)) return
				feed = users
				render(true)
				storage.set('feed', { updated: Date.now(), users: feed })
			})
		})
	},
})
