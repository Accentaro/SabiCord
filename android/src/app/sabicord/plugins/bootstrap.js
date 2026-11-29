// Sabicord's plugin runtime, the JS half. Runs once per launch before any plugin; PluginRuntime drives it through
// globalThis.__sabicord. Plugins are built the way Valenced builds them: one script whose value is the module's
// exports, with `default` set to the plugin's definition. A plugin reaches this runtime through `@sabicord/api`, whose
// exports read the host object `hostApi(id)` builds, handed over in globalThis.__sabicordPlugin while the script loads.
'use strict';
(function () {
	/** Calls Java (PluginRuntime.host) with JSON in and out. */
	const call = (name, data) => {
		const answer = __host(name, data === undefined ? undefined : JSON.stringify(data));
		return answer === undefined ? undefined : JSON.parse(answer);
	};

	// Valenced plugins read Valenced's React runtime while they load. On Phoenix only their themes run, so every
	// access gets a harmless stub instead of a ReferenceError.
	const stub = new Proxy(function () {}, {
		get: (target, key) => (key === Symbol.toPrimitive ? () => '' : key === 'then' ? undefined : stub),
		apply: () => stub,
		construct: () => stub,
	});
	globalThis.valenced = stub;
	globalThis.plugin = definition => definition;

	/** Plugin id to { definition, cleanups }. */
	const loaded = Object.create(null);
	let rawPalette;
	/** Message hooks, in registration order: { id, handler }. */
	const beforeSend = [];
	/** Work plugins deferred from start: { id, fn }. */
	const deferred = [];
	/** Callbacks Java calls by number (buttons, settings handlers, pickers): { id (plugin), fn, once }. */
	const callbacks = {};
	/** The callbacks of each plugin's last settings page; the next render replaces them. */
	const pageCallbacks = Object.create(null);
	let nextCallback = 1;

	const register = (id, fn, once) => {
		const callback = nextCallback++;
		callbacks[callback] = { id, fn, once };
		return callback;
	};
	const report = (id, error) => call('error', { plugin: id, message: String((error && error.stack) || error) });
	const remove = (list, item) => {
		const index = list.indexOf(item);
		if (index >= 0) list.splice(index, 1);
	};
	const run = message => {
		for (const { id, handler } of beforeSend) {
			try {
				handler(message);
			} catch (error) {
				report(id, error);
			}
		}
	};
	const info = id => ({ id, manifest: call('plugin.manifest', { plugin: id }), reportError: error => report(id, error) });

	/** What `@sabicord/api` exports for plugin `id`. */
	const hostApi = id => {
		const entry = loaded[id];
		const registration = (name, params, removal) => {
			const registered = [];
			const bind = handler => {
				if (!handler) return undefined;
				const callback = register(id, handler);
				registered.push(callback);
				return callback;
			};
			let rule;
			try {
				rule = call(name, { ...(typeof params === 'function' ? params(bind) : params), plugin: id });
			} catch (error) {
				for (const callback of registered) delete callbacks[callback];
				throw error;
			}
			let disposed = false;
			const dispose = () => {
				if (disposed) return;
				call(removal, { plugin: id, id: rule });
				disposed = true;
				for (const callback of registered) delete callbacks[callback];
				remove(entry.cleanups, dispose);
			};
			entry.cleanups.push(dispose);
			return dispose;
		};
		const rule = (selector, action, data, options) => registration('ui.rule', { selector, action, data, options }, 'ui.removeRule');
		const serializeElement = (input, bind) => {
			const { onPress, onLongPress, children, control, ...element } = input.native ?? input;
			return {
				...element,
				on: { press: bind(onPress), longPress: bind(onLongPress) },
				control: control && {
					$: control.component,
					props: { ...control.props, onValueChange: { $cb: bind(control.onValueChange) } },
				},
				children: children?.map(child => serializeElement(child, bind)),
			};
		};
		const add = (selector, element) => registration('ui.rule', bind => ({
			selector, action: 'add', data: serializeElement(element, bind),
		}), 'ui.removeRule');
		const showModal = (kind, { content, onDismiss, onConfirm, ...options }) => {
			const owned = [];
			const dismiss = register(id, () => {
				for (const callback of owned) delete callbacks[callback];
				onDismiss?.();
			}, true);
			try {
				const confirm = onConfirm ? register(id, onConfirm, true) : undefined;
				if (confirm !== undefined) owned.push(confirm);
				call('ui.modal.open', {
					...options, plugin: id, kind, dismiss,
					content: content && serialize(id, content, owned),
					confirm,
				});
			} catch (error) {
				for (const callback of owned) delete callbacks[callback];
				delete callbacks[dismiss];
				throw error;
			}
			return () => call('ui.modal.close', { plugin: id, dismiss });
		};
		return {
			info: info(id),
			cleanup: fn => entry.cleanups.push(fn),
			storage: {
				get: key => (call('storage.get', { plugin: id }) ?? {})[key],
				set: (key, value) => call('storage.set', { plugin: id, key, value }),
			},
			net: {
				/** Blocking GET; runs on the plugin thread, never Discord's. */
				watchText: (url, interval, delay, listener) => registration('net.watchText', bind => {
					const callback = bind(() => {
						const text = call('net.takeText', { plugin: id, id: callback });
						if (text !== null) listener(text);
					});
					return { url, interval, delay, callback };
				}, 'net.unwatchText'),
				fetchText: url => call('net.fetchText', { url }),
			},
			log: message => call('log', { plugin: id, message: String(message) }),
			/** Runs fn after every plugin has started, on the plugin thread: the place for slow work (network). */
			defer: fn => deferred.push({ id, fn }),
			messages: {
				/** handler(message) may change message.content before it is sent or edited. */
				onBeforeSend(handler) {
					const item = { id, handler };
					beforeSend.push(item);
					return () => remove(beforeSend, item);
				},
			},
			chat: {
				/** Types text into the chat box at the cursor; false when no chat box is open. */
				insertText: text => call('chat.insertText', { text: String(text) }) === true,
				useClassicTypingIndicators: () => registration('chat.classicTyping.add', {}, 'chat.classicTyping.remove'),
				configureGifProviders: settings => call('chat.gifProviders', { plugin: id, settings }),
			},
			gateway: {
				on: (event, handler) => registration('gateway.on', bind => ({ event, callback: bind(handler) }), 'gateway.off'),
			},
			user: { current: () => call('user.current') },
			stores: { guildIds: () => call('stores.guildIds') },
			commands: {
				register: (name, handler) => registration('commands.register', bind => ({ name, callback: bind(handler) }), 'commands.remove'),
			},
			toast: text => call('toast', { text: String(text) }),
			notifications: {
				show(title, text) {
					if (call('notification.show', { plugin: id, title, text }) !== true) return false;
					if (!entry.notificationCleanup) {
						entry.notificationCleanup = true;
						entry.cleanups.push(() => call('notification.cancel', { plugin: id }));
					}
					return true;
				},
				cancel: () => call('notification.cancel', { plugin: id }),
			},
			clipboard: {
				readText: () => call('clipboard.readText'),
				writeText: text => call('clipboard.writeText', { text: String(text) }),
			},
			navigation: {
				open: target => call('navigation.open', { target }) === true,
				openGuild: guild => call('navigation.open', { target: guild === '@favorites' ? guild : 'guilds/' + guild }) === true,
				openSettings: () => call('navigation.open', { target: 'settings' }) === true,
			},
			ui: {
				addMessageAction: ({ label, icon, onPress }) => registration('ui.rule', bind => {
					const template = { id: 'message.actions.reply', fallbackIds: ['message.actions.forward', 'message.actions.copy_text'] };
					return {
						selector: { ...template, parents: 1, type: 'view' },
						action: 'add',
						messageAction: true,
						data: serializeElement({
							template, label, replaceText: label, icon,
							onPress: () => onPress({ messageId: call('messageAction.selected', { plugin: id }) }),
						}, bind),
					};
				}, 'ui.removeRule'),
				showSheet: options => showModal('sheet', options),
				confirm: options => showModal('confirm', options),
                quoteEnable: () => call('quote.enable', { plugin: id }),
                quoteOpen: (settings, callback) => call('quote.open', { plugin: id, settings, callback: register(id, callback, true) }),
				excludeRulesWhile: semantic => registration('ui.excludeRulesWhile', { semantic }, 'ui.removeRule'),
				observeAvatars: (selector, listener) => registration('ui.rule', bind => ({
					selector, action: 'observeAvatars', data: { callback: bind(listener) },
				}), 'ui.removeRule'),
				find: selector => call('ui.find', { plugin: id, selector }),
				scope: (scope, relative) => ({ ...relative, scope }),
				oneOf: alternatives => ({ alternatives }),
				readTitle: selector => call('ui.readTitle', { plugin: id, selector }),
				patch: (selector, props, options) => rule(selector, 'patch', props, options),
				fitScrollViewport: selector => rule(selector, 'fitScrollViewport'),
				rewriteText: (selector, props) => rule(selector, 'rewriteText', props),
				copyColor: (selector, options) => rule(selector, 'copyColor', options),
				hide: selector => rule(selector, 'hide'),
				hideIfChildCountAtMost: (selector, children, { maximum, childType }) =>
					rule(selector, 'hideIfChildCountAtMost', { children, maximum, childType }),
				hideAssetAncestors: (selector, { includes, parents, type }) => rule({
					...(typeof selector === 'string' ? { id: selector } : selector),
					descendant: { prop: 'uri', includes, parents, type },
				}, 'hide'),
				hideChildren: (selector, from) => rule({
					...(typeof selector === 'string' ? { id: selector } : selector),
					childrenFrom: from,
				}, 'hide'),
				add,
				replaceRow: (destination, descriptor) => registration('ui.rule', bind => ({
					selector: destination, action: 'replace', data: serializeElement(descriptor, bind),
				}), 'ui.removeRule'),
				on: (selector, event, handler, options) =>
					registration('ui.on', bind => ({ selector, event, intercept: options?.intercept, callback: bind(handler) }), 'ui.off'),
				emit: (selector, event) => call('ui.emit', { selector, event }) === true,
				openSettings: selector => call('ui.openSettings', { selector, plugin: id }) === true,
				decorate: (selector, options) => registration('ui.decorate', { selector, options }, 'ui.removeDecoration'),
				/**
				 * A button cloned from the node with semantic id `after` and placed after it: same look, `icon` (a
				 * `res://ic_mana_*` uri) and `label`. `onPress` runs on the plugin thread.
				 */
				addButton({ after, icon, label, onPress }) {
					return add(after, { clone: true, icon, label, onPress });
				},
				/** Opens the colour picker on the current colour (0xRRGGBB); onSelect gets the chosen one. */
				showColourPicker: (colour, onSelect) => call('ui.pickColour', { plugin: id, callback: register(id, onSelect, true), colour }),
				/** Opens the gallery; onPick gets the path of a copy scaled down to fit maxWidth x maxHeight. */
				pickImage: ({ maxWidth, maxHeight }, onPick) =>
					call('ui.pickImage', { plugin: id, callback: register(id, onPick, true), maxWidth, maxHeight }),
				deleteImage: path => call('ui.deleteImage', { plugin: id, path }),
			},
		};
	};

	/** A settings page as plain JSON: the handlers become callback numbers Java calls back through `callback`. */
	const serialize = (id, node, scope = pageCallbacks[id] ??= []) => {
		if (Array.isArray(node)) return node.map(child => serialize(id, child, scope));
		if (node === null || typeof node !== 'object') return node;
		const props = {};
		for (const [key, value] of Object.entries(node.props)) {
			if (typeof value === 'function') {
				const callback = register(id, value);
				scope.push(callback);
				props[key] = { $cb: callback };
			} else {
				props[key] = value && typeof value === 'object' && typeof value.$ === 'string' ? serialize(id, value, scope) : value;
			}
		}
		return { $: node.$, props, children: node.children.map(child => serialize(id, child, scope)) };
	};

	/** Valenced's themes API, recording into `groups`. */
	const themesApi = groups => {
		const group = id => (groups[id] ??= { name: id, themes: {}, iconPacks: {}, fontPacks: {}, emojiPacks: {} });
		return {
			registerGroup: (id, definition) => Object.assign(group(id), { name: definition.name, description: definition.description }),
			registerTheme: (groupId, id, theme) => { group(groupId).themes[id] = theme },
			registerIconPack: (groupId, id, pack) => { group(groupId).iconPacks[id] = pack },
			registerFontPack: (groupId, id, pack) => { group(groupId).fontPacks[id] = pack },
			registerEmojiPack: (groupId, id, pack) => { group(groupId).emojiPacks[id] = pack },
		};
	};

	globalThis.__sabicord = {
		/** Evaluates a plugin's script and keeps its definition. */
		load(id) {
			loaded[id] = { definition: null, cleanups: [] };
			try {
				globalThis.__sabicordPlugin = hostApi(id);
				const exports = (0, eval)(call('plugin.code', { plugin: id }));
				const definition = exports && (exports.default ?? exports);
				if (!definition || typeof definition !== 'object') throw new Error('the script does not export a plugin definition');
				loaded[id].definition = definition;
				return true;
			} finally {
				delete globalThis.__sabicordPlugin;
			}
		},

		/**
		 * Runs preInit with the themes API and returns what was registered as package groups (themes with their colours
		 * evaluated against Discord's raw palette), or undefined when nothing was.
		 */
		preInit(id) {
			const entry = loaded[id];
			if (typeof entry.definition.preInit !== 'function') return undefined;
			const groups = {};
			entry.definition.preInit({ themes: themesApi(groups), cleanup: fn => entry.cleanups.push(fn), plugin: info(id) });
			const result = {};
			for (const [groupId, group] of Object.entries(groups)) {
				const themes = {};
				for (const [themeId, theme] of Object.entries(group.themes)) {
					try {
						const background = theme.background;
						themes[themeId] = {
							name: theme.name,
							description: theme.description,
							colors: theme.getColors({ raw: { ...(rawPalette ??= call('plugin.rawPalette', { plugin: id })) } }),
							surfaces: theme.surfaces,
							background: background && {
								url: background.path,
								opacity: background.opacity ?? 1,
								dimming: background.dimming ?? 0.7,
								blur: background.blur ?? 0,
								areas: background.areas,
								surfaces: background.surfaces,
							},
						};
					} catch (error) {
						report(id, error);
					}
				}
				result[groupId] = { ...group, themes };
			}
			return Object.keys(result).length ? result : undefined;
		},

		/** Runs start. */
		start(id) {
			const entry = loaded[id];
			if (typeof entry.definition.start !== 'function') return;
			entry.definition.start({ plugin: info(id), cleanup: fn => entry.cleanups.push(fn) });
		},

		stop(id) {
			const entry = loaded[id];
			if (!entry) return;
			for (const dispose of entry.cleanups.splice(0).reverse()) {
				try {
					dispose();
				} catch (error) {
					report(id, error);
				}
			}
			for (const item of beforeSend.filter(item => item.id === id)) remove(beforeSend, item);
			for (const item of deferred.filter(item => item.id === id)) remove(deferred, item);
			for (const callback of Object.keys(callbacks)) {
				if (callbacks[callback].id === id) delete callbacks[callback];
			}
			delete pageCallbacks[id];
			delete loaded[id];
		},

		runDeferred() {
			for (const { id, fn } of deferred.splice(0)) {
				try {
					fn();
				} catch (error) {
					report(id, error);
				}
			}
		},

		/** A button tap, a settings handler or a picker result; `json` is the value as JSON text, when there is one. */
		callback(callback, json) {
			const entry = callbacks[callback];
			if (!entry) return;
			if (entry.once) delete callbacks[callback];
			try {
				entry.fn(json === undefined ? undefined : JSON.parse(json));
			} catch (error) {
				report(entry.id, error);
			}
		},

		hasSettings: id => typeof loaded[id]?.definition?.SettingsComponent === 'function',

		/** The plugin's settings page as JSON ({ $, props, children }), or undefined when it has none. */
		settings(id, fromSurface) {
			const component = loaded[id]?.definition?.SettingsComponent;
			if (typeof component !== 'function') return undefined;
			for (const callback of pageCallbacks[id] ?? []) delete callbacks[callback];
			pageCallbacks[id] = [];
			return serialize(id, component(fromSurface));
		},

		/** How many message hooks are registered; Java skips messages entirely when there are none. */
		hooks: () => beforeSend.length,

		/** Runs every message hook on { content, channelId, edit, location }. Returns the new content, or undefined. */
		beforeSend(json) {
			const message = { ...JSON.parse(json), location: 'chat_input', cancel: false };
			const before = message.content;
			run(message);
			return typeof message.content === 'string' && message.content !== before ? message.content : undefined;
		},

		/**
		 * A GIF picked in the picker, before Discord sends it (Valenced's `location: 'gif_reply'`). Returns true when a
		 * hook set `message.cancel`, so it is not sent.
		 */
		gifPick(url) {
			const message = { content: url, channelId: '', edit: false, location: 'gif_reply', cancel: false };
			run(message);
			return message.cancel === true;
		},
	};
})();
