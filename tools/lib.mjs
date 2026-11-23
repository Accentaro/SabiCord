// Shared by theme-pack.mjs and build-plugin.mjs.
import { existsSync, readFileSync } from 'node:fs'
import { dirname, join } from 'node:path'
import { fileURLToPath } from 'node:url'
import { crc32 } from 'node:zlib'

const here = dirname(fileURLToPath(import.meta.url))

export function findPackageJson(from) {
	for (let dir = from; ; dir = dirname(dir)) {
		if (existsSync(join(dir, 'node_modules', 'rolldown'))) return join(dir, 'package.json')
		if (dirname(dir) === dir) break
	}
	if (existsSync(join(here, 'node_modules', 'rolldown'))) return join(here, 'package.json')
	throw new Error(`rolldown not found above ${from} or in tools/; run npm install in tools/`)
}

/** Discord's raw palette as `#rrggbb[aa]`, from the table the module ships (lines "NAME aarrggbb"). */
export function stockRaw() {
	const java = readFileSync(join(here, '../android/src/app/sabicord/theme/StockColors.java'), 'utf8')
	const table = java.slice(java.indexOf('RAW = {'), java.indexOf('TOKENS = {'))
	const raw = {}
	for (const literal of table.matchAll(/"((?:[^"\\]|\\.)*)"/g)) {
		for (const line of JSON.parse(`"${literal[1]}"`).split('\n')) {
			const [name, argb] = line.split(' ')
			if (!argb) continue
			raw[name] = '#' + argb.slice(2) + (argb.startsWith('ff') ? '' : argb.slice(0, 2))
		}
	}
	return raw
}

/** A ZIP with stored (uncompressed) entries: images are already compressed and JSON is small. */
export function zip(entries) {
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
