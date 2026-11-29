// Builds a Sabicord theme package (ZIP) from a theme, icon pack or font pack plugin, written for Sabicord
// (`@sabicord/themes-api`) or Valenced (`@valenced/themes-api`): the API is the same.
//
// The plugin's own code runs in Node: its `preInit({ themes })` registers groups, themes, icon packs and font packs
// through a recording copy of Valenced's themes API, and each theme's `getColors(discord)` is evaluated against
// Discord's stock raw palette. Imports other than the plugin's own files are stubbed: a theme plugin's colours must
// not depend on Discord's runtime. The result is static; settings a plugin reads at runtime use their defaults.
//
// usage: node tools/theme-pack.mjs <plugin dir> [out.zip] [--phoenix <rows.json>] [--tokens <tokens.json>]
//   <plugin dir>   manifest.json and index.ts(x) or js/index.ts(x). rolldown comes from the plugin's repo or tools/
//                  (`npm install` in tools/).
//   out.zip        default: build/themes/<plugin id>.zip
//   --phoenix      Per-theme color rows, surfaces, artwork placement and optional fixed source palette.
//   --tokens       Discord's raw palette from another source (Valenced-Theme-Keys/data/tokens.json); by default the
//                  palette Sabicord itself ships (android/.../StockColors.java)
import { existsSync, mkdirSync, mkdtempSync, readdirSync, readFileSync, rmSync, writeFileSync } from 'node:fs'
import { createRequire } from 'node:module'
import { tmpdir } from 'node:os'
import { dirname, join, resolve } from 'node:path'
import { fileURLToPath, pathToFileURL } from 'node:url'
import { findPackageJson, stockRaw, zip } from './lib.mjs'

const args = process.argv.slice(2)
const phoenixAt = args.indexOf('--phoenix')
const phoenixFile = phoenixAt >= 0 ? args.splice(phoenixAt, 2)[1] : undefined
const tokensAt = args.indexOf('--tokens')
const tokensFile = tokensAt >= 0 ? args.splice(tokensAt, 2)[1] : undefined
const [pluginArg, outOption] = args
if (!pluginArg) throw new Error('usage: node tools/theme-pack.mjs <plugin dir> [out.zip] [--phoenix <file>] [--tokens <file>]')
const here = dirname(fileURLToPath(import.meta.url))
const pluginDir = resolve(pluginArg)
const manifest = JSON.parse(readFileSync(join(pluginDir, 'manifest.json'), 'utf8'))
const outArg = outOption ?? join(here, '..', 'build', 'themes', `${manifest.id}.zip`)
mkdirSync(dirname(outArg), { recursive: true })
const entry = ['js/index.ts', 'js/index.tsx', 'index.ts', 'index.tsx'].map(p => join(pluginDir, p)).find(existsSync)
if (!entry) throw new Error(`no index.ts(x) or js/index.ts(x) in ${pluginDir}`)
const phoenix = phoenixFile ? JSON.parse(readFileSync(phoenixFile, 'utf8')) : {}

// ---- run the plugin -------------------------------------------------------------------------------------------------

const rolldownPath = createRequire(findPackageJson(pluginDir)).resolve('rolldown')
const { rolldown } = await import(pathToFileURL(rolldownPath).href)
const STUB = '\0sabicord-stub'
const bundle = await rolldown({
	input: entry,
	shimMissingExports: true,
	logLevel: 'silent',
	plugins: [{
		name: 'stub-runtime',
		resolveId(id) {
			if (id === STUB) return id
			// The plugin's own files and the shared theme kit run for real; everything else is the app's runtime.
			if (id.startsWith('.') || id.startsWith('/') || /^[A-Za-z]:[\\/]/.test(id)) return null
			return STUB
		},
		load(id) {
			if (id !== STUB) return null
			return `const handler = { get: (_, key) => key === Symbol.toPrimitive ? () => '' : stub, apply: () => stub, construct: () => stub }
const stub = new Proxy(function () {}, handler)
export default stub`
		},
	}],
})
const work = mkdtempSync(join(tmpdir(), 'sabicord-pack-'))
let definition
try {
	const { output } = await bundle.generate({ format: 'esm' })
	const file = join(work, 'plugin.mjs')
	writeFileSync(file, output[0].code)
	globalThis.plugin = d => d
	definition = (await import(pathToFileURL(file).href)).default
} finally {
	rmSync(work, { recursive: true, force: true })
}
if (typeof definition?.preInit !== 'function') throw new Error('the plugin has no preInit; it registers no themes')

const groups = {}
const group = id => (groups[id] ??= { name: id, themes: {}, iconPacks: {}, fontPacks: {}, emojiPacks: {} })
const recorder = {
	registerGroup: (id, g) => Object.assign(group(id), { name: g.name, description: g.description }),
	registerTheme: (g, id, theme) => { group(g).themes[id] = theme },
	registerIconPack: (g, id, pack) => { group(g).iconPacks[id] = pack },
	registerFontPack: (g, id, pack) => { group(g).fontPacks[id] = pack },
	registerEmojiPack: (g, id, pack) => { group(g).emojiPacks[id] = pack },
}
const api = new Proxy({ themes: recorder }, { get: (target, key) => target[key] ?? (() => {}) })
definition.preInit(api)

