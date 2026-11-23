import { getAssetByName } from './icons'
import type { Element, Node } from './types'

export type TextVariant = 'text-md/semibold' | 'text-md/normal' | 'text-sm/normal' | 'text-xs/normal'
export type TextColor = 'text-default' | 'text-muted' | 'text-brand' | 'text-feedback-critical'
type Value = string | number | boolean

export const flatten = (children: Node, out: Node[] = []): Node[] => {
	if (Array.isArray(children)) for (const child of children) flatten(child, out)
	else if (children !== null && children !== undefined && children !== false && children !== true) out.push(children)
	return out
}

function element<P extends { children?: Node }>(type: string, icon = false) {
	return (props: P): Element => {
		const { children, ...rest } = props as P & Record<string, unknown>
		if (icon && typeof rest.icon === 'string') rest.icon = getAssetByName(rest.icon)
		return { $: type, props: rest, children: flatten(children) }
	}
}

export interface PageProps {
	children?: Node
}
export interface TextProps {
	variant?: TextVariant
	color?: TextColor
	align?: 'start' | 'center'
	children?: Node
}
export interface GroupProps {
	title?: string
	description?: string
	children?: Node
}
interface RowProps {
	label: string
	subLabel?: string
	/** A name from `getAssetByName`. */
	icon?: string
}
export interface TableRowProps extends RowProps {
	/** A `Swatch` or `Thumbnail` shown at the right. */
	trailing?: Element
	variant?: 'default' | 'danger'
	onPress?(): void
	children?: never
}
export interface TableSwitchRowProps extends RowProps {
	value: boolean
	onValueChange(value: boolean): void
	children?: never
}
export interface TableRadioGroupProps<V extends Value> {
	title?: string
	value: V
	onChange(value: V): void
	children?: Node
}
export interface TableRadioRowProps<V extends Value> {
	label: string
	subLabel?: string
	value: V
	children?: never
}
export interface TableSliderRowProps extends RowProps {
	value: number
	min?: number
	max?: number
	step?: number
	/** `percent` shows the value times 100; `number` shows it as it is, followed by `unit`. */
	display?: 'percent' | 'number'
	unit?: string
	/** Called when the thumb is let go, not while it moves. */
	onValueChange(value: number): void
	children?: never
}
export interface SwatchProps {
	/** 0xRRGGBB. */
	colour: number
	dimmed?: boolean
	children?: never
}
export interface ThumbnailProps {
	/** A file path or URL. */
	uri: string
	dimmed?: boolean
	children?: never
}

/** The page: its children are stacked with space between, and it scrolls. */
export const Page = element<PageProps>('Page')
export const Text = element<TextProps>('Text')
/** A titled card holding rows. */
export const TableRowGroup = element<GroupProps>('TableRowGroup')
export const TableRow = element<TableRowProps>('TableRow', true)
export const TableSwitchRow = element<TableSwitchRowProps>('TableSwitchRow', true)
/** A titled card of `TableRadioRow`s; the one whose value equals the group's is selected. */
export const TableRadioGroup = element<TableRadioGroupProps<Value>>('TableRadioGroup') as <V extends Value>(
	props: TableRadioGroupProps<V>,
) => Element
export const TableRadioRow = element<TableRadioRowProps<Value>>('TableRadioRow') as <V extends Value>(
	props: TableRadioRowProps<V>,
) => Element
export const TableSliderRow = element<TableSliderRowProps>('TableSliderRow', true)
export const Swatch = element<SwatchProps>('Swatch')
export const Thumbnail = element<ThumbnailProps>('Thumbnail')

/** The same components under Valenced's `Design` name, so settings pages port with their imports changed. */
export const Design = { Text, TableRowGroup, TableRow, TableSwitchRow, TableRadioGroup, TableRadioRow, TableSliderRow }
