export const platforms = [
	{
		id: 'youtube', label: 'YouTube',
		link: /^(?:(?:www\.|m\.)?youtube\.com\/(?:(?:shorts|live)\/[\w-]+|watch\?(?:[^#\s]*&)?v=[\w-]+)|youtu\.be\/[\w-]+)/i,
		providers: { Koutube: 'koutube.com' },
	},
	{
		id: 'twitter', label: 'Twitter / X',
		link: /^(?:(?:mobile|www)\.)?(?:twitter|x)\.com\/(?:\w+|i\/web)\/status\/\d+/i,
		providers: { FxEmbed: 'fxtwitter.com', BetterTwitFix: 'vxtwitter.com' },
	},
	{
		id: 'tiktok', label: 'TikTok',
		link: /^(?:(?:www\.)?tiktok\.com\/(?:@[\w.]+\/(?:video|photo)\/\d+|t\/\w+)|(?:vm|vt)\.tiktok\.com\/\w+)/i,
		providers: { fxTikTok: 'tnktok.com', KKTikTok: 'kktiktok.com' },
	},
	{
		id: 'instagram', label: 'Instagram',
		link: /^(?:www\.)?instagram\.com\/(?:p|reels?)\/[\w-]+/i,
		providers: { InstaFix: 'eeinstagram.com', KKInstagram: 'kkinstagram.com' },
	},
	{
		id: 'reddit', label: 'Reddit',
		link: /^(?:(?:old|www)\.)?reddit\.com\/(?:r|user)\/\w+\/(?:comments|s)\/\w+/i,
		providers: { FixReddit: 'fxreddit.seria.moe', vxReddit: 'vxreddit.com' },
	},
] as const

type Preferences = Readonly<Record<(typeof platforms)[number]['id'], string>>

export function replaceLinks(content: string, settings: Preferences) {
	// Consume code, suppressed embeds and entire URLs so a URL inside another URL stays intact.
	return content.replace(/(`+)[\s\S]*?\1|<https?:\/\/[^\s<>]+>|\b(https?:\/\/)([^\s<>`|]+)/gi, (token, _code, scheme?: string, address?: string) => {
		if (!scheme || !address) return token
		const platform = platforms.find(item => item.link.test(address))
		if (!platform) return token
		const domains: Readonly<Record<string, string>> = platform.providers
		const choice = settings[platform.id]
		if (!Object.hasOwn(domains, choice)) return token
		const slash = address.indexOf('/')
		const host = address.slice(0, slash).toLowerCase()
		let replacement = domains[choice]
		if (host === 'youtu.be') replacement = 'koutu.be'
		if (host === 'vm.tiktok.com' || host === 'vt.tiktok.com') replacement = host.slice(0, 3) + replacement
		return scheme + replacement + address.slice(slash)
	})
}
