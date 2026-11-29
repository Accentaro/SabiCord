# Sabicord architecture

## Goals

1. Valenced-quality themes on Phoenix: semantic palettes, per-base looks, background artwork.
2. A plugin API with a settings section injected into Discord's own Settings page, like Valenced.
3. Survive Discord updates: no fixed offsets, no obfuscated names, everything resolved by name or by content.
4. Never break the app: every hook fails open.

## Layers

```
Discord APK ──LSPatch/Xposed──▶ android/ host module (Java, app.sabicord)
                                   ├─ Sabicord  entry: owns every piece, hooks applyOps + ChatViewManager.updateRows
                                   ├─ bridge    PropTable, OpWalker/OpVisitor, OpWriter, Props, NodeTree,
                                   │            TreeSelector, HostViews and StructureLog
                                   ├─ theme     StockColors (generated), ThemeCompiler → CompiledTheme,
                                   │            Recolour, Surfaces + ArtworkDrawable, ChatColors
                                   ├─ themes    Themes (selection), ThemeRepository (install/import),
                                   │            ThemePackage, ThemeDefinition, ThemeFormats (Sabicord/Vendetta/Bunny)
                                   ├─ settings  SettingsEntry ("Sabicord" section), ThemesPage, FilePicker
                                   └─ plugins   QuickJS runtime, Discord APIs, UI rules, live templates,
                                                host-view decoration and motion, developer bridge
api/        public plugin/theme contracts (TypeScript types + docs)
themes/     plugin/theme sources → built packages
tools/      theme compiler, op decoder, build + validation scripts
```

### Injection
Reuse Valenced's pipeline: Reseam patch bundle + LSPatch embeds the module. One signing key (`.local/signing/`) so
builds install as updates. A Reseam patch target for `com.discord.phoenix` replaces the manual LSPatch step.

### Theming (built; see [`themes.md`](themes.md))
- **Colours.** Themes are compiled on the device: each semantic token's stock colour votes for the theme's colour,
  per role (fill, foreground, border), with raw colours and the theme's own Phoenix rows on top. The module rewrites
  colour values in op batches in place and remaps `*Color` ints in chat rows. Valenced theme plugins become packages
  with `tools/theme-pack.mjs`; Vendetta and Bunny JSON themes import directly.
- **Background.** Base surfaces stay opaque and paint the slice of the artwork behind them (`ArtworkDrawable` on the
  host's views). Global and scoped wallpaper use the same window-wide crop. No tree edits. Survives navigation and
  overlay headers.
- **Named surface styles.** The compiler resolves palette references for the active base. The shared surface catalog
  binds these styles and scoped artwork to the same tree selectors that UI plugins use.
- **Bases.** Light, Darker and Midnight need their own stock-colour sets; detect the active base from the guest's
  theme events.

### Settings injection (built)
`SettingsEntry` adds a **Sabicord** section (Customization, Plugins) at the top of Settings:
1. Anchors by semantic id: `settings.row.account` finds the first real section, `settings.row.appearance` is the row
   template. Everything is cloned from the same batch, ids `0x50000000+`.
2. The section is appended to the block before the Account section (the search bar, a `stack`), so it renders first
   without moving or inserting before any guest node. In a stack, children overlap, so the section gets a top margin
   of the list's `gap` plus the block's tallest declared height.
3. Re-appended whenever the guest sends a full `children` list for that block; deleted with it.
4. Rows carry no `on` prop, so the guest never sees them and `nativeDispatch` needs no filtering. Taps are click
   listeners on the host's views (found through `HostViews` after each batch).
5. Pages are host-side full-screen dialogs (`ThemesPage`, views from `Ui`), drawn with the active theme's tokens,
   Phoenix's ggsans fonts and `ic_mana_*` icons; import actions live in a bottom sheet behind the gear. Back on a
   sub-page uses `OnBackInvokedDispatcher` (Discord opts into Android 13 back callbacks, which skip key events). **Decision:** not op trees on the guest's navigator. A dialog cannot break the guest's navigation, and Back
   is Android's own. Revisit if pages need Phoenix's native widgets.

### Plugin runtime

The Java host uses one QuickJS-ng engine on a dedicated thread. A plugin bundle captures its own API during load.
`preInit` registers theme packs, then `start` registers plugin behavior. Enable, disable and developer reload share
the same lifecycle. The runtime removes registrations and settings subscriptions before replacing a plugin.

`NodeTree` mirrors guest nodes inside the existing op walk. Selectors anchor on semantic IDs and can follow relative
paths. `Rules` resolves overrides, matching template copies and hidden children before sending the host's batch.
The guest retains its original child list. `Events` routes owned view callbacks, observes native events, and
delivers synthetic presses on the `wasm-guest` thread. View decoration and controls run on the main thread.

Plugin settings use a typed declaration. The settings page renderer also supplies the slider and switch views
mounted inside owned surface nodes. Settings dialogs retain their Android Back handling.

The emulator's developer bridge uses a private key and an ADB forward. It exposes the guest tree's structure,
property tags and event metadata. Hot reload uses the normal package store, restores the prior bundle when an
update fails, and schedules rule reconciliation while the guest is idle.

## Roadmap

| Phase | Deliverable | Done when |
|---|---|---|
| 0 | Prototype (done): bridge hooks, colour rewriting, artwork surfaces | Nocturne on emulator + S10 |
| 1 | `android/` module: typed codec, prop table by content, fail-open hooks (done); Reseam target | Round trip on emulator (done) + S10 |
| 2 | Theme packages: on-device compile, JSON import, Valenced plugin packer, base detection (done); icon + font packs, Light artwork | Nocturne + 2 more themes, all bases |
| 3 | Settings: "Sabicord" section with Themes/Fonts/Icons/Plugins pages (done) | Opens, navigates, Back works (emulator done) |
| 4 | Plugin API, typed settings, surface rules, Discord adapters and hot reload | First-party plugin ports and samples on build 357200 |
| 5 | Extension research | Go/no-go decisions and working samples for the supported extensions |
| 6 | Author onboarding | Build and reload the sample from the API guide |

The current extension findings are recorded in [Phoenix internals](phoenix-internals.md#extension-api-research-on-357200).
The [API author guide](../api/README.md) covers authoring and the emulator loop.
