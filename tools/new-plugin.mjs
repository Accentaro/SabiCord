import { mkdirSync, writeFileSync } from 'node:fs'
import { join, resolve } from 'node:path'

const [folder, id, title] = process.argv.slice(2)
if (!folder || !id || !/^[a-z0-9][a-z0-9._-]{0,99}$/.test(id) || !title) {
	throw new Error('Usage: node tools/new-plugin.mjs <new folder> <plugin id> <name>')
}
const directory = resolve(folder)
mkdirSync(directory)
const manifest = {
	format: 1,
	id,
	name: title,
	version: '1.0.0',
	dependencies: { 'sabicord.api': { version: '>=2 <3' } },
	dist: { script: 'index.js' },
}
writeFileSync(join(directory, 'manifest.json'), JSON.stringify(manifest, null, '\t') + '\n')
writeFileSync(join(directory, 'index.ts'), `import { log, plugin } from '@sabicord/api'

export default plugin({
	start() {
		log('Started')
	},
})
`)
console.log(directory)
