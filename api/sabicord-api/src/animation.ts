import type { AnimationOptions, UiValue } from './types'

/**
 * Ready-made animations that match how Discord moves things, to pass wherever an API takes `AnimationOptions`:
 *
 *     ui.add(surface, { type: 'view', ...animate(visible, Animation.standard) })
 */
export const Animation = {
	/** The change shows at once. */
	none: { duration: 0, easing: 'linear' },
	fast: { duration: 150, easing: 'decelerate' },
	/** Discord's usual 200 ms ease. */
	standard: { duration: 200, easing: 'standard' },
	slow: { duration: 350, easing: 'standard' },
} as const satisfies Record<string, AnimationOptions>

/** Controls an element's visibility with a fade and scale transition. */
export function animate(visible: UiValue, motion: AnimationOptions = Animation.standard) {
	return { visible, motion }
}
