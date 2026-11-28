/**
 * Link cleaning with ClearURLs' rule format (https://docs.clearurls.xyz/latest/specs/rules/): providers match a URL
 * and list query parameters to remove (`rules`, `referralMarketing`), patterns to cut from the whole URL (`rawRules`),
 * URLs to leave alone (`exceptions`) and redirect wrappers to unwrap (`redirections`).
 */
export interface Provider {
	urlPattern: string
	completeProvider?: boolean
	rules?: string[]
	rawRules?: string[]
	referralMarketing?: string[]
	exceptions?: string[]
	redirections?: string[]
	forceRedirection?: boolean
}

export interface RuleSet {
	providers: Record<string, Provider>
}

interface Compiled {
	url: RegExp
	complete: boolean
	parameters: RegExp[]
	raw: RegExp[]
	exceptions: RegExp[]
	redirections: RegExp[]
}

function serviceDomain(domains: string): string {
	return `^https?://(?:[a-z0-9-]+\\.)*(?:${domains})(?::\\d+)?(?=[/?#]|$)`
}

const GoogleDomain = serviceDomain('google\\.(?:com|cat|(?:(?:com|co)\\.)?[a-z]{2})')

/** Our own fallback rules, used until the official list has been downloaded. */
export const BuiltIn: RuleSet = {
	providers: {
		global: {
			urlPattern: '.*',
			rules: [
				'utm_[a-z_]+', 'ga_[a-z_]+', 'gclid', 'gclsrc', 'gbraid', 'wbraid', 'dclid', 'gad_source', 'fbclid', 'msclkid',
				'yclid', 'ttclid', 'twclid', 'igshid', 'igsh', 'mc_cid', 'mc_eid', 'mkt_tok', '_hsenc', '_hsmi', '__hstc',
				'__hssc', '__hsfp', 'hsCtaTracking', '_openstat', 'oly_anon_id', 'oly_enc_id', 'rb_clickid', 's_cid',
				'vero_conv', 'vero_id', 'wickedid', 'srsltid', 'epik', '_ga', '_gl', 'mbid', 'trk', 'trkCampaign', 'sc_cid',
			],
		},
		youtube: { urlPattern: serviceDomain('youtube\\.com|youtu\\.be'), rules: ['si', 'feature', 'pp', 'embeds_referring_euri', 'source_ve_path'] },
		spotify: { urlPattern: serviceDomain('spotify\\.com'), rules: ['si', 'context', 'nd', 'dl_branch'] },
		twitter: { urlPattern: serviceDomain('twitter\\.com|x\\.com'), rules: ['s', 't', 'ref_src', 'ref_url'] },
		instagram: { urlPattern: serviceDomain('instagram\\.com'), rules: ['igsh', 'igshid', 'img_index'] },
		tiktok: {
			urlPattern: serviceDomain('tiktok\\.com'),
			rules: ['_r', '_t', 'is_from_webapp', 'is_copy_url', 'sender_device', 'sender_web_id', 'share_[a-z_]+', 'u_code', 'tt_from', 'refer', 'enter_from'],
		},
		reddit: { urlPattern: serviceDomain('reddit\\.com'), rules: ['share_id', 'rdt', 'ref', 'ref_source', 'context'] },
		amazon: {
			urlPattern: serviceDomain('amazon\\.(?:com|(?:(?:com|co)\\.)?[a-z]{2})'),
			rules: ['pd_rd_[a-z]+', 'pf_rd_[a-z]+', 'ref_', 'qid', 'sr', 'psc', 'content-id', 'linkCode', 'creativeASIN', '_encoding', 'smid', 'dib', 'dib_tag', 'crid', 'sprefix'],
			rawRules: ['/ref=[^/?]*'],
		},
		google: {
			urlPattern: GoogleDomain,
			rules: ['ved', 'ei', 'sei', 'gws_rd', 'oq', 'sca_esv', 'sxsrf', 'uact', 'sourceid', 'iflsig', 'bih', 'biw', 'dpr', 'aqs'],
			redirections: [GoogleDomain + '/url\\?(?:.*?&)?(?:q|url)=([^&]+)'],
		},
		facebook: {
			urlPattern: serviceDomain('facebook\\.com'),
			rules: ['mibextid', 'rdid', 'share_url', 'ref', 'refsrc', 'hc_ref'],
			redirections: ['^https?://l[a-z]?\\.facebook\\.com/l\\.php\\?(?:.*?&)?u=([^&]+)'],
		},
	},
}

