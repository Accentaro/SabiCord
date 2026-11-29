import type { ThemesApi } from '../../themes-api/types'
import type { PhoenixProps, ScalarProperty } from './generated/props'

/** What the Plugins page shows for a plugin, and how it reports problems. */
export interface PluginInfo {
	id: string
	manifest: Record<string, unknown>
	reportError(error: unknown): void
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

export interface MessageAction {
	label: string
	icon?: string
	onPress(context: Readonly<{ messageId: string | null }>): void
}

export interface CurrentUser {
	id: string
	username: string
	global_name?: string | null
	avatar?: string | null
	discriminator?: string
	bot?: boolean
}

export type NavigationTarget = 'settings' | '@favorites' | `users/${string}` | `guilds/${string}` | `channels/${string}`

export interface PreInitApi {
	themes: ThemesApi
	plugin: PluginInfo
	cleanup(fn: () => void): void
}

interface SettingBase {
	label: string
	description?: string
	icon?: string
}

type SettingField =
	| (SettingBase & { type: 'switch'; default: boolean })
	| (SettingBase & { type: 'slider'; default: number; min?: number; max?: number; step?: number; display?: 'percent' | 'number'; unit?: string })
	| (SettingBase & { type: 'choice'; default: string; options: readonly { label: string; value: string }[] })
	| { type: 'hidden'; default: string | number }

export type SettingsSchema = Record<string, SettingField>
export type SettingsValues<S extends SettingsSchema> = {
	-readonly [K in keyof S]:
		S[K] extends { type: 'switch' } ? boolean
		: S[K] extends { type: 'choice'; options: readonly { value: infer V }[] } ? V
		: S[K]['default'] extends number ? number
		: string
}

export interface SettingsControls<T> {
	settings: Readonly<T>
	setSettings(patch: Partial<T>): void
	onSettingsChange(listener: (settings: T) => void): () => void
}

export interface StartApi<T> extends SettingsControls<T> {
	plugin: PluginInfo
	cleanup(fn: () => void): void
}

export interface SettingsProps<T> {
	/** Whether the settings sheet was opened through `ui.openSettings`. Older hosts omit this. */
	fromSurface?: boolean
	api: SettingsControls<T> & { plugin: PluginInfo }
}

/** A node of a settings page, made by the components in `@sabicord/api/components`. */
export interface Element {
	$: string
	props: Record<string, unknown>
	children: Node[]
	native?: UiElement
}
export type Node = Element | string | number | boolean | null | undefined | Node[]

export interface PluginDefinition<S extends SettingsSchema = Record<string, never>> {
	/** Runs before Discord starts; theme plugins register their themes and packs here. */
	preInit?(api: PreInitApi): void
	/** The plugin's settings with their defaults. Saved per plugin and kept across updates. */
	settings?: S
	/** The page behind "Tap for settings" on the Plugins page. Runs again after every change on it. */
	SettingsComponent?(props: SettingsProps<SettingsValues<S>>): Node
	/** Runs at launch, before Discord builds its first screen: keep it quick and use `defer` for slow work. */
	start?(api: StartApi<SettingsValues<S>>): void
}

export interface ButtonOptions {
	/** Semantic id of the node the button is placed after, and copied from, so it looks the same. */
	after: string
	/** A name from `getAssetByName`. */
	icon: string
	label: string
	onPress(): void
}

export type UiSelector = string | (UiRelativeSelector & (
	| {
		id: string
		/** Try these anchors in order if the primary semantic ID is absent. */
		fallbackIds?: readonly string[]
		/** Match semantic IDs whose colon-delimited family is `id`, such as `navigation.channel:123`. */
		family?: true
	}
	| { scope: UiSelector }
	| { alternatives: readonly UiSelector[] }
))

export type UiRelativeSelector = {
	parents?: number
	path?: readonly number[]
	/** Require this child path on the original semantic anchor. */
	requirePath?: readonly number[]
	/** Select the previous sibling after following parents and path. */
	previousSibling?: boolean
	/** Require the anchor to be under this semantic accessibility ID. */
	within?: string
	/** Require the anchor's native accessibility selection state. */
	selected?: boolean
	type?: string
	/** Refine the anchor to a descendant by property value or by the structure of a native text row. */
	descendant?: {
		parents?: number
		type?: string
	} & (
		| { prop: 'uri' | 'accessibilityId' | 'accessibilityLabel' | 'text' | 'placeholder'; value: string; includes?: never }
		| { prop: 'uri' | 'placeholder'; includes: string; value?: never }
		| { prop: 'timeline'; value: 'present'; includes?: never }
		| { prop: 'accessibilitySelected'; value: 'true' | 'false'; includes?: never }
	) | { type: 'view'; withProps: readonly string[]; leadingTextProps: readonly string[] }
}

export type UiReference =
	| { from: UiSelector; prop: string; nonEmpty: true }
	| { from: UiSelector; prop: 'uri'; descendants?: boolean; startsWith?: string; includes?: string; excludes?: string }

type UiExpression =
	| UiReference
	| { when: UiValue; then: UiValue; else: UiValue }
	| { offsetLeft: number | { when: UiValue; then: UiValue; else: UiValue } }

export type UiValue = ScalarProperty | UiExpression
export type UiProps = { [K in keyof PhoenixProps]?: PhoenixProps[K] | UiExpression | null }

export interface UiTextRewrite {
	/** ICU Unicode sets. A match removes the whole grapheme. */
	removeLeading?: string
	removeContaining?: string
	/** Trim these characters from the edges after removal. Keep the original if only they remain. */
	trim?: string
	/** Rewrite this text node's original title within a surrounding label. A relative path starts at the target. */
	source?: ({ path: readonly number[] } | { selector: UiSelector }) & {
		at: 'prefix' | 'suffix'
		/** If the preferred edge does not match, rewrite a unique occurrence elsewhere in the label. */
		allowInterior?: boolean
	}
}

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
	sibling?: boolean
	visible?: UiValue
	motion?: AnimationOptions
	control?: {
		component: 'TableSwitchRow' | 'TableSliderRow'
		props: Record<string, unknown>
		onValueChange(value: never): void
	}
	onPress?(): void
	onLongPress?(): void
} & (
	| { type: 'view' | 'text' | 'stack' | 'image'; children?: readonly UiElement[]; clone?: never; template?: never }
	| { clone: true; icon?: string; type?: never; children?: never; template?: never }
	| { template: UiSelector; icon?: string; replaceText?: string; type?: never; children?: never; clone?: never }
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
	opacity?: number
}

