/**
 * Sabicord theme plugins. Reference this the way Valenced plugins reference `@valenced/themes-api`:
 *
 *     /// <reference types="@sabicord/themes-api" />
 *     import type { FontVariant } from '@sabicord/themes-api/types'
 *
 *     export default plugin({
 *         preInit({ themes }) {
 *             themes.registerGroup('pixel', { name: 'Pixel Fonts' })
 *             themes.registerFontPack('pixel', 'vt323', { name: 'VT323', families: { ... } })
 *         },
 *     })
 */
import type { ThemesApi } from './types'

declare global {
	/** Defines a plugin. Same shape as Valenced's `plugin()`. */
	function plugin<Options = unknown>(definition: SabicordPlugin<Options>): SabicordPlugin<Options>

	interface SabicordPlugin<Options = unknown> {
		/** Runs before Discord starts. Theme plugins register their themes, icon, font and emoji packs here. */
		preInit?(api: SabicordPreInitApi): void
		/**
		 * Runs at launch for plugins whose manifest depends on `sabicord.api`. Valenced plugins' `start` needs Valenced's
		 * React runtime, so on Phoenix only their `preInit` runs.
		 */
		start?(api: SabicordStartApi): void
		/** Settings shown on the Plugins page (tap the plugin); values arrive in `start({ settings })`. */
		settings?: Record<string, SabicordSetting>
		/** Valenced's other options (`SettingsComponent`, `jsonStorage`, ...) are accepted so a plugin builds unchanged. */
		[option: string]: unknown
	}

	interface SabicordPluginInfo {
		id: string
		manifest: Record<string, unknown>
		reportError(error: unknown): void
	}

	interface SabicordPreInitApi {
		themes: ThemesApi
		plugin: SabicordPluginInfo
		cleanup(fn: () => void): void
	}

	interface SabicordMessage {
		/** The text about to be sent. Change it to change what is sent. */
		content: string
		channelId: string
		/** True when an existing message is being edited. */
		edit: boolean
		/**
		 * Where the message comes from, as in Valenced: `'chat_input'` for the chat box, `'gif_reply'` for a GIF picked in
		 * the GIF picker (before Discord sends it; `channelId` is empty there).
		 */
		location: 'chat_input' | 'gif_reply'
		/** Set to true on a `'gif_reply'` to stop Discord sending it. */
		cancel: boolean
	}

	interface SabicordStartApi {
		plugin: SabicordPluginInfo
		cleanup(fn: () => void): void
		messages: {
			/** Called before every message is sent or edited; returns a function that removes the hook. */
			onBeforeSend(handler: (message: SabicordMessage) => void): () => void
		}
		chat: {
			/** Types text into the chat box at the cursor. False when no chat box is open. */
			insertText(text: string): boolean
		}
		/** Saved per plugin, kept across updates. Values must be JSON. */
		storage: {
			get(key: string): unknown
			set(key: string, value: unknown): void
		}
		net: {
			/** Blocking GET of a text resource. Runs on the plugin thread, never Discord's. */
			fetchText(url: string): string
		}
		log(message: unknown): void
		/** Runs fn after every plugin has started, on the plugin thread: the place for slow work such as downloads. */
		defer(fn: () => void): void
		/** The plugin's declared settings with their saved values (see `SabicordPlugin.settings`). */
		settings: Record<string, unknown>
		ui: {
			/**
			 * A button placed after the node with semantic id `after`, cloned from it so it looks the same, with its icon
			 * (a Discord asset name such as 'StarIcon', or 'res://ic_mana_star') and label replaced.
			 */
			addButton(button: { after: string; icon: string; label: string; onPress(): void }): void
		}
		navigation: {
			/** Opens a server by id, or Favorites with '@favorites' (Valenced's `transitionToGuild`). */
			openGuild(guild: string): boolean
			/** Opens Discord's Settings. */
			openSettings(): boolean
		}
	}

	/** A setting Sabicord shows on the Plugins page and saves for the plugin. */
	interface SabicordSetting {
		type: 'switch'
		label: string
		description?: string
		default: boolean
	}
}

export {}
