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

export type UiSelector = string | { id: string; parents?: number; path?: readonly number[] }

export type UiReference =
	| { from: UiSelector; prop: string; nonEmpty: true }
	| { from: UiSelector; prop: 'uri'; descendants?: boolean; startsWith?: string; includes?: string; excludes?: string }

export type UiValue =
	| string
	| number
	| boolean
	| null
	| readonly [number, number, number, number]
	| UiReference
	| { when: UiValue; then: UiValue; else: UiValue }
	| { offsetLeft: number | { when: UiValue; then: UiValue; else: UiValue } }

export type UiProps = Record<string, UiValue>

export interface UiPatchOptions {
	slide?: { prop: string; children: readonly (readonly number[])[]; motion: AnimationOptions }
}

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
	id?: string
	label?: string
	required?: UiValue
	visible?: UiValue
	motion?: AnimationOptions
	onPress?(): void
	onLongPress?(): void
} & (
	| { type: 'view' | 'text' | 'stack' | 'image'; children?: readonly UiElement[]; clone?: never; template?: never }
	| { clone: true; icon?: string; type?: never; children?: never; template?: never }
	| { template: UiSelector; icon?: string; type?: never; children?: never; clone?: never }
)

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

export interface DecorationOptions {
	color?: number
	/** A path from `ui.pickImage`. */
	image?: string
	dim?: number
	blur?: number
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
		find(selector: UiSelector): UiNode[]
		patch(selector: UiSelector, props: UiProps, options?: UiPatchOptions): () => void
		hide(selector: UiSelector): () => void
		add(selector: UiSelector, element: UiElement): () => void
		on(selector: UiSelector, event: string, handler: (nodeId: number) => void, options?: { intercept?: boolean }): () => void
		emit(selector: UiSelector, event: 'press' | 'longPress'): boolean
		decorate(selector: UiSelector, options: DecorationOptions): () => void
		addButton(button: ButtonOptions): void
		showColourPicker(colour: number, onSelect: (colour: number) => void): void
		pickImage(options: ImageOptions, onPick: (path: string) => void): void
		deleteImage(path: string): void
	}
}
