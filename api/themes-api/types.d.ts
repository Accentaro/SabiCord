/**
 * Sabicord themes API, version 1.
 *
 * The plugin-facing types use the same names and shapes as `@valenced/themes-api/types`, so a Valenced theme, icon
 * pack or font pack plugin moves over by changing `@valenced/themes-api` to `@sabicord/themes-api`. Build it into a
 * package with `tools/theme-pack.mjs`, then import the package in Settings > Sabicord > Customization.
 *
 * Colours are `#RRGGBB` or `#RRGGBBAA` (alpha last).
 */

// ---- plugin API (same as Valenced) -------------------------------------------------------------------------------

/** Discord theme bases. On Phoenix, Settings > Appearance shows `dark` as Ash, `darker` as Dark, `midnight` as Onyx. */
export type ThemeBase = 'dark' | 'darker' | 'light' | 'midnight'

/** Color values formatted as `#RRGGBB` or `#RRGGBBAA`. */
export interface ThemeColors {
	/** Semantic colors per base. Omitted bases retain Discord colors. */
	semantic?: Partial<Record<ThemeBase, Record<string, string>>>
	/** Base-independent raw palette colors. */
	raw?: Record<string, string>
}

/** Group displayed as a section in each picker. Holds themes, fonts, icons and emoji packs. */
export interface ThemeGroupDefinition {
	name: string
	description?: string
}

export interface DiscordColors {
	/** Raw palette colors without theme overrides. */
	raw: Record<string, string>
}

/** Areas Valenced can scope a background to. Phoenix supports serverlist, chat and settings placement. */
export type BackgroundArea = 'serverlist' | 'chat' | 'settings' | 'actionsheet'

export interface BackgroundPlacement {
	/** Opt areas into a scoped background. */
	areas?: Partial<Record<BackgroundArea, boolean>>
	/** Enable or exclude named surfaces after applying the area placement. */
	surfaces?: Partial<Record<ThemeSurfaceName, boolean>>
}

export type ThemeSurfaceName = import('./surfaces').ThemeSurfaceName
	| 'ChatBody' | 'ProfileNitroSheen' | 'DevToolsButton' | 'MessageTimestamp' | 'SearchSelectedTabLabel'
export type ThemeSurfaceColor = string | number

export type ThemeSurfaceStyles = Partial<Record<ThemeSurfaceName, {
	background?: ThemeSurfaceColor
	color?: ThemeSurfaceColor
	/** Tint text drawn by a native animation. An omitted base keeps the native text colour. */
	textTint?: ThemeSurfaceColor | Partial<Record<ThemeBase, ThemeSurfaceColor>>
	borderColor?: ThemeSurfaceColor
	borderWidth?: number
	radius?: number
	opacity?: number
	decorate?: {
		/** Path inside the theme package. */
		image?: string
		color?: ThemeSurfaceColor
		dim?: number
		blur?: number
		opacity?: number
	}
}>>

export interface ThemeBackground extends BackgroundPlacement {
	/** Image path relative to the plugin, or an `http(s)` URL (downloaded when the package is installed). */
	path: string
	/** Image opacity from 0 to 1. @default 1 */
	opacity?: number
	/** @default 0 */
	blur?: number
	/** Opacity of surfaces over the image, from 0 to 1. @default 0.7 */
	dimming?: number
}

export interface ThemeDefinition {
	name: string
	description?: string
	/** Evaluated when the package is built, with Discord's stock raw palette. */
	getColors(discord: DiscordColors): ThemeColors
	/** Image behind the app's base surfaces. */
	background?: ThemeBackground
	surfaces?: ThemeSurfaceStyles
}

export interface FontVariant {
	/** Font file path relative to the plugin, or `'system-ui'` for the device font. */
	path: string
	/** @default 400 */
	weight?: number
	/** @default false */
	italic?: boolean
	/** Variable font axis values, such as `{ wght: 600, slnt: -10 }`. Set `wght` for variable fonts. */
	axes?: Record<string, number>
}

export interface FontPackDefinition {
	name: string
	description?: string
	/**
	 * Maps a font family Discord asks for (such as `ggsans-Normal`, `ggmono-Bold`) to its variants. Pass `'system-ui'`
	 * to use the device font. A missing `...Italic` family uses the upright one, slanted.
	 */
	families: Record<string, FontVariant[] | 'system-ui'>
}

