import { host } from './host'
import { Page, TableRadioGroup, TableRadioRow, TableRowGroup, TableSliderRow, TableSwitchRow } from './components'
import { createSettingsStorage } from './storage'
import type { Element, PluginDefinition, SettingsControls, SettingsSchema, SettingsValues } from './types'

export function definePluginSettings<const S extends SettingsSchema>(schema: S): S {
	return schema
}

/** Defines a plugin, as Valenced's `plugin()` does: `export default plugin({ ... })`. */
export function plugin<S extends SettingsSchema = Record<string, never>>(definition: PluginDefinition<S>) {
	type Values = SettingsValues<S>
	const schema: SettingsSchema = definition.settings ?? {}
	const fields = Object.entries(schema)
	const defaults = Object.fromEntries(fields.map(([key, field]) => [key, field.default])) as Values
	const preferences = createSettingsStorage(defaults)
	const settings = new Proxy(defaults, { get: (_, key) => Reflect.get(preferences.get(), key) })
	const controls: SettingsControls<Values> = {
		settings,
		setSettings: preferences.set,
		onSettingsChange(listener) {
			const unsubscribe = preferences.subscribe(listener)
			host.cleanup(unsubscribe)
			return unsubscribe
		},
	}
	const { SettingsComponent, start } = definition
	const settingPage = () => {
		const sections: Element[] = []
		let rows: Element[] = []
		for (const [key, field] of fields) {
			if (field.type === 'hidden') continue
			const value = preferences.get()[key]
			const set = (value: unknown) => controls.setSettings({ [key]: value } as Partial<Values>)
			const { label, description: subLabel, icon } = field
			if (field.type === 'switch') {
				rows.push(TableSwitchRow({ label, subLabel, icon, value: Boolean(value), onValueChange: set }))
			} else if (field.type === 'slider') {
				rows.push(TableSliderRow({ ...field, subLabel, value: Number(value), onValueChange: set }))
			} else {
				if (rows.length) sections.push(TableRowGroup({ children: rows }))
				rows = []
				sections.push(TableRadioGroup({
					title: label, value: String(value), onChange: set,
					children: field.options.map(option => TableRadioRow(option)),
				}))
			}
		}
		if (rows.length) sections.push(TableRowGroup({ children: rows }))
		return Page({ children: sections })
	}
	return {
		...definition,
		start: start && ((api: { plugin: typeof host.info; cleanup(fn: () => void): void }) => start({ ...api, ...controls })),
		SettingsComponent: SettingsComponent
			? (fromSurface?: boolean) => SettingsComponent({ api: { plugin: host.info, ...controls }, fromSurface })
			: fields.some(([, field]) => field.type !== 'hidden') ? settingPage : undefined,
	}
}
