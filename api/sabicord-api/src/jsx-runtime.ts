import { flatten } from './components'
import type { Node } from './types'

type Component = (props: Record<string, unknown>) => Node

/** Components are plain functions, so JSX runs them straight away: a page is the tree of what they return. */
export function jsx(type: Component, props: Record<string, unknown>): Node {
	return type(props)
}
export const jsxs = jsx
export const jsxDEV = jsx
export const Fragment = (props: { children?: Node }) => flatten(props.children)

export namespace JSX {
	export type Element = import('./types').Element
	export type ElementType = (props: never) => Node
	export interface ElementChildrenAttribute {
		children: unknown
	}
	export interface IntrinsicElements {}
}
