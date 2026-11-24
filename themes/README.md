# themes

First-party theme extras. Theme sources live in Valenced-Plugins (same `Palette`/`Tone` model); `tools/theme-pack.mjs`
builds them into Sabicord packages. A folder here holds what Phoenix needs on top, keyed by `group/theme`:

- `nocturne/phoenix.json`: blurple fills become Nocturne's brand blue. Valenced paints primary buttons rain-cyan with
  dark text, but Phoenix draws those glyphs in plain white, so a lighter fill would hide them.
- `surface-example.json`: import directly from Sabicord's Colors page. It colors the Guild bar with a token for
  each base and adds a color layer to the chat input.

```sh
node tools/theme-pack.mjs ../Valenced-Plugins/themes/nocturne build/themes/nocturne.zip \
	--tokens ../Valenced-Theme-Keys/data/tokens.json --phoenix themes/nocturne/phoenix.json
```
