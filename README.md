# Sabicord

A client mod for Discord's native Rust client, **Phoenix** (錆 *sabi*, "rust"). It brings Valenced-style themes and,
later, plugins to Phoenix, from a **Sabicord** section at the top of Discord's own Settings.

**Status:** early. Built for Phoenix 356.7 Alpha (`com.discord.phoenix`, version code 356207) on Android.

| Feature | State |
|---|---|
| Colour themes, with background artwork | Works on Ash, Dark and Onyx; Light has colours but no artwork yet |
| Follows Settings > Appearance (Light, Ash, Dark, Onyx) live | Works |
| Import: theme package (.zip), Vendetta/Bunny/Sabicord JSON, from a file, a link or the clipboard | Works |
| Font packs, icon packs | Listed, not applied yet |
| Plugins | Not started |

## How it works

Phoenix's Rust core sends the UI as binary op batches to a Java host, which builds Android views. Sabicord is an
LSPatch/Xposed module that hooks that bridge: it recolours the batches in place, paints background artwork on the
host's views and adds its own Settings rows. The Rust binary is not patched.

## Build and install

Needs: the Phoenix APK, JDK 25, the Android SDK (build-tools 36.1.0, platform 36), the Xposed API 82 jar in the
Gradle cache, and the LSPatch CLI jar. Paths are set at the top of `tools/build.sh`. The signing key and its password
go in `.local/signing/` (`sabicord-dev.p12` and `password`); use the same key for every build so updates keep the
sign-in.

```sh
tools/build.sh device      # phones (arm64)
tools/build.sh emulator    # x86_64 emulators: extracts the native libs
adb install -r build/android/device/*.apk
```

## Themes

Open Settings > Sabicord > Customization > Colors and tap the gear to import a theme. Formats are described in
[`api/themes.d.ts`](api/themes.d.ts):

- **Theme JSON:** Sabicord (`colors: {semantic: {dark, darker, light, midnight}, raw}`, the shape of Valenced's
  `ThemeColors`), Vendetta spec 2 (`semanticColors`, `rawColors`) or Bunny spec 3 (`main`).
- **Theme package:** a ZIP with a `manifest.json` grouping themes, icon packs and font packs.

Phoenix only receives finished colours, so Sabicord compiles a theme on the device: every Discord token's stock colour
is mapped to the theme's colour, per base and per role (fill, text, border).

A Valenced theme plugin becomes a package with:

```sh
node tools/theme-pack.mjs <Valenced-Plugins>/themes/nocturne <Valenced-Theme-Keys>/data/tokens.json nocturne.zip \
	--phoenix themes/nocturne/phoenix.json
```

## Layout

| Path | What |
|---|---|
| [`android/`](android/) | The module (`app.sabicord`, Java). |
| [`api/`](api/) | Public contracts: [`themes.d.ts`](api/themes.d.ts). |
| [`themes/`](themes/) | Phoenix-only extras for first-party themes. |
| [`tools/`](tools/) | `build.sh`, `theme-pack.mjs`, `gen-stock-colors.mjs`. |

## Credits

- Theme model and Nocturne by Benjii (Valenced-Plugins).
- Discord's stock token table from Valenced-Theme-Keys (`data/tokens.json`, Discord 352.6).
- Phoenix internals cross-checked against [`mantikafasi/phoenix-unlock`](https://github.com/mantikafasi/phoenix-unlock)
  (no licence: used for facts only, no code taken).