/** What the runtime gives each plugin; `@sabicord/api` re-exports its parts. */
export interface Host {
	info: PluginInfo
	cleanup(fn: () => void): void
	storage: { get(key: string): unknown; set(key: string, value: unknown): void }
	net: {
		fetchText(url: string): string
		/** Refresh an HTTPS feed off the plugin thread. Intervals and initial delay are milliseconds. */
		watchText?(url: string, interval: number, delay: number, listener: (text: string) => void): () => void
	}
	log(message: unknown): void
	defer(fn: () => void): void
	messages: { onBeforeSend(handler: (message: Message) => void): () => void }
	chat: {
		insertText(text: string): boolean
		/** Ask Phoenix to render its classic presentation on subsequent incoming typing events. */
		useClassicTypingIndicators?(): () => void
	}
	gateway: { on(event: string, handler: (data: unknown) => void): () => void }
	user: { current(): Readonly<CurrentUser> | null }
	stores: { guildIds(): readonly string[] }
	navigation: { open(target: NavigationTarget): boolean }
	commands: { register(name: string, handler: (argumentsText: string) => void): () => void }
	toast(message: string): void
	/** One system notification per plugin. Showing another one replaces it. */
	notifications: { show(title: string, text: string): boolean; cancel(): void }
	clipboard: { readText(): string | null; writeText(text: string): void }
	ui: {
		addMessageAction(action: MessageAction): () => void
		/** Opens a plugin-owned sheet. The returned function dismisses it. */
		showSheet(options: { title: string; content: Element; onDismiss?(): void }): () => void
		/** Asks for confirmation using an Android dialog. Cancel and Back dismiss it. */
		confirm(options: { title: string; message: string; confirmLabel?: string; onConfirm(): void; onDismiss?(): void }): () => void
		/** Suspend this pluginâ€™s presentation rules while the native scene marker is mounted. */
		excludeRulesWhile?(semantic: string): () => void
		/** Reports changes to Discord user avatars under the selected semantic anchors. */
		observeAvatars?(selector: UiSelector, listener: (users: Record<string, string>) => void): () => void
		find(selector: UiSelector): UiNode[]
		/** Apply a relative selector only when its scope resolves to one native node. */
		scope?(scope: UiSelector, relative: UiRelativeSelector): UiSelector
		/** Match only when the alternatives resolve to exactly one distinct native node. */
		oneOf?(alternatives: readonly UiSelector[]): UiSelector
		/** Read the first nonempty guest text node under a unique selector. */
		readTitle?(selector: UiSelector): string | undefined
		patch(selector: UiSelector, props: UiProps, options?: UiPatchOptions): () => void
		/** Cap a unique native scroll view at its visible viewport when its content is clipped. */
		fitScrollViewport?(selector: UiSelector): () => void
		/** Copy one native text color while all listed guest properties are present. */
		copyColor?(selector: UiSelector, options: { from: UiSelector; whenPresent?: readonly (keyof PhoenixProps)[] }): () => void
		/** Rewrite display text on the host. The original guest text stays intact and the rule is disposable. */
		rewriteText?(selector: UiSelector, props: Partial<Record<'text' | 'accessibilityLabel' | 'placeholder', UiTextRewrite>>): () => void
		hide(selector: UiSelector): () => void
		/** Hide matching ancestors of asset nodes below a semantic anchor. */
		hideAssetAncestors?(selector: UiSelector, match: { includes: string; parents: number; type: string }): () => void
		/** Hide the selected parents' children from the given zero-based index onward. */
		hideChildren?(selector: UiSelector, from: number): () => void
		/** Hide a target when its selected group has at most this many direct children after hide and replace rules. */
		hideIfChildCountAtMost?(target: UiSelector, children: UiSelector, options: { maximum: number; childType?: string }): () => void
		add(selector: UiSelector, element: UiElement | Element): () => void
		/** Append an owned row. Hide its native template only while the replacement is available. */
		replaceRow?(destination: UiSelector, element: UiElement & { template: UiSelector }): () => void
		on(selector: UiSelector, event: string, handler: (nodeId: number) => void, options?: { intercept?: boolean }): () => void
		emit(selector: UiSelector, event: 'press' | 'longPress'): boolean
		/** Queues this plugin's settings sheet from a unique, attached Phoenix anchor. */
		openSettings?(selector: UiSelector): boolean
		decorate(selector: UiSelector, options: DecorationOptions): () => void
		addButton(button: ButtonOptions): void
		showColourPicker(colour: number, onSelect: (colour: number) => void): void
		pickImage(options: ImageOptions, onPick: (path: string) => void): void
		deleteImage(path: string): void
	}
}
