# plugins

First-party plugins, built with `node tools/build-plugin.mjs plugins/<name>`.

| Plugin | What |
|---|---|
| [`better-embeds`](better-embeds/) | Choose an embed provider for YouTube, Twitter/X, TikTok, Instagram and Reddit links in outgoing messages and edits. Each platform also has an Original link option. |
| [`better-chatbox`](better-chatbox/) | Shows your avatar beside the composer and adds settings for chatbox colors and background artwork. |
| [`gif-to-chat-input`](gif-to-chat-input/) | By Benjii, with j (ported from Valenced): a GIF picked in the picker goes into the chat box instead of being sent. On Phoenix the GIF's direct media link is inserted (the picker does not hold Klipy's page link). |
| [`better-you-bar`](better-you-bar/) | By Benjii, with j (ported from Valenced): Favorites and Settings shortcuts in the You bar, each switchable on the Plugins page. The buttons come after the notifications bell, since Sabicord only adds nodes after Discord's own. |
| [`clean-urls`](clean-urls/) | Removes tracking parameters (utm_*, fbclid, si, ...) from links in messages before they are sent or edited. Uses ClearURLs' rule format: a built-in rule set, replaced by ClearURLs' official list (downloaded daily, cached) when it is available. |
| [Global Badges](global-badges/) | Shows community badges on profiles and optionally beside chat timestamps. |
| [Quoter](quoter/) | Creates a quote image from a message or reply, with options to send it to the current chat or export it. |
