import { host } from './host'

export { plugin } from './plugin'
export { getAssetByName } from './icons'
export { Animation } from './animation'
export type * from './types'

/** Message hooks. */
export const messages = host.messages
/** The chat box. */
export const chat = host.chat
export const navigation = host.navigation
/** Buttons next to Discord's, and the colour and image pickers. */
export const ui = host.ui
/** The chat box's avatar and background. */
export const chatbox = host.chatbox
export const net = host.net
/** The plugin's raw key-value storage; `jsonStorage` is the usual way to keep settings. */
export const storage = host.storage
export const log = host.log
/** Runs fn after every plugin has started, on the plugin thread: the place for slow work such as downloads. */
export const defer = host.defer
