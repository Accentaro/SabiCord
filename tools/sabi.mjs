import { readFileSync } from 'node:fs'
import { createConnection } from 'node:net'
import { pathToFileURL } from 'node:url'

export async function call(method, params = {}) {
	const key = readFileSync(new URL('../.local/dev-bridge.key', import.meta.url), 'utf8').trim()
	const socket = createConnection({ host: '127.0.0.1', port: 38747 })
	socket.setEncoding('utf8')
	socket.setTimeout(method === 'install' ? 12000 : 2500, () => socket.destroy(new Error('Sabicord did not answer')))
	socket.once('connect', () => socket.write(JSON.stringify({ jsonrpc: '2.0', id: 1, method, params, key }) + '\n'))
	let answer = ''
	for await (const chunk of socket) {
		answer += chunk
		if (answer.endsWith('\n')) break
	}
	if (!answer) throw new Error('The bridge closed the connection. Check the dev key on the emulator.')
	const response = JSON.parse(answer)
	if (response.error) throw new Error(response.error.message)
	return response.result
}

if (process.argv[1] && pathToFileURL(process.argv[1]).href === import.meta.url) {
	const [method, json = '{}'] = process.argv.slice(2)
	if (!method) throw new Error('Usage: node tools/sabi.mjs <method> [JSON parameters]')
	const params = JSON.parse(json)
	process.stdout.write(JSON.stringify(await call(method, params), null, 2) + '\n')
}
