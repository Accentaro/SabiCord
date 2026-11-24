# api

Public contracts for plugin and theme authors: TypeScript types and reference docs. Versioned; a breaking change
bumps the major version. Plugins import only from here, never from host internals.

## Primitive UI

`ui.find(semanticId)` returns the IDs, types, parents and property tags of matching guest nodes.
`ui.patch(semanticId, props)` overrides scalar properties. `ui.hide(semanticId)` leaves a child out of the host's
view of its parent. `ui.add(semanticId, element)` appends a node. With `clone: true`, it appends a styled copy
of the target to its parent. `ui.on(semanticId, event, handler)` observes a named event and gives the handler its
node ID. Pass `{ intercept: true }` as the fourth argument to suppress delivery to Phoenix.

Registrations return a removal function. Rules can be registered before their target screen opens and take effect
on a Phoenix UI batch.

Use `{ id, parents, path }` to target a node relative to a semantic ID. `path` holds zero-based child indexes.
A node descriptor can build children or clone a live subtree with `template: selector`. Properties can use a
live image URI reference or test whether a text input is empty. `animate(visible, timing)` applies a fade and
scale transition to an owned node. `ui.decorate(selector, { color, image, dim, blur })` applies a host-side
background layer. Pass the path returned by `ui.pickImage` for an image.

`PhoenixProps` lists properties from the running build and the types of their observed wire values. Regenerate it
with `node tools/gen-props.mjs` after visiting the relevant screens with the developer bridge enabled.

## Surfaces

Import `GuildBar`, `YouBar`, `ChatInput`, `ChatHeader` or `Settings` from `@sabicord/ui/surfaces`. Each
surface provides `add`, `patch`, `hide`, `decorate`, `on` and named `slots`. Pass a slot name as
`{ after: slot }` to append alongside that slot in its parent. The slot also exposes the same methods directly.
`ChatInput.slots.send` targets the action slot that holds Send or Record Voice Message.
On the signed-in user's You page, `Profile.addBadge(element)` appends to the banner and
`Profile.addSection(element)` appends to the scrollable content.

The surface sample in `samples/surfaces` adds an icon to the Guild bar and adjusts the You bar's opacity.

## Discord APIs

Import these functions from `@sabicord/discord`:

| API | Purpose |
| --- | --- |
| `gateway.on(event, handler)` | Observe an incoming Discord gateway dispatch with its JSON data. |
| `user.current()` | Read the signed-in user's display fields after READY. |
| `stores.guildIds()` | Read decimal guild IDs from the active account's local Phoenix cache. |
| `navigation.open(target)` | Open `settings`, `users/<id>`, `guilds/<id>`, `channels/<guild>/<channel>` or `@favorites`. |
| `commands.register(name, handler)` | Handle a local `/name arguments` at the composer's Send button. The handler receives the argument text. |
| `messages.onBeforeSend(handler)` | Edit outbound message text or cancel a GIF pick before Discord handles it. |
| `chat.insertText(text)` | Insert at the composer cursor. |
| `toast(text)` | Show a short notification. |
| `clipboard.readText()` and `clipboard.writeText(text)` | Read or write foreground clipboard text. |

## Plugin settings

Declare fields once with `definePluginSettings`. The declaration supplies saved defaults, typed values and a
host-side settings page. A plugin can provide `SettingsComponent` to render the same values with a custom layout.
`setSettings` saves a patch. `onSettingsChange` subscribes to changes and is cleaned up with the plugin.

```ts
import { definePluginSettings, log, plugin } from '@sabicord/api'

export default plugin({
	settings: definePluginSettings({
		showShortcut: { type: 'switch', label: 'Show shortcut', default: true },
	}),
	start({ settings, onSettingsChange }) {
		const refresh = () => log(`Shortcut enabled: ${settings.showShortcut}`)
		refresh()
		onSettingsChange(refresh)
	},
})
```

Import JSX components from `@sabicord/ui/components` and set `jsxImportSource` to `@sabicord/api`. A component
with a Phoenix template uses its live styling for `ui.add` and the corresponding control on a settings page.

## Development

Create a plugin with `node tools/new-plugin.mjs <new folder> <plugin id> <name>`. With the emulator bridge enabled,
run `node tools/build-plugin.mjs <folder> --watch --install` and save a source file to reload that plugin. Surface
rules, callbacks and settings subscriptions are removed when the plugin stops. [Set up the emulator bridge](../tools/README.md#developer-bridge).

## Theme surfaces

Theme packages and single-file Sabicord themes can specify surface styles in `surfaces`. Color fields accept a
hex color, an integer color or a token resolved on the active base. A decoration can use a color or an image
inside the package, with optional opacity, dimming and blur.

```json
{
  "surfaces": {
    "ChatInput": { "radius": 24, "decorate": { "image": "assets/composer.png", "blur": 6 } },
    "GuildBar": { "background": "BACKGROUND_TERTIARY" }
  }
}
```

Set `background.areas` to opt `serverlist`, `chat` or `settings` into shared artwork. Use
`background.surfaces` to add or exclude named surfaces from that placement. See the
[script-free theme example](../themes/surface-example.json).