export function compile(set: RuleSet, referralMarketing: boolean): Compiled[] {
	const regex = (source: string, flags = 'i') => {
		try {
			return new RegExp(source, flags)
		} catch {
			return undefined
		}
	}
	const all = (sources: string[] | undefined, wrap: (s: string) => string, flags?: string) =>
		(sources ?? []).map(s => regex(wrap(s), flags)).filter((r): r is RegExp => r !== undefined)
	const compiled: Compiled[] = []
	for (const provider of Object.values(set.providers ?? {})) {
		const url = regex(provider.urlPattern)
		if (!url) continue
		compiled.push({
			url,
			complete: provider.completeProvider === true,
			parameters: all([...(provider.rules ?? []), ...(referralMarketing ? provider.referralMarketing ?? [] : [])], s => `^(?:${s})$`),
			raw: all(provider.rawRules, s => s, 'gi'),
			exceptions: all(provider.exceptions, s => s),
			redirections: all(provider.redirections, s => s),
		})
	}
	return compiled
}

/** Removes tracking from one URL. Unknown or blocked-only URLs come back unchanged. */
export function cleanUrl(input: string, providers: Compiled[]): string {
	let url = input
	for (let round = 0; round < 5; round++) {
		let redirected = false
		for (const provider of providers) {
			if (!provider.url.test(url) || provider.complete || provider.exceptions.some(e => e.test(url))) continue
			for (const redirection of provider.redirections) {
				const match = redirection.exec(url)
				if (match?.[1]) {
					try {
						url = decodeURIComponent(match[1])
						redirected = true
					} catch {}
					break
				}
			}
			if (redirected) break
			for (const raw of provider.raw) url = url.replace(raw, '')
			url = removeParameters(url, provider.parameters)
		}
		if (!redirected) return url
	}
	return url
}

/** Drops query and fragment parameters whose name matches, keeping everything else byte for byte. */
function removeParameters(url: string, rules: RegExp[]): string {
	if (!rules.length) return url
	const hashAt = url.indexOf('#')
	const beforeHash = hashAt < 0 ? url : url.slice(0, hashAt)
	let hash = hashAt < 0 ? '' : url.slice(hashAt)
	const queryAt = beforeHash.indexOf('?')
	let base = queryAt < 0 ? beforeHash : beforeHash.slice(0, queryAt)
	const query = queryAt < 0 ? '' : beforeHash.slice(queryAt + 1)
	const keep = (part: string) => {
		const name = part.split('=')[0]
		let decoded = name
		try {
			decoded = decodeURIComponent(name)
		} catch {}
		return part !== '' && !rules.some(rule => rule.test(decoded))
	}
	const kept = query.split('&').filter(keep)
	if (hash.includes('=')) {
		const fragment = hash.slice(1).split('&').filter(keep)
		hash = fragment.length ? `#${fragment.join('&')}` : ''
	}
	if (base.endsWith('?')) base = base.slice(0, -1)
	return base + (kept.length ? `?${kept.join('&')}` : '') + hash
}

/** Every http(s) link in a message, cleaned. Trailing punctuation that is not part of the link stays outside it. */
export function cleanMessage(content: string, providers: Compiled[]): string {
	return content.replace(/https?:\/\/[^\s<>"]+/gi, link => {
		let end = link.length
		while (end > 0 && '.,!?;:\'"'.includes(link[end - 1]!)) end--
		// A closing parenthesis belongs to the link only when the link opened one (Wikipedia-style URLs).
		while (end > 0 && link[end - 1] === ')' && (link.slice(0, end).split('(').length <= link.slice(0, end).split(')').length - 1)) end--
		return cleanUrl(link.slice(0, end), providers) + link.slice(end)
	})
}
