import { definePluginSettings, defer, log, net, plugin, storage } from '@sabicord/api'
import { messages } from '@sabicord/discord'
import { BuiltIn, cleanMessage, compile, type RuleSet } from './rules'

/** ClearURLs' official, regularly updated rule list (LGPL-3.0 data, downloaded, not bundled). */
const OfficialRules = 'https://rules2.clearurls.xyz/data.minify.json'
const RefreshAfter = 24 * 60 * 60 * 1000

export default plugin({
	settings: definePluginSettings({
		cleanLinks: { type: 'switch', label: 'Clean links', description: 'Remove tracking parameters from outgoing links', default: true },
	}),
	start({ settings }) {
		let providers = compile(BuiltIn, true)

		// The saved and the official lists load after Discord has started: start must stay quick. Until then the
		// built-in rules apply.
		defer(() => {
			const cached = storage.get('rules') as { fetchedAt: number; set: RuleSet } | undefined
			if (cached?.set?.providers) providers = compile(cached.set, true)
			if (cached && Date.now() - cached.fetchedAt < RefreshAfter) return
			try {
				const set = JSON.parse(net.fetchText(OfficialRules)) as RuleSet
				if (set?.providers) {
					storage.set('rules', { fetchedAt: Date.now(), set })
					providers = compile(set, true)
					log(`ClearURLs rules updated: ${Object.keys(set.providers).length} providers`)
				}
			} catch (error) {
				log(`ClearURLs rules not updated, using ${cached ? 'the saved copy' : 'built-in rules'}: ${error}`)
			}
		})

		messages.onBeforeSend(message => {
			if (settings.cleanLinks) message.content = cleanMessage(message.content, providers)
		})
	},
})
