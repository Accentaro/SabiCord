(function() {
	// scratchpad/quoter-phoenix/sabicord/plugins/quoter/lib/content.ts
	function remoteUrl(url) {
		if (!url) return void 0;
		try {
			const parsed = new URL(url);
			return parsed.protocol === "https:" || parsed.protocol === "http:" ? url : void 0;
		} catch {
			return;
		}
	}
	function getQuoteMedia(message) {
		const media = [];
		const add = (url, kind) => {
			const valid = remoteUrl(url);
			if (valid && !media.some((item) => item.url === valid)) media.push({
				url: valid,
				kind
			});
		};
		for (const attachment of message.attachments ?? []) {
			const type = attachment.content_type ?? attachment.contentType ?? "";
			const url = attachment.url ?? attachment.proxy_url ?? attachment.proxyURL;
			if (type.startsWith("image/") || /\.(png|jpe?g|gif|webp|avif)(?:[?#]|$)/i.test(url ?? "")) add(url, "image");
		}
		for (const embed of message.embeds ?? []) if (embed.type === "gifv" && embed.video) add(embed.video.url ?? embed.video.proxy_url ?? embed.video.proxyURL, "video");
		else if (embed.image) add(embed.image.proxy_url ?? embed.image.proxyURL ?? embed.image.url, "image");
		else if (embed.type === "image") add(embed.thumbnail?.proxy_url ?? embed.thumbnail?.proxyURL ?? embed.thumbnail?.url ?? embed.url, "image");
		return media;
	}
	function getQuoteStickers(message) {
		return (message.stickerItems ?? message.sticker_items ?? []).filter((sticker) => /^\d+$/.test(sticker.id)).map((sticker) => sticker.format_type === 3 ? {
			url: `https://media.discordapp.net/stickers/${sticker.id}.json`,
			kind: "lottie"
		} : {
			url: `https://media.discordapp.net/stickers/${sticker.id}.${sticker.format_type === 4 ? "gif" : "png"}?size=320`,
			kind: "image"
		});
	}
	function getEmbeddedReply(message) {
		if (message.referenced_message) return message.referenced_message;
		const reference = message.referencedMessage;
		return reference && ("message" in reference ? reference.message : reference);
	}
	function quoteText(text, marks) {
		return marks && text.trim() ? `"${text}"` : text;
	}
	function getQuoteContent(message, media) {
		const text = message.content ?? "";
		if (!media.length) return text;
		const identity = (value) => {
			try {
				const url = new URL(value);
				if (["cdn.discordapp.com", "media.discordapp.net"].includes(url.hostname) && url.pathname.startsWith("/attachments/")) return url.pathname;
			} catch {}
			return value;
		};
		const urls = media.map((item) => item.url);
		for (const attachment of message.attachments ?? []) if (getQuoteMedia({ attachments: [attachment] }).length) {
			for (const url of [
				attachment.url,
				attachment.proxy_url,
				attachment.proxyURL
			]) if (url) urls.push(url);
		}
		for (const embed of message.embeds ?? []) if (embed.url && getQuoteMedia({ embeds: [embed] }).length) urls.push(embed.url);
		return urls.some((url) => identity(url) === identity(text.trim())) ? "" : text;
	}
	// scratchpad/quoter-phoenix/sabicord/plugins/quoter/lib/quote.ts
	const CANVAS_CONFIG = {
		width: 1200,
		height: 600,
		quoteAreaWidth: 520,
		quoteAreaX: 640,
		maxContentHeight: 480
	};
	const FONT_SIZES = {
		initial: 42,
		minimum: 18,
		decrement: 2,
		lineHeightMultiplier: 1.25,
		authorMultiplier: .6,
		usernameMultiplier: .45,
		authorMinimum: 22,
		usernameMinimum: 18,
		watermark: 18
	};
	const SPACING = {
		authorTop: 60,
		username: 10,
		gradientWidth: 400,
		watermarkPadding: 20
	};
	function normalizeText(text) {
		if (!text) return "";
		return String(text).replace(/\r\n?/g, "\n").split("\n").map((line) => line.replace(/[^\S\n]+/g, " ").trim()).join("\n").trim();
	}
	const EMOJI_BASE = 57344;
	function fixUpQuote(rawQuote, emojis, mentions = {}) {
		let result = String(rawQuote ?? "").replace(/<a?:\w+:(\d+)>/g, (_, id) => {
			if (!emojis) return "";
			let index = emojis.indexOf(id);
			if (index < 0) index = emojis.push(id) - 1;
			return String.fromCharCode(EMOJI_BASE + index);
		});
		const mentionMatches = result.match(/<@!?\d+>/g);
		if (!mentionMatches) return normalizeText(result);
		for (const match of mentionMatches) {
			const username = mentions[match.replace(/[<@!>]/g, "")];
			if (username) result = result.replace(match, () => `@${username}`);
		}
		return normalizeText(result);
	}
	function getMessageAuthor(message) {
		return message?.author ?? {};
	}
	function getDisplayName(author) {
		return author.globalName || author.global_name || author.username || "Unknown";
	}
	function getAuthorUsername(author) {
		return String(author?.username || "unknown").replace(/[^\w.-]/g, "").slice(0, 32) || "unknown";
	}
	function getAvatarUrl(author) {
		if (author?.avatarUrl) return author.avatarUrl;
		if (author?.id && author?.avatar) return `https://cdn.discordapp.com/avatars/${author.id}/${author.avatar}.png?size=512`;
		return "https://cdn.discordapp.com/embed/avatars/0.png?size=512";
	}
	function buildFileName(message) {
		return `${(fixUpQuote(message?.content || "").split(" ").filter(Boolean).slice(0, 6).join(" ") || "quote").replace(/[^\w.-]/g, "_").slice(0, 48)}-${getAuthorUsername(getMessageAuthor(message))}.png`;
	}
	function formatTimestamp(message) {
		const value = message.timestamp;
		const date = value && typeof value === "object" && "toDate" in value ? value.toDate() : new Date(value ?? "");
		return Number.isNaN(date.getTime()) ? "" : date.toLocaleTimeString([], {
			hour: "2-digit",
			minute: "2-digit",
			hour12: false
		});
	}
	function buildPayload(message, options, includeReply = false, mentions = {}) {
		const author = getMessageAuthor(message);
		const reply = options.allowReplies && includeReply ? getEmbeddedReply(message) : void 0;
		const replyAuthor = reply && getMessageAuthor(reply);
		const replyMedia = reply ? [...getQuoteStickers(reply), ...options.allowMedia ? getQuoteMedia(reply) : []] : [];
		const attachments = options.allowMedia ? getQuoteMedia(message) : [];
		const media = [...getQuoteStickers(message), ...attachments];
		const emojis = [];
		const text = fixUpQuote(getQuoteContent(message, attachments), emojis, mentions);
		return {
			media,
			emojis,
			reply: reply && replyAuthor ? {
				media: replyMedia,
				timestamp: formatTimestamp(reply),
				text: fixUpQuote(getQuoteContent(reply, replyMedia), emojis, mentions) || (replyMedia.length ? "" : getQuoteMedia(reply).length ? "[Media]" : "[Message]"),
				displayName: reply.nick || getDisplayName(replyAuthor),
				avatarUrl: getAvatarUrl(replyAuthor),
				color: /^#[\da-f]{6}$/i.test(reply.colorString ?? replyAuthor.colorString ?? "") ? reply.colorString ?? replyAuthor.colorString : "#b5bac1"
			} : void 0,
			quote: quoteText(text, options.quotationMarks) || " ",
			displayName: (message.nick || getDisplayName(author)).slice(0, 64),
			authorColor: /^#[\da-f]{6}$/i.test(message.colorString ?? "") ? message.colorString : "#f2f3f5",
			isBot: Boolean(author.bot),
			timestamp: formatTimestamp(message),
			username: `@${getAuthorUsername(author)}`,
			avatarUrl: getAvatarUrl(author),
			grayscale: Boolean(options.grayscale),
			showWatermark: Boolean(options.showWatermark),
			watermark: String(options.watermark || "").slice(0, 32),
			quoteFont: "M PLUS Rounded 1c",
			canvas: CANVAS_CONFIG,
			fonts: FONT_SIZES,
			spacing: SPACING
		};
	}
	// scratchpad/quoter-phoenix/sabicord/plugins/quoter/lib/gif-encoder.ts
	const gifEncoderSource = "/*\nThe MIT License (MIT)\nCopyright (c) 2017 Matt DesLauriers\n\nPermission is hereby granted, free of charge, to any person obtaining a copy\nof this software and associated documentation files (the \"Software\"), to deal\nin the Software without restriction, including without limitation the rights\nto use, copy, modify, merge, publish, distribute, sublicense, and/or sell\ncopies of the Software, and to permit persons to whom the Software is\nfurnished to do so, subject to the following conditions:\n\nThe above copyright notice and this permission notice shall be included in all\ncopies or substantial portions of the Software.\n\nTHE SOFTWARE IS PROVIDED \"AS IS\", WITHOUT WARRANTY OF ANY KIND,\nEXPRESS OR IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF\nMERCHANTABILITY, FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT.\nIN NO EVENT SHALL THE AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM,\nDAMAGES OR OTHER LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR\nOTHERWISE, ARISING FROM, OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE\nOR OTHER DEALINGS IN THE SOFTWARE.\n\n\n*/\nconst GIF = (() => { const module = { exports: {} }; const exports = module.exports;\nvar __defProp = Object.defineProperty;\nvar __markAsModule = (target) => __defProp(target, \"__esModule\", {value: true});\nvar __export = (target, all) => {\n  for (var name in all)\n    __defProp(target, name, {get: all[name], enumerable: true});\n};\n\n// src/index.js\n__markAsModule(exports);\n__export(exports, {\n  GIFEncoder: () => GIFEncoder,\n  applyPalette: () => applyPalette,\n  default: () => src_default,\n  nearestColor: () => nearestColor,\n  nearestColorIndex: () => nearestColorIndex,\n  nearestColorIndexWithDistance: () => nearestColorIndexWithDistance,\n  prequantize: () => prequantize,\n  quantize: () => quantize,\n  snapColorsToPalette: () => snapColorsToPalette\n});\n\n// src/constants.js\nvar constants_default = {\n  signature: \"GIF\",\n  version: \"89a\",\n  trailer: 59,\n  extensionIntroducer: 33,\n  applicationExtensionLabel: 255,\n  graphicControlExtensionLabel: 249,\n  imageSeparator: 44,\n  signatureSize: 3,\n  versionSize: 3,\n  globalColorTableFlagMask: 128,\n  colorResolutionMask: 112,\n  sortFlagMask: 8,\n  globalColorTableSizeMask: 7,\n  applicationIdentifierSize: 8,\n  applicationAuthCodeSize: 3,\n  disposalMethodMask: 28,\n  userInputFlagMask: 2,\n  transparentColorFlagMask: 1,\n  localColorTableFlagMask: 128,\n  interlaceFlagMask: 64,\n  idSortFlagMask: 32,\n  localColorTableSizeMask: 7\n};\n\n// src/stream.js\nfunction createStream(initialCapacity = 256) {\n  let cursor = 0;\n  let contents = new Uint8Array(initialCapacity);\n  return {\n    get buffer() {\n      return contents.buffer;\n    },\n    reset() {\n      cursor = 0;\n    },\n    bytesView() {\n      return contents.subarray(0, cursor);\n    },\n    bytes() {\n      return contents.slice(0, cursor);\n    },\n    writeByte(byte) {\n      expand(cursor + 1);\n      contents[cursor] = byte;\n      cursor++;\n    },\n    writeBytes(data, offset = 0, byteLength = data.length) {\n      expand(cursor + byteLength);\n      for (let i = 0; i < byteLength; i++) {\n        contents[cursor++] = data[i + offset];\n      }\n    },\n    writeBytesView(data, offset = 0, byteLength = data.byteLength) {\n      expand(cursor + byteLength);\n      contents.set(data.subarray(offset, offset + byteLength), cursor);\n      cursor += byteLength;\n    }\n  };\n  function expand(newCapacity) {\n    var prevCapacity = contents.length;\n    if (prevCapacity >= newCapacity)\n      return;\n    var CAPACITY_DOUBLING_MAX = 1024 * 1024;\n    newCapacity = Math.max(newCapacity, prevCapacity * (prevCapacity < CAPACITY_DOUBLING_MAX ? 2 : 1.125) >>> 0);\n    if (prevCapacity != 0)\n      newCapacity = Math.max(newCapacity, 256);\n    const oldContents = contents;\n    contents = new Uint8Array(newCapacity);\n    if (cursor > 0)\n      contents.set(oldContents.subarray(0, cursor), 0);\n  }\n}\n\n// src/lzwEncode.js\nvar BITS = 12;\nvar DEFAULT_HSIZE = 5003;\nvar MASKS = [\n  0,\n  1,\n  3,\n  7,\n  15,\n  31,\n  63,\n  127,\n  255,\n  511,\n  1023,\n  2047,\n  4095,\n  8191,\n  16383,\n  32767,\n  65535\n];\nfunction lzwEncode(width, height, pixels, colorDepth, outStream = createStream(512), accum = new Uint8Array(256), htab = new Int32Array(DEFAULT_HSIZE), codetab = new Int32Array(DEFAULT_HSIZE)) {\n  const hsize = htab.length;\n  const initCodeSize = Math.max(2, colorDepth);\n  accum.fill(0);\n  codetab.fill(0);\n  htab.fill(-1);\n  let cur_accum = 0;\n  let cur_bits = 0;\n  const init_bits = initCodeSize + 1;\n  const g_init_bits = init_bits;\n  let clear_flg = false;\n  let n_bits = g_init_bits;\n  let maxcode = (1 << n_bits) - 1;\n  const ClearCode = 1 << init_bits - 1;\n  const EOFCode = ClearCode + 1;\n  let free_ent = ClearCode + 2;\n  let a_count = 0;\n  let ent = pixels[0];\n  let hshift = 0;\n  for (let fcode = hsize; fcode < 65536; fcode *= 2) {\n    ++hshift;\n  }\n  hshift = 8 - hshift;\n  outStream.writeByte(initCodeSize);\n  output(ClearCode);\n  const length = pixels.length;\n  for (let idx = 1; idx < length; idx++) {\n    next_block: {\n      const c = pixels[idx];\n      const fcode = (c << BITS) + ent;\n      let i = c << hshift ^ ent;\n      if (htab[i] === fcode) {\n        ent = codetab[i];\n        break next_block;\n      }\n      const disp = i === 0 ? 1 : hsize - i;\n      while (htab[i] >= 0) {\n        i -= disp;\n        if (i < 0)\n          i += hsize;\n        if (htab[i] === fcode) {\n          ent = codetab[i];\n          break next_block;\n        }\n      }\n      output(ent);\n      ent = c;\n      if (free_ent < 1 << BITS) {\n        codetab[i] = free_ent++;\n        htab[i] = fcode;\n      } else {\n        htab.fill(-1);\n        free_ent = ClearCode + 2;\n        clear_flg = true;\n        output(ClearCode);\n      }\n    }\n  }\n  output(ent);\n  output(EOFCode);\n  outStream.writeByte(0);\n  return outStream.bytesView();\n  function output(code) {\n    cur_accum &= MASKS[cur_bits];\n    if (cur_bits > 0)\n      cur_accum |= code << cur_bits;\n    else\n      cur_accum = code;\n    cur_bits += n_bits;\n    while (cur_bits >= 8) {\n      accum[a_count++] = cur_accum & 255;\n      if (a_count >= 254) {\n        outStream.writeByte(a_count);\n        outStream.writeBytesView(accum, 0, a_count);\n        a_count = 0;\n      }\n      cur_accum >>= 8;\n      cur_bits -= 8;\n    }\n    if (free_ent > maxcode || clear_flg) {\n      if (clear_flg) {\n        n_bits = g_init_bits;\n        maxcode = (1 << n_bits) - 1;\n        clear_flg = false;\n      } else {\n        ++n_bits;\n        maxcode = n_bits === BITS ? 1 << n_bits : (1 << n_bits) - 1;\n      }\n    }\n    if (code == EOFCode) {\n      while (cur_bits > 0) {\n        accum[a_count++] = cur_accum & 255;\n        if (a_count >= 254) {\n          outStream.writeByte(a_count);\n          outStream.writeBytesView(accum, 0, a_count);\n          a_count = 0;\n        }\n        cur_accum >>= 8;\n        cur_bits -= 8;\n      }\n      if (a_count > 0) {\n        outStream.writeByte(a_count);\n        outStream.writeBytesView(accum, 0, a_count);\n        a_count = 0;\n      }\n    }\n  }\n}\nvar lzwEncode_default = lzwEncode;\n\n// src/rgb-packing.js\nfunction rgb888_to_rgb565(r, g, b) {\n  return r << 8 & 63488 | g << 2 & 992 | b >> 3;\n}\nfunction rgba8888_to_rgba4444(r, g, b, a) {\n  return r >> 4 | g & 240 | (b & 240) << 4 | (a & 240) << 8;\n}\nfunction rgb888_to_rgb444(r, g, b) {\n  return r >> 4 << 8 | g & 240 | b >> 4;\n}\n\n// src/pnnquant2.js\nfunction clamp(value, min, max) {\n  return value < min ? min : value > max ? max : value;\n}\nfunction sqr(value) {\n  return value * value;\n}\nfunction find_nn(bins, idx, hasAlpha) {\n  var nn = 0;\n  var err = 1e100;\n  const bin1 = bins[idx];\n  const n1 = bin1.cnt;\n  const wa = bin1.ac;\n  const wr = bin1.rc;\n  const wg = bin1.gc;\n  const wb = bin1.bc;\n  for (var i = bin1.fw; i != 0; i = bins[i].fw) {\n    const bin = bins[i];\n    const n2 = bin.cnt;\n    const nerr2 = n1 * n2 / (n1 + n2);\n    if (nerr2 >= err)\n      continue;\n    var nerr = 0;\n    if (hasAlpha) {\n      nerr += nerr2 * sqr(bin.ac - wa);\n      if (nerr >= err)\n        continue;\n    }\n    nerr += nerr2 * sqr(bin.rc - wr);\n    if (nerr >= err)\n      continue;\n    nerr += nerr2 * sqr(bin.gc - wg);\n    if (nerr >= err)\n      continue;\n    nerr += nerr2 * sqr(bin.bc - wb);\n    if (nerr >= err)\n      continue;\n    err = nerr;\n    nn = i;\n  }\n  bin1.err = err;\n  bin1.nn = nn;\n}\nfunction create_bin() {\n  return {\n    ac: 0,\n    rc: 0,\n    gc: 0,\n    bc: 0,\n    cnt: 0,\n    nn: 0,\n    fw: 0,\n    bk: 0,\n    tm: 0,\n    mtm: 0,\n    err: 0\n  };\n}\nfunction create_bin_list(data, format) {\n  const bincount = format === \"rgb444\" ? 4096 : 65536;\n  const bins = new Array(bincount);\n  const size = data.length;\n  if (format === \"rgba4444\") {\n    for (let i = 0; i < size; ++i) {\n      const color = data[i];\n      const a = color >> 24 & 255;\n      const b = color >> 16 & 255;\n      const g = color >> 8 & 255;\n      const r = color & 255;\n      const index = rgba8888_to_rgba4444(r, g, b, a);\n      let bin = index in bins ? bins[index] : bins[index] = create_bin();\n      bin.rc += r;\n      bin.gc += g;\n      bin.bc += b;\n      bin.ac += a;\n      bin.cnt++;\n    }\n  } else if (format === \"rgb444\") {\n    for (let i = 0; i < size; ++i) {\n      const color = data[i];\n      const b = color >> 16 & 255;\n      const g = color >> 8 & 255;\n      const r = color & 255;\n      const index = rgb888_to_rgb444(r, g, b);\n      let bin = index in bins ? bins[index] : bins[index] = create_bin();\n      bin.rc += r;\n      bin.gc += g;\n      bin.bc += b;\n      bin.cnt++;\n    }\n  } else {\n    for (let i = 0; i < size; ++i) {\n      const color = data[i];\n      const b = color >> 16 & 255;\n      const g = color >> 8 & 255;\n      const r = color & 255;\n      const index = rgb888_to_rgb565(r, g, b);\n      let bin = index in bins ? bins[index] : bins[index] = create_bin();\n      bin.rc += r;\n      bin.gc += g;\n      bin.bc += b;\n      bin.cnt++;\n    }\n  }\n  return bins;\n}\nfunction quantize(rgba, maxColors, opts = {}) {\n  const {\n    format = \"rgb565\",\n    clearAlpha = true,\n    clearAlphaColor = 0,\n    clearAlphaThreshold = 0,\n    oneBitAlpha = false\n  } = opts;\n  if (!rgba || !rgba.buffer) {\n    throw new Error(\"quantize() expected RGBA Uint8Array data\");\n  }\n  if (!(rgba instanceof Uint8Array) && !(rgba instanceof Uint8ClampedArray)) {\n    throw new Error(\"quantize() expected RGBA Uint8Array data\");\n  }\n  const data = new Uint32Array(rgba.buffer);\n  let useSqrt = opts.useSqrt !== false;\n  const hasAlpha = format === \"rgba4444\";\n  const bins = create_bin_list(data, format);\n  const bincount = bins.length;\n  const bincountMinusOne = bincount - 1;\n  const heap = new Uint32Array(bincount + 1);\n  var maxbins = 0;\n  for (var i = 0; i < bincount; ++i) {\n    const bin = bins[i];\n    if (bin != null) {\n      var d = 1 / bin.cnt;\n      if (hasAlpha)\n        bin.ac *= d;\n      bin.rc *= d;\n      bin.gc *= d;\n      bin.bc *= d;\n      bins[maxbins++] = bin;\n    }\n  }\n  if (sqr(maxColors) / maxbins < 0.022) {\n    useSqrt = false;\n  }\n  var i = 0;\n  for (; i < maxbins - 1; ++i) {\n    bins[i].fw = i + 1;\n    bins[i + 1].bk = i;\n    if (useSqrt)\n      bins[i].cnt = Math.sqrt(bins[i].cnt);\n  }\n  if (useSqrt)\n    bins[i].cnt = Math.sqrt(bins[i].cnt);\n  var h, l, l2;\n  for (i = 0; i < maxbins; ++i) {\n    find_nn(bins, i, false);\n    var err = bins[i].err;\n    for (l = ++heap[0]; l > 1; l = l2) {\n      l2 = l >> 1;\n      if (bins[h = heap[l2]].err <= err)\n        break;\n      heap[l] = h;\n    }\n    heap[l] = i;\n  }\n  var extbins = maxbins - maxColors;\n  for (i = 0; i < extbins; ) {\n    var tb;\n    for (; ; ) {\n      var b1 = heap[1];\n      tb = bins[b1];\n      if (tb.tm >= tb.mtm && bins[tb.nn].mtm <= tb.tm)\n        break;\n      if (tb.mtm == bincountMinusOne)\n        b1 = heap[1] = heap[heap[0]--];\n      else {\n        find_nn(bins, b1, false);\n        tb.tm = i;\n      }\n      var err = bins[b1].err;\n      for (l = 1; (l2 = l + l) <= heap[0]; l = l2) {\n        if (l2 < heap[0] && bins[heap[l2]].err > bins[heap[l2 + 1]].err)\n          l2++;\n        if (err <= bins[h = heap[l2]].err)\n          break;\n        heap[l] = h;\n      }\n      heap[l] = b1;\n    }\n    var nb = bins[tb.nn];\n    var n1 = tb.cnt;\n    var n2 = nb.cnt;\n    var d = 1 / (n1 + n2);\n    if (hasAlpha)\n      tb.ac = d * (n1 * tb.ac + n2 * nb.ac);\n    tb.rc = d * (n1 * tb.rc + n2 * nb.rc);\n    tb.gc = d * (n1 * tb.gc + n2 * nb.gc);\n    tb.bc = d * (n1 * tb.bc + n2 * nb.bc);\n    tb.cnt += nb.cnt;\n    tb.mtm = ++i;\n    bins[nb.bk].fw = nb.fw;\n    bins[nb.fw].bk = nb.bk;\n    nb.mtm = bincountMinusOne;\n  }\n  let palette = [];\n  var k = 0;\n  for (i = 0; ; ++k) {\n    let r = clamp(Math.round(bins[i].rc), 0, 255);\n    let g = clamp(Math.round(bins[i].gc), 0, 255);\n    let b = clamp(Math.round(bins[i].bc), 0, 255);\n    let a = 255;\n    if (hasAlpha) {\n      a = clamp(Math.round(bins[i].ac), 0, 255);\n      if (oneBitAlpha) {\n        const threshold = typeof oneBitAlpha === \"number\" ? oneBitAlpha : 127;\n        a = a <= threshold ? 0 : 255;\n      }\n      if (clearAlpha && a <= clearAlphaThreshold) {\n        r = g = b = clearAlphaColor;\n        a = 0;\n      }\n    }\n    const color = hasAlpha ? [r, g, b, a] : [r, g, b];\n    const exists = existsInPalette(palette, color);\n    if (!exists)\n      palette.push(color);\n    if ((i = bins[i].fw) == 0)\n      break;\n  }\n  return palette;\n}\nfunction existsInPalette(palette, color) {\n  for (let i = 0; i < palette.length; i++) {\n    const p = palette[i];\n    let matchesRGB = p[0] === color[0] && p[1] === color[1] && p[2] === color[2];\n    let matchesAlpha = p.length >= 4 && color.length >= 4 ? p[3] === color[3] : true;\n    if (matchesRGB && matchesAlpha)\n      return true;\n  }\n  return false;\n}\n\n// src/color.js\nfunction euclideanDistanceSquared(a, b) {\n  var sum = 0;\n  var n;\n  for (n = 0; n < a.length; n++) {\n    const dx = a[n] - b[n];\n    sum += dx * dx;\n  }\n  return sum;\n}\n\n// src/palettize.js\nfunction roundStep(byte, step) {\n  return step > 1 ? Math.round(byte / step) * step : byte;\n}\nfunction prequantize(rgba, {roundRGB = 5, roundAlpha = 10, oneBitAlpha = null} = {}) {\n  const data = new Uint32Array(rgba.buffer);\n  for (let i = 0; i < data.length; i++) {\n    const color = data[i];\n    let a = color >> 24 & 255;\n    let b = color >> 16 & 255;\n    let g = color >> 8 & 255;\n    let r = color & 255;\n    a = roundStep(a, roundAlpha);\n    if (oneBitAlpha) {\n      const threshold = typeof oneBitAlpha === \"number\" ? oneBitAlpha : 127;\n      a = a <= threshold ? 0 : 255;\n    }\n    r = roundStep(r, roundRGB);\n    g = roundStep(g, roundRGB);\n    b = roundStep(b, roundRGB);\n    data[i] = a << 24 | b << 16 | g << 8 | r << 0;\n  }\n}\nfunction applyPalette(rgba, palette, format = \"rgb565\") {\n  if (!rgba || !rgba.buffer) {\n    throw new Error(\"quantize() expected RGBA Uint8Array data\");\n  }\n  if (!(rgba instanceof Uint8Array) && !(rgba instanceof Uint8ClampedArray)) {\n    throw new Error(\"quantize() expected RGBA Uint8Array data\");\n  }\n  if (palette.length > 256) {\n    throw new Error(\"applyPalette() only works with 256 colors or less\");\n  }\n  const data = new Uint32Array(rgba.buffer);\n  const length = data.length;\n  const bincount = format === \"rgb444\" ? 4096 : 65536;\n  const index = new Uint8Array(length);\n  const cache = new Array(bincount);\n  const hasAlpha = format === \"rgba4444\";\n  if (format === \"rgba4444\") {\n    for (let i = 0; i < length; i++) {\n      const color = data[i];\n      const a = color >> 24 & 255;\n      const b = color >> 16 & 255;\n      const g = color >> 8 & 255;\n      const r = color & 255;\n      const key = rgba8888_to_rgba4444(r, g, b, a);\n      const idx = key in cache ? cache[key] : cache[key] = nearestColorIndexRGBA(r, g, b, a, palette);\n      index[i] = idx;\n    }\n  } else {\n    const rgb888_to_key = format === \"rgb444\" ? rgb888_to_rgb444 : rgb888_to_rgb565;\n    for (let i = 0; i < length; i++) {\n      const color = data[i];\n      const b = color >> 16 & 255;\n      const g = color >> 8 & 255;\n      const r = color & 255;\n      const key = rgb888_to_key(r, g, b);\n      const idx = key in cache ? cache[key] : cache[key] = nearestColorIndexRGB(r, g, b, palette);\n      index[i] = idx;\n    }\n  }\n  return index;\n}\nfunction nearestColorIndexRGBA(r, g, b, a, palette) {\n  let k = 0;\n  let mindist = 1e100;\n  for (let i = 0; i < palette.length; i++) {\n    const px2 = palette[i];\n    const a2 = px2[3];\n    let curdist = sqr2(a2 - a);\n    if (curdist > mindist)\n      continue;\n    const r2 = px2[0];\n    curdist += sqr2(r2 - r);\n    if (curdist > mindist)\n      continue;\n    const g2 = px2[1];\n    curdist += sqr2(g2 - g);\n    if (curdist > mindist)\n      continue;\n    const b2 = px2[2];\n    curdist += sqr2(b2 - b);\n    if (curdist > mindist)\n      continue;\n    mindist = curdist;\n    k = i;\n  }\n  return k;\n}\nfunction nearestColorIndexRGB(r, g, b, palette) {\n  let k = 0;\n  let mindist = 1e100;\n  for (let i = 0; i < palette.length; i++) {\n    const px2 = palette[i];\n    const r2 = px2[0];\n    let curdist = sqr2(r2 - r);\n    if (curdist > mindist)\n      continue;\n    const g2 = px2[1];\n    curdist += sqr2(g2 - g);\n    if (curdist > mindist)\n      continue;\n    const b2 = px2[2];\n    curdist += sqr2(b2 - b);\n    if (curdist > mindist)\n      continue;\n    mindist = curdist;\n    k = i;\n  }\n  return k;\n}\nfunction snapColorsToPalette(palette, knownColors, threshold = 5) {\n  if (!palette.length || !knownColors.length)\n    return;\n  const paletteRGB = palette.map((p) => p.slice(0, 3));\n  const thresholdSq = threshold * threshold;\n  const dim = palette[0].length;\n  for (let i = 0; i < knownColors.length; i++) {\n    let color = knownColors[i];\n    if (color.length < dim) {\n      color = [color[0], color[1], color[2], 255];\n    } else if (color.length > dim) {\n      color = color.slice(0, 3);\n    } else {\n      color = color.slice();\n    }\n    const r = nearestColorIndexWithDistance(paletteRGB, color.slice(0, 3), euclideanDistanceSquared);\n    const idx = r[0];\n    const distanceSq = r[1];\n    if (distanceSq > 0 && distanceSq <= thresholdSq) {\n      palette[idx] = color;\n    }\n  }\n}\nfunction sqr2(a) {\n  return a * a;\n}\nfunction nearestColorIndex(colors, pixel, distanceFn = euclideanDistanceSquared) {\n  let minDist = Infinity;\n  let minDistIndex = -1;\n  for (let j = 0; j < colors.length; j++) {\n    const paletteColor = colors[j];\n    const dist = distanceFn(pixel, paletteColor);\n    if (dist < minDist) {\n      minDist = dist;\n      minDistIndex = j;\n    }\n  }\n  return minDistIndex;\n}\nfunction nearestColorIndexWithDistance(colors, pixel, distanceFn = euclideanDistanceSquared) {\n  let minDist = Infinity;\n  let minDistIndex = -1;\n  for (let j = 0; j < colors.length; j++) {\n    const paletteColor = colors[j];\n    const dist = distanceFn(pixel, paletteColor);\n    if (dist < minDist) {\n      minDist = dist;\n      minDistIndex = j;\n    }\n  }\n  return [minDistIndex, minDist];\n}\nfunction nearestColor(colors, pixel, distanceFn = euclideanDistanceSquared) {\n  return colors[nearestColorIndex(colors, pixel, distanceFn)];\n}\n\n// src/index.js\nfunction GIFEncoder(opt = {}) {\n  const {initialCapacity = 4096, auto = true} = opt;\n  const stream = createStream(initialCapacity);\n  const HSIZE = 5003;\n  const accum = new Uint8Array(256);\n  const htab = new Int32Array(HSIZE);\n  const codetab = new Int32Array(HSIZE);\n  let hasInit = false;\n  return {\n    reset() {\n      stream.reset();\n      hasInit = false;\n    },\n    finish() {\n      stream.writeByte(constants_default.trailer);\n    },\n    bytes() {\n      return stream.bytes();\n    },\n    bytesView() {\n      return stream.bytesView();\n    },\n    get buffer() {\n      return stream.buffer;\n    },\n    get stream() {\n      return stream;\n    },\n    writeHeader,\n    writeFrame(index, width, height, opts = {}) {\n      const {\n        transparent = false,\n        transparentIndex = 0,\n        delay = 0,\n        palette = null,\n        repeat = 0,\n        colorDepth = 8,\n        dispose = -1,\n        x = 0,\n        y = 0\n      } = opts;\n      let first = false;\n      if (auto) {\n        if (!hasInit) {\n          first = true;\n          writeHeader();\n          hasInit = true;\n        }\n      } else {\n        first = Boolean(opts.first);\n      }\n      width = Math.max(0, Math.floor(width));\n      height = Math.max(0, Math.floor(height));\n      if (first) {\n        if (!palette) {\n          throw new Error(\"First frame must include a { palette } option\");\n        }\n        encodeLogicalScreenDescriptor(stream, width, height, palette, colorDepth);\n        encodeColorTable(stream, palette);\n        if (repeat >= 0) {\n          encodeNetscapeExt(stream, repeat);\n        }\n      }\n      const delayTime = Math.round(delay / 10);\n      encodeGraphicControlExt(stream, dispose, delayTime, transparent, transparentIndex);\n      const useLocalColorTable = Boolean(palette) && !first;\n      encodeImageDescriptor(stream, width, height, useLocalColorTable ? palette : null, x, y);\n      if (useLocalColorTable)\n        encodeColorTable(stream, palette);\n      encodePixels(stream, index, width, height, colorDepth, accum, htab, codetab);\n    }\n  };\n  function writeHeader() {\n    writeUTFBytes(stream, \"GIF89a\");\n  }\n}\nfunction encodeGraphicControlExt(stream, dispose, delay, transparent, transparentIndex) {\n  stream.writeByte(33);\n  stream.writeByte(249);\n  stream.writeByte(4);\n  if (transparentIndex < 0) {\n    transparentIndex = 0;\n    transparent = false;\n  }\n  var transp, disp;\n  if (!transparent) {\n    transp = 0;\n    disp = 0;\n  } else {\n    transp = 1;\n    disp = 2;\n  }\n  if (dispose >= 0) {\n    disp = dispose & 7;\n  }\n  disp <<= 2;\n  const userInput = 0;\n  stream.writeByte(0 | disp | userInput | transp);\n  writeUInt16(stream, delay);\n  stream.writeByte(transparentIndex || 0);\n  stream.writeByte(0);\n}\nfunction encodeLogicalScreenDescriptor(stream, width, height, palette, colorDepth = 8) {\n  const globalColorTableFlag = 1;\n  const sortFlag = 0;\n  const globalColorTableSize = colorTableSize(palette.length) - 1;\n  const fields = globalColorTableFlag << 7 | colorDepth - 1 << 4 | sortFlag << 3 | globalColorTableSize;\n  const backgroundColorIndex = 0;\n  const pixelAspectRatio = 0;\n  writeUInt16(stream, width);\n  writeUInt16(stream, height);\n  stream.writeBytes([fields, backgroundColorIndex, pixelAspectRatio]);\n}\nfunction encodeNetscapeExt(stream, repeat) {\n  stream.writeByte(33);\n  stream.writeByte(255);\n  stream.writeByte(11);\n  writeUTFBytes(stream, \"NETSCAPE2.0\");\n  stream.writeByte(3);\n  stream.writeByte(1);\n  writeUInt16(stream, repeat);\n  stream.writeByte(0);\n}\nfunction encodeColorTable(stream, palette) {\n  const colorTableLength = 1 << colorTableSize(palette.length);\n  for (let i = 0; i < colorTableLength; i++) {\n    let color = [0, 0, 0];\n    if (i < palette.length) {\n      color = palette[i];\n    }\n    stream.writeByte(color[0]);\n    stream.writeByte(color[1]);\n    stream.writeByte(color[2]);\n  }\n}\nfunction encodeImageDescriptor(stream, width, height, localPalette, x, y) {\n  stream.writeByte(44);\n  writeUInt16(stream, x);\n  writeUInt16(stream, y);\n  writeUInt16(stream, width);\n  writeUInt16(stream, height);\n  if (localPalette) {\n    const interlace = 0;\n    const sorted = 0;\n    const palSize = colorTableSize(localPalette.length) - 1;\n    stream.writeByte(128 | interlace | sorted | 0 | palSize);\n  } else {\n    stream.writeByte(0);\n  }\n}\nfunction encodePixels(stream, index, width, height, colorDepth = 8, accum, htab, codetab) {\n  lzwEncode_default(width, height, index, colorDepth, stream, accum, htab, codetab);\n}\nfunction writeUInt16(stream, short) {\n  stream.writeByte(short & 255);\n  stream.writeByte(short >> 8 & 255);\n}\nfunction writeUTFBytes(stream, text) {\n  for (var i = 0; i < text.length; i++) {\n    stream.writeByte(text.charCodeAt(i));\n  }\n}\nfunction colorTableSize(length) {\n  return Math.max(Math.ceil(Math.log2(length)), 1);\n}\nvar src_default = GIFEncoder;\n\nreturn module.exports; })();";
	// scratchpad/quoter-phoenix/sabicord/plugins/quoter/lib/media-renderer.ts
	const mediaRendererSource = `
async function fetchMedia(url) {
    const controller = new AbortController();
    const timer = setTimeout(() => controller.abort(), 20000);
    try {
        const response = await fetch(url, { signal: controller.signal });
        if (!response.ok) throw new Error("Could not download quote media.");
        const blob = await response.blob();
        if (blob.size > 30 * 1024 * 1024) throw new Error("This media is too large to quote (30 MB maximum).");
        return blob;
    } finally { clearTimeout(timer); }
}
function mediaEvent(target, event, action) {
    return new Promise((resolve, reject) => {
        const timer = setTimeout(() => finish(new Error("Media decoding timed out.")), 15000);
        const success = () => finish();
        const error = () => finish(new Error("Could not decode quote media."));
        function finish(failure) {
            clearTimeout(timer);
            target.removeEventListener(event, success);
            target.removeEventListener('error', error);
            failure ? reject(failure) : resolve();
        }
        target.addEventListener(event, success, { once: true });
        target.addEventListener('error', error, { once: true });
        action();
    });
}
async function loadMedia(item) {
    const blob = await fetchMedia(item.url);
    if (item.kind === 'lottie') {
        if (typeof lottie === 'undefined') throw new Error("Could not load the sticker player.");
        const data = JSON.parse(await blob.text());
        const canvas = document.createElement('canvas');
        canvas.width = data.w;
        canvas.height = data.h;
        const animation = lottie.loadAnimation({
            renderer: 'canvas', loop: false, autoplay: false, animationData: data,
            rendererSettings: { context: canvas.getContext('2d'), clearCanvas: true },
        });
        const frameMs = 1000 / (data.fr || 30);
        const frames = Math.max(1, data.op - data.ip);
        const duration = frames * frameMs;
        if (duration > 30000) { animation.destroy(); throw new Error("Animated quotes support clips up to 30 seconds."); }
        // GIF delays are in 10 ms steps, so frames closer than 40 ms aren't worth encoding.
        const step = Math.max(frameMs, 40);
        return {
            width: canvas.width, height: canvas.height, duration,
            boundaries: Array.from({ length: Math.ceil(duration / step) }, (_, i) => i * step),
            async frameAt(time) {
                animation.goToAndStop((time % duration) / frameMs, true);
                return { image: canvas, close() {} };
            },
            close() { animation.destroy(); },
        };
    }
    if (item.kind === 'video') {
        const url = URL.createObjectURL(blob);
        const video = document.createElement('video');
        video.muted = true;
        video.preload = 'auto';
        video.playsInline = true;
        try {
            await mediaEvent(video, 'loadeddata', () => { video.src = url; video.load(); });
            const duration = video.duration * 1000;
            if (!Number.isFinite(duration) || duration <= 0 || duration > 30000) throw new Error("Animated quotes support clips up to 30 seconds.");
            return {
                width: video.videoWidth, height: video.videoHeight, duration,
                boundaries: Array.from({ length: Math.ceil(duration / 50) }, (_, i) => i * 50),
                async frameAt(time) {
                    const target = Math.min((time % duration) / 1000, video.duration - 0.001);
                    if (Math.abs(video.currentTime - target) > 0.001) await mediaEvent(video, 'seeked', () => { video.currentTime = target; });
                    return { image: video, close() {} };
                },
                close() { video.removeAttribute('src'); video.load(); URL.revokeObjectURL(url); },
            };
        } catch (error) { video.removeAttribute('src'); video.load(); URL.revokeObjectURL(url); throw error; }
    }
    const bytes = await blob.arrayBuffer();
    const signature = new Uint8Array(bytes, 0, Math.min(bytes.byteLength, 12));
    const type = signature[0] === 71 && signature[1] === 73 && signature[2] === 70 ? 'image/gif'
        : signature[0] === 82 && signature[8] === 87 ? 'image/webp'
        : blob.type.split(';')[0];
    if (typeof ImageDecoder !== 'undefined' && await ImageDecoder.isTypeSupported(type)) {
        const decoder = new ImageDecoder({ data: bytes, type, preferAnimation: true });
        try {
            await decoder.tracks.ready;
            await decoder.completed;
            const count = decoder.tracks.selectedTrack.frameCount;
            if (count > 600) throw new Error("This animation has too many frames to quote (600 maximum).");
            const boundaries = [];
            let duration = 0, width = 0, height = 0;
            for (let i = 0; i < count; i++) {
                const { image } = await decoder.decode({ frameIndex: i });
                width = image.displayWidth; height = image.displayHeight;
                boundaries.push(duration);
                duration += Math.max(20, (image.duration || 100000) / 1000);
                image.close();
            }
            if (count > 1 && duration > 30000) throw new Error("Animated quotes support clips up to 30 seconds.");
            return {
                width, height, duration: count > 1 ? duration : 0, boundaries,
                async frameAt(time) {
                    const local = time % duration;
                    let index = 0;
                    while (index + 1 < count && boundaries[index + 1] <= local) index++;
                    const { image } = await decoder.decode({ frameIndex: index });
                    return { image, close() { image.close(); } };
                },
                close() { decoder.close(); },
            };
        } catch (error) { decoder.close(); throw error; }
    }
    if (type === 'image/gif' || type === 'image/webp') throw new Error("Update Android System WebView to quote animated images.");
    const url = URL.createObjectURL(blob);
    try {
        const image = new Image();
        await mediaEvent(image, 'load', () => { image.src = url; });
        return { width: image.naturalWidth, height: image.naturalHeight, duration: 0, boundaries: [0], async frameAt() { return { image, close() {} }; }, close() {} };
    } finally { URL.revokeObjectURL(url); }
}
async function exportMedia(canvas, media, rectangles, renderId) {
    const ctx = canvas.getContext('2d');
    const grayscale = ctx.filter === 'grayscale(1)';
    const duration = Math.max(0, ...media.map(item => item.duration));
    const times = new Set([0]);
    for (const item of media) {
        if (!item.duration) continue;
        for (let loop = 0; loop < duration; loop += item.duration) {
            for (const boundary of item.boundaries) if (loop + boundary < duration) times.add(loop + boundary);
        }
    }
    const timeline = Array.from(times).sort((a, b) => a - b);
    if (timeline.length > 600) throw new Error("Combined animation exceeds 600 frames. Quote fewer animated attachments.");
    const gif = duration ? GIF.GIFEncoder() : null;
    let palette;
    function indexPixels(data) {
        if (!grayscale) return GIF.applyPalette(data, palette);
        const pixels = new Uint8Array(data.length / 4);
        for (let i = 0; i < pixels.length; i++) pixels[i] = data[i * 4];
        return pixels;
    }
    let indexed;
    const lastFrames = media.map(() => -1);
    const frameCaches = media.map(() => new Map());
    let cachedBytes = 0;
    if (gif) {
        await Promise.all(media.map(async (item, m) => {
            const frame = await item.frameAt(0);
            const rect = rectangles[m];
            try {
                ctx.fillStyle = mediaBackground;
                ctx.fillRect(rect.x, rect.y, rect.width, rect.height);
                ctx.drawImage(frame.image, rect.x, rect.y, rect.width, rect.height);
            } finally { frame.close(); }
        }));
        post({ type: 'preview', renderId, dataUrl: canvas.toDataURL('image/png'), width: canvas.width, height: canvas.height });
        // Preserve all 256 gray levels instead of the color quantizer's reduced precision.
        if (grayscale) palette = Array.from({ length: 256 }, (_, value) => [value, value, value]);
        else {
            // One palette for the entire GIF keeps all static pixels identical between frames.
            const sample = document.createElement('canvas');
            sample.width = sample.height = 128;
            const sampleContext = sample.getContext('2d');
            sampleContext.drawImage(canvas, 0, 0, 128, 128);
            const chunks = [sampleContext.getImageData(0, 0, 128, 128).data];
            sample.width = sample.height = 32;
            const sampleCount = Math.min(12, timeline.length);
            for (let index = 0; index < sampleCount; index++) {
                const time = timeline[Math.round(index * (timeline.length - 1) / Math.max(1, sampleCount - 1))];
                await Promise.all(media.map(async item => {
                    if (!item.duration && index) return;
                    const frame = await item.frameAt(time);
                    try {
                        sampleContext.fillStyle = mediaBackground;
                        sampleContext.fillRect(0, 0, 32, 32);
                        sampleContext.drawImage(frame.image, 0, 0, 32, 32);
                        chunks.push(sampleContext.getImageData(0, 0, 32, 32).data);
                    } finally { frame.close(); }
                }));
                post({ type: 'progress', renderId, message: 'Preparing animation ' + Math.round((index + 1) / sampleCount * 100) + '%' });
                await new Promise(resolve => setTimeout(resolve, 0));
            }
            const samples = new Uint8Array(chunks.reduce((size, chunk) => size + chunk.length, 0));
            let offset = 0;
            for (const chunk of chunks) { samples.set(chunk, offset); offset += chunk.length; }
            palette = GIF.quantize(samples, 256);
        }
    }
    for (let index = 0; index < timeline.length; index++) {
        const changed = [];
        await Promise.all(media.map(async (item, m) => {
            const local = item.duration ? timeline[index] % item.duration : 0;
            let frameIndex = 0;
            while (frameIndex + 1 < item.boundaries.length && item.boundaries[frameIndex + 1] <= local) frameIndex++;
            if (gif && index === 0) { lastFrames[m] = frameIndex; changed.push(m); return; }
            if (lastFrames[m] === frameIndex) return;
            lastFrames[m] = frameIndex;
            changed.push(m);
            if (frameCaches[m].has(frameIndex)) return;
            const rect = rectangles[m];
            const frame = await item.frameAt(item.boundaries[frameIndex]);
            try {
                ctx.fillStyle = mediaBackground;
                ctx.fillRect(rect.x, rect.y, rect.width, rect.height);
                ctx.drawImage(frame.image, rect.x, rect.y, rect.width, rect.height);
            } finally { frame.close(); }
        }));
        if (gif) {
            const firstFrame = !indexed;
            if (firstFrame) indexed = indexPixels(ctx.getImageData(0, 0, canvas.width, canvas.height).data);
            for (const m of changed) {
                if (!media[m].duration) continue;
                const rect = rectangles[m];
                let pixels = frameCaches[m].get(lastFrames[m]);
                if (!pixels) {
                    if (firstFrame) {
                        pixels = new Uint8Array(rect.width * rect.height);
                        for (let row = 0; row < rect.height; row++) {
                            const start = (rect.y + row) * canvas.width + rect.x;
                            pixels.set(indexed.subarray(start, start + rect.width), row * rect.width);
                        }
                    } else {
                        pixels = indexPixels(ctx.getImageData(rect.x, rect.y, rect.width, rect.height).data);
                    }
                    // Bound memory while reusing frames when a shorter animation loops.
                    if (cachedBytes + pixels.byteLength <= 32 * 1024 * 1024) {
                        frameCaches[m].set(lastFrames[m], pixels);
                        cachedBytes += pixels.byteLength;
                    }
                }
                for (let row = 0; row < rect.height; row++) {
                    indexed.set(pixels.subarray(row * rect.width, (row + 1) * rect.width), (rect.y + row) * canvas.width + rect.x);
                }
            }
            let framePixels = indexed, x = 0, y = 0, width = canvas.width, height = canvas.height;
            if (index) {
                const regions = changed.map(m => rectangles[m]);
                x = regions.length ? Math.min(...regions.map(rect => rect.x)) : 0;
                y = regions.length ? Math.min(...regions.map(rect => rect.y)) : 0;
                width = regions.length ? Math.max(...regions.map(rect => rect.x + rect.width)) - x : 1;
                height = regions.length ? Math.max(...regions.map(rect => rect.y + rect.height)) - y : 1;
                framePixels = new Uint8Array(width * height);
                for (let row = 0; row < height; row++) {
                    const start = (y + row) * canvas.width + x;
                    framePixels.set(indexed.subarray(start, start + width), row * width);
                }
            }
            gif.writeFrame(framePixels, width, height, { x, y, dispose: 1, palette: index ? undefined : palette, delay: (timeline[index + 1] ?? duration) - timeline[index], repeat: 0 });
            if (gif.bytesView().length > 25 * 1024 * 1024) throw new Error("The animated quote exceeds 25 MB. Try fewer attachments or less text.");
            post({ type: 'progress', renderId, message: 'Rendering animation ' + Math.round((index + 1) / timeline.length * 100) + '%' });
            await new Promise(resolve => setTimeout(resolve, 0));
        }
    }
    if (!gif) return canvas.toDataURL('image/png');
    gif.finish();
    return new Promise((resolve, reject) => {
        const reader = new FileReader();
        reader.onload = () => resolve(reader.result);
        reader.onerror = () => reject(new Error('Could not export animated quote.'));
        reader.readAsDataURL(new Blob([gif.bytes()], { type: 'image/gif' }));
    });
}
`;
	// scratchpad/quoter-phoenix/sabicord/plugins/quoter/lib/renderer.ts
	const LOTTIE_URL = "https://cdnjs.cloudflare.com/ajax/libs/lottie-web/5.12.2/lottie_canvas.min.js";
	/**
	* Builds the HTML document rendered inside a hidden WebView. It draws the
	* quote on a <canvas> and posts the resulting image data URL back through
	* parent.postMessage.
	*
	* The quote font is loaded from Google Fonts; rendering waits for it with a
	* timeout and gracefully falls back to sans-serif when offline.
	*/
	function buildRendererHtml(payload) {
		const safePayload = JSON.stringify(payload).replace(/<\/script/gi, "<\\/script");
		return `<!doctype html>
<html>
<head>
<meta charset="utf-8" />
${[...payload.media, ...payload.reply?.media ?? []].some((item) => item.kind === "lottie") ? `<script src="${LOTTIE_URL}"><\/script>` : ""}
<meta name="viewport" content="width=device-width, initial-scale=1" />
<style>
${payload.reply ? "@font-face { font-family: 'gg sans'; font-weight: 400; src: url('file:///android_asset/fonts/ggsans-Normal.ttf'); } @font-face { font-family: 'gg sans'; font-weight: 600; src: url('file:///android_asset/fonts/ggsans-Semibold.ttf'); }" : "@import url('https://fonts.googleapis.com/css2?family=M+PLUS+Rounded+1c:wght@300&display=swap');"}
html, body {
    margin: 0;
    padding: 0;
    width: 100%;
    height: 100%;
    background: #000;
    overflow: hidden;
}
canvas {
    width: 100%;
    height: 100%;
    display: block;
}
</style>
</head>
<body>
<canvas id="q" width="1200" height="600"></canvas>
<script>
const payload = ${safePayload};
// Media frames are cleared to this, so transparent stickers match the card.
const mediaBackground = payload.reply ? "#1c1d22" : "#000";
${payload.media?.length || payload.reply?.media?.length ? `${gifEncoderSource}\n${mediaRendererSource}` : ""}

function post(data) {
    try {
        window.parent.postMessage(data, '*');
    } catch {}
}

async function waitForFonts(font) {
    try {
        await Promise.race([
            Promise.all([
                document.fonts.load("300 42px '" + font + "'"),
                document.fonts.load("italic 300 26px '" + font + "'"),
                document.fonts.ready,
            ]),
            new Promise(resolve => setTimeout(resolve, 4000)),
        ]);
    } catch {}
}

// Custom emojis arrive as private-use characters indexing payload.emojis.
let emojiImages = [];
function emojiIndex(unit) {
    const index = unit.length === 1 ? unit.charCodeAt(0) - ${EMOJI_BASE} : -1;
    return index >= 0 && index < emojiImages.length ? index : -1;
}
function emojiSize(ctx) {
    return parseFloat(/([\\d.]+)px/.exec(ctx.font)[1]) * 1.2;
}
function measure(ctx, text) {
    let width = 0, plain = "";
    for (const unit of text) {
        if (emojiIndex(unit) < 0) plain += unit;
        else width += emojiSize(ctx);
    }
    return width + (plain ? ctx.measureText(plain).width : 0);
}
function drawLine(ctx, line, x, y, maxWidth) {
    if (!Array.from(line).some(unit => emojiIndex(unit) >= 0)) return ctx.fillText(line, x, y, maxWidth);
    const width = measure(ctx, line);
    const scale = Math.min(1, maxWidth / width);
    const size = emojiSize(ctx) * scale;
    const align = ctx.textAlign;
    let left = align === "center" ? x - width * scale / 2 : x;
    ctx.textAlign = "left";
    let text = "";
    const flush = () => {
        if (!text) return;
        const textWidth = ctx.measureText(text).width * scale;
        ctx.fillText(text, left, y, textWidth);
        left += textWidth;
        text = "";
    };
    for (const unit of line) {
        const index = emojiIndex(unit);
        if (index < 0) { text += unit; continue; }
        flush();
        if (emojiImages[index]) ctx.drawImage(emojiImages[index], left, y - size * 0.1, size, size);
        left += size;
    }
    flush();
    ctx.textAlign = align;
}

function calculateTextLines(ctx, text, fontSize, font, maxWidth, firstWidth = maxWidth) {
    ctx.font = "300 " + fontSize + "px '" + font + "', sans-serif";
    const lines = [];
    const segmenter = typeof Intl.Segmenter === "function" ? new Intl.Segmenter(undefined, { granularity: "grapheme" }) : null;
    for (const paragraph of String(text || "").split("\\n")) {
        let line = "";
        for (const word of paragraph.split(/\\s+/).filter(Boolean)) {
            const candidate = line ? line + " " + word : word;
            if (measure(ctx, candidate) <= (lines.length ? maxWidth : firstWidth)) { line = candidate; continue; }
            if (line) { lines.push(line); line = ""; }
            const units = segmenter ? Array.from(segmenter.segment(word), part => part.segment) : Array.from(word);
            for (const unit of units) {
                if (line && measure(ctx, line + unit) > (lines.length ? maxWidth : firstWidth)) { lines.push(line); line = ""; }
                line += unit;
            }
        }
        lines.push(line);
    }

    return lines;
}

function calculateFont(ctx, quote, font, cfg, fs, sp) {
    let fontSize = fs.initial;
    while (fontSize >= fs.minimum) {
        const lines = calculateTextLines(ctx, quote, fontSize, font, cfg.quoteAreaWidth);
        const lineHeight = fontSize * fs.lineHeightMultiplier;
        const authorFontSize = Math.max(fs.authorMinimum, fontSize * fs.authorMultiplier);
        const usernameFontSize = Math.max(fs.usernameMinimum, fontSize * fs.usernameMultiplier);
        const totalHeight = (lines.length * lineHeight) + sp.authorTop + authorFontSize + sp.username + usernameFontSize;
        if (totalHeight <= cfg.maxContentHeight) {
            return { lines, fontSize, lineHeight, authorFontSize, usernameFontSize, totalHeight };
        }
        fontSize -= fs.decrement;
    }

    const lines = calculateTextLines(ctx, quote, fs.minimum, font, cfg.quoteAreaWidth);
    const lineHeight = fs.minimum * fs.lineHeightMultiplier;
    return {
        lines,
        fontSize: fs.minimum,
        lineHeight,
        authorFontSize: fs.authorMinimum,
        usernameFontSize: fs.usernameMinimum,
        totalHeight: (lines.length * lineHeight) + sp.authorTop + fs.authorMinimum + sp.username + fs.usernameMinimum,
    };
}

async function loadAvatar(url) {
    // Time-cap the fetch so a stalled connection surfaces as an error
    // instead of leaving the preview stuck on "Generating..." forever.
    const response = await Promise.race([
        fetch(url),
        new Promise((_, reject) => setTimeout(() => reject(new Error("Avatar request timed out.")), 10000)),
    ]);
    if (!response.ok) throw new Error("Failed to fetch avatar image.");
    const blob = await response.blob();
    const blobUrl = URL.createObjectURL(blob);

    try {
        return await new Promise((resolve, reject) => {
            const img = new Image();
            img.onload = () => resolve(img);
            img.onerror = () => reject(new Error("Failed to load avatar image."));
            img.src = blobUrl;
        });
    } finally {
        URL.revokeObjectURL(blobUrl);
    }
}

async function render() {
    const media = [];
    try {
    const replyMediaCount = payload.reply?.media?.length || 0;
    const loaded = await Promise.allSettled([...(payload.reply?.media || []), ...(payload.media || [])].map(item => loadMedia(item)));
    for (const result of loaded) if (result.status === 'fulfilled') media.push(result.value);
    const failure = loaded.find(result => result.status === 'rejected');
    if (failure) throw failure.reason;
    emojiImages = await Promise.all((payload.emojis || []).map(id => loadAvatar("https://cdn.discordapp.com/emojis/" + id + ".png?size=96").catch(() => null)));
    const cfg = payload.reply ? { ...payload.canvas, width: 1200 } : payload.canvas;
    const fs = payload.fonts;
    const sp = payload.spacing;
    const quoteFont = payload.reply ? "gg sans" : payload.quoteFont || "M PLUS Rounded 1c";

    if (payload.reply) await Promise.all([document.fonts.load("400 32px 'gg sans'"), document.fonts.load("600 30px 'gg sans'")]);
    else await waitForFonts(quoteFont);

    const canvas = document.getElementById("q");
    canvas.width = cfg.width;
    const ctx = canvas.getContext("2d");
    if (!ctx) throw new Error("Canvas context unavailable.");
    const quote = String(payload.quote || " ");
    const reply = payload.reply;
    const areaX = reply ? 24 : cfg.quoteAreaX;
    let areaWidth = reply ? cfg.width - 48 : cfg.quoteAreaWidth;
    let blockWidth = areaWidth;
    if (reply) {
        ctx.font = "400 32px 'gg sans', sans-serif";
        const bodyWidth = Math.max(...quote.split('\\n').map(line => measure(ctx, line))) + 108;
        ctx.font = "600 24px 'gg sans', sans-serif";
        const referenceNameWidth = ctx.measureText(reply.displayName).width;
        ctx.font = "400 24px 'gg sans', sans-serif";
        const referenceHeaderWidth = referenceNameWidth + 158 + (reply.timestamp ? ctx.measureText(reply.timestamp).width + 18 : 0);
        const referenceWidth = referenceHeaderWidth + Math.max(...reply.text.split('\\n').map(line => measure(ctx, line)));
        ctx.font = "600 30px 'gg sans', sans-serif";
        const headerWidth = ctx.measureText(payload.displayName).width + 108 + (payload.isBot ? 190 : 120);
        blockWidth = Math.max(headerWidth, referenceHeaderWidth + 120, Math.min(areaWidth, Math.max(bodyWidth, referenceWidth)));
        areaWidth = blockWidth;
    }
    if (reply) {
        cfg.width = Math.ceil(blockWidth + areaX * 2);
        canvas.width = cfg.width;
    }
    const blockX = reply ? areaX : areaX + (areaWidth - blockWidth) / 2;
    const contentWidth = blockWidth - (reply ? 108 : 0);
    const calculation = calculateFont(ctx, quote, quoteFont, cfg, fs, sp);
    const messageLines = reply ? (quote.trim() ? calculateTextLines(ctx, quote, 32, 'gg sans', contentWidth) : []) : calculation.lines;
    ctx.font = "600 24px 'gg sans', sans-serif";
    const replyNameWidth = reply ? ctx.measureText(reply.displayName).width : 0;
    ctx.font = "400 24px 'gg sans', sans-serif";
    const replyTimestampWidth = reply?.timestamp ? ctx.measureText(reply.timestamp).width + 18 : 0;
    const replyFirstWidth = blockWidth - 158 - replyNameWidth - replyTimestampWidth;
    const replyLines = reply ? calculateTextLines(ctx, reply.text, 24, 'gg sans', contentWidth, replyFirstWidth) : [];
    let replyHeight = reply ? replyLines.length * 30 + 22 : 0;
    const rectangles = media.map((item, index) => {
        const ratio = Math.min(contentWidth / item.width, (index < replyMediaCount ? 240 : 360) / item.height);
        return { width: Math.round(item.width * ratio), height: Math.round(item.height * ratio), x: 0, y: 0 };
    });
    const replyRectangles = rectangles.slice(0, replyMediaCount);
    replyHeight += replyRectangles.reduce((sum, rect) => sum + rect.height + 24, 0);
    const messageRectangles = rectangles.slice(replyMediaCount);
    const mediaHeight = messageRectangles.reduce((sum, rect) => sum + rect.height + 24, 0);
    const totalHeight = reply ? replyHeight + 42 + messageLines.length * 42 + mediaHeight : calculation.totalHeight + mediaHeight;
    const height = reply ? Math.ceil(totalHeight + 80) : Math.max(cfg.height, Math.ceil(totalHeight + 120));
    if (height > 16384) throw new Error("This quote is too tall for one image. Choose a shorter message.");
    canvas.height = height;

    if (payload.grayscale) ctx.filter = "grayscale(1)";
    ctx.fillStyle = mediaBackground;
    ctx.fillRect(0, 0, cfg.width, height);

    if (!reply) {
        const avatar = await loadAvatar(payload.avatarUrl);
        ctx.drawImage(avatar, 0, (height - cfg.height) / 2, cfg.height, cfg.height);
        const gradient = ctx.createLinearGradient(cfg.height - sp.gradientWidth, 0, cfg.height, 0);
        gradient.addColorStop(0, 'rgba(0, 0, 0, 0)');
        gradient.addColorStop(1, 'rgba(0, 0, 0, 1)');
        ctx.fillStyle = gradient;
        ctx.fillRect(cfg.height - sp.gradientWidth, 0, sp.gradientWidth, height);
    }

    ctx.save();
    ctx.beginPath();
    ctx.rect(areaX, 40, areaWidth, height - 80);
    ctx.clip();
    ctx.textAlign = "center";
    ctx.textBaseline = "top";
    const centerX = cfg.quoteAreaX + cfg.quoteAreaWidth / 2;
    ctx.fillStyle = "#fff";
    ctx.font = "300 " + calculation.fontSize + "px '" + quoteFont + "', sans-serif";
    let quoteY = (height - totalHeight) / 2;
    if (reply) {
        const x = blockX;
        const avatar = await loadAvatar(payload.avatarUrl);
        const replyAvatar = await loadAvatar(reply.avatarUrl);
        ctx.strokeStyle = '#4e5058'; ctx.lineWidth = 3;
        ctx.beginPath(); ctx.moveTo(x + 42, quoteY + replyHeight - 8);
        ctx.lineTo(x + 42, quoteY + 24);
        ctx.quadraticCurveTo(x + 42, quoteY + 14, x + 52, quoteY + 14);
        ctx.lineTo(x + 92, quoteY + 14); ctx.stroke();
        ctx.save(); ctx.beginPath(); ctx.arc(x + 122, quoteY + 14, 14, 0, Math.PI * 2); ctx.clip();
        ctx.drawImage(replyAvatar, x + 108, quoteY, 28, 28); ctx.restore();
        ctx.textAlign = 'left';
        ctx.fillStyle = reply.color;
        ctx.font = "600 24px 'gg sans', sans-serif";
        ctx.fillText(reply.displayName, x + 144, quoteY, replyNameWidth);
        ctx.fillStyle = '#949ba4';
        ctx.font = "400 24px 'gg sans', sans-serif";
        if (reply.timestamp) ctx.fillText(reply.timestamp, x + 158 + replyNameWidth, quoteY, replyTimestampWidth - 18);
        ctx.fillStyle = '#b5bac1';
        replyLines.forEach((line, index) => drawLine(ctx, line, index ? x + 108 : x + 158 + replyNameWidth + replyTimestampWidth, quoteY + index * 30, index ? contentWidth : replyFirstWidth));
        let replyMediaY = quoteY + replyLines.length * 30 + 12;
        for (const rect of replyRectangles) {
            rect.x = Math.round(x + 108);
            rect.y = Math.round(replyMediaY);
            replyMediaY += rect.height + 24;
        }
        quoteY += replyHeight;
        ctx.save(); ctx.beginPath(); ctx.arc(x + 42, quoteY + 42, 42, 0, Math.PI * 2); ctx.clip();
        ctx.drawImage(avatar, x, quoteY, 84, 84); ctx.restore();
        ctx.fillStyle = payload.authorColor || '#f2f3f5';
        ctx.font = "600 30px 'gg sans', sans-serif";
        const nameWidth = ctx.measureText(payload.displayName).width;
        ctx.fillText(payload.displayName, x + 108, quoteY, nameWidth);
        let headerX = x + 108 + nameWidth + 18;
        if (payload.isBot) {
            ctx.fillStyle = '#5865f2';
            ctx.fillRect(headerX, quoteY + 3, 60, 32);
            ctx.fillStyle = '#fff'; ctx.font = "600 22px 'gg sans', sans-serif";
            ctx.fillText('APP', headerX + 6, quoteY + 7, 48);
            headerX += 74;
        }
        ctx.fillStyle = '#949ba4'; ctx.font = "400 24px 'gg sans', sans-serif";
        ctx.fillText(payload.timestamp || '', headerX, quoteY + 9, blockX + blockWidth - headerX);
        quoteY += 42;
        ctx.fillStyle = '#dbdee1';
        ctx.font = "400 32px 'gg sans', sans-serif";
    }
    for (const line of messageLines) {
        drawLine(ctx, line, reply ? blockX + 108 : centerX, quoteY, contentWidth);
        quoteY += reply ? 42 : calculation.lineHeight;
    }
    for (const rect of messageRectangles) {
        rect.x = Math.round(reply ? blockX + 108 : centerX - rect.width / 2);
        rect.y = Math.round(quoteY + 24);
        quoteY += rect.height + 24;
    }
    if (!reply) {
    ctx.font = "italic 300 " + calculation.authorFontSize + "px '" + quoteFont + "', sans-serif";
    const authorY = quoteY + sp.authorTop;
    ctx.fillText("- " + String(payload.displayName || "Unknown"), centerX, authorY, cfg.quoteAreaWidth);
    ctx.font = "300 " + calculation.usernameFontSize + "px '" + quoteFont + "', sans-serif";
    ctx.fillStyle = "#888";
    const usernameY = authorY + calculation.authorFontSize + sp.username;
    ctx.fillText(String(payload.username || "@unknown"), centerX, usernameY, cfg.quoteAreaWidth);
    }
    ctx.restore();

    if (payload.showWatermark && payload.watermark) {
        const watermarkText = String(payload.watermark).slice(0, 32);
        ctx.fillStyle = "#888";
        ctx.font = "300 " + fs.watermark + "px '" + quoteFont + "', sans-serif";
        ctx.textAlign = reply ? "left" : "right";
        ctx.textBaseline = "alphabetic";
        const watermarkX = reply ? blockX + 108 : cfg.width - sp.watermarkPadding;
        const watermarkY = reply ? quoteY + 24 : height - sp.watermarkPadding;
        ctx.fillText(watermarkText, watermarkX, watermarkY, reply ? contentWidth : cfg.quoteAreaWidth);
    }

    const dataUrl = media.length ? await exportMedia(canvas, media, rectangles, payload.renderId) : canvas.toDataURL("image/png");
    post({ type: "result", dataUrl, width: cfg.width, height, renderId: payload.renderId });
    } finally { for (const item of media) item.close(); }
}

render().catch(error => {
    post({
        type: "error",
        renderId: payload.renderId,
        message: String(error && error.message ? error.message : error),
    });
});
<\/script>
</body>
</html>`;
	}
	// scratchpad/quoter-phoenix/sabicord/plugins/quoter/popup.ts
	const image = document.createElement("img");
	image.alt = "Generated quote";
	const status = document.createElement("div");
	document.body.append(image, status);
	let frame;
	let attachment;
	function render(settings) {
		attachment = void 0;
		document.title = "Preparing";
		status.textContent = "Preparing quote.";
		frame?.remove();
		frame = document.createElement("iframe");
		frame.hidden = true;
		frame.setAttribute("sandbox", "allow-scripts");
		frame.srcdoc = buildRendererHtml(buildPayload(quoteInput.message, settings, settings.allowReplies));
		document.body.append(frame);
	}
	window.addEventListener("message", (event) => {
		if (event.source !== frame?.contentWindow || !event.data) return;
		const { type, dataUrl, message } = event.data;
		if (type === "error" || type === "progress") {
			status.textContent = String(message);
			return;
		}
		if (type !== "result" && type !== "preview" || typeof dataUrl !== "string" || !/^data:image\/(png|gif);base64,/.test(dataUrl)) return;
		image.src = dataUrl;
		status.textContent = "";
		if (type === "result") {
			attachment = {
				filename: buildFileName(quoteInput.message).replace(/\.png$/, dataUrl.startsWith("data:image/gif;") ? ".gif" : ".png"),
				dataUrl
			};
			document.title = "Ready";
		}
	});
	Object.assign(window, {
		renderQuote: render,
		quoteAttachment: () => attachment ?? null
	});
	render(quoteInput.settings);
})();
