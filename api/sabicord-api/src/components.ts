import { getAssetByName } from './icons'
import type { Element, Node, UiElement, UiProps, UiSelector } from './types'

export type TextVariant = 'text-md/semibold' | 'text-md/normal' | 'text-sm/normal' | 'text-xs/normal'
export type TextColor = 'text-default' | 'text-muted' | 'text-brand' | 'text-feedback-critical'
type Value = string | number | boolean

export const flatten = (children: Node, out: Node[] = []): Node[] => {
	if (Array.isArray(children)) for (const child of children) flatten(child, out)
	else if (children !== null && children !== undefined && children !== false && children !== true) out.push(children)
	return out
}

function element<P extends { children?: Node }>(type: string, icon = false,
	adapt?: (props: P, children: Node[]) => UiElement) {
	return (props: P): Element => {
		const { children, ...values } = props
		const rest: Record<string, unknown> = values
		if (icon && typeof rest.icon === 'string') rest.icon = getAssetByName(rest.icon)
		const flat = flatten(children)
		return { $: type, props: rest, children: flat, native: adapt?.(props, flat) }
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
export interface TextInputProps {
	label: string
	value: string
	placeholder?: string
	maxLength?: number
	onSubmit(value: string): void
	children?: never
}
export interface ChoiceControlProps {
	label: string
	checked: boolean
	disabled?: boolean
	onValueChange(value: boolean): void
	children?: never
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
	template?: UiSelector
	layout?: UiProps
}
export interface TableRowProps extends RowProps {
	/** A `Swatch` or `Thumbnail` shown at the right. */
	trailing?: Node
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

interface LayoutProps {
	direction?: 'row' | 'column'
	gap?: number
	children?: Node
}

interface ImageProps {
	uri: string
	width?: number
	height?: number
	radius?: number
	children?: never
}

function nativeChildren(children: Node[]): UiElement[] {
	return children.flatMap<UiElement>(child => {
		if (typeof child === 'string' || typeof child === 'number') return [{ type: 'text', props: { text: String(child) } } as const]
		return child && typeof child === 'object' && !Array.isArray(child) && child.native ? [child.native] : []
	})
}

function nativeRow(props: TableRowProps, fallback: UiSelector, replaceText = true): UiElement {
	return {
		template: props.template ?? fallback,
		label: props.label,
		replaceText: replaceText ? props.label : undefined,
		props: props.layout,
		icon: props.icon && getAssetByName(props.icon),
		onPress: props.onPress,
	}
}

function nativeControl(
	component: 'TableSwitchRow' | 'TableSliderRow',
	{ onValueChange, template, layout, ...props }: TableSwitchRowProps | TableSliderRowProps,
	height: number,
): UiElement {
	if (props.icon) props.icon = getAssetByName(props.icon)
	return {
		...(template ? { template } : { type: 'view' as const }),
		props: { height, ...layout },
		control: { component, props, onValueChange },
	}
}

/** The page: its children are stacked with space between, and it scrolls. */
export const Page = element<PageProps>('Page')
/** An inline editor. Commit the draft with the keyboard's Done action. */
export const TextInput = element<TextInputProps>('TextInput')
export const SearchInput = element<TextInputProps>('SearchInput')
export const Checkbox = element<ChoiceControlProps>('Checkbox')
export const Radio = element<ChoiceControlProps>('Radio')
export const PopupMenu = element<{ label: string; children?: Node }>('PopupMenu')
export const MenuItem = element<{ label: string; disabled?: boolean; onPress(): void; children?: never }>('MenuItem')
export const Text = element<TextProps>('Text', false, (props, children) => ({
	type: 'text',
	props: { text: children.map(String).join(''), fontSize: props.variant?.startsWith('text-md') ? 16 : 13 },
}))
/** A titled card holding rows. */
export const TableRowGroup = element<GroupProps>('TableRowGroup')
export const TableRow = element<TableRowProps>('TableRow', true, props => nativeRow(props, 'settings.row.appearance'))
export const Button = TableRow
export const IconButton = element<TableRowProps>('TableRow', true, props => nativeRow(props, 'you_bar_notifications_button', false))
export const TableTextRow = element<RowProps & {
	children?: never
	value: string
	maxLength: number
	onValueChange(value: string): void
}>('TableTextRow', true)
export const TableSwitchRow = element<TableSwitchRowProps>('TableSwitchRow', true, props =>
	nativeControl('TableSwitchRow', props, 60))
export const Switch = TableSwitchRow
/** A titled card of `TableRadioRow`s; the one whose value equals the group's is selected. */
export const TableRadioGroup = element<TableRadioGroupProps<Value>>('TableRadioGroup', false, (props, children) => ({
	type: 'view',
	props: { direction: 'row' },
	children: children.flatMap(child => {
		if (child && typeof child === 'object' && !Array.isArray(child) && child.$ === 'TableRadioRow') {
			const { label, value } = child.props as { label: string; value: Value }
			return [nativeRow({ label, onPress: () => props.onChange(value) }, 'settings.row.appearance')]
		}
		return []
	}),
})) as <V extends Value>(
	props: TableRadioGroupProps<V>,
) => Element
export const Tabs = TableRadioGroup
export const TableRadioRow = element<TableRadioRowProps<Value>>('TableRadioRow') as <V extends Value>(
	props: TableRadioRowProps<V>,
) => Element
export const TableSliderRow = element<TableSliderRowProps>('TableSliderRow', true, props =>
	nativeControl('TableSliderRow', props, 90))
export const Slider = TableSliderRow
export const Swatch = element<SwatchProps>('Swatch')
export const Thumbnail = element<ThumbnailProps>('Thumbnail')

export const View = element<LayoutProps>('View', false, ({ direction = 'column', gap = 0 }, children) => ({
	type: 'view', props: { direction, gap }, children: nativeChildren(children),
}))
export const Stack = element<LayoutProps>('Stack', false, (_, children) => ({
	type: 'stack', children: nativeChildren(children),
}))
export const Image = element<ImageProps>('Image', false, ({ uri, width, height, radius }) => ({
	type: 'image', props: { uri, width, height, radius },
}))
export const Avatar = element<ImageProps>('Avatar', false, ({ uri, width, height, radius = 9999 }) => ({
	type: 'image', props: { uri, width, height, radius },
}))

/** The same components under Valenced's `Design` name, so settings pages port with their imports changed. */
export const Design = { Text, TextInput, SearchInput, Checkbox, Radio, PopupMenu, MenuItem, TableRowGroup, TableRow, TableSwitchRow, TableRadioGroup, TableRadioRow, TableSliderRow }
