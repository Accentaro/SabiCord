import type { AnimationOptions } from './types'

/**
 * Ready-made animations that match how Discord moves things, to pass wherever an API takes `AnimationOptions`:
 *
 *     chatbox.configure({ avatar: { ..., animation: Animation.standard }, background })
 */
export const Animation = {
	/** The change shows at once. */
	none: { duration: 0, easing: 'linear' },
	fast: { duration: 150, easing: 'decelerate' },
	/** Discord's usual 200 ms ease. */
	standard: { duration: 200, easing: 'standard' },
	slow: { duration: 350, easing: 'standard' },
} as const satisfies Record<string, AnimationOptions>