// ---- write the package ------------------------------------------------------------------------------------------------

const tokens = { raw: tokensFile ? JSON.parse(readFileSync(tokensFile, 'utf8')).raw : stockRaw() }
const files = new Map()
const asset = path => {
	const source = join(pluginDir, path)
	if (!existsSync(source)) throw new Error(`missing asset ${path}`)
	files.set(path.replaceAll('\\', '/'), readFileSync(source))
	return path.replaceAll('\\', '/')
}
/** Copies every file of a folder in the plugin, keeping its path. */
const assetDir = path => {
	const folder = join(pluginDir, path)
	if (!existsSync(folder)) throw new Error(`missing folder ${path}`)
	for (const name of readdirSync(folder)) asset(`${path.replace(/\/$/, '')}/${name}`)
	return path.replace(/\/$/, '')
}
const outGroups = {}
for (const [groupId, g] of Object.entries(groups)) {
	const themes = {}
	for (const [themeId, theme] of Object.entries(g.themes)) {
		const { paletteBase, description, placement, semantic, surfaces, ...colors } = phoenix[`${groupId}/${themeId}`] ?? {}
		const json = {
			name: theme.name,
			description: description ?? theme.description,
			colors: theme.getColors({ raw: { ...tokens.raw } }),
		}
		if (paletteBase) {
			const palette = json.colors.semantic?.[paletteBase]
			if (!palette) throw new Error(`missing ${paletteBase} palette for ${groupId}/${themeId}`)
			json.colors = {
				...json.colors,
				semantic: Object.fromEntries(['dark', 'darker', 'midnight', 'light'].map(base => [base, { ...palette, ...semantic }])),
			}
		}
		if (theme.background) {
			const { path, opacity, dimming, blur } = theme.background
			json.background = {
				url: path.startsWith('http') ? path : asset(path),
				opacity: opacity ?? 1, dimming: dimming ?? 0.7, blur: blur ?? 0,
				areas: placement?.areas ?? theme.background.areas,
				surfaces: placement?.surfaces ?? theme.background.surfaces,
			}
		}
		if (Object.keys(colors).length) json.phoenix = colors
		if (theme.surfaces || surfaces) {
			json.surfaces = Object.fromEntries(Object.entries({ ...theme.surfaces, ...surfaces }).map(([name, style]) => [
				name, style.decorate?.image ? { ...style, decorate: { ...style.decorate, image: asset(style.decorate.image) } } : style,
			]))
		}
		const path = `themes/${groupId}/${themeId}.json`
		files.set(path, Buffer.from(JSON.stringify(json, null, '\t')))
		themes[themeId] = path
	}
	const iconPacks = Object.fromEntries(Object.entries(g.iconPacks).map(([id, pack]) => [id, {
		name: pack.name, description: pack.description,
		icons: Object.fromEntries(Object.entries(pack.icons).map(([name, path]) => [name, asset(path)])),
	}]))
	const fontPacks = Object.fromEntries(Object.entries(g.fontPacks).map(([id, pack]) => [id, {
		name: pack.name, description: pack.description,
		families: Object.fromEntries(Object.entries(pack.families).map(([family, variants]) => [family,
			variants === 'system-ui' ? variants : variants.map(v => ({ ...v, path: v.path === 'system-ui' ? v.path : asset(v.path) }))])),
	}]))
	const emojiPacks = Object.fromEntries(Object.entries(g.emojiPacks).map(([id, pack]) => [id, {
		name: pack.name, description: pack.description,
		images: pack.images ? assetDir(pack.images) : undefined,
		font: pack.font && pack.font !== 'system' ? asset(pack.font) : pack.font,
	}]))
	outGroups[groupId] = { name: g.name, description: g.description, themes, iconPacks, fontPacks, emojiPacks }
}
// Licences and credits travel with the assets they cover.
for (const name of readdirSync(pluginDir)) {
	if (/^(LICEN[CS]E|COPYING|OFL|CREDITS|NOTICE)/i.test(name) && name !== 'manifest.json') files.set(name, readFileSync(join(pluginDir, name)))
}
const authors = (manifest.authors ?? [manifest.author]).filter(Boolean).map(a => String(a).replace(/\s*<\d+>.*$/, ''))
files.set('manifest.json', Buffer.from(JSON.stringify({
	format: 1,
	id: manifest.id,
	name: manifest.name,
	description: manifest.description,
	version: manifest.version,
	authors,
	source: { kind: 'valenced-plugin', id: manifest.id, version: manifest.version },
	groups: outGroups,
}, null, '\t')))
writeFileSync(outArg, zip(files))
const count = Object.values(outGroups).reduce((n, g) => n + Object.keys(g.themes).length, 0)
console.log(`${manifest.name}: ${count} theme(s), ${files.size} files -> ${outArg}`)