export interface IconPackDefinition {
	name: string
	description?: string
	/**
	 * Maps Discord asset name (such as `BellIcon`) to an image path relative to the plugin. Phoenix draws Discord's
	 * React Native drawables, so Valenced's names match. Single-colour images take Discord's tint and are drawn at the
	 * size of the icon they replace.
	 */
	icons: Record<string, string>
}

/** An emoji pack: `images` (a folder of `emoji-<codepoints>.png`) and/or `font` (a file, or `system`). */
export interface EmojiPackDefinition {
	name: string
	description?: string
	images?: string
	font?: string
}

export interface ThemesApi {
	/** Sets a group's display name. Unset groups show the group ID instead. */
	registerGroup(groupId: string, group: ThemeGroupDefinition): void
	registerTheme(groupId: string, themeId: string, theme: ThemeDefinition): void
	registerFontPack(groupId: string, packId: string, pack: FontPackDefinition): void
	registerIconPack(groupId: string, packId: string, pack: IconPackDefinition): void
	/** Images first (with and without `fe0f`), then the font. Applies after a restart. */
	registerEmojiPack(groupId: string, packId: string, pack: EmojiPackDefinition): void
}

/** Font roles, as in Valenced: Discord's sans fonts (`ggsans-*`, `NotoSans-*`) and code fonts (`ggmono-*`, `SourceCodePro-*`). */
export type FontRole = 'sans' | 'mono'

// ---- files Sabicord reads -----------------------------------------------------------------------------------------

/**
 * A colour theme as a JSON file. Importing a single file of this shape (or a Vendetta spec 2 / Bunny spec 3 theme)
 * installs it as a one-theme package named `imported.<name>`.
 */
export interface SabicordTheme {
	name: string
	description?: string
	authors?: (string | { name: string; id?: string })[]
	colors: ThemeColors
	background?: PackageThemeBackground
	surfaces?: ThemeSurfaceStyles
	/**
	 * Phoenix-only rows for colours no token explains. Phoenix receives resolved colours, so a theme maps Discord's
	 * stock colours to its own. Sabicord derives that from `colors`; these rows win over it.
	 */
	phoenix?: {
		/** Stock colour to theme colour, for any role. */
		colors?: Record<string, string>
		/** Per role: `bg` fills, `fg` text and icons, `border` lines, `gradient` background gradient stops. */
		roles?: Partial<Record<'bg' | 'fg' | 'border' | 'gradient', Record<string, string>>>
	}
}

export interface PackageThemeBackground extends BackgroundPlacement {
	/** `https://` or `data:` URL, or a path inside the package. Web images are downloaded at install time. */
	url: string
	/** @default 1 */
	opacity?: number
	/** @default 0.7 */
	dimming?: number
	/** @default 0 */
	blur?: number
}

/** `manifest.json` at the root of a theme package ZIP. `tools/theme-pack.mjs` writes it from a plugin. */
export interface ThemePackageManifest {
	format: 1
	/** Letters, digits, `.`, `_` and `-`. Installing a package with the same id replaces it. */
	id: string
	name: string
	description?: string
	version?: string
	authors?: string[]
	/** Where the package came from. */
	source?: { kind: 'valenced-plugin' | 'sabicord-plugin' | 'url'; id?: string; version?: string; url?: string }
	/** Group id to group: the same grouping as {@link ThemesApi.registerGroup}. */
	groups: Record<string, ThemePackageGroup>
}

export interface ThemePackageGroup {
	name: string
	description?: string
	/** Theme id to a path of a {@link SabicordTheme} file in the package, or the theme itself. */
	themes?: Record<string, string | SabicordTheme>
	iconPacks?: Record<string, IconPackDefinition>
	fontPacks?: Record<string, FontPackDefinition>
}

/** A picked entry. */
export interface PackSource {
	package: string
	group: string
	id: string
}

/** `files/sabicord/themes/state.json`: one selection per kind, like Valenced's `ThemesState`. */
export interface ThemesState {
	format: 1
	colors?: PackSource
	icons?: PackSource
	/** Like Valenced's `FontsSelection`: each family Discord asks for, to the pack it comes from. */
	fonts?: { families: Record<string, PackSource> }
}
