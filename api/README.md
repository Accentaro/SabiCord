# Sabicord author guide

Sabicord plugins are TypeScript bundles for Discord Phoenix on Android. Use `@sabicord/api` for plugin setup
and settings, `@sabicord/ui` for UI, and `@sabicord/discord` for client actions and events. The surface catalog
was captured on Phoenix build 357200.

## Build and reload the sample

Run the commands from the Sabicord checkout in Git Bash. Use Node.js, ADB on your PATH, and the rooted
`valence35` emulator with the signed Sabicord build running as `emulator-5554`.

```sh
npm ci --prefix tools
node tools/build-plugin.mjs samples/surfaces
```

The build writes `build/plugins/dev.sabicord.surface-sample.zip`. You can import a bundle from Settings >
Sabicord > Plugins. For live reload, set up the emulator's development bridge once.

```sh
export MSYS_NO_PATHCONV=1
adb -s emulator-5554 root
adb -s emulator-5554 wait-for-device
mkdir -p .local
test -f .local/dev-bridge.key || node -e "require('node:fs').writeFileSync('.local/dev-bridge.key',require('node:crypto').randomBytes(32).toString('hex'))"
adb -s emulator-5554 push .local/dev-bridge.key /data/local/tmp/sabicord-dev.key
adb -s emulator-5554 shell 'set -e; dir=/data/user/0/com.discord.phoenix/files/sabicord; umask 077; cat /data/local/tmp/sabicord-dev.key > "$dir/dev-bridge.key"; chown "$(stat -c %u:%g "$dir")" "$dir/dev-bridge.key"; chmod 600 "$dir/dev-bridge.key"; restorecon "$dir/dev-bridge.key"; rm /data/local/tmp/sabicord-dev.key'
adb -s emulator-5554 forward --no-rebind tcp:38747 localabstract:sabicord-dev
adb -s emulator-5554 shell am force-stop com.discord.phoenix
adb -s emulator-5554 shell am start -n com.discord.phoenix/com.discord.nativeapp.MainActivity
node tools/sabi.mjs diagnostics
```

If `adb forward --list` already shows that emulator and mapping, reuse it. Allow Phoenix to finish loading,
then start the watcher.

```sh
cp -R samples/surfaces .local/surface-example
node tools/build-plugin.mjs .local/surface-example --watch --install
```

The first build adds a gear below the DM button and dims the You bar. Tap the gear to open Settings.
Change `icon="SettingsIcon"` to `icon="StarIcon"` in `.local/surface-example/index.tsx` and save.
The watcher prints the reload time.
Phoenix keeps running while Sabicord disposes of the old plugin and starts the replacement.

Create an empty plugin with `node tools/new-plugin.mjs my-plugin dev.example.my-plugin "My Plugin"`.
For TypeScript in an editor, point your project at the packages under `api/` and set
`jsxImportSource` to `@sabicord/api`.

## Plugin settings

Declare settings once. `definePluginSettings` gives the plugin typed values, saves changes, and renders a
default page. The fields support switches, sliders, choices, and values kept for a custom page. A
`SettingsComponent` can render the same settings with a custom layout and save them through `setSettings`.
It receives `fromSurface: true` when opened through `ui.openSettings` and `false` when opened from the plugin list.
Older hosts leave this property unset.

```ts
import { definePluginSettings, plugin } from '@sabicord/api'
import { YouBar } from '@sabicord/ui/surfaces'

export default plugin({
  settings: definePluginSettings({
    dimYouBar: { type: 'switch', label: 'Dim the You bar', default: true },
  }),
  start({ settings, onSettingsChange }) {
    let remove: (() => void) | undefined
    const apply = () => {
      remove?.()
      remove = settings.dimYouBar ? YouBar.patch({ opacity: 0.8 }) : undefined
    }
    apply()
    onSettingsChange(apply)
  },
})
```

UI rules, event callbacks and settings subscriptions return a disposer. Sabicord runs the remaining
disposers when the plugin stops. Use `cleanup(fn)` for resources the plugin manages directly.

## Surfaces and components

Import `GuildBar`, `YouBar`, `ChatInput`, `ChatHeader`, `Settings` and `Profile` from
`@sabicord/ui/surfaces`. Each surface and slot supports these methods.

| Method | Use |
| --- | --- |
| `add(element, { after })` | Append an element. Pass a slot name to append beside that slot at the end of its parent's children. |
| `patch(props)` | Apply a property override. `PhoenixProps` contains the supported names and observed wire types. |
| `hide()` | Hide the target in the host's view of its parent. |
| `decorate(options)` | Draw a color or image on the host view. Set `dim`, `blur` or `opacity` as needed. |
| `on(event, handler)` | Observe a named view event. Pass `{ intercept: true }` to consume it before Phoenix handles it. |

