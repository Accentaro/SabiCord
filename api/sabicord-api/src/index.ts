import { host } from './host'

export { definePluginSettings, plugin } from './plugin'
export { getAssetByName } from './icons'
export { Animation, animate } from './animation'
export type * from './types'
export type * from './generated/props'

/** Message hooks. */
export const messages = host.messages
/** The chat box. */
export const chat = host.chat
export const gateway = host.gateway
export const user = host.user
export const stores = host.stores
export const navigation = host.navigation
export const commands = host.commands
export const toast = host.toast
export const notifications = host.notifications
export const clipboard = host.clipboard
/** Buttons next to Discord's, and the colour and image pickers. */
export const ui = host.ui
export const net = host.net
/** The plugin's raw key-value storage; `jsonStorage` is the usual way to keep settings. */
export const storage = host.storage
export const log = host.log
/** Runs fn after every plugin has started, on the plugin thread: the place for slow work such as downloads. */
export const defer = host.defer
