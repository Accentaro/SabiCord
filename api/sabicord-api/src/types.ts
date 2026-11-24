import type { ThemesApi } from '../../themes-api/types'

export type DeepPartial<T> = { [K in keyof T]?: T[K] extends object ? DeepPartial<T[K]> : T[K] }

/** What the Plugins page shows for a plugin, and how it reports problems. */
export interface PluginInfo {
	id: string
	manifest: Record<string, unknown>
	reportError(error: unknown): void
}

/** A plugin's saved settings: the plugin's defaults with whatever the user changed. */
export interface JsonStorage<T> {
	get(): T
	/** Merges `patch` into the settings (nested objects merge, everything else replaces), saves them and notifies. */
	set(patch: DeepPartial<T>): void
	/** Called after every `set`; returns a function that removes the listener. */
	subscribe(listener: (value: T) => void): () => void
	/** Valenced's React hook. Settings pages render again after every change, so this is `get`. */
	use(): T
}

export interface Message {
	/** The text about to be sent. Change it to change what is sent. */
	content: string
	channelId: string
	/** True when an existing message is being edited. */
	edit: boolean
	/** `'gif_reply'` is a GIF picked in the GIF picker, before Discord sends it (`channelId` is empty then). */
	location: 'chat_input' | 'gif_reply'
	/** Set to true on a `'gif_reply'` to stop Discord sending it. */
	cancel: boolean
}

export interface PreInitApi {
	themes: ThemesApi
	plugin: PluginInfo
	cleanup(fn: () => void): void
}

export interface StartApi<T> {
	plugin: PluginInfo
	cleanup(fn: () => void): void
	jsonStorage: JsonStorage<T>
}

export interface SettingsProps<T> {
	api: { plugin: PluginInfo; jsonStorage: JsonStorage<T> }
}

/** A node of a settings page, made by the components in `@sabicord/api/components`. */
export interface Element {
	$: string
	props: Record<string, unknown>
	children: Node[]
}
export type Node = Element | string | number | boolean | null | undefined | Node[]

export interface PluginDefinition<T extends object = Record<string, never>> {
	/** Runs before Discord starts; theme plugins register their themes and packs here. */
	preInit?(api: PreInitApi): void
	/** The plugin's settings with their defaults. Saved per plugin and kept across updates. */
	jsonStorage?: { default: T }
	/** The page behind "Tap for settings" on the Plugins page. Runs again after every change on it. */
	SettingsComponent?(props: SettingsProps<T>): Node
	/** Runs at launch, before Discord builds its first screen: keep it quick and use `defer` for slow work. */
	start?(api: StartApi<T>): void
}

export interface ButtonOptions {
	/** Semantic id of the node the button is placed after, and copied from, so it looks the same. */
	after: string
	/** A name from `getAssetByName`. */
	icon: string
	label: string
	onPress(): void
}

export type UiProps = Record<string, string | number | boolean | null>

export interface UiNode {
	id: number
	type: string
	parent: number
	semanticId: string | null
	/** Value tags keyed by property name. */
	props: Record<string, number>
}

export type UiElement = {
	props?: UiProps
	label?: string
	onPress?(): void
} & ({ type: 'view' | 'text' | 'stack' | 'image'; clone?: never } | { clone: true; icon?: string; type?: never })

export interface ImageOptions {
	/**
	 * The user crops the picked image to the shape of maxWidth x maxHeight (move, zoom, rotate), and it is saved no
	 * larger than this many pixels.
	 */
	maxWidth: number
	maxHeight: number
}

/** How Discord's own animations ease: `standard` is the Material curve it uses for most movement. */
export type Easing = 'standard' | 'decelerate' | 'accelerate' | 'linear'

export interface AnimationOptions {
	/** In milliseconds. 0 shows the change at once. */
	duration: number
	easing: Easing
}

export interface ChatboxOptions {
	/** Your avatar at the left of the chat box. */
	avatar: {
		show: boolean
		status: boolean
		collapseWhileTyping: boolean
		/** How the avatar fades out and back when it collapses. Omit it for no animation. */
		animation?: AnimationOptions
	}
	/** What the chat box is drawn on. `image` is a path from `ui.pickImage`. */
	background:
		| { kind: 'none' }
		| { kind: 'colour'; colour: number; dim: number }
		| { kind: 'image'; image: string; dim: number; blur: number }
}

/** What the runtime gives each plugin; `@sabicord/api` re-exports its parts. */
export interface Host {
	info: PluginInfo
	cleanup(fn: () => void): void
	storage: { get(key: string): unknown; set(key: string, value: unknown): void }
	net: { fetchText(url: string): string }
	log(message: unknown): void
	defer(fn: () => void): void
	messages: { onBeforeSend(handler: (message: Message) => void): () => void }
	chat: { insertText(text: string): boolean }
	navigation: { openGuild(guild: string): boolean; openSettings(): boolean }
	ui: {
		find(selector: string): UiNode[]
		patch(selector: string, props: UiProps): () => void
		hide(selector: string): () => void
		add(selector: string, element: UiElement): () => void
		on(selector: string, event: string, handler: (nodeId: number) => void, options?: { intercept?: boolean }): () => void
		addButton(button: ButtonOptions): void
		showColourPicker(colour: number, onSelect: (colour: number) => void): void
		pickImage(options: ImageOptions, onPick: (path: string) => void): void
		deleteImage(path: string): void
	}
	chatbox: { configure(options: ChatboxOptions | null): void }
}
