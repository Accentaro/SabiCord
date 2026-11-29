package app.sabicord.plugins;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

import app.sabicord.Diagnostics;
import app.sabicord.bridge.NodeTree;
import app.sabicord.bridge.PropTable;
import app.sabicord.bridge.TreeSelector;
import app.sabicord.theme.Colors;
import app.sabicord.theme.Stock;
import app.sabicord.themes.Files;
import app.sabicord.themes.ThemePackage;

/**
 * Runs plugins, Valenced style. Each enabled plugin's script is evaluated once per launch; {@code preInit} runs at
 * startup with Valenced's themes API, and whatever it registers becomes a theme package (themes, icon, font and emoji
 * packs). Plugins written for Sabicord ({@code sabicord.api} dependency) then get {@code start} with Sabicord's runtime
 * API (see bootstrap.js). One QuickJS engine on one thread; every call has a deadline and fails open.
 */
public final class PluginRuntime {
    private static final int LOAD_TIMEOUT_MS = 5000;
    private static final int HOOK_TIMEOUT_MS = 1500;
    /** start runs while Discord launches, so it must be quick. */
    private static final int START_TIMEOUT_MS = 1500;

    private final PluginRepository repository;
    private final CoreUpdates coreUpdates;
    private PluginRepository.Plugin loading;
    private final Diagnostics diagnostics;
    private final ExecutorService thread = Executors.newSingleThreadExecutor(task -> new Thread(task, "sabicord-plugins"));
    private final List<ThemePackage> packages = new CopyOnWriteArrayList<>();
    private final List<PluginRepository.Plugin> running = new CopyOnWriteArrayList<>();
    private final Map<String, Set<String>> missingSelectors = new ConcurrentHashMap<>();
    private final Gateway gateway = new Gateway((id, json) -> callback(id, json, null));
    private final Map<Integer, String> classicTyping = new ConcurrentHashMap<>();
    private int nextClassicTypingRule;
    private final TextFeeds feeds;
    private final CachedStores stores;
    private JsEngine engine;
    private volatile ChatBridge chat;
    private volatile Commands commands;
    private NodeTree tree;
    private PropTable props;
    private Rules rules;
    private Events events;
    private app.sabicord.settings.QuotePopup quotePopup;
    private volatile boolean quoteEnabled;
    private final Map<Integer, String> messageActionOwners = new ConcurrentHashMap<>();
    public boolean tracksMessageSelection() { return quoteEnabled || !messageActionOwners.isEmpty(); }
    public void setQuotePopup(app.sabicord.settings.QuotePopup popup) { quotePopup = popup; }

    private GifProviders gifProviders;
    private Decorate decorate;
    private volatile Pickers pickers;
    private volatile BiConsumer<PluginRepository.Plugin, Integer> settingsOpener;
    private volatile Consumer<String> settingsCloser;
    private app.sabicord.settings.PluginPopups popups;
    private volatile int messageHooks;

    public PluginRuntime(PluginRepository repository, File storeRoot, Diagnostics diagnostics, CoreUpdates coreUpdates) {
        this.repository = repository;
        stores = new CachedStores(storeRoot);
        this.diagnostics = diagnostics;
        this.coreUpdates = coreUpdates;
        feeds = new TextFeeds(id -> callback(id, null, null), diagnostics);
    }

    /** Theme packages the plugins registered in preInit. */
    public List<ThemePackage> packages() { return packages; }

    /** Plugins loaded this launch. */
    public List<PluginRepository.Plugin> running() { return running; }

    public boolean hasMessageHooks() { return messageHooks > 0; }

    public void setChat(ChatBridge chat) {
        this.chat = chat;
        commands = new Commands(tree, props, chat, (id, json) -> callback(id, json, null));
    }

    public void inspectGateway(byte[] frame) { gateway.inspect(frame); }

    GifProviders gifProviders() { return gifProviders; }

    public byte[] mergeGifResponse(byte[] frame) { return gifProviders.response(frame); }

    public byte[] rewriteIncomingTyping(byte[] frame) {
        return classicTyping.isEmpty() ? null : TypingPresentation.rewrite(frame);
    }

