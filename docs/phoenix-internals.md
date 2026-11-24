# Phoenix internals (Android, 356.7 Alpha, version code 356207)

**[V]** verified on a device, **[B]** read from bytecode, **[I]** inferred, **[PU]** from phoenix-unlock's docs and not yet
re-checked by us. Correct this file whenever a fact changes.

## Shape of the app

- Package `com.discord.phoenix`, arm64-v8a only, `extractNativeLibs=false` **[V]**.
- The full React Native client still ships (Hermes bundle v98, `libreactnative`) as a crash fallback. `PhoenixLaunch`
  picks the client; prefs `discord_fat_client` hold `launch_client` and `unhealthy_phoenix_launches` (3 strikes, then
  React Native) **[V]/[B]**. Settings → "Launch Phoenix on next start" is the user-facing switch **[V]**.
- Discord's stated plan: mobile drops React Native for native views over a Rust core shared with desktop; desktop uses
  GPUI. The `gpui-native` crate in the binary is the shared UI layer; Android draws with Views, not GPUI **[V]**.
- The Rust guest is statically linked into `liblibdiscord_wasm_host.so` ("libdiscord.runtime=native": no Wasm engine
  in this build, though OTA Wasm support exists) **[V]**.
- Rust crates of interest: `client` (ops per feature), `state-core`, `gateway`, `wasm-app-*` (screens),
  `gpui-native` (elements: div, text, list, navigator, input), `ops-surfaces` (themes, client access) **[V]**.

## The bridge

| Direction | Entry | Notes |
|---|---|---|
| guest → host UI | `com.discord.nativeapp.bridge.GuestHost.applyOps([BI)V` | Reused buffer + op length **[V]**. On the phone build most batches arrive as `invoke` frames starting with 4 zero bytes **[PU]**. |
| guest → host calls | `GuestHost.invoke([B)[B` | 16-byte LE header: u8 ver, u16 module index, u16 method id, u32 seq, u32 len **[V]**. Ids map through a generated "Module.method N" string table **[B]**. Carries gateway login and HTTP auth headers: never log bodies **[V]**. |
| host → guest events | `com.discord.nativeapp.bridge.WasmRuntime.nativeDispatch(J[B)Z` | Press/scroll/text events **[V]**. Frame layout: see "Events". |

All three are JNI-bound, so R8 cannot rename them. Hooking them with LSPatch + Xposed works on both the emulator and
the S10 **[V]**. Gateway (`WebSocket.adopt/sendText`) and REST (`Networking.request`) go through host modules on the
same bridge **[V]**.

The UI manager is registered on `GuestHost` under the key `"UIManager"`; its views live in a `HashMap<Integer, View>`
keyed by node id (field `c` in 356.7; find it by content) **[V]**.

## UI op batches

`[u8 version=1]` then ops until the op length **[V]**:

| Op | Payload | |
|---|---|---|
| 1 create | `i32 id, u16 len, utf8 type, props` | Types: view text stack image list scroll navigator input sheet modal … **[V]** |
| 2 update | `i32 id, props` | **[V]** |
| 3 children | `i32 parent, i32 n, i32 ids[n]` | Replaces the child list **[V]** |
| 4 delete | `i32 n, i32 ids[n]` | Not recursive **[V]** |
| 5 root | `i32 id` | **[V]** |
| 6 focus | `u8 has, [i32 id]` | **[PU]** (we parsed it as `i32`; it worked because `has` was non-zero) |
| 7 scrollTo | `i32 id, u8 tag, value` | **[V]** |
| 8 requestFrame | none | **[V]** |
| 9 motion | `i32 n, i32 words[n]` | Animation program; we stop parsing here **[V]** |
| 10 childEdits | `i32 parent, i32 n, n × {keep, del, m, ins[m]}` | Cursor edits of the cached child list **[V]** |

Props: `u16 count`, then `{u16 key, u8 tag, value}`. **The key indexes a 855-entry name table** (`lh/c2.a`, "PhxUI.PROPS")
that also names events **[V]**. It is sorted alphabetically and filled in `<clinit>`; its class has exactly two fields,
a static `String[]` and a static `HashMap` **[B]**. `PropTable` finds it by that shape plus content (a dex scan on the
first launch of a build, about 0.3 s, then remembered) **[V]**. Numbers below are 356.7 only.

