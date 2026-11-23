/**
 * Sabicord themes API, version 1.
 *
 * Two halves:
 * 1. The files Sabicord reads today: a single theme JSON ({@link SabicordTheme}, or the Vendetta and Bunny formats)
 *    and a theme package ({@link ThemePackageManifest}, a ZIP with a manifest).
 * 2. {@link ThemesApi}, the same calls as Valenced's themes API. Theme plugins written against it are turned into
 *    packages by `tools/theme-pack.mjs` today, and will call it directly once the plugin runtime exists.
 *
 * Colours are `#rrggbb` or `#rrggbbaa` strings (CSS order: alpha last).
 */

// ---- shared ------------------------------------------------------------------------------------------------------

/** Discord's theme bases. Phoenix's stock colours are Ash, which is `dark`. */
export type ThemeBase = 'dark' | 'darker' | 'light' | 'midnight'

/** Evaluated colours, the same shape as Valenced's `ThemeColors`. */
export interface ThemeColors {
	/** Semantic token colours per base, such as `BACKGROUND_BASE_LOWER`. Omitted bases keep Discord's colours. */
	semantic?: Partial<Record<ThemeBase, Record<string, string>>>
	/** Raw palette colours, such as `NEUTRAL_69`. Tokens built from a raw colour follow it unless set themselves. */
	raw?: Record<string, string>
}

export interface ThemeBackground {
	/** `https://` or `data:` URL, or a path inside the package. Web images are downloaded at install time. */
	url: string
	/** Image opacity, 0 to 1. @default 1 */
	opacity?: number
	/** Opacity of surfaces over the image, 0 to 1 (Valenced's `dimming`). @default 0.7 */
	dimming?: number
	/** Not applied yet. @default 0 */
	blur?: number
}

// ---- files -------------------------------------------------------------------------------------------------------

/**
 * A colour theme as a JSON file. Importing a single file of this shape (or a Vendetta spec 2 / Bunny spec 3 theme)
 * installs it as a one-theme package named `imported.<name>`.
 */
export interface SabicordTheme {
	name: string
	description?: string
	authors?: (string | { name: string; id?: string })[]
	colors: ThemeColors
	background?: ThemeBackground
	/**
	 * Phoenix-only rows for colours no token explains. Phoenix receives resolved colours, so a theme maps Discord's
	 * stock colours to its own. Sabicord derives that from `colors`; these rows win over it.
	 */
	phoenix?: {
		/** Stock colour to theme colour, for any role. */
		colors?: Record<string, string>
		/** Per role: `bg` fills, `fg` text and icons, `border` lines. */
		roles?: Partial<Record<'bg' | 'fg' | 'border', Record<string, string>>>
	}
}

/** `manifest.json` at the root of a theme package ZIP. */
export interface ThemePackageManifest {
	format: 1
	/** Letters, digits, `.`, `_` and `-`. Installing a package with the same id replaces it. */
	id: string
	name: string
	description?: string
	version?: string
	authors?: string[]
	/** Where the package came from, for updates. */
	source?: { kind: 'valenced-plugin' | 'url'; id?: string; version?: string; url?: string }
	/** Group id to group: the same grouping as {@link ThemesApi.registerGroup}. */
	groups: Record<string, ThemePackageGroup>
}

export interface ThemePackageGroup {
	name: string
	description?: string
	/** Theme id to a path of a {@link SabicordTheme} file in the package, or the theme itself. */
	themes?: Record<string, string | SabicordTheme>
	/** Listed in Settings > Sabicord > Icons. Not applied yet. */
	iconPacks?: Record<string, IconPackDefinition>
	/** Listed in Settings > Sabicord > Fonts. Not applied yet. */
	fontPacks?: Record<string, FontPackDefinition>
}

// ---- the API (same as Valenced) ----------------------------------------------------------------------------------

export interface ThemeGroupDefinition {
	name: string
	description?: string
}

export interface DiscordColors {
	/** Discord's raw palette without theme overrides. */
	raw: Record<string, string>
}

export interface ThemeDefinition {
	name: string
	description?: string
	/** Evaluated once per build by `tools/theme-pack.mjs` today; at selection time once plugins run on device. */
	getColors(discord: DiscordColors): ThemeColors
	/** Valenced's `path` (relative to the plugin) becomes {@link ThemeBackground.url} in a package. */
	background?: { path: string; opacity?: number; blur?: number; dimming?: number }
}

export interface IconPackDefinition {
	name: string
	description?: string
	/** Icon name (such as `ic_mana_paintbrush_thick`, Phoenix's `res://` names) to an image path in the package. */
	icons: Record<string, string>
}

export interface FontVariant {
	/** Font file path in the package. */
	path: string
	/** @default 400 */
	weight?: number
	/** @default false */
	italic?: boolean
	/** Variable font axis values, such as `{ wght: 600 }`. */
	axes?: Record<string, number>
}

export interface FontPackDefinition {
	name: string
	description?: string
	/** Font family Discord asks for (such as `ggsans-Normal`) to its variants, or `'system-ui'` for the device font. */
	families: Record<string, FontVariant[] | 'system-ui'>
}

/** Registration calls a theme plugin makes in `preInit({ themes })`. */
export interface ThemesApi {
	registerGroup(groupId: string, group: ThemeGroupDefinition): void
	registerTheme(groupId: string, themeId: string, theme: ThemeDefinition): void
	registerIconPack(groupId: string, packId: string, pack: IconPackDefinition): void
	registerFontPack(groupId: string, packId: string, pack: FontPackDefinition): void
}

/** `files/sabicord/themes/state.json`: one selection per kind, like Valenced. */
export interface ThemesState {
	format: 1
	colors?: { package: string; group: string; id: string }
	/** Reserved for icon packs. */
	icons?: { package: string; group: string; id: string }
	/** Reserved for font packs. */
	fonts?: { package: string; group: string; id: string }
}
