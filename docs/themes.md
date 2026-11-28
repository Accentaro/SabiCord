# Themes

How Sabicord themes work and how to make one. Types: [`api/themes.d.ts`](../api/themes.d.ts).

## What users see

Settings starts with a **Sabicord** section (right under Search) with two rows:

- **Customization** opens a list: **Colors** (works), **Fonts** and **Icons** (packs from installed themes are
  listed, not applied yet). Each page has one card per option with a ring selector, Discord's own first, then each
  group under its name; colour themes show five swatches (brand, two surfaces, text, link).
- **Plugins** is a placeholder until the plugin runtime exists.

The gear at the top right of Colors, Fonts and Icons opens a sheet: **Import a file** (Android's document picker),
**Import from a link**, **Paste theme JSON** (from the clipboard) and **Installed themes** (remove). A new colour theme
paints new screens at once; **Restart** repaints everything. Back on a sub-page returns to the Customization list.
A Valenced plugin ZIP is refused with a pointer to `tools/theme-pack.mjs` (Phoenix has no JS engine yet).

## What you can import

| Input | Becomes |
|---|---|
| Theme package `.zip` with `manifest.json` | That package (same id replaces the old one) |
| JSON with `groups` | A package whose themes are inline |
| Sabicord theme JSON (`colors: {semantic, raw}`) | A one-theme package `imported.<name>` |
| Vendetta theme (spec 2: `semanticColors: {TOKEN: [dark, light]}`, `rawColors`) | Same |
| Bunny theme (spec 3: `main: {type, semantic, raw, background}`) | Same |

Vendetta and Bunny backgrounds keep each surface's own alpha (those themes make surfaces see-through with their own
colours). Sabicord and Valenced backgrounds use `dimming`.

## A theme JSON

```json
{
	"name": "Ember",
	"description": "Warm greys and an orange accent.",
	"authors": ["You"],
	"colors": {
		"semantic": {
			"dark": { "BACKGROUND_BASE_LOWER": "#221815", "TEXT_DEFAULT": "#f2e6df" }
		},
		"raw": { "BLURPLE_50": "#e8662c" }
	},
	"background": { "url": "https://example.com/art.webp", "opacity": 0.3, "dimming": 0 }
}
```

Cover every base (`dark` = Ash, `darker` = Dark, `midnight` = Onyx, `light`). Sabicord follows the base picked in
Settings > Appearance live; a base the theme leaves out keeps Discord's colours, apart from its raw colours.
Token names are Discord's semantic tokens; see Valenced-Theme-Keys for what each one paints.

Theme surfaces targeting text can use `textTint` with a colour token, a literal colour, or a map keyed by native
base. The tint applies to the drawn text when a native worklet controls its colour. A missing base entry leaves
the native label colour in place. Prefer the ordinary `color` surface style when a worklet does not own the colour.

## How a theme reaches Phoenix's screens

Phoenix never sees token names: the Rust guest sends finished colours. So Sabicord compiles a theme into tables
from Discord's stock colours to the theme's (`ThemeCompiler`):

0. The theme is compiled once per base. `BaseDetector` reads each batch first: some opaque fill colours belong to
   exactly one base (12 to 15 per base), and the batch's backgrounds vote with them. A clear winner switches the
   base; a batch without one keeps it. Phoenix paints its launch screen in Dark before applying the saved base, and
   the detector follows both.
