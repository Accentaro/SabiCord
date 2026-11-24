// Builds a plugin ZIP in Valenced's format: manifest.json, index.js (one IIFE whose value is the module's exports,
// `default` being `plugin({ ... })`), the plugin's assets/ and its licence files. The same ZIP installs on Sabicord
// (Settings > Sabicord > Plugins, gear > Import) and, for plugins that only use the themes API, on Valenced.
//
// usage: node tools/build-plugin.mjs <plugin dir> [out.zip] [--watch] [--install]
//   <plugin dir>   manifest.json and index.ts(x) or js/index.ts(x)
//   out.zip        default: build/plugins/<plugin id>.zip
// `@sabicord/api` imports are bundled from api/sabicord-api, with JSX running through its runtime. Every other import
// that is not the plugin's own file becomes a stub: Valenced plugins' imports are only ever read by code Phoenix does
// not run.
import { existsSync, mkdirSync, readdirSync, readFileSync, statSync, watch, writeFileSync } from 'node:fs'
import { createRequire } from 'node:module'
import { dirname, join, relative, resolve } from 'node:path'
import { fileURLToPath, pathToFileURL } from 'node:url'
import { findPackageJson, zip } from './lib.mjs'
import { call } from './sabi.mjs'

const here = dirname(fileURLToPath(import.meta.url))
const [pluginArg, ...args] = process.argv.slice(2)
if (!pluginArg) throw new Error('Usage: node tools/build-plugin.mjs <plugin dir> [out.zip] [--watch] [--install]')
const watching = args.includes('--watch')
const installing = args.includes('--install')
const outOption = args.find(arg => !arg.startsWith('--'))
const pluginDir = resolve(pluginArg)

const { rolldown } = await import(pathToFileURL(createRequire(findPackageJson(pluginDir)).resolve('rolldown')).href)
const STUB = '\0sabicord-stub'
const apiSource = join(here, '..', 'api', 'sabicord-api', 'src')
const uiSource = join(here, '..', 'api', 'sabicord-ui', 'src')
const API_MODULES = {
	'@sabicord/api': join(apiSource, 'index.ts'),
	'@sabicord/api/components': join(apiSource, 'components.ts'),
	'@sabicord/api/jsx-runtime': join(apiSource, 'jsx-runtime.ts'),
	'@sabicord/ui/components': join(uiSource, 'components.ts'),
	'@sabicord/ui/motion': join(uiSource, 'motion.ts'),
	'@sabicord/ui/surfaces': join(uiSource, 'surfaces.ts'),
	'@sabicord/discord': join(here, '..', 'api', 'sabicord-discord', 'src', 'index.ts'),
}
async function build() {
	const began = performance.now()
	const manifest = JSON.parse(readFileSync(join(pluginDir, 'manifest.json'), 'utf8'))
	if (!manifest.id || !manifest.name) throw new Error('manifest.json needs an id and a name')
	const entry = ['js/index.ts', 'js/index.tsx', 'index.ts', 'index.tsx'].map(p => join(pluginDir, p)).find(existsSync)
	if (!entry) throw new Error(`no index.ts(x) or js/index.ts(x) in ${pluginDir}`)
	const out = outOption ?? join(here, '..', 'build', 'plugins', `${manifest.id}.zip`)
	mkdirSync(dirname(out), { recursive: true })
	const bundle = await rolldown({
		input: entry,
		shimMissingExports: true,
		logLevel: 'silent',
		transform: { jsx: { runtime: 'automatic', importSource: '@sabicord/api' } },
		plugins: [{
			name: 'sabicord-api',
			resolveId: id => Object.hasOwn(API_MODULES, id) ? API_MODULES[id] : null,
		}, {
			name: 'stub-imports',
			resolveId: id => (id === STUB || !(id.startsWith('.') || id.startsWith('/') || /^[A-Za-z]:[\\/]/.test(id)) ? STUB : null),
			load: id => (id === STUB ? 'export default globalThis.valenced' : null),
		}],
	})
	let code
	try {
		const { output } = await bundle.generate({ format: 'iife', minify: true })
		code = output[0].code
	} finally {
		await bundle.close()
	}
	const script = manifest.dist?.script ?? 'index.js'
	const files = new Map()
	files.set('manifest.json', Buffer.from(JSON.stringify({ ...manifest, dist: { ...manifest.dist, script } }, null, '\t')))
	files.set(script, Buffer.from(code))
	const addTree = folder => {
		for (const name of readdirSync(folder)) {
			const path = join(folder, name)
			if (statSync(path).isDirectory()) addTree(path)
			else files.set(relative(pluginDir, path).replaceAll('\\', '/'), readFileSync(path))
		}
	}
	if (existsSync(join(pluginDir, 'assets'))) addTree(join(pluginDir, 'assets'))
	for (const name of readdirSync(pluginDir)) {
		if (/^(LICEN[CS]E|COPYING|OFL|CREDITS|NOTICE)/i.test(name)) files.set(name, readFileSync(join(pluginDir, name)))
	}
	const archive = zip(files)
	writeFileSync(out, archive)
	console.log(`${manifest.name}: ${files.size} files, ${code.length} bytes of script -> ${out}`)
	if (installing) {
		const result = await call('install', { package: archive.toString('base64') })
		console.log(`Reloaded ${result.id} in ${Math.round(performance.now() - began)} ms`)
	}
}

if (!watching) await build()
else {
	const report = error => console.error(error.message)
	let queue = build().catch(report)
	let timer
	watch(pluginDir, { recursive: true }, (_event, path) => {
		if (path) {
			const file = resolve(pluginDir, path)
			if (file === (outOption && resolve(outOption)) || /(^|[\\/])(node_modules|\.git)([\\/]|$)/.test(path)) return
		}
		clearTimeout(timer)
		timer = setTimeout(() => { queue = queue.then(build).catch(report) }, 120)
	})
	console.log(`Watching ${pluginDir}`)
}
