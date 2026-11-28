import {
	getEmbeddedReply,
	getQuoteContent,
	getQuoteMedia,
	getQuoteStickers,
	quoteText,
} from './content'
import type {
	QuoteAuthor,
	QuoteMedia,
	QuoteMessage,
	QuoterSettings,
} from '../types'

export const CANVAS_CONFIG = {
	width: 1200,
	height: 600,
	quoteAreaWidth: 520,
	quoteAreaX: 640,
	maxContentHeight: 480,
}

const FONT_SIZES = {
	initial: 42,
	minimum: 18,
	decrement: 2,
	lineHeightMultiplier: 1.25,
	authorMultiplier: 0.6,
	usernameMultiplier: 0.45,
	authorMinimum: 22,
	usernameMinimum: 18,
	watermark: 18,
}

const SPACING = {
	authorTop: 60,
	username: 10,
	gradientWidth: 400,
	watermarkPadding: 20,
}

export interface QuotePayload {
	media: QuoteMedia[]
	emojis: string[]
	reply?: {
		media: QuoteMedia[]
		text: string
		displayName: string
		avatarUrl: string
		color: string
		timestamp: string
	}
	quote: string
	displayName: string
	username: string
	authorColor: string
	isBot: boolean
	timestamp: string
	avatarUrl: string
	grayscale: boolean
	showWatermark: boolean
	watermark: string
	quoteFont: string
	canvas: typeof CANVAS_CONFIG
	fonts: typeof FONT_SIZES
	spacing: typeof SPACING
	renderId?: string
}

function normalizeText(text: unknown): string {
	if (!text) return ''
	return String(text)
		.replace(/\r\n?/g, '\n')
		.split('\n')
		.map(line => line.replace(/[^\S\n]+/g, ' ').trim())
		.join('\n')
		.trim()
}

// Custom emojis become private-use characters that the renderer draws as
// images from payload.emojis. Without a list they're removed.
export const EMOJI_BASE = 0xe000

export function fixUpQuote(rawQuote: unknown, emojis?: string[], mentions: Readonly<Record<string, string>> = {}): string {
	let result = String(rawQuote ?? '').replace(
		/<a?:\w+:(\d+)>/g,
		(_, id: string) => {
			if (!emojis) return ''
			let index = emojis.indexOf(id)
			if (index < 0) index = emojis.push(id) - 1
			return String.fromCharCode(EMOJI_BASE + index)
		},
	)
	const mentionMatches = result.match(/<@!?\d+>/g)
	if (!mentionMatches) return normalizeText(result)

	for (const match of mentionMatches) {
		const userId = match.replace(/[<@!>]/g, '')
		const username = mentions[userId]
		if (username) result = result.replace(match, () => `@${username}`)
	}

	return normalizeText(result)
}

function getMessageAuthor(message: QuoteMessage) {
	return message?.author ?? {}
}

function getDisplayName(author: QuoteAuthor): string {
	return author.globalName || author.global_name || author.username || 'Unknown'
}

function getAuthorUsername(author: QuoteAuthor): string {
	return (
		String(author?.username || 'unknown')
			.replace(/[^\w.-]/g, '')
			.slice(0, 32) || 'unknown'
	)
}

function getAvatarUrl(author: QuoteAuthor): string {
	if (author?.avatarUrl) return author.avatarUrl
	if (author?.id && author?.avatar) {
		return `https://cdn.discordapp.com/avatars/${author.id}/${author.avatar}.png?size=512`
	}

	return 'https://cdn.discordapp.com/embed/avatars/0.png?size=512'
}

export function getMessageChannelId(message: QuoteMessage): string | null {
	return (
		message?.channel_id || message?.channelId || message?.channel?.id || null
	)
}

export function buildFileName(message: QuoteMessage): string {
	const content = fixUpQuote(message?.content || '')
	const preview = content.split(' ').filter(Boolean).slice(0, 6).join(' ')
	const safePreview = (preview || 'quote').replace(/[^\w.-]/g, '_').slice(0, 48)
	const username = getAuthorUsername(getMessageAuthor(message))
	return `${safePreview}-${username}.png`
}

function formatTimestamp(message: QuoteMessage): string {
	const value = message.timestamp
	const date =
		value && typeof value === 'object' && 'toDate' in value
			? value.toDate()
			: new Date(value ?? '')
	return Number.isNaN(date.getTime())
		? ''
		: date.toLocaleTimeString([], {
				hour: '2-digit',
				minute: '2-digit',
				hour12: false,
			})
}

export function buildPayload(
	message: QuoteMessage,
	options: QuoterSettings,
	includeReply = false,
	mentions: Readonly<Record<string, string>> = {},
): QuotePayload {
	const author = getMessageAuthor(message)
	const reply =
		options.allowReplies && includeReply ? getEmbeddedReply(message) : undefined
	const replyAuthor = reply && getMessageAuthor(reply)
	const replyMedia = reply
		? [
				...getQuoteStickers(reply),
				...(options.allowMedia ? getQuoteMedia(reply) : []),
			]
		: []
	const attachments = options.allowMedia ? getQuoteMedia(message) : []
	const media = [...getQuoteStickers(message), ...attachments]
	const emojis: string[] = []
	const text = fixUpQuote(getQuoteContent(message, attachments), emojis, mentions)
	return {
		media,
		emojis,
		reply:
			reply && replyAuthor
				? {
						media: replyMedia,
						timestamp: formatTimestamp(reply),
						text:
							fixUpQuote(getQuoteContent(reply, replyMedia), emojis, mentions) ||
							(replyMedia.length
								? ''
								: getQuoteMedia(reply).length
									? '[Media]'
									: '[Message]'),
						displayName: reply.nick || getDisplayName(replyAuthor),
						avatarUrl: getAvatarUrl(replyAuthor),
						color: /^#[\da-f]{6}$/i.test(
							reply.colorString ?? replyAuthor.colorString ?? '',
						)
							? (reply.colorString ?? replyAuthor.colorString)!
							: '#b5bac1',
					}
				: undefined,
		quote: quoteText(text, options.quotationMarks) || ' ',
		displayName: (message.nick || getDisplayName(author)).slice(0, 64),
		authorColor: /^#[\da-f]{6}$/i.test(message.colorString ?? '')
			? message.colorString!
			: '#f2f3f5',
		isBot: Boolean(author.bot),
		timestamp: formatTimestamp(message),
		username: `@${getAuthorUsername(author)}`,
		avatarUrl: getAvatarUrl(author),
		grayscale: Boolean(options.grayscale),
		showWatermark: Boolean(options.showWatermark),
		watermark: String(options.watermark || '').slice(0, 32),
		quoteFont: 'M PLUS Rounded 1c',
		canvas: CANVAS_CONFIG,
		fonts: FONT_SIZES,
		spacing: SPACING,
	}
}