    public byte[] filterCommands(byte[] frame) {
        Commands available = commands;
        return available == null ? null : available.filter(frame);
    }

    public void setPickers(Pickers pickers) { this.pickers = pickers; }

    private String firstText(NodeTree.Node node, int key, int depth) {
        if (node == null || depth > 8) return null;
        if ("text".equals(node.type)) {
            String value = node.string(key);
            if (value != null && !value.trim().isEmpty()) return value;
        }
        for (int child : node.children) {
            String title = firstText(tree.get(child), key, depth + 1);
            if (title != null) return title;
        }
        return null;
    }

    public void setSettingsPresentation(BiConsumer<PluginRepository.Plugin, Integer> opener, Consumer<String> closer) {
        settingsOpener = opener;
        settingsCloser = closer;
    }

    public void setPopups(app.sabicord.settings.PluginPopups popups) { this.popups = popups; }

    public void setUi(NodeTree tree, PropTable props, Rules rules, Events events, Decorate decorate, long versionCode) {
        this.tree = tree;
        this.props = props;
        this.rules = rules;
        this.events = events;
        gifProviders = new GifProviders(events, versionCode);
        this.decorate = decorate;
        rules.setMissingReporter(this::missingSelector);
        events.setCallback((id, json) -> callback(id, json, null));
    }

    private void missingSelector(String plugin, String selector) {
        if (missingSelectors.computeIfAbsent(plugin, ignored -> ConcurrentHashMap.newKeySet()).add(selector)) {
            diagnostics.info("[" + plugin + "] UI selector not found: " + selector);
        }
    }

    public Set<String> missingSelectors(String plugin) {
        return missingSelectors.getOrDefault(plugin, java.util.Collections.emptySet());
    }

    /**
     * Runs a callback a plugin registered (a button, a settings handler, a picker) on the plugin thread, with
     * {@code json} as its value when there is one, then {@code done}.
     */
    public void callback(int callback, String json, Runnable done) {
        if (engine == null) return;
        String script = "__sabicord.callback(" + callback + (json == null ? "" : ", " + JSONObject.quote(json)) + ")";
        thread.execute(() -> {
            try {
                engine.eval(script, "callback", HOOK_TIMEOUT_MS * 4);
            } catch (Throwable error) {
                diagnostics.error("plugin callback", error);
            }
            if (done != null) done.run();
        });
    }

    /** True when a loaded plugin has a settings page. */
    public boolean hasSettings(String pluginId) {
        return "true".equals(evalPlugin(pluginId, "hasSettings", false));
    }

    /** A loaded plugin's settings page as JSON ({$, props, children}), or null. */
    public String settings(String pluginId, boolean fromSurface) {
        return evalPlugin(pluginId, "settings", fromSurface);
    }

    private String evalPlugin(String pluginId, String function, boolean fromSurface) {
        if (engine == null) return null;
        for (PluginRepository.Plugin plugin : running) {
            if (!plugin.id.equals(pluginId)) continue;
            try {
                String script = "__sabicord." + function + "(" + JSONObject.quote(pluginId) + "," + fromSurface + ")";
                return run(() -> engine.eval(script, function, HOOK_TIMEOUT_MS),
                        HOOK_TIMEOUT_MS + 500);
            } catch (Throwable error) {
                diagnostics.error("plugin " + function, error);
            }
        }
        return null;
    }

    /** A GIF was picked: true when a plugin cancelled sending it. Fails open (sends) when slow or broken. */
    public boolean gifPick(String url) {
        if (engine == null || messageHooks == 0) return false;
        try {
            return "true".equals(run(() -> engine.eval("__sabicord.gifPick(" + JSONObject.quote(url) + ")", "gifPick", HOOK_TIMEOUT_MS),
                    HOOK_TIMEOUT_MS + 500));
        } catch (Throwable error) {
            diagnostics.error("gif hook", error);
            return false;
        }
    }

