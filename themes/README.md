# themes

Obsidian, Nocturne and HighRose keep their palettes on Ash, Dark, Light and Onyx. The packer builds Obsidian and
Nocturne from Valenced-Plugins. Each port selects its source palette with `paletteBase` in its Phoenix configuration.

- `nocturne/phoenix.json`: blurple fills become Nocturne's brand blue. Valenced paints primary buttons rain-cyan with
  dark text, but Phoenix draws those glyphs in plain white, so a lighter fill would hide them.
- `obsidian/phoenix.json` keeps quiet quick-reaction fills and gives the near-black expression picker a silver selected-tab outline.
  The shared primary fill uses a mid-grey to keep Phoenix's white action labels legible on Obsidian.
- HighRose ships as a native theme package. Zip the contents of `themes/highrose/` with `manifest.json` at the root
  to update an existing installation by its package ID, `pdimu.highrose`.
- `surface-example.json`: import directly from Sabicord's Colors page. It colors the Guild bar with a token for
  each base and adds a color layer to the chat input.

```sh
node tools/theme-pack.mjs ../Valenced-Plugins/themes/nocturne --phoenix themes/nocturne/phoenix.json
node tools/theme-pack.mjs ../Valenced-Plugins/themes/obsidian --phoenix themes/obsidian/phoenix.json
```
