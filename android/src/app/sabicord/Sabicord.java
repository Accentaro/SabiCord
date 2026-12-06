package app.sabicord;

import android.app.Application;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.view.View;

import java.io.File;

import app.sabicord.bridge.Batch;
import app.sabicord.bridge.HostViews;
import app.sabicord.bridge.NodeTree;
import app.sabicord.bridge.OpVisitor;
import app.sabicord.bridge.OpWalker;
import app.sabicord.bridge.PropTable;
import app.sabicord.bridge.StaffFlag;
import app.sabicord.bridge.StructureLog;
import app.sabicord.bridge.YouBarOutline;
import app.sabicord.plugins.DevBridge;
import app.sabicord.plugins.CoreUpdates;
import app.sabicord.plugins.Decorate;
import app.sabicord.plugins.Events;
import app.sabicord.packs.EmojiOverrides;
import app.sabicord.packs.FontOverrides;
import app.sabicord.packs.IconOverrides;
import app.sabicord.plugins.MessageHook;
import app.sabicord.plugins.PluginRepository;
import app.sabicord.plugins.PluginRuntime;
import app.sabicord.plugins.Rules;
import app.sabicord.settings.SettingsEntry;
import app.sabicord.settings.ThemesPage;
import app.sabicord.theme.BaseDetector;
import app.sabicord.theme.ChatColors;
import app.sabicord.theme.Recolour;
import app.sabicord.theme.Surfaces;
import app.sabicord.theme.SwitchStyles;
import app.sabicord.theme.ThemeSurfaceRules;
import app.sabicord.themes.Themes;
import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

/**
 * Sabicord's entry in Discord Phoenix. Owns every piece and installs the hooks:
 * <ul>
 *   <li>{@code GuestHost.applyOps([BI)V} (JNI-bound): each UI op batch is walked once by the surfaces tracker, the
 *   recolourer and the settings row, then handed on (edited copy or original).</li>
 *   <li>{@code ChatViewManager.updateRows}: chat row colours.</li>
 * </ul>
 * Files live in {@code files/sabicord/}. Every hook fails open: on any error the original call goes through.
 */