1. For every token on the active base, its stock colour (from `StockColors`, Discord 352.6) votes for the theme's
   colour. A token the theme leaves unset follows the theme's raw colour, with Discord's opacity rule (the token's
   opacity replaces the raw colour's alpha).
2. The most-voted colour wins. Votes are also kept per role (fill, text/icon, border), because one stock colour
   plays several roles; a role row is added where its winner differs.
3. Raw colours fill in stock colours no token covered (quote bars and other natively drawn greys).
4. The theme's `phoenix` rows win over everything.

`Recolour` then rewrites colours in each op batch in place: opaque colours (i64) on any prop, translucent ones (i32)
only on `background`, `color` and `tint`, and integer arrays on exact matches only. With a background, the base
surfaces (`BACKGROUND_BASE_LOWEST/LOWER/LOW`) paint their slice of the artwork (`ArtworkDrawable`).

## Turning a Valenced theme plugin into a package

```sh
node tools/theme-pack.mjs ../Valenced-Plugins/themes/nocturne ../Valenced-Theme-Keys/data/tokens.json \
	build/themes/nocturne.zip --phoenix themes/nocturne/phoenix.json
```

The tool bundles the plugin with rolldown (from the plugin repo's `node_modules`), stubs every import other than
the plugin's own files, runs `preInit({ themes })` against a recording API, evaluates each `getColors` with Discord's
raw palette and writes the package: manifest, one JSON per theme, and the background, icon and font files.
Plugin settings read at runtime use their defaults. `--phoenix` merges hand-tuned rows per `group/theme`.

## On disk (device)

```
files/sabicord/
  themes/state.json             the selection (ThemesState)
  themes/packages/<id>/         manifest.json, theme files, assets, .backgrounds/ (downloaded web images)
  diagnostics.txt               unmapped colours ("prop:aarrggbb"), parser stops ("~..."), errors ("!...")
  prop-table.txt                where the prop name table was found, per app build
```

## Named surface styles

- [V] On valence35 with build 357200, a script-free package colored GuildBar and decorated ChatInput on Ash,
  Light, Dark and Onyx. The test checked distinct rail colors for each base and both colors in the composer image.
- [V] A separate image scoped to the Settings area appeared on the Settings scroll surface.
- The theme compiler resolves surface color tokens per base. It uses the generated surface catalog shared with
  JS plugins. Named decorations can use a local package image with blur, dimming and opacity.

## Not done yet

- Background artwork on Light: Phoenix's Light panels are `#ffffff`, which also paints cards, so the base-surface
  rule (`BACKGROUND_BASE_*`) paints surfaces that sit behind the panels and the artwork does not show. Needs a
  per-base surface list from Phoenix's own layout. Works on Ash, Dark and Onyx.
- Updating a package from its source.

## Icon and font packs

Same pack format and names as Valenced; picked per pack, applied at launch.

- **Fonts:** Phoenix reads every font from `assets/fonts/<family>.ttf`: as a `Typeface` (host module `x7.d`, via
  `Typeface.createFromAsset`) and as raw bytes for its Rust text layout (`x7.b`, via `AssetManager.open`).
  `FontOverrides` hooks those two framework methods, so text measures and draws with the same file. Variant choice
  follows Valenced (slant first, then closest weight; missing `...Italic` uses the upright family, slanted).
- **Icons:** `assets/phoenix_fat_client_aliases.txt` maps Phoenix's `res://ic_mana_*` names to Discord's React Native
  drawables (`ic_mana_bell` -> `design_components_icon_native_redesign_generated_images_bellicon`), the same drawables
  Valenced packs target by asset name. `IconOverrides` turns pack names into drawable names (icon folders first, then
  `..._images_`/`..._icons_` folders in the alias table), then resource ids, and replaces the drawable in
  `Resources.getDrawableForDensity` at the original's intrinsic size. The Pixel Art pack matched 378 of 808 names on
  356.7 (the rest are React Native icons Phoenix does not ship). Verified on the emulator with Pixel Art and VT323.

## Fonts like Valenced (2026-11-23)

- State is Valenced's `FontsSelection` shape: `fonts.families[family] = {package, group, id}`. Roles from Valenced's
  patterns (`ggsans-`/`NotoSans-` sans, `ggmono-`/`SourceCodePro-` mono). The Fonts page has a section per role and a
  Font by font page; a role whose families are not all from one pack shows "Custom" ("Picked font by font...").
- `'system-ui'` (family or variant path): Android text uses `Typeface.create(SANS_SERIF, weight, italic)`, the Rust
  layout gets the system sans-serif file from `/system/etc/font_fallback.xml` (Android 15: one variable
  Roboto-Regular.ttf) or `fonts.xml` (older: one file per weight). A device font set by the OEM (Samsung styles)
  draws through the Typeface but measures with the config's file.

## Authoring (2026-11-23)

`api/themes-api` is `@sabicord/themes-api` with Valenced's type names and a global `plugin()`. `tools/theme-pack.mjs
<plugin>` needs only the plugin (raw palette read from StockColors.java; rolldown from the plugin repo or tools/).
Verified: a copy of vt323-font-pack with `valenced` -> `sabicord` everywhere builds and imports unchanged.
