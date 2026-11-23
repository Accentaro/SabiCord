# tools

| Script | What |
|---|---|
| `build.sh emulator\|device [apk]` | Compiles `android/`, embeds it into the Phoenix APK with LSPatch, signs with the dev key. Output in `build/android/`. |
| `theme-pack.mjs <plugin> <tokens.json> <out.zip> [--phoenix f]` | Turns a Valenced theme plugin into a Sabicord theme package. |
| `gen-stock-colors.mjs <tokens.json>` | Regenerates `android/.../theme/StockColors.java` from Valenced-Theme-Keys. |