    /** Loads every enabled plugin and runs preInit. Blocks, so registered themes are ready before Discord paints. */
    public void boot(boolean development) {
        List<PluginRepository.Plugin> enabled = new ArrayList<>();
        List<String> errors = new ArrayList<>();
        for (PluginRepository.Plugin plugin : repository.list(errors)) if (repository.isEnabled(plugin.id)) enabled.add(plugin);
        for (String error : errors) diagnostics.error("plugin unreadable: " + error, new IllegalStateException(error));
        boolean hosted = coreUpdates.hasLocalBundle();
        if (enabled.isEmpty() && !development && !hosted) return;
        // On the caller's thread: during startup it holds the class loader lock that loading a library needs, so
        // loading from the plugin thread while this thread waits for it deadlocks.
        JsEngine.load();
        long began = System.currentTimeMillis();
        run(() -> {
            engine = coreUpdates.boot(Bootstrap.SOURCE, this::startCore, diagnostics::error);
            for (PluginRepository.Plugin plugin : enabled) {
                try {
                    loadDefinition(plugin);
                    running.add(plugin);
                    String groups = engine.eval("__sabicord.preInit(" + JSONObject.quote(plugin.id) + ")", plugin.id, LOAD_TIMEOUT_MS);
                    if (groups != null) packages.add(packageOf(plugin, new JSONObject(groups)));
                } catch (Throwable error) {
                    diagnostics.error("plugin " + plugin.id + " failed to load", error);
                    discardFailedPlugin(plugin.id);
                }
            }
            diagnostics.info("plugins: " + running.size() + " loaded, " + packages.size() + " with themes, in "
                    + (System.currentTimeMillis() - began) + " ms");
            return null;
        }, LOAD_TIMEOUT_MS * (enabled.size() + (hosted ? 4 : 1)));
    }

    private JsEngine startCore(String source, String filename) {
        boolean[] ready = {false};
        JsEngine candidate = new JsEngine((name, data) -> {
            if (!ready[0]) throw new IllegalStateException("bootstrap cannot call the host before it is ready");
            return host(name, data);
        });
        try {
            candidate.eval(source, filename, LOAD_TIMEOUT_MS);
            String valid = candidate.eval("['load','preInit','start','stop','hooks','runDeferred','callback',"
                    + "'beforeSend','gifPick','hasSettings','settings'].every(name => typeof globalThis.__sabicord?.[name] === 'function')",
                    filename, HOOK_TIMEOUT_MS);
            if (!"true".equals(valid)) throw new IllegalStateException("QuickJS bundle does not provide the loader API");
            ready[0] = true;
            if (!filename.equals("bootstrap.js")) diagnostics.info("core bundle loaded: " + filename);
            return candidate;
        } catch (RuntimeException | Error error) {
            candidate.close();
            throw error;
        }
    }

    public boolean canReload(PluginRepository.Plugin plugin) { return engine != null && rules != null && plugin.sabicord; }

    public void setEnabled(PluginRepository.Plugin plugin, boolean on) throws Exception {
        if (!canReload(plugin)) {
            repository.setEnabled(plugin.id, on);
            return;
        }
        run(() -> {
            try {
                if (on) loadAndStart(plugin);
                else unload(plugin.id);
                repository.setEnabled(plugin.id, on);
            } catch (Exception error) {
                restoreInstalled(plugin.id);
                throw error;
            } finally {
                refreshHooks();
            }
            return null;
        }, LOAD_TIMEOUT_MS + START_TIMEOUT_MS);
    }

    String installDevelopment(byte[] data) {
        if (engine == null || rules == null) throw new IllegalStateException("development runtime unavailable");
        return run(() -> {
            String[] replaced = new String[1];
            try {
                PluginRepository.Plugin installed = repository.install(data, plugin -> {
                    if (!plugin.sabicord) throw new IllegalArgumentException("hot reload requires a Sabicord plugin");
                    replaced[0] = plugin.id;
                    unload(plugin.id);
                    loadAndStart(plugin);
                });
                return installed.id;
            } catch (Exception error) {
                if (replaced[0] != null) restoreInstalled(replaced[0]);
                throw error;
            } finally {
                refreshHooks();
            }
        }, LOAD_TIMEOUT_MS * 2 + START_TIMEOUT_MS);
    }

