import type { Host } from './types'

/** Set by the runtime just before a plugin's script runs, so each plugin captures its own. */
export const host = (globalThis as unknown as { __sabicordPlugin: Host }).__sabicordPlugin