public final class Sabicord implements IXposedHookLoadPackage {
    private Diagnostics diagnostics;
    private ExpressionMotion expressionMotion;
    private app.sabicord.motion.SurfaceMotion surfaceMotion;
    private OpVisitor[] visitors;
    private Surfaces surfaces;
    private Recolour recolour;
    private SwitchStyles switchStyles;
    private BaseDetector baseDetector;
    private Themes themes;
    private ThemeSurfaceRules themeSurfaces;
    private SettingsEntry settings;
    private HostViews views;
    private app.sabicord.plugins.ChatBridge chat;
    private NodeTree tree;
    private YouBarOutline youBarOutline;
    private Rules rules;
    private Decorate decorate;

    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam param) {
        if (!param.packageName.equals(param.processName) || Perf.off()) return;
        File root = new File(new File(param.appInfo.dataDir, "files"), "sabicord");
        if (!root.isDirectory() && !root.mkdirs()) return;
        diagnostics = new Diagnostics(new File(root, "diagnostics.txt"));
        try {
            preparePhoenixLaunch();
            start(param, root);
        } catch (Throwable error) {
            diagnostics.error("start failed; Sabicord is off", error);
        }
    }

    private void preparePhoenixLaunch() {
        try {
            XposedHelpers.findAndHookMethod(Application.class, "attach", Context.class, new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam call) {
                    Context context = (Context) call.args[0];
                    var prefs = context.getSharedPreferences("discord_fat_client", Context.MODE_PRIVATE);
                    // Set the same local preference as Discord's launcher switch once, preserving its fallback.
                    if (prefs.getBoolean("sabicord_phoenix_default_applied", false)) return;
                    boolean saved = prefs.edit().putString("launch_client", "phoenix")
                        .putBoolean("sabicord_phoenix_default_applied", true).commit();
                    if (saved) diagnostics.info("Selected Phoenix for first Sabicord launch");
                    else diagnostics.error("Could not select Phoenix", new java.io.IOException("Preference write failed"));
                }
            });
        } catch (Throwable error) {
            diagnostics.error("Could not register Phoenix launch preference", error);
        }
    }

    private void start(XC_LoadPackage.LoadPackageParam param, File root) throws Exception {
        PatchFactory.install(param.packageName, diagnostics);
        boolean devBridge = new File(root, "dev-bridge.key").isFile();
        PropTable props = PropTable.find(param.appInfo.sourceDir, buildKey(param), new File(root, "prop-table.txt"),
                param.classLoader);
        if (props == null) {
            diagnostics.error("prop table not found; Sabicord is off", new IllegalStateException(buildKey(param)));
            return;
        }
        diagnostics.setProps(props);
        Perf.lap(diagnostics, "prop table");
        surfaces = new Surfaces(props);
        recolour = new Recolour(props, diagnostics);
        baseDetector = new BaseDetector(props);
        tree = new NodeTree(props);
        youBarOutline = new YouBarOutline(tree);
        switchStyles = new SwitchStyles(tree, props, recolour);
        Events events = new Events(tree, props, diagnostics);
        rules = new Rules(tree, props, events, diagnostics);
        decorate = new Decorate(tree, props, diagnostics);
        themeSurfaces = new ThemeSurfaceRules(tree, rules, decorate, diagnostics);
        themes = new Themes(new File(root, "themes"), recolour, surfaces, themeSurfaces, diagnostics);
        // Plugins first: what their preInit registers (themes, icon, font, emoji packs) is pickable like a package.
        PluginRepository plugins = new PluginRepository(new File(root, "plugins"));
        BundledPackages.install(root, plugins, diagnostics);
        Perf.lap(diagnostics, "stores");
        CoreUpdates coreUpdates = new CoreUpdates(new File(root, "core"), versionCode(param));
        PluginRuntime runtime = new PluginRuntime(plugins, new File(root.getParentFile(), "store"), diagnostics, coreUpdates);
        runtime.setUi(tree, props, rules, events, decorate, versionCode(param));
        try {
            if (!Perf.skip("plugins")) runtime.boot(devBridge);
        } catch (Throwable error) {
            diagnostics.error("plugins failed to boot", error);
        }
        Perf.lap(diagnostics, "plugin boot");
        themes.repository().setPluginPackages(runtime::packages);
        if (!Perf.skip("theme")) themes.load();
        Perf.lap(diagnostics, "theme load");
        // Packs apply from the start of a launch: Phoenix caches fonts and icons once loaded.
        java.util.Map<String, File> icons = themes.iconPack();
        if (icons != null && !icons.isEmpty() && !Perf.skip("icons")) {
            try {
                new IconOverrides(icons, diagnostics).install();
            } catch (Throwable error) {
                diagnostics.error("icon pack hook", error);
            }
        }
        java.util.Map<String, java.util.List<app.sabicord.themes.ThemePackage.FontVariant>> fonts = themes.fontPack();
        if (fonts != null && !fonts.isEmpty() && !Perf.skip("fonts")) {
            try {
                new FontOverrides(fonts, diagnostics).install();
            } catch (Throwable error) {
                diagnostics.error("font pack hook", error);
            }
        }
        Perf.lap(diagnostics, "icon and font packs");
        app.sabicord.themes.ThemePackage.EmojiPack emoji = themes.emojiPack();
        if (emoji != null && !Perf.skip("emoji")) {
            try {
                new EmojiOverrides(emoji, new File(root, "cache/emoji/" + themes.emojiKey()), diagnostics).install();
            } catch (Throwable error) {
                diagnostics.error("emoji pack hook", error);
            }
        }
        // Dev Tools show for staff accounts only: the signed-in user's flags get the staff bit on their way to Phoenix.
        if (!Perf.skip("staff")) try {
            XposedHelpers.findAndHookMethod("com.discord.nativeapp.bridge.WasmRuntime", param.classLoader, "nativeDispatch",
                    long.class, byte[].class, new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam call) {
                            StaffFlag.apply((byte[]) call.args[1]);
                        }
                    });
        } catch (Throwable error) {
            diagnostics.error("staff flag hook", error);
        }
        boolean messageHooks = false;
        for (PluginRepository.Plugin plugin : runtime.running()) messageHooks |= plugin.sabicord;
        if (messageHooks || devBridge) {
            try {
                new MessageHook(runtime, diagnostics).install(param.classLoader);
            } catch (Throwable error) {
                diagnostics.error("message hook", error);
            }
        }
        if (messageHooks || devBridge) {
            if (devBridge) new DevBridge(root, tree, props, rules, events, runtime, diagnostics).start();
            chat = new app.sabicord.plugins.ChatBridge(tree, props, diagnostics);
            runtime.setChat(chat);
        }
        if (chat != null || !Perf.skip("theme")) {
            app.sabicord.plugins.ChatBridge bridge = chat;
            try {
                XposedHelpers.findAndHookMethod("com.discord.nativeapp.bridge.WasmRuntime", param.classLoader, "nativeDispatch",
                        long.class, byte[].class, new XC_MethodHook() {
                            @Override
                            protected void beforeHookedMethod(MethodHookParam call) {
                                events.sawDispatch((Long) call.args[0], (java.lang.reflect.Method) call.method);
                                if (bridge == null) return;
                                try {
                                    byte[] frame = (byte[]) call.args[1];
                                    frame = runtime.mergeGifResponse(frame);
                                    if (frame.length == 0) {
                                        call.setResult(true);
                                        return;
                                    }
                                    runtime.inspectGateway(frame);
                                    byte[] classicTyping = runtime.rewriteIncomingTyping(frame);
                                    if (classicTyping != null) frame = classicTyping;
                                    // Events on owned views and canceled GIF picks are consumed here.
                                    byte[] commands = frame.length == 0 ? null : runtime.filterCommands(frame);
                                    if (commands != null) frame = commands;
                                    byte[] ours = frame.length == 0 ? null : events.filter(frame);
                                    if (ours != null) frame = ours;
                                    byte[] gifs = frame.length == 0 || !runtime.hasMessageHooks() ? null : bridge.filter(frame, url -> {
                                        boolean cancelled = runtime.gifPick(url);
                                        if (cancelled && expressionMotion != null) expressionMotion.finishInlinePick();
                                        return cancelled;
                                    });
                                    if (gifs != null) frame = gifs;
                                    if (frame.length == 0) call.setResult(true);
                                    else if (frame != call.args[1]) call.args[1] = frame;
                                } catch (Throwable error) {
                                    diagnostics.error("dispatch filter", error);
                                }
                            }
                        });
            } catch (Throwable error) {
                diagnostics.error("gif pick hook", error);
            }
        }
        Perf.lap(diagnostics, "emoji and hooks");
        runtime.start();
        Perf.lap(diagnostics, "plugin start");
        app.sabicord.plugins.Avatars avatars = new app.sabicord.plugins.Avatars(props, new File(root, "cache/avatars.json"), diagnostics);
        for (PluginRepository.Plugin plugin : plugins.list(new java.util.ArrayList<>())) avatars.want(plugin.people);
        ThemesPage page = new ThemesPage(themes, plugins, runtime, avatars, diagnostics, versionCode(param), coreUpdates);
        Handler settingsMain = new Handler(Looper.getMainLooper());
        app.sabicord.settings.QuotePopup quotePopup = new app.sabicord.settings.QuotePopup(tree, props, () -> views, runtime, themes::active);
        runtime.setQuotePopup(quotePopup);
        app.sabicord.settings.PluginPopups popups = new app.sabicord.settings.PluginPopups(runtime, themes::active, diagnostics);
        runtime.setPopups(popups);
        expressionMotion = new ExpressionMotion(tree, events);
        ExpressionOverlay expressionOverlay = versionCode(param) == 357200 ? new ExpressionOverlay(tree) : null;
        surfaceMotion = new app.sabicord.motion.SurfaceMotion(tree);
        XposedHelpers.findAndHookMethod(android.app.Activity.class, "onPostResume", new XC_MethodHook() {
            @Override protected void afterHookedMethod(MethodHookParam call) {
                android.app.Activity activity = (android.app.Activity) call.thisObject;
                popups.bind(activity);
                expressionMotion.bind(activity);
                if (expressionOverlay != null) {
                    View decor = activity.getWindow().getDecorView();
                    decor.post(() -> expressionOverlay.readInsets(decor));
                }
            }
        });
        XposedHelpers.findAndHookMethod(android.app.Activity.class, "dispatchTouchEvent", android.view.MotionEvent.class, new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam call) {
                android.view.MotionEvent event = (android.view.MotionEvent) call.args[0];
                android.app.Activity activity = (android.app.Activity) call.thisObject;
                if (expressionOverlay != null && event.getActionMasked() == android.view.MotionEvent.ACTION_DOWN)
                    expressionOverlay.readInsets(activity.getWindow().getDecorView());
                surfaceMotion.touch(event, views);
                if (event.getActionMasked() == android.view.MotionEvent.ACTION_DOWN && runtime.tracksMessageSelection())
                    quotePopup.touch(activity, event);
                ExpressionMotion.Action action = expressionMotion.touch(activity, event);
                if (action == ExpressionMotion.Action.CANCEL_CHILD) {
                    android.view.MotionEvent cancel = android.view.MotionEvent.obtain(event);
                    cancel.setAction(android.view.MotionEvent.ACTION_CANCEL);
                    call.args[0] = cancel;
                    call.setObjectExtra("expressionCancel", cancel);
                } else if (action == ExpressionMotion.Action.CONSUME) call.setResult(true);
            }

            @Override protected void afterHookedMethod(MethodHookParam call) {
                Object cancel = call.getObjectExtra("expressionCancel");
                if (cancel instanceof android.view.MotionEvent) {
                    ((android.view.MotionEvent) cancel).recycle();
                    if (!call.hasThrowable()) call.setResult(true);
                }
            }
        });
        runtime.setSettingsPresentation((plugin, node) -> settingsMain.post(() -> {
            View anchor = views == null ? null : views.get(node);
            if (anchor != null) page.openPluginSettings(plugin, anchor);
        }), id -> settingsMain.post(() -> page.closePluginSettings(id)));
        settings = new SettingsEntry(props, row -> status(row, themes, plugins), page::open);
        // Surfaces reads guest colours before the recolourer changes them.
        java.util.List<OpVisitor> walkers = new java.util.ArrayList<>();
        if (new File(root, "debug-structure").exists()) walkers.add(new StructureLog(props));
        walkers.add(surfaces);
        walkers.add(avatars);
        walkers.add(recolour);
        walkers.add(settings);
        walkers.add(tree);
        if (expressionOverlay != null) walkers.add(expressionOverlay);
        walkers.add(rules);
        walkers.add(switchStyles);
        if (versionCode(param) == 357200) walkers.add(new app.sabicord.motion.PhoenixMotion());
        visitors = walkers.toArray(new OpVisitor[0]);
        Perf.lap(diagnostics, "rest of start");
        diagnostics.info("started: " + props.size() + " props, theme " + themes.activeName());

        if (!Perf.skip("ops")) XposedHelpers.findAndHookMethod("com.discord.nativeapp.bridge.GuestHost", param.classLoader, "applyOps",
                byte[].class, int.class, new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam call) {
                        beforeOps(call);
                    }

                    @Override
                    protected void afterHookedMethod(MethodHookParam call) {
                        afterOps(call.thisObject);
                    }
                });

        // The native motion record layout was verified on 357200.
        if (!Perf.skip("ops") && versionCode(param) == 357200) {
            hookMotionColors(param.classLoader, "nativeFrameInto", false);
            hookMotionColors(param.classLoader, "nativeTick", true);
        }

        // Chat rows: the (View, rows json, ...) overload is the framework-visible one, with no app-specific types.
        if (!Perf.skip("chat")) XposedHelpers.findAndHookMethod("com.discord.chat.presentation.root.ChatViewManager", param.classLoader,
                "updateRows", View.class, String.class, boolean.class, String.class, int.class, boolean.class,
                boolean.class, boolean.class, new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam call) {
                        try {
                            call.args[1] = ChatColors.rewrite((String) call.args[1], recolour);
                        } catch (Throwable error) {
                            diagnostics.error("chat rows", error);
                        }
                    }
                });
    }

    private void hookMotionColors(ClassLoader loader, String method, boolean tick) {
        try {
            XposedHelpers.findAndHookMethod("com.discord.nativeapp.motion.MotionNative", loader,
                    method, long.class, float.class, int[].class, new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam call) {
                    if (call.getResult() instanceof int[]) {
                        recolour.motionFrame((int[]) call.getResult(), tick, views, switchStyles);
                    }
                }
            });
        } catch (Throwable error) {
            diagnostics.error("motion colors " + method, error);
        }
    }

    private void beforeOps(XC_MethodHook.MethodHookParam call) {
        long began = Perf.enabled() ? System.nanoTime() : 0;
        try {
            rules.bind(call.thisObject, (java.lang.reflect.Method) call.method);
            Batch batch = new Batch((byte[]) call.args[0], (Integer) call.args[1]);
            int base = baseDetector.hostBase();
            boolean inferred = base < 0;
            if (inferred) {
                baseDetector.reset();
                String stopped = OpWalker.walk(batch, baseDetector);
                if (stopped != null) {
                    diagnostics.stopped(stopped);
                    return;
                }
                base = baseDetector.winner();
            }
            if (themes.setBase(base)) {
                String source = inferred ? baseDetector.describe() : "host background";
                diagnostics.info("base " + themes.baseName() + " (" + source + ")");
            }
            String stopped;
            synchronized (tree) {
                stopped = OpWalker.walk(batch, visitors);
            }
            if (stopped != null) {
                diagnostics.stopped(stopped);
                return;
            }
            if (batch.changed()) {
                call.args[0] = batch.result();
                call.args[1] = batch.resultLength();
            }
        } catch (Throwable error) {
            diagnostics.error("applyOps", error);
        }
        if (began != 0) Perf.batch(diagnostics, began, (Integer) call.args[1]);
    }

    private void afterOps(Object guestHost) {
        try {
            if (views == null) {
                views = new HostViews(guestHost);
                if (chat != null) chat.setViews(views);
            }
            expressionMotion.observe(views);
            surfaceMotion.observe(views);
            surfaces.apply(views);
            youBarOutline.apply(views);
            decorate.apply(views);
            rules.apply(views, themes.active());
            themeSurfaces.apply(views);
            switchStyles.apply(views);
            settings.bind(views);
        } catch (Throwable error) {
            diagnostics.error("after applyOps", error);
        }
    }

    /** A Sabicord row's value text in Settings. */
    private static String status(SettingsEntry.Row row, Themes themes, PluginRepository plugins) {
        if (row == SettingsEntry.Row.CUSTOMIZATION) return themes.activeName();
        int on = 0;
        for (PluginRepository.Plugin plugin : plugins.list(new java.util.ArrayList<>())) if (plugins.isEnabled(plugin.id)) on++;
        return on == 0 ? "None" : on + " on";
    }

    /** Identifies the app build, so the prop table's location is searched again after an update. */
    private static long versionCode(XC_LoadPackage.LoadPackageParam param) {
        try {
            return XposedHelpers.getLongField(param.appInfo, "longVersionCode");
        } catch (NoSuchFieldError | RuntimeException ignored) {
            return 0;
        }
    }

    private static String buildKey(XC_LoadPackage.LoadPackageParam param) {
        File apk = new File(param.appInfo.sourceDir);
        return param.packageName + "@" + apk.length() + "-" + apk.lastModified();
    }
}
