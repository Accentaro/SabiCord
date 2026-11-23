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
 *
 * Plugins that do more than register themes (settings pages, buttons, message hooks) import `plugin` and the rest of
 * their API from `@sabicord/api` instead.
 */
import type { ThemesApi } from './types'

declare global {
	/** Defines a plugin. Same shape as Valenced's `plugin()`. */
	function plugin<Options = unknown>(definition: SabicordPlugin<Options>): SabicordPlugin<Options>

	interface SabicordPlugin<Options = unknown> {
		/** Runs before Discord starts. Theme plugins register their themes, icon, font and emoji packs here. */
		preInit?(api: SabicordPreInitApi): void
		/** Valenced's other options (`start`, `SettingsComponent`, `jsonStorage`, ...) are accepted so a plugin builds unchanged. */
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
}

export {}
