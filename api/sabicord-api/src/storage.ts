import { host } from './host'
import type { DeepPartial, JsonStorage } from './types'

const isObject = (value: unknown): value is Record<string, unknown> =>
	typeof value === 'object' && value !== null && !Array.isArray(value)

function merge(target: Record<string, unknown>, patch: Record<string, unknown>) {
	for (const [key, value] of Object.entries(patch)) {
		const current = target[key]
		if (isObject(value) && isObject(current)) merge(current, value)
		else target[key] = isObject(value) ? merge({}, value) : value
	}
	return target
}

export function createJsonStorage<T extends object>(defaults: T): JsonStorage<T> {
	let value: T | undefined
	const listeners = new Set<(value: T) => void>()
	const get = () =>
		(value ??= merge(merge({}, defaults), (host.storage.get('settings') ?? {}) as Record<string, unknown>) as T)
	return {
		get,
		use: get,
		set(patch: DeepPartial<T>) {
			value = merge(merge({}, get()), patch as Record<string, unknown>) as T
			host.storage.set('settings', value)
			for (const listener of [...listeners]) listener(value)
		},
		subscribe(listener) {
			listeners.add(listener)
			return () => listeners.delete(listener)
		},
	}
}