Value tags: 0 null, **1 false, 2 true** **[PU]**, 3 i32 (colours without alpha 0xff, e.g. `0x1497979f`), 4 i64 (opaque
colours), 5 f64 (all dimensions), 6 str (`i32 len`), 7 array, 8 object (`i32 n`, `u16` keys), 9 rect (4 × f32, l t r b),
10 map (string keys) **[PU]**, 11 words (`i32[]`), 12 wpatch (`i32 listIdx, u16 n, {u16 idx, i32 word}`) **[V]**.
Tags 11 and 12 point into a per-batch list table: never move a `wpatch` into another batch **[PU]**.

Props seen in 356.7 **[V]**: 9 `accessibilityId` (semantic ids such as `home-shell`, `chat-body`, `guild-search`), 90
background, 129 text colour, 147 direction, 207 font size, 208 font weight, 235 height, 499 text, 522 icon tint, 542
image source, 553 width, 320 `on` (event subscriptions), 734/737 not colours (motion data).

Image sources accept `res://`, `http(s)://` and `data:`; `file://` is ignored silently **[V]**.

Translucent colours are tag 3 (i32) and opaque ones tag 4 (i64) **[V]**. Op 9 parses as `i32 n, i32 words[n]` and ops
continue after it; with ops 6 and 9 decoded per phoenix-unlock's notes, the emulator showed no parser stops **[V]**.

## Bases **[V]**

Settings > Appearance offers Light, Ash (`dark`), Dark (`darker`) and Onyx (`midnight`); with "Sync across clients"
on, a change is written to the account. The guest repaints everything at once and sends the new base's stock
colours, which match Discord 352.6's token table: unique fill colours gave 16 to 17 votes per screen for Ash and
Dark, 12 for Onyx, 4 for Light. At launch the first screen is painted in Dark before the saved base arrives.

## Settings screen (356.7) **[V]**

- Opened from the You page's floating bar. One batch builds it, with full `children` lists.
- A scroll column (`direction=column`, `padding=[16,24,16,40]`, `gap=24`) holds blocks: first a `stack` with the
  search field (`minHeight=40`), then sections. A section is a column `[header text, card]`; the card (`radius`,
  `clip`) alternates rows and 1 px dividers.
- Rows: `view` with `accessibilityId` (`settings.row.account`, `.appearance`, `.notifications`, ... for main rows; the
  label text for others), `role`, `activeBackground`, `on=["press"]`, then an icon `image` (`res://ic_mana_*`), a
  label `text`, an optional value `text` and a chevron.
- `accessibilityId` shows up as the Android resource id in `uiautomator dump`, which makes UI checks easy.
- Only 324 `ic_mana_*` icons exist in this build (names read from `resources.arsc`).

## Events (356.7, observed)

- `WasmRuntime.nativeDispatch(J[B)Z` carries every host-to-guest event. Frames start with a kind byte: `04` is a batch
  (16-byte header, u32 at 12 = header data length, then `{u32 length, frame}` entries), `03` a module event (16-byte
  header with the event id at 4, then tagged values: app state, permissions, responses). A view event is
  `4 zero bytes, 01 01, i32 node, u16 event (prop-table index: press, pressIn, pressOut, load, range...), payload`.
  Taps arrive inside `04` batches. Dropping one press entry from a batch stops the guest acting on it, with no side
  effects seen. **[V]**
- A tap's batch header is `04` then 15 zero bytes (header data length 0). A button tap is one `press` entry with an
  empty object. A tap on a list row is `rowPressDown` then `rowPress` sent to the **list** node, payload
  `{index: i32, epoch: i32}` (the server rail's Favorites row: index 1, epoch 0). A lone injected view event (not in a
  batch) is ignored. **[V]**
- The host hit-tests only nodes that declare `on`: a node without it passes the touch to its parent. Injected buttons
  keep `on` and their events are taken out of the dispatch frame. **[V]**
