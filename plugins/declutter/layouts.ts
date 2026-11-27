import { storage, ui } from '@sabicord/api'
import type { UiSelector } from '@sabicord/api'

export const surfaceNames = {
	settings: 'Settings',
	message: 'Message actions',
	dm: 'DM actions',
	channel: 'Channel actions',
} as const

export type Surface = keyof typeof surfaceNames
export type Preferences = {
	hidden: string[]
	order: string[]
	sections: Record<string, string>
}
export type Row = {
	id: string
	label: string
	target: UiSelector
}
export type Group = {
	id: string
	label: string
	anchor: UiSelector
	rows: Row[]
}

const initial: Preferences = { hidden: [], order: [], sections: {} }
type SavedLayouts = Partial<Record<Surface, Preferences>>

function read(): SavedLayouts {
	const saved = storage.get('surfaces')
	return saved && typeof saved === 'object' && !Array.isArray(saved) ? saved as SavedLayouts : {}
}

function strings(value: unknown): string[] {
	return Array.isArray(value) ? [...new Set(value.filter((item): item is string => typeof item === 'string'))] : []
}

export function load(surface: Surface): Preferences {
	const saved = read()[surface]
	if (!saved || typeof saved !== 'object') return initial
	const assignments = saved.sections ?? {}
	return {
		hidden: strings(saved.hidden),
		order: strings(saved.order),
		sections: Object.fromEntries(Object.entries(assignments).filter(([, section]) => typeof section === 'string')),
	}
}

export function save(surface: Surface, prefs: Preferences) {
	storage.set('surfaces', { ...read(), [surface]: prefs })
}

export function reset(surface: Surface) {
	const saved = read()
	delete saved[surface]
	storage.set('surfaces', saved)
}

export function arrange(groups: Group[], prefs: Preferences, destinations = groups): Group[] {
	const result = new Map(destinations.map(group => [group.id, { ...group, rows: [] as Row[] }]))
	for (const group of groups) {
		for (const row of group.rows) {
			(result.get(prefs.sections[row.id]) ?? result.get(group.id))?.rows.push(row)
		}
	}
	const order = new Map(prefs.order.map((id, rank) => [id, rank]))
	for (const group of result.values()) {
		const known = group.rows.filter(row => order.has(row.id))
		known.sort((left, right) => (order.get(left.id) ?? 0) - (order.get(right.id) ?? 0))
		let cursor = 0
		group.rows = group.rows.map(row => order.has(row.id) ? known[cursor++] : row)
	}
	return [...result.values()]
}

export function move(groups: Group[], prefs: Preferences, id: string, sectionId: string, index: number): Preferences {
	const destination = groups.find(group => group.id === sectionId)
	if (!destination || !groups.some(group => group.rows.some(row => row.id === id))) return prefs
	const order = destination.rows.filter(row => row.id !== id).map(row => row.id)
	order.splice(Math.max(0, Math.min(index, order.length)), 0, id)
	const moving = new Set(order)
	return {
		...prefs,
		order: [...prefs.order.filter(key => !moving.has(key)), ...order],
		sections: { ...prefs.sections, [id]: sectionId },
	}
}

export function present(groups: Group[], surface: Surface): () => void {
	const replaceRow = ui.replaceRow
	if (!replaceRow) return () => {}
	const prefs = load(surface)
	const hidden = new Set(prefs.hidden)
	const rules: (() => void)[] = []
	const clear = () => { for (const dispose of rules.splice(0).reverse()) dispose() }
	try {
		const arranged = arrange(groups, prefs)
		for (const group of groups) {
			const order = arranged.find(item => item.id === group.id)?.rows ?? []
			if (group.rows.length === order.length && group.rows.every((row, i) => row === order[i])) {
				for (const row of order) if (hidden.has(row.id)) rules.push(ui.hide(row.target))
				continue
			}
			for (const row of group.rows) if (hidden.has(row.id)) rules.push(ui.hide(row.target))
			for (const row of order) {
				if (hidden.has(row.id)) continue
				rules.push(replaceRow(group.anchor, {
					template: row.target,
					id: `sabicord.declutter.${surface}.${row.id}`,
					onPress: () => {
						if (ui.find(row.target).length === 1) ui.emit(row.target, 'press')
					},
				}))
			}
		}
	} catch (error) {
		clear()
		throw error
	}
	return clear
}
