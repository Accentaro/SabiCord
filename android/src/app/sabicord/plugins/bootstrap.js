// Sabicord's plugin runtime, the JS half. Runs once per launch before any plugin; PluginRuntime drives it through
// globalThis.__sabicord. Plugins are built the way Valenced builds them: one script whose value is the module's
// exports, with `default` set to `plugin({ ... })`.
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
	const loaded = {};
	/** Message hooks, in registration order: { id, handler }. */
	const beforeSend = [];
	/** Work plugins deferred from start: { id, fn }. */
	const deferred = [];
	/** Button callbacks by id: { id (plugin), fn }. */
	const callbacks = {};
	let nextCallback = 1;

	/** A plugin's declared settings ({ key: { type, label, description, default } }) with their saved values. */
	const settingsOf = id => {
		const schema = loaded[id].definition.settings ?? {};
		const saved = (call('storage.get', { plugin: id }) ?? {}).settings ?? {};
		const values = {};
		for (const [key, field] of Object.entries(schema)) values[key] = key in saved ? saved[key] : field.default;
		return values;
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
			const exports = (0, eval)(call('plugin.code', { plugin: id }));
			const definition = exports && (exports.default ?? exports);
			if (!definition || typeof definition !== 'object') throw new Error('the script does not export plugin({ ... })');
			loaded[id] = { definition, cleanups: [] };
			return true;
		},

		/**
		 * Runs preInit with the themes API and returns what was registered as package groups (themes with their colours
		 * evaluated against Discord's raw palette), or undefined when nothing was.
		 */
		preInit(id, raw) {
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
							colors: theme.getColors({ raw: { ...raw } }),
							background: background && {
								url: background.path,
								opacity: background.opacity ?? 1,
								dimming: background.dimming ?? 0.7,
								blur: background.blur ?? 0,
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

		/** Runs start with Sabicord's runtime API. */
		start(id) {
			const entry = loaded[id];
			if (typeof entry.definition.start !== 'function') return;
			entry.definition.start({
				plugin: info(id),
				cleanup: fn => entry.cleanups.push(fn),
				messages: {
					/** handler(message) may change message.content before it is sent or edited. */
					onBeforeSend(handler) {
						const item = { id, handler };
						beforeSend.push(item);
						return () => remove(beforeSend, item);
					},
				},
				storage: {
					get: key => (call('storage.get', { plugin: id }) ?? {})[key],
					set: (key, value) => call('storage.set', { plugin: id, key, value }),
				},
				net: {
					/** Blocking GET; runs on the plugin thread, never Discord's. */
					fetchText: url => call('net.fetchText', { url }),
				},
				settings: settingsOf(id),
				/** Runs fn after every plugin has started, on the plugin thread: the place for slow work (network). */
				defer: fn => deferred.push({ id, fn }),
				ui: {
					/**
					 * A button cloned from the node with semantic id `after` and placed after it: same look, `icon` (a Discord
					 * asset name such as 'StarIcon', or res://ic_mana_*) and `label`. `onPress` runs on the plugin thread.
					 */
					addButton({ after, icon, label, onPress }) {
						const callback = nextCallback++;
						callbacks[callback] = { id, fn: onPress };
						call('ui.addButton', { plugin: id, callback, after, icon, label });
					},
				},
				navigation: {
					/** Opens a server by id, or Favorites with '@favorites' (Valenced's transitionToGuild). */
					openGuild: guild => call('navigation.openGuild', { guild: String(guild) }) === true,
					/** Opens Discord's Settings. */
					openSettings: () => call('navigation.openSettings', {}) === true,
				},
				chat: {
					/** Types text into the chat box at the cursor; false when no chat box is open. */
					insertText: text => call('chat.insertText', { text: String(text) }) === true,
				},
				log: message => call('log', { plugin: id, message: String(message) }),
			});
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

		/** A tap on a plugin's button. */
		callback(callback) {
			const entry = callbacks[callback];
			if (!entry) return;
			try {
				entry.fn();
			} catch (error) {
				report(entry.id, error);
			}
		},

		/** The settings a plugin declares, for the Plugins page: [{ key, type, label, description, value }]. */
		settings(id) {
			const schema = loaded[id]?.definition.settings ?? {};
			const values = settingsOf(id);
			return Object.entries(schema).map(([key, field]) => ({
				key, type: field.type ?? 'switch', label: field.label ?? key, description: field.description ?? '', value: values[key],
			}));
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
