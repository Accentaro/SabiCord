
export interface QuoterSettings {
	quotationMarks: boolean
	allowMedia: boolean
	allowReplies: boolean
	grayscale: boolean
	showWatermark: boolean
	watermark: string
}
export interface QuoteAuthor {
	id?: string
	colorString?: string
	bot?: boolean
	avatar?: string
	avatarUrl?: string
	username?: string
	globalName?: string
	global_name?: string
}
export interface QuoteMedia {
	url: string
	kind: 'image' | 'video' | 'lottie'
}
export interface MessageAttachment {
	url?: string
	proxy_url?: string
	proxyURL?: string
	content_type?: string
	contentType?: string
	filename?: string
	width?: number
	height?: number
}
export interface MessageEmbed {
	type?: string
	url?: string
	image?: MessageAttachment
	thumbnail?: MessageAttachment
	video?: MessageAttachment
}
export interface StickerItem {
	id: string
	format_type?: number
}
export interface QuoteMessage {
	id?: string
	nick?: string
	colorString?: string
	attachments?: MessageAttachment[]
	embeds?: MessageEmbed[]
	stickerItems?: StickerItem[]
	sticker_items?: StickerItem[]
	referenced_message?: QuoteMessage | null
	referencedMessage?: { message?: QuoteMessage } | QuoteMessage
	messageReference?: {
		message_id?: string
		channel_id?: string
		messageId?: string
		channelId?: string
	}
	message_reference?: { message_id?: string; channel_id?: string }

	timestamp?: string | Date | { toDate(): Date }
	content?: string
	author?: QuoteAuthor
	channel_id?: string
	channelId?: string
	channel?: { id: string }
}
