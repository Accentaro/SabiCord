# tools

| Script | What |
|---|---|
| `build.sh module` | Builds just the signed Sabicord loader APK into `build/module/` for Manager. |
| `build.sh emulator\|device [apk]` | Compiles `android/`, embeds it into the Phoenix APK with LSPatch, signs with the dev key. Output in `build/android/`. |
| `theme-pack.mjs <plugin> [out.zip] [--phoenix f] [--tokens f]` | Turns a Sabicord or Valenced theme, icon or font plugin into a package. |
| `build-native.sh` | Builds `libsabicord_js.so` (QuickJS-ng and the JNI bridge in `android/native/`) for arm64 with the NDK. `build.sh` runs it when the library is missing. |
| `build-plugin.mjs <plugin> [out.zip] [--watch] [--install]` | Bundles a plugin into a ZIP with its manifest, script, assets and licenses. |
| `generate/gen-stock-colors.mjs <tokens.json>` | Regenerates `android/.../theme/StockColors.java` from Valenced-Theme-Keys. |
| `generate/gen-props.mjs` | Generates the public Phoenix property types from the running app's names and observed wire tags. |
| `generate/capture-surfaces.mjs --build=357200` | Captures the surface catalog and generates the public TypeScript selectors. |
| `generate/capture-surfaces.mjs --check` | Checks every surface and slot against the running app. Visit a server or DM chat, then open Discord Settings before running it. |
| `new-plugin.mjs <folder> <id> <name>` | Creates a manifest and TypeScript entry point in a new folder. |

Set `SABICORD_UPDATE_SITE` to the HTTPS release directory to prefill its
`index.json` and `core.json` in the update settings. Core updates are available
in loaders built with `SABICORD_CORE_PUBLIC_KEY`.

## Developer bridge

The bridge starts if Phoenix can read `files/sabicord/dev-bridge.key`. From Git Bash with `adb` on your PATH, place
a random key in the module's private directory on the rooted development emulator. Restart Phoenix after setup.

```sh
export MSYS_NO_PATHCONV=1
adb -s emulator-5554 root
mkdir -p .local
node -e "require('node:fs').writeFileSync('.local/dev-bridge.key',require('node:crypto').randomBytes(32).toString('hex'))"
adb -s emulator-5554 push .local/dev-bridge.key /data/local/tmp/sabicord-dev.key
adb -s emulator-5554 shell 'set -e; dir=/data/user/0/com.discord.phoenix/files/sabicord; umask 077; cat /data/local/tmp/sabicord-dev.key > "$dir/dev-bridge.key"; chown "$(stat -c %u:%g "$dir")" "$dir/dev-bridge.key"; chmod 600 "$dir/dev-bridge.key"; restorecon "$dir/dev-bridge.key"; rm /data/local/tmp/sabicord-dev.key'
adb -s emulator-5554 forward --no-rebind tcp:38747 localabstract:sabicord-dev
node tools/sabi.mjs tree '{"depth":2}'
node tools/sabi.mjs find '{"selector":"you_bar_notifications_button"}'
node tools/sabi.mjs patch '{"selector":"you_bar_notifications_button","props":{"opacity":0.5}}'
node tools/sabi.mjs diagnostics
```

`tree` takes an optional numeric `root` and caps `depth` at eight. Tree and find results include property names and
wire tags. A temporary patch expires after 15 seconds. The host restores the original properties on the next UI
batch. To disable the bridge, remove the device key and the ADB forward, then restart Phoenix.

Open a surface before checking it. Use `--only=Profile` to check the You page by itself, or to update that one
entry in an existing catalog with the same build code.

Use `node tools/build-plugin.mjs <folder> --watch --install` to build, install and restart the plugin when its files
change. The ZIP goes through the authenticated bridge. Sabicord restarts the plugin in QuickJS and runs its cleanup
before loading the new bundle. Packages up to 6 MiB fit in the development request.

`rule` takes `selector`, `action` (`patch`, `add` or `hide`) and optional `data`. It registers a temporary rule for
15 seconds. `events` starts a 15-second trace and returns events from the previous window. Entries contain only a
node ID and event name. `eval` takes a `code` string and returns the result from QuickJS.

## Tagged Pages releases

Configure GitHub Pages to publish from the root of gh-pages. Add repository Actions
secrets SABICORD_SIGNING_KEY_BASE64 and SABICORD_SIGNING_PASSWORD for the existing
loader signing key. Add SABICORD_PAGES_TOKEN with write access to this repository's
contents so the branch update triggers a Pages build.

A v-prefixed version tag on main builds the loader, packages all tracked add-ons
and the two pinned theme ports, and publishes the loader and catalog together.
Keep the pinned theme ZIPs on gh-pages. Discord APKs are supplied by the user
during installation and are never inputs to this workflow.