- Guest-to-host calls (`GuestHost.invoke`): header `u8 ver, u8 0, u16 module, u32 method, u32 seq, u32 args length`,
  then the arguments (tagged values), then for REST calls the raw request body. `Networking.request` arguments hold
  the method and URL as top-level strings. **[V]**
- Gateway events reach the guest as plain JSON text inside module-event entries (first byte 3) of `nativeDispatch`, both
  standalone and inside kind-04 batches (a probe that skipped batches wrongly concluded they do not pass through).
  READY is one entry of a few hundred KB: `{"t":"READY","s":..,"op":0,"d":{..,"user":{..,"flags":N,..}}}`. **[V]**
- Phoenix shows Dev Tools only to staff accounts (user `flags` bit 1). Raising an even `flags` number's last digit by one
  sets it with no length change, so READY and USER_UPDATE can be edited in place. With it, Settings gains "Staff
  Settings" (Show Dev Tools, Build Overrides), "Upload i18n data" and "Phoenix Build Active"; Dev Tools opens. **[V]**
- Phoenix keeps users in the Rust guest, so the host cannot look one up. `discord://app/settings` and
  `discord://app/users/<id>` open Settings and a user's profile sheet (Phoenix fetches the profile with its own login).
  The profile's ops carry the avatar uri (`/avatars/<id>/<hash>`); reading it and then calling the activity's
  `onBackPressed` closes the sheet again, which gives a lookup with no token and nothing visible under a dialog. **[V]**
- Chat input tree (357200) **[V]**: `chat-input-container` > view (padding 16 l/r) > view > `stack` > `stack` (no clip)
  > the rounded box `view` (`background`, `radius=16`, `borderColor`, `borderWidth=1`, `clip`, padding 1) > [2 collapsed
  views, `stack`] > the row `view` (`direction=row`, padding 10, `gap=8`, `align=end`) > [inner row (`flex=1`):
  [`composer.attachments`, `stack` > `composer` input, view > [gift wrapper > `composer.gift`, `composer.expressions`]],
  36×36 `stack` > [`Record Voice Message` | `send`]]. Nodes without semantic ids are found by walking from these.
- Typing: the guest deletes the gift wrapper and swaps `Record Voice Message` for a new `send` node (and back when the
  box empties), creating fresh node ids each time. A `send` node present in the row means the box has text **[V]**.
- Layout props **[V]**: `absolute` and `paddingBox` are flags (tag 2); `gravity` is a string such as `top-start`,
  `bottom-start`, `bottom-end`; `margin` and `padding` are rects (l, t, r, b, in dp). An `absolute` child of a `stack`
  with `gravity` and `margin` is an overlay; negative margins overhang the parent's edge without being clipped.
- The chat box avatar is our own `stack` (60 dp, `bottom-start`, margin -7/-3) appended after the box in the box's
  parent `stack`, holding an `image` (the You bar's avatar uri, found as the `/avatars/` image under the node after
  `you_bar_profile_button`), a decoration `image` (the group's other remote image, 1.2x) and a status `view` (the
  `res://rn_status_*` image). The row's left padding is updated (an `update` of the guest's `padding`) to make room.
  Taps are filtered out of `nativeDispatch` and sent on as `press`/`longPress` to `you_bar_profile_button`: press opens
  the You page, long press the account sheet **[V]**.
- Host-side icons: most `ic_mana_*` names are not drawables; `assets/phoenix_fat_client_aliases.txt` maps them
  (`drawable ic_mana_star design_..._staricon`) **[V]**.
- `my-row-avatar-preload` (an invisible `stack`, `opacity=0`) holds an `image` with the signed-in user's avatar URL **[V]**.
- You bar: `press` on `you_bar_profile_button` opens the You page; `longPress` opens the account sheet (status, switch
  account, and the staff Dev Tools rows) **[V]**.
- The chat box is an `input` node with semantic id `composer`; its host view is an `EditText`. GIF picker results
  (Klipy) are tappable `stack`s with one `image` child (`https://static.klipy.com/.../*.webp`); category tiles add a label
  overlay. **[V]**

## Events (phoenix-unlock notes)