    String evalDevelopment(String code) {
        if (engine == null) throw new IllegalStateException("development runtime unavailable");
        return run(() -> engine.eval(code, "sabicord-dev", HOOK_TIMEOUT_MS), HOOK_TIMEOUT_MS + 500);
    }

    private void unload(String id) {
        if ("dev.benjii.quoter".equals(id)) { quoteEnabled = false; if (quotePopup != null) quotePopup.close(); }
        Consumer<String> closer = settingsCloser;
        if (closer != null) closer.accept(id);
        if (popups != null) popups.close(id, 0);
        try {
            engine.eval("__sabicord.stop(" + JSONObject.quote(id) + ")", id, START_TIMEOUT_MS);
        } finally {
            classicTyping.values().removeIf(id::equals);
            messageActionOwners.values().removeIf(id::equals);
            if (quotePopup != null && !tracksMessageSelection()) quotePopup.clearSelection();
            if (gifProviders != null) gifProviders.disable(id);
            running.removeIf(plugin -> plugin.id.equals(id));
            packages.removeIf(pack -> pack.id.equals(id));
            missingSelectors.remove(id);
        }
    }

    private void discardFailedPlugin(String id) {
        try {
            unload(id);
        } catch (RuntimeException error) {
            diagnostics.error("plugin " + id + " failed to clean up", error);
        }
    }

    private void loadDefinition(PluginRepository.Plugin plugin) {
        loading = plugin;
        try {
            engine.eval("__sabicord.load(" + JSONObject.quote(plugin.id) + ")", plugin.id, LOAD_TIMEOUT_MS);
        } finally {
            loading = null;
        }
    }

    private void loadAndStart(PluginRepository.Plugin plugin) throws Exception {
        if (running.stream().anyMatch(current -> current.id.equals(plugin.id))) return;
        loadDefinition(plugin);
        running.add(plugin);
        String groups = engine.eval("__sabicord.preInit(" + JSONObject.quote(plugin.id) + ")", plugin.id, LOAD_TIMEOUT_MS);
        if (groups != null) packages.add(packageOf(plugin, new JSONObject(groups)));
        engine.eval("__sabicord.start(" + JSONObject.quote(plugin.id) + ")", plugin.id, START_TIMEOUT_MS);
    }

    private void restoreInstalled(String id) throws Exception {
        unload(id);
        PluginRepository.Plugin previous = repository.installed(id);
        if (previous != null && repository.isEnabled(id)) loadAndStart(previous);
    }

    private void refreshHooks() {
        messageHooks = Integer.parseInt(engine.eval("__sabicord.hooks()", "hooks", START_TIMEOUT_MS));
        rules.refresh();
        thread.execute(() -> {
            try {
                engine.eval("__sabicord.runDeferred()", "defer", 60000);
            } catch (Throwable error) {
                diagnostics.error("plugin deferred work", error);
            }
        });
    }

    /**
     * Runs start for the Sabicord plugins and waits for it, so what they register (buttons, hooks) is in place before
     * Discord builds its first screen. Slow work belongs in {@code defer}, which runs afterwards on the plugin thread.
     */
    public void start() {
        if (engine == null) return;
        int sabicordPlugins = 0;
        for (PluginRepository.Plugin plugin : running) if (plugin.sabicord) sabicordPlugins++;
        if (sabicordPlugins == 0) return;
        long began = System.currentTimeMillis();
        try {
            run(() -> {
                for (PluginRepository.Plugin plugin : running) {
                    if (!plugin.sabicord) continue;
                    try {
                        engine.eval("__sabicord.start(" + JSONObject.quote(plugin.id) + ")", plugin.id, START_TIMEOUT_MS);
                    } catch (Throwable error) {
                        diagnostics.error("plugin " + plugin.id + " failed to start", error);
                    }
                }
                messageHooks = Integer.parseInt(engine.eval("__sabicord.hooks()", "hooks", START_TIMEOUT_MS));
                return null;
            }, START_TIMEOUT_MS * (sabicordPlugins + 1));
        } catch (Throwable error) {
            diagnostics.error("plugins failed to start", error);
        }
        diagnostics.info("plugins started in " + (System.currentTimeMillis() - began) + " ms");
        thread.execute(() -> {
            try {
                engine.eval("__sabicord.runDeferred()", "defer", 60000);
            } catch (Throwable error) {
                diagnostics.error("plugin deferred work", error);
            }
        });
    }