Use `.slots` for named parts. Pass a slot's `.selector` as a component's `template` to clone its native layout.
The surface sample clones `GuildBar.slots.messages` and places the copy below the DM button in the rail's
normal layout. `ChatInput.slots.send` targets the slot that holds Send or Record Voice Message.
`Profile.addBadge` and `Profile.addSection` extend the signed-in user's You page. The
extension sample demonstrates both. [Extension research and scope](../docs/phoenix-internals.md#extension-api-research-on-357200).

Import `Button`, `IconButton`, `Slider`, `Switch`, `TableRow`, `Tabs`, `Avatar`, `Text`, `View`, `Image` and
`Stack` from `@sabicord/ui/components`. Use the same JSX on custom settings pages and on surfaces.
Rows and buttons can clone live templates. Switches and sliders use Sabicord's themed controls.
The `Design` aliases support Valenced-style settings imports. Use `Animation` and `animate` from
`@sabicord/ui/motion` to transition the visibility of an owned node.

For a surface without a named entry, `ui.find`, `ui.add`, `ui.patch`, `ui.hide`, `ui.decorate` and `ui.on`
accept a semantic ID or a relative selector with `id`, `parents` and a zero-based child `path`.
Register a rule before its screen opens and let Phoenix apply it when the target appears.

Use `ui.observeAvatars(selector, listener)` to follow the user IDs identified by Discord avatar images under semantic anchors.
The listener receives a map from anchor ID to user ID when the visible identities change. Default avatar images carry no user ID.

Use `net.watchText(url, interval, delay, listener)` for an HTTPS feed. The host downloads on a background thread and
retries a failed request after one minute. Times are milliseconds. Both subscriptions return a disposer and stop when the plugin stops.

## Port a settings view

Use `TextInput` for inline edits and `SearchInput` for a submitted search query.
Both call `onSubmit` from the keyboard action. `Checkbox` and `Radio` use
controlled `checked` values. For a menu attached to a settings row, render
`PopupMenu` with `MenuItem` children. Disabled items stay visible and cannot
run their callbacks.

`ui.showSheet` accepts a `Page` element and returns a function that closes the
sheet. `ui.confirm` presents the system confirmation dialog. Opening another
dialog for the same plugin replaces the previous dialog. The host dismisses the
dialog when its owner stops.

Call `toast` for brief feedback. `notifications.show(title, text)` uses Android's
notification permission and returns false when notifications are disabled. Each
plugin owns one replaceable notification, which it can clear with
`notifications.cancel()`.

For a native message menu entry, import `MessageActions` from
`@sabicord/ui/surfaces`. Its `add` method returns a disposer and provides the
selected message ID to the callback when Phoenix exposes a matching message
anchor. Handle a null ID if no message context is available.

Build the standalone showcase with `node tools/build-plugin.mjs samples/api-showcase`.
Import the resulting ZIP and open **Sabicord API Showcase** in the Plugins page.

## Discord APIs

Import the client APIs from `@sabicord/discord`.

| API | Use |
| --- | --- |
| `gateway.on(event, handler)` | Observe the JSON data of an incoming gateway dispatch. |
| `user.current()` | Read the signed-in user's display fields after READY. |
| `stores.guildIds()` | Read decimal guild IDs from the active account's local Phoenix cache. |
| `navigation.open(target)` | Open `settings`, `users/<id>`, `guilds/<id>`, `channels/<guild>/<channel>` or `@favorites`. |
| `commands.register(name, handler)` | Handle a local `/name arguments` at the composer's Send button. |
| `messages.onBeforeSend(handler)` | Change outgoing text or cancel a GIF pick. |
| `chat.insertText(text)` | Insert text at the composer cursor. |
| `toast(text)` | Show a short notification. |
| `clipboard.readText()` and `clipboard.writeText(text)` | Read or write foreground clipboard text. |

## Theme styles

Themes can declare surface styles without a runtime script. Import
[`themes/surface-example.json`](../themes/surface-example.json) in Settings > Sabicord > Customization > Colors.
Set `surfaces.ChatInput.decorate.image` to a path inside a ZIP theme package to use an image. Color fields
accept hex colors, integer colors and names from the active base's palette.

```json
{
  "surfaces": {
    "ChatInput": { "radius": 24, "decorate": { "image": "assets/composer.png", "blur": 6 } },
    "GuildBar": { "background": "BACKGROUND_TERTIARY" }
  }
}
```

Opt `serverlist`, `chat` or `settings` into shared artwork with `background.areas`. Use `background.surfaces`
to add or exclude named surfaces. A theme authored with `@sabicord/themes-api` can use the same declarations.
Build it into a static package with `node tools/theme-pack.mjs my-theme`.

### Port a Valenced theme plugin

For a native Sabicord port, switch the type imports to `@sabicord/themes-api` and use the
`sabicord.api.themes` dependency in the manifest. The API carries over theme groups, font families
and variants, icon asset names, and emoji packs. Sabicord can also run `preInit` from existing
Valenced-format ZIPs for themes and packs.

Set `"@sabicord/themes-api": "file:../sabicord/api/themes-api"` in your project's development dependencies
to resolve the types locally. Run `npm ci --prefix tools` from the Sabicord root before building a package.
The theme packer writes to `build/themes/<plugin id>.zip`. Import the result from the gear menu in
Settings > Sabicord > Customization > Colors. [Theme format and surface styles](../docs/themes.md)

## Inspect the running build

- `node tools/sabi.mjs tree '{"depth":2}'` lists nodes and property tags. Pass a numeric `root` for a subtree.
- `node tools/sabi.mjs find '{"selector":"composer"}'` finds the composer by semantic ID.
- `node tools/sabi.mjs diagnostics` reports parser and error counts.
- `node tools/generate/gen-props.mjs` regenerates the property declarations after you visit the screens under test.
- `node tools/generate/capture-surfaces.mjs --check` checks the catalog against the running build. Open the surfaces
  under test first. Pass `--only=Profile` to check the You page independently.

The bridge also provides temporary rules, event tracing and QuickJS evaluation. [Developer tools reference](../tools/README.md).
