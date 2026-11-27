import { getAssetByName, ui } from '@sabicord/api'
import type { Element, StartApi } from '@sabicord/api'
import { Page, TableRow, TableRowGroup } from '@sabicord/ui/components'
import { dmActionScroll, editorButtons, groups, messageReactionStrip } from './layout-catalog'
import { arrange, load, move, present, reset, save, surfaceNames } from './layouts'
import type { Surface } from './layouts'

type EditorSettings = {
	customizeSettings: boolean
	customizeMessageActions: boolean
}

const actionSurfaces = ['message', 'dm', 'channel'] as const
let selected: { surface: Surface } | undefined
let reconcile: () => void = () => {}

export const canEditLayouts = Boolean(ui.openSettings && ui.replaceRow)

export function installEditors({ settings, onSettingsChange, cleanup }: StartApi<EditorSettings>) {
	const open = ui.openSettings
	if (!open || !ui.replaceRow) return
	const active: (() => void)[] = []
	const clear = () => {
		for (const remove of active.splice(0).reverse()) remove()
	}
	const install = (surface: Surface) => {
		active.push(present(groups[surface], surface))
		if (surface === 'dm' && dmActionScroll && ui.fitScrollViewport) {
			active.push(ui.fitScrollViewport(dmActionScroll))
		}
		if (surface === 'message' && load(surface).hidden.includes('reactions')) {
			active.push(ui.hide(messageReactionStrip))
		}
		const { into } = editorButtons[surface]
		const anchor = surface === 'settings' ? { id: 'settings-overview-title', parents: 2 }
			: surface === 'message' && !load(surface).hidden.includes('reactions')
				? { ...messageReactionStrip, fallbackIds: ['message.actions.reply', 'message.actions.forward'] } : into
		active.push(ui.add(anchor, {
			type: 'view',
			props: { role: 'button', width: 44, height: 44, align: 'center', justify: 'center' },
			children: [{ type: 'image', props: { uri: getAssetByName('SettingsIcon'), width: 24, height: 24 } }],
			label: 'Edit ' + surfaceNames[surface].toLowerCase() + ' layout',
			id: `sabicord.declutter.editor.${surface}`,
			onPress: () => {
				selected = { surface }
				if (!open(anchor)) selected = undefined
			},
		}))
	}
	reconcile = () => {
		clear()
		if (settings.customizeSettings) install('settings')
		if (settings.customizeMessageActions) {
			for (const surface of actionSurfaces) install(surface)
		}
	}
	reconcile()
	onSettingsChange(reconcile)
	cleanup(() => {
		clear()
		selected = undefined
	})
}

export function renderEditor() {
	if (!selected) return
	const { surface } = selected
	if (ui.find(editorButtons[surface].into).length !== 1) {
		selected = undefined
		return
	}
	const prefs = load(surface)
	const surfaceGroups = groups[surface]
	const availableGroups = surfaceGroups.filter(section => ui.find(section.anchor).length === 1)
	const sections = arrange(surfaceGroups, prefs, availableGroups)
		.map(section => ({
			...section,
			rows: section.rows.flatMap(row => {
				const title = ui.readTitle?.(row.target)
				if (title) return [{ ...row, label: title }]
				return ui.find(row.target).length === 1 ? [row] : []
			}),
		}))
	const update = (next: typeof prefs) => {
		save(surface, next)
		reconcile()
	}
	const setVisible = (id: string, show: boolean) => update({
		...prefs,
		hidden: show ? prefs.hidden.filter(key => key !== id) : [...prefs.hidden, id],
	})
	const hasReactionStrip = surface === 'message' && ui.find(messageReactionStrip).length === 1
	const editorRow = (itemId: string, label: string, onDrop?: (position: [string, boolean]) => void): Element => {
		const visible = !prefs.hidden.includes(itemId)
		return { $: 'TableReorderRow', props: { itemId, label, visible, onToggle: () => setVisible(itemId, !visible), onDrop }, children: [] }
	}
	return (
		<Page>
			<TableRowGroup title={surfaceNames[surface]}>
				<TableRow label="Restore defaults" onPress={() => { reset(surface); reconcile() }} />
				{hasReactionStrip && editorRow('reactions', 'Reactions')}
			</TableRowGroup>
			{sections.map(section => (
				<TableRowGroup title={section.label}>
					{section.rows.map(item => editorRow(item.id, item.label, ([source, after]) => {
						const destination = section.rows.filter(row => row.id !== source)
						const index = destination.findIndex(row => row.id === item.id)
						if (index >= 0) update(move(sections, prefs, source, section.id, index + Number(after)))
					}))}
				</TableRowGroup>
			))}
		</Page>
	)
}