    /**
     * Lets plugins change a message's text before it is sent or edited. Returns the new text, or null to send it as
     * it is (also when a plugin is slow or fails: sending never waits more than {@link #HOOK_TIMEOUT_MS}).
     */
    public String beforeSend(String content, String channelId, boolean edit) {
        if (engine == null || messageHooks == 0) return null;
        try {
            String message = new JSONObject().put("content", content).put("channelId", channelId).put("edit", edit).toString();
            return run(() -> engine.eval("__sabicord.beforeSend(" + JSONObject.quote(message) + ")", "beforeSend", HOOK_TIMEOUT_MS),
                    HOOK_TIMEOUT_MS + 500);
        } catch (Throwable error) {
            diagnostics.error("message hook", error);
            return null;
        }
    }

    // ---- __host ---------------------------------------------------------------------------------------------------

    /** Answers the JS side. Every answer is JSON. */
    private String host(String name, String json) throws Exception {
        JSONObject args = json == null ? new JSONObject() : new JSONObject(json);
        PluginRepository.Plugin plugin = find(args.optString("plugin"));
        switch (name) {
            case "plugin.code":
                return JSONObject.quote(Files.readText(plugin.script));
            case "plugin.manifest":
                return plugin.manifest.toString();
            case "plugin.rawPalette":
                return rawPalette();
            case "storage.get": {
                File file = repository.storageFile(plugin.id);
                return file.isFile() ? Files.readText(file) : null;
            }
            case "storage.set": {
                File file = repository.storageFile(plugin.id);
                JSONObject storage = file.isFile() ? new JSONObject(Files.readText(file)) : new JSONObject();
                storage.put(args.getString("key"), args.opt("value"));
                Files.write(file, storage.toString().getBytes(StandardCharsets.UTF_8));
                return null;
            }
            case "net.watchText":
                return Integer.toString(feeds.watch(plugin.id, args.getString("url"), args.getInt("callback"),
                        args.getLong("interval"), args.getLong("delay")));
            case "net.takeText":
                return feeds.take(plugin.id, args.getInt("id"));
            case "net.unwatchText":
                feeds.remove(plugin.id, args.getInt("id"));
                return null;
            case "net.fetchText":
                return JSONObject.quote(new String(Files.download(args.getString("url")), StandardCharsets.UTF_8));
            case "chat.insertText": {
                ChatBridge bridge = chat;
                return bridge != null && bridge.insertText(args.getString("text")) ? "true" : "false";
            }
            case "chat.classicTyping.add": {
                int rule = ++nextClassicTypingRule;
                classicTyping.put(rule, plugin.id);
                return Integer.toString(rule);
            }
            case "chat.classicTyping.remove":
                classicTyping.remove(args.getInt("id"), plugin.id);
                return null;
            case "chat.gifProviders":
                try {
                    gifProviders.configure(plugin.id, args.getJSONObject("settings"));
                } catch (IllegalStateException error) {
                    DeepLink.toast(error.getMessage());
                    throw error;
                }
                return null;
            case "gateway.on":
                return Integer.toString(gateway.add(plugin.id, args.getString("event"), args.getInt("callback")));
            case "gateway.off":
                gateway.remove(plugin.id, args.getInt("id"));
                return null;
            case "user.current":
                return gateway.user();
            case "stores.guildIds":
                return stores.guildIds(gateway.userId());
            case "commands.register":
                return Integer.toString(commands.register(plugin.id, args.getString("name"), args.getInt("callback")));
            case "commands.remove":
                commands.remove(plugin.id, args.getInt("id"));
                return null;
            case "toast":
                DeepLink.toast(args.getString("text"));
                return null;
            case "notification.show":
                return Boolean.toString(plugin != null && DeepLink.notifyPlugin(plugin.id,
                        args.getString("title"), args.getString("text")));
            case "notification.cancel":
                if (plugin != null) DeepLink.cancelPluginNotification(plugin.id);
                return null;
            case "clipboard.readText": {
                String text = DeepLink.clipboard();
                return text == null ? "null" : JSONObject.quote(text);
            }
            case "clipboard.writeText":
                DeepLink.clipboard(args.getString("text"));
                return null;
            case "quote.enable":
            case "quote.open": {
                if (plugin == null || !"dev.benjii.quoter".equals(plugin.id) ) return "false";
                if ("quote.enable".equals(name)) quoteEnabled = true;
                else if (quotePopup == null) return "false";
                else quotePopup.open(plugin, args.getJSONObject("settings"), args.getInt("callback"));
                return "true";
            }
            case "ui.find": {
                JSONArray matches = new JSONArray();
                synchronized (tree) {
                    for (NodeTree.Node node : new TreeSelector(args.opt("selector")).find(tree)) matches.put(DevBridge.describe(node, props));
                }
                return matches.toString();
            }
            case "ui.readTitle": {
                synchronized (tree) {
                    List<NodeTree.Node> matches = new TreeSelector(args.opt("selector")).find(tree);
                    if (matches.size() != 1) return null;
                    String title = firstText(matches.get(0), props.id("text"), 0);
                    return title == null ? null : JSONObject.quote(title);
                }
            }
            case "ui.excludeRulesWhile": {
                int id = rules.excludeWhile(plugin.id, args.getString("semantic"));
                rules.refresh();
                return Integer.toString(id);
            }
            case "ui.rule": {
                int id = rules.register(plugin.id, new TreeSelector(args.opt("selector")), args.getString("action"),
                        args.optJSONObject("data"), args.optJSONObject("options"));
                if (args.optBoolean("messageAction")) messageActionOwners.put(id, plugin.id);
                rules.refresh();
                return Integer.toString(id);
            }
            case "messageAction.selected": {
                if (plugin == null || !messageActionOwners.containsValue(plugin.id)) return "null";
                String id = quotePopup == null ? null : quotePopup.selectedMessageId();
                return id == null ? "null" : JSONObject.quote(id);
            }
            case "ui.removeRule":
                rules.remove(plugin.id, args.getInt("id"));
                if (messageActionOwners.remove(args.getInt("id"), plugin.id)
                        && quotePopup != null && !tracksMessageSelection()) quotePopup.clearSelection();
                rules.refresh();
                return null;
            case "ui.on":
                return Integer.toString(events.listen(plugin.id, new TreeSelector(args.opt("selector")), args.getString("event"),
                        args.getInt("callback"), args.optBoolean("intercept")));
            case "ui.off": {
                events.remove(plugin.id, args.getInt("id"));
                return null;
            }
            case "ui.emit":
                return Boolean.toString(events.emit(new TreeSelector(args.opt("selector")), args.getString("event")));
            case "ui.modal.open":
                if (plugin == null || popups == null) throw new IllegalStateException("plugin presentation unavailable");
                popups.open(plugin.id, args);
                return null;
            case "ui.modal.close":
                if (plugin != null && popups != null) popups.close(plugin.id, args.getInt("dismiss"));
                return null;
            case "ui.openSettings": {
                BiConsumer<PluginRepository.Plugin, Integer> opener = settingsOpener;
                if (opener == null || plugin == null) return "false";
                int node;
                synchronized (tree) {
                    List<NodeTree.Node> anchors = new TreeSelector(args.get("selector")).find(tree);
                    if (anchors.size() != 1) return "false";
                    node = anchors.get(0).id;
                }
                opener.accept(plugin, node);
                return "true";
            }
            case "ui.decorate": {
                JSONObject options = args.getJSONObject("options");
                File image = null;
                if (options.has("image")) {
                    image = new File(options.getString("image")).getCanonicalFile();
                    File data = repository.dataDirectory(plugin.id).getCanonicalFile();
                    if (!image.getPath().startsWith(data.getPath() + File.separator) || !image.isFile()) {
                        throw new IllegalArgumentException("expected an image picked for this plugin");
                    }
                }
                return Integer.toString(decorate.add(plugin.id, new TreeSelector(args.opt("selector")), options, image));
            }
            case "ui.removeDecoration":
                decorate.remove(plugin.id, args.getInt("id"));
                return null;
            case "ui.pickColour": {
                Pickers picker = pickers;
                if (picker == null) throw new IllegalStateException("pickers are not available");
                int callback = args.getInt("callback");
                picker.colour(args.getInt("colour"), colour -> callback(callback, String.valueOf(colour), null));
                return null;
            }
            case "ui.pickImage": {
                Pickers picker = pickers;
                if (picker == null) throw new IllegalStateException("pickers are not available");
                int callback = args.getInt("callback");
                picker.image(repository.dataDirectory(plugin.id), args.getInt("maxWidth"), args.getInt("maxHeight"),
                        path -> callback(callback, JSONObject.quote(path), null));
                return null;
            }
            case "ui.deleteImage": {
                File image = new File(args.getString("path")).getCanonicalFile();
                if (image.getPath().startsWith(repository.dataDirectory(plugin.id).getCanonicalPath() + File.separator)) image.delete();
                return null;
            }
            case "navigation.open": {
                String path = args.getString("target");
                if ("@favorites".equals(path)) return Boolean.toString(events != null && events.openFavorites());
                if (path.matches("guilds/[0-9]+")) path = "channels/" + path.substring("guilds/".length());
                if (!path.equals("settings") && !path.matches("users/[0-9]+|channels/([0-9]+|@me)(/[0-9]+)?")) {
                    throw new IllegalArgumentException("unknown navigation target");
                }
                return Boolean.toString(DeepLink.open(path, diagnostics));
            }
            case "log":
                diagnostics.info("[" + plugin.id + "] " + args.optString("message"));
                return null;
            case "error":
                diagnostics.error("plugin " + args.optString("plugin"), new JsException(args.optString("message")));
                return null;
            default:
                throw new IllegalArgumentException("unknown host call " + name);
        }
    }