A single dispatch frame **[PU]**: 4 zero bytes, `01 01`, `i32 nodeId`, `u16 eventKey` (prop-table index: press 614,
longPress 642, rowPress 620, navigate 604, changeText 576), then a tagged payload (press: empty object). Several frames
can be batched in a kind-4 envelope. Swallow events for our own node ids before the guest sees them.

## Navigation and layout

- A navigator keeps earlier screens mounted under the current one and relies on each screen being opaque **[V]**.
- During transitions Phoenix re-attaches routes to the parent the guest declared: moving a route into a wrapper leaves
  the wrapper on top after Back **[V]**.
- Some surfaces overlay scrolling content (the server header over the channel list) **[V]**.
- Settings is pushed onto the app's root navigator on phones; tablets have their own **[PU]**.

## Colours and themes

- Colours arrive already resolved; theme tokens live in Rust **[V]**. Stock dark ("Ash") base surfaces: `#2c2d32`
  (lowest), `#323339` (lower), `#36373e` (low) **[V]**.
- The same stock colour plays different roles (blurple is a fill and a text colour), so a theme maps per role, picked
  from the prop carrying it **[V]**.
- Chat rows are an older React Native view manager inside Phoenix: `ChatViewManager.updateRows(View, String json, …)`
  carries `*Color` ints **[V]**.
- Phoenix has native custom themes (`gradient_theme.rs`, `color_theme_background.rs`); turning them on from Appearance
  writes account-synced settings, so we do not use them **[V]/[B]**.

## Pitfalls that cost time

- In Java, `p += u16()` reads `p` before the call advances it; use a temporary.
- Op 4 is a counted id list, not two ints. Misreading it dropped theming after every navigation.
- Rewriting `0x00000000` inside `i32[]` props corrupted transitions and silently broke Back.
- The emulator is x86_64: patch with LSPatch `--extract-libs` or SoLoader looks in `lib/x86_64` and crashes.
- On the S10 the app's private files dir is not writable over adb; use its external files dir.

## Extension API research on 357200

### Profile

**Go for badges and sections on the signed-in user's You page.** [V] The live tree exposes `you-root`,
`you-banner-color` and `you-scroll`. A badge appends to the banner stack. A section appends to the content view
under the scroll's stack, so the guest's scroll remains a single-child node. `Profile.addBadge` and
`Profile.addSection` use these anchors. [V] The `samples/extensions` badge was visible in the banner and the
section appeared after scrolling.

**No-go for native profile tabs.** [V] The guest draws the pager under `you-tab-pages` and owns its horizontal
selection. [I] An appended visual tab needs a registration point for page selection before it can take part in
the guest pager. The same anchors have only been verified on the signed-in user's You page.

### Search tabs

**No-go.** [V] The search screen has a `search-pages` horizontal scroll sibling of the header and tab strip.
The guest renders the result categories and their controls. [I] A button appended to the strip has no verified
provider or pager registration, so it cannot select a new result page through the existing bridge.

### Message rows

**No-go for accessory or decorator plugins.** [B] The Android APK exposes two `ChatViewManager.updateRows`
overloads. The bridge overload takes a framework `View` and a JSON string. The implementation takes a
chat-specific view class and the same string. [V] Existing color remapping works by changing the observed color
integers. [I] The bridge's string parameter gives no typed accessory insertion point or row ownership contract.

### REST

**No-go.** [V] Phoenix's networking module receives authenticated requests routed from the Rust guest. The
observed request carries the authorization header in its arguments. [I] A supported host-side API needs an
authenticated request builder from Phoenix. The existing transport entry point alone supplies no such builder.

### Cache stores

**Go for cached guild keys.** [V] The active account has `files/store/<account>/cache.sqlite`. The SQLite catalog
has user version 0. The `guilds`, `channels`, `messages`, `users` and `members` tables each expose a text primary
key and a binary value. Every observed guild key was a decimal ID. The channel keys used a different structure.
`stores.guildIds()` opens the active account's database read-only and selects decimal keys from `guilds`.
[V] The extension sample returned guild keys on the emulator.

**No-go for decoded cache records.** [I] A stable record API needs a verified binary codec and version boundary.
The observed SQLite schema gives neither.
