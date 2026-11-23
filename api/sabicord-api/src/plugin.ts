import { host } from './host'
import { createJsonStorage } from './storage'
import type { PluginDefinition } from './types'

/** Defines a plugin, as Valenced's `plugin()` does: `export default plugin({ ... })`. */
export function plugin<T extends object = Record<string, never>>(definition: PluginDefinition<T>) {
	const jsonStorage = createJsonStorage((definition.jsonStorage?.default ?? {}) as T)
	const { SettingsComponent, start } = definition
	return {
		...definition,
		start: start && ((api: { plugin: typeof host.info; cleanup(fn: () => void): void }) => start({ ...api, jsonStorage })),
		SettingsComponent: SettingsComponent && (() => SettingsComponent({ api: { plugin: host.info, jsonStorage } })),
	}
}