    private PluginRepository.Plugin find(String id) {
        if (id.isEmpty()) return null;
        if (loading != null && loading.id.equals(id)) return loading;
        for (PluginRepository.Plugin plugin : running) if (plugin.id.equals(id)) return plugin;
        for (PluginRepository.Plugin plugin : repository.list(new ArrayList<>())) if (plugin.id.equals(id)) return plugin;
        return null;
    }

    // ---- helpers --------------------------------------------------------------------------------------------------

    /** What a plugin registered, as a package rooted at the plugin's folder (asset paths are relative to it). */
    private static ThemePackage packageOf(PluginRepository.Plugin plugin, JSONObject groups) throws Exception {
        JSONObject manifest = new JSONObject()
                .put("format", ThemePackage.FORMAT)
                .put("id", plugin.id)
                .put("name", plugin.name)
                .put("description", plugin.description)
                .put("version", plugin.version)
                .put("authors", plugin.author.isEmpty() ? new JSONArray() : new JSONArray().put(plugin.author))
                .put("source", new JSONObject().put("kind", "plugin").put("id", plugin.id))
                .put("groups", groups);
        return ThemePackage.read(manifest, plugin.directory);
    }

    /** Discord's raw palette as {@code {NAME: "#rrggbb[aa]"}}, for getColors. */
    private static String rawPalette() throws Exception {
        JSONObject raw = new JSONObject();
        for (Map.Entry<String, Long> entry : Stock.get().raw.entrySet()) {
            long argb = entry.getValue();
            String hex = Colors.format(argb);
            raw.put(entry.getKey(), (argb >>> 24) == 0xff ? hex.substring(0, 7) : hex);
        }
        return raw.toString();
    }

    private <T> T run(Callable<T> task, int timeoutMs) {
        try {
            return thread.submit(task).get(timeoutMs, TimeUnit.MILLISECONDS);
        } catch (java.util.concurrent.ExecutionException e) {
            throw new RuntimeException(e.getCause());
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }
}
