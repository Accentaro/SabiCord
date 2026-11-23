// Builds a Sabicord theme package (ZIP) from a Valenced theme plugin.
//
// The plugin's own code runs in Node: its `preInit({ themes })` registers groups, themes, icon packs and font packs
// through a recording copy of Valenced's themes API, and each theme's `getColors(discord)` is evaluated against
// Discord's stock raw palette. Imports other than the plugin's own files are stubbed: a theme plugin's colours must
// not depend on Discord's runtime. The result is static; settings a plugin reads at runtime use their defaults.
//
// usage: node tools/theme-pack.mjs <plugin dir> <tokens.json> <out.zip> [--phoenix <extra rows.json>]
//   <plugin dir>   a Valenced plugin with manifest.json and js/index.ts(x), inside a repo whose node_modules has rolldown
//   <tokens.json>  Valenced-Theme-Keys/data/tokens.json (Discord's raw palette)
//   --phoenix      optional {"<group>/<theme>": {colors, roles}} rows merged into each theme's `phoenix` block
import { existsSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs'
import { createRequire } from 'node:module'
import { tmpdir } from 'node:os'
import { dirname, join, resolve } from 'node:path'
import { pathToFileURL } from 'node:url'
import { crc32 } from 'node:zlib'

const args = process.argv.slice(2)
const phoenixAt = args.indexOf('--phoenix')
const phoenixFile = phoenixAt >= 0 ? args.splice(phoenixAt, 2)[1] : undefined
const [pluginArg, tokensArg, outArg] = args
if (!outArg) throw new Error('usage: node tools/theme-pack.mjs <plugin dir> <tokens.json> <out.zip> [--phoenix <file>]')
const pluginDir = resolve(pluginArg)
const manifest = JSON.parse(readFileSync(join(pluginDir, 'manifest.json'), 'utf8'))
const entry = ['js/index.ts', 'js/index.tsx'].map(p => join(pluginDir, p)).find(existsSync)
if (!entry) throw new Error(`no js/index.ts(x) in ${pluginDir}`)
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
const group = id => (groups[id] ??= { name: id, themes: {}, iconPacks: {}, fontPacks: {} })
const recorder = {
	registerGroup: (id, g) => Object.assign(group(id), { name: g.name, description: g.description }),
	registerTheme: (g, id, theme) => { group(g).themes[id] = theme },
	registerIconPack: (g, id, pack) => { group(g).iconPacks[id] = pack },
	registerFontPack: (g, id, pack) => { group(g).fontPacks[id] = pack },
	registerEmojiPack: () => {},
}
const api = new Proxy({ themes: recorder }, { get: (target, key) => target[key] ?? (() => {}) })
definition.preInit(api)

// ---- write the package ------------------------------------------------------------------------------------------------

const tokens = JSON.parse(readFileSync(tokensArg, 'utf8'))
const files = new Map()
const asset = path => {
	const source = join(pluginDir, path)
	if (!existsSync(source)) throw new Error(`missing asset ${path}`)
	files.set(path.replaceAll('\\', '/'), readFileSync(source))
	return path.replaceAll('\\', '/')
}
const outGroups = {}
for (const [groupId, g] of Object.entries(groups)) {
	const themes = {}
	for (const [themeId, theme] of Object.entries(g.themes)) {
		const json = {
			name: theme.name,
			description: theme.description,
			colors: theme.getColors({ raw: { ...tokens.raw } }),
		}
		if (theme.background) {
			const { path, opacity, dimming, blur } = theme.background
			json.background = { url: path.startsWith('http') ? path : asset(path), opacity: opacity ?? 1, dimming: dimming ?? 0.7, blur: blur ?? 0 }
		}
		const extra = phoenix[`${groupId}/${themeId}`]
		if (extra) json.phoenix = extra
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
			variants === 'system-ui' ? variants : variants.map(v => ({ ...v, path: asset(v.path) }))])),
	}]))
	outGroups[groupId] = { name: g.name, description: g.description, themes, iconPacks, fontPacks }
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

// ---- helpers ----------------------------------------------------------------------------------------------------------

function findPackageJson(from) {
	for (let dir = from; ; dir = dirname(dir)) {
		if (existsSync(join(dir, 'node_modules', 'rolldown'))) return join(dir, 'package.json')
		if (dirname(dir) === dir) throw new Error('rolldown not found above ' + from)
	}
}

/** A ZIP with stored (uncompressed) entries: images are already compressed and JSON is small. */
function zip(entries) {
	const locals = [], centrals = []
	let offset = 0
	for (const [name, data] of entries) {
		const nameBytes = Buffer.from(name)
		const crc = crc32(data)
		const local = Buffer.alloc(30)
		local.writeUInt32LE(0x04034b50, 0); local.writeUInt16LE(20, 4); local.writeUInt32LE(crc, 14)
		local.writeUInt32LE(data.length, 18); local.writeUInt32LE(data.length, 22); local.writeUInt16LE(nameBytes.length, 26)
		const central = Buffer.alloc(46)
		central.writeUInt32LE(0x02014b50, 0); central.writeUInt16LE(20, 4); central.writeUInt16LE(20, 6)
		central.writeUInt32LE(crc, 16); central.writeUInt32LE(data.length, 20); central.writeUInt32LE(data.length, 24)
		central.writeUInt16LE(nameBytes.length, 28); central.writeUInt32LE(offset, 42)
		locals.push(local, nameBytes, data)
		centrals.push(central, nameBytes)
		offset += 30 + nameBytes.length + data.length
	}
	const centralSize = centrals.reduce((n, b) => n + b.length, 0)
	const end = Buffer.alloc(22)
	end.writeUInt32LE(0x06054b50, 0); end.writeUInt16LE(entries.size, 8); end.writeUInt16LE(entries.size, 10)
	end.writeUInt32LE(centralSize, 12); end.writeUInt32LE(offset, 16)
	return Buffer.concat([...locals, ...centrals, end])
}
