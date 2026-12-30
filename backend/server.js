"use strict";

const http = require("http");
const fs = require("fs");
const path = require("path");
const os = require("os");
const crypto = require("crypto");
const bigInt = require("big-integer");
const { Api, TelegramClient } = require("telegram");
const { StringSession } = require("telegram/sessions");

const HOST = process.env.HOST || "127.0.0.1";
const PORT = Math.max(1, Math.min(65535, Number(process.env.PORT || 3490)));
const VERSION = "1.7.0";
const CHUNK_SIZE = 512 * 1024; // 512 KB (multiple of 4096 required by MTProto upload.getFile)
const MAX_JSON_BODY = 64 * 1024;
const CACHE_TTL_MS = 60 * 1000;
const CACHE_MAX = 200;

const DATA_DIR = path.join(os.homedir(), ".streamx-backend");
const CONFIG_PATH = path.join(DATA_DIR, "config.json");
const INDEX_HTML_PATH = path.join(__dirname, "public", "index.html");

const AUDIO_EXTS = new Set([".mp3", ".m4a", ".aac", ".flac", ".ogg", ".opus", ".wav", ".eac3", ".ac3", ".mka"]);
const SUB_EXTS = new Set([".srt", ".ass", ".ssa", ".vtt", ".sub"]);
const VIDEO_EXTS = new Set([".mp4", ".mkv", ".webm", ".avi", ".mov", ".m4v", ".ts", ".flv", ".wmv"]);

let config = null;
let client = null;
let clientReady = false;
let pendingAuth = null; // { apiId, apiHash, phoneNumber, phoneCodeHash, client }
let docCache = new Map(); // "chatId:msgId" -> { doc, fileName, mimeType, size, ts }

function loadConfig() {
  const defaults = {
    apiId: process.env.TG_API_ID ? Number(process.env.TG_API_ID) : 0,
    apiHash: process.env.TG_API_HASH || "",
    session: process.env.TG_SESSION || "",
    accessToken: process.env.STREAMX_TOKEN || crypto.randomBytes(24).toString("hex")
  };
  try {
    if (fs.existsSync(CONFIG_PATH)) {
      const parsed = JSON.parse(fs.readFileSync(CONFIG_PATH, "utf8"));
      return {
        apiId: Number(parsed.apiId || defaults.apiId || 0),
        apiHash: String(parsed.apiHash || defaults.apiHash || ""),
        session: String(parsed.session || defaults.session || ""),
        accessToken: String(parsed.accessToken || defaults.accessToken)
      };
    }
  } catch (err) {
    console.warn("Config read warning:", err.message);
  }
  saveConfig(defaults);
  return defaults;
}

function saveConfig(next) {
  config = next;
  try {
    if (!fs.existsSync(DATA_DIR)) {
      fs.mkdirSync(DATA_DIR, { recursive: true, mode: 0o700 });
    }
    fs.writeFileSync(CONFIG_PATH, JSON.stringify(config, null, 2), { mode: 0o600 });
  } catch (err) {
    console.warn("Config save warning:", err.message);
  }
}

function isLoopback(req) {
  const addr = (req.socket && req.socket.remoteAddress) || "";
  return addr === "127.0.0.1" || addr === "::1" || addr === "::ffff:127.0.0.1";
}

function extractToken(req, urlObj) {
  const header = req.headers["x-access-token"];
  if (typeof header === "string" && header.trim()) {
    return header.trim();
  }
  return (urlObj.searchParams.get("token") || "").trim();
}

function tokensEqual(a, b) {
  if (!a || !b) return false;
  const ab = Buffer.from(String(a), "utf8");
  const bb = Buffer.from(String(b), "utf8");
  if (ab.length !== bb.length) return false;
  return crypto.timingSafeEqual(ab, bb);
}

function isAuthorized(req, urlObj) {
  const tok = extractToken(req, urlObj);
  if (tok && tokensEqual(tok, config.accessToken)) return true;
  return false;
}

function setSecurityHeaders(res) {
  res.setHeader("X-Content-Type-Options", "nosniff");
  res.setHeader("Referrer-Policy", "no-referrer");
  res.setHeader("X-Frame-Options", "DENY");
  res.setHeader("Cache-Control", "no-store");
}

function sendJson(res, status, obj) {
  const body = JSON.stringify(obj);
  res.statusCode = status;
  setSecurityHeaders(res);
  res.setHeader("Content-Type", "application/json; charset=utf-8");
  res.setHeader("Content-Length", Buffer.byteLength(body));
  res.end(body);
}

function readJsonBody(req) {
  return new Promise((resolve, reject) => {
    let total = 0;
    const chunks = [];
    req.on("data", (chunk) => {
      total += chunk.length;
      if (total > MAX_JSON_BODY) {
        reject(new Error("Request body too large"));
        req.destroy();
        return;
      }
      chunks.push(chunk);
    });
    req.on("end", () => {
      try {
        const raw = Buffer.concat(chunks).toString("utf8").trim();
        resolve(raw ? JSON.parse(raw) : {});
      } catch (err) {
        reject(new Error("Invalid JSON body"));
      }
    });
    req.on("error", reject);
  });
}

function formatBytes(bytes) {
  const n = Number(bytes || 0);
  if (n < 1024) return n + " B";
  if (n < 1024 * 1024) return (n / 1024).toFixed(0) + " KB";
  if (n < 1024 * 1024 * 1024) return (n / (1024 * 1024)).toFixed(1) + " MB";
  return (n / (1024 * 1024 * 1024)).toFixed(2) + " GB";
}

function sanitizeFilename(name) {
  return String(name || "media")
    .replace(/[\r\n"\\/:*?<>|]/g, "_")
    .trim()
    .slice(0, 140) || "media";
}

function getExt(name) {
  const idx = String(name || "").lastIndexOf(".");
  return idx >= 0 ? String(name).slice(idx).toLowerCase() : "";
}

function parseDocMeta(msg) {
  if (!msg || !msg.media || !msg.media.document) return null;
  const doc = msg.media.document;
  const mime = String(doc.mimeType || "application/octet-stream");
  let fileName = "";
  let durationSec = 0;
  let isVideoAttr = false;
  let isAudioAttr = false;
  if (Array.isArray(doc.attributes)) {
    for (const attr of doc.attributes) {
      if (attr instanceof Api.DocumentAttributeFilename && attr.fileName) {
        fileName = String(attr.fileName);
      } else if (attr instanceof Api.DocumentAttributeVideo) {
        isVideoAttr = true;
        durationSec = Number(attr.duration || 0);
      } else if (attr instanceof Api.DocumentAttributeAudio) {
        isAudioAttr = true;
        durationSec = Number(attr.duration || 0);
        if (!fileName && attr.title) {
          fileName = (attr.performer ? attr.performer + " - " : "") + attr.title + ".mp3";
        }
      }
    }
  }
  const size = Number(doc.size ? doc.size.toString() : 0);
  if (!fileName) {
    const ext = mime.startsWith("video/") ? ".mp4" : mime.startsWith("audio/") ? ".mp3" : ".bin";
    fileName = "telegram_" + msg.id + ext;
  }
  const ext = getExt(fileName);
  const isVideo = isVideoAttr || mime.startsWith("video/") || VIDEO_EXTS.has(ext);
  const isAudio = isAudioAttr || mime.startsWith("audio/") || AUDIO_EXTS.has(ext);
  const isSubtitle = SUB_EXTS.has(ext);
  return {
    id: msg.id,
    doc,
    fileName,
    mimeType: isSubtitle ? "text/plain; charset=utf-8" : mime,
    size,
    sizeFormatted: formatBytes(size),
    durationSec,
    date: Number(msg.date || 0) * 1000,
    caption: String(msg.message || "").slice(0, 140),
    isVideo,
    isAudio,
    isSubtitle
  };
}

function parseChatPeer(chatId) {
  const s = String(chatId || "me").trim();
  if (!s || s === "me") return "me";
  if (/^-?\d+$/.test(s)) {
    return bigInt(s);
  }
  return s;
}

function getBaseUrl(req) {
  const proto = req.headers["x-forwarded-proto"] === "https" ? "https" : "http";
  const host = req.headers.host || `${HOST}:${PORT}`;
  return `${proto}://${host}`;
}

function buildStreamUrl(req, chatId, msgId) {
  return `${getBaseUrl(req)}/api/stream/${encodeURIComponent(String(chatId))}/${encodeURIComponent(String(msgId))}?token=${encodeURIComponent(config.accessToken)}`;
}

async function initSavedClient() {
  if (!config.apiId || !config.apiHash || !config.session) {
    clientReady = false;
    return false;
  }
  try {
    const next = new TelegramClient(
      new StringSession(config.session),
      config.apiId,
      config.apiHash,
      { connectionRetries: 5 }
    );
    await next.connect();
    const ok = await next.isUserAuthorized();
    if (!ok) {
      await next.disconnect();
      clientReady = false;
      return false;
    }
    client = next;
    clientReady = true;
    console.log("Telegram session restored.");
    return true;
  } catch (err) {
    console.warn("Saved session connect failed:", err.message);
    clientReady = false;
    return false;
  }
}

async function ensureClient() {
  if (!client || !clientReady) {
    throw new Error("Telegram login required");
  }
  if (!client.connected) {
    await client.connect();
  }
  return client;
}

async function getDocMetaCached(chatId, msgId, forceRefresh) {
  const key = `${chatId}:${msgId}`;
  const now = Date.now();
  if (!forceRefresh && docCache.has(key)) {
    const entry = docCache.get(key);
    if (now - entry.ts < CACHE_TTL_MS) {
      return entry;
    }
  }
  const c = await ensureClient();
  const msgs = await c.getMessages(parseChatPeer(chatId), { ids: [Number(msgId)] });
  const msg = msgs && msgs[0];
  const meta = parseDocMeta(msg);
  if (!meta) return null;
  if (docCache.size >= CACHE_MAX) {
    const oldestKey = docCache.keys().next().value;
    docCache.delete(oldestKey);
  }
  const cached = { ...meta, ts: now };
  docCache.set(key, cached);
  return cached;
}

function parseRangeHeader(header, totalSize) {
  if (!header || typeof header !== "string") return null;
  const match = /^bytes=(\d*)-(\d*)$/i.exec(header.trim());
  if (!match) return { invalid: true };
  let startStr = match[1];
  let endStr = match[2];
  if (startStr === "" && endStr === "") return { invalid: true };
  if (startStr === "") {
    const suffix = Number(endStr);
    if (!Number.isFinite(suffix) || suffix <= 0) return { invalid: true };
    const start = Math.max(0, totalSize - suffix);
    return { start, end: totalSize - 1 };
  }
  const start = Number(startStr);
  let end = endStr === "" ? totalSize - 1 : Number(endStr);
  if (!Number.isFinite(start) || !Number.isFinite(end) || start < 0 || start >= totalSize) {
    return { invalid: true };
  }
  end = Math.min(end, totalSize - 1);
  if (end < start) return { invalid: true };
  return { start, end };
}

async function handleStream(req, res, chatId, msgId) {
  if (!/^\d+$/.test(String(msgId))) {
    sendJson(res, 400, { ok: false, error: "Invalid message ID" });
    return;
  }
  let meta = await getDocMetaCached(chatId, msgId, false);
  if (!meta || !meta.doc || meta.size <= 0) {
    sendJson(res, 404, { ok: false, error: "Media not found" });
    return;
  }
  const totalSize = meta.size;
  const parsedRange = parseRangeHeader(req.headers.range, totalSize);
  if (parsedRange && parsedRange.invalid) {
    res.statusCode = 416;
    res.setHeader("Content-Range", `bytes */${totalSize}`);
    res.end();
    return;
  }
  const start = parsedRange ? parsedRange.start : 0;
  const end = parsedRange ? parsedRange.end : totalSize - 1;
  const contentLength = end - start + 1;

  res.statusCode = parsedRange ? 206 : 200;
  setSecurityHeaders(res);
  res.setHeader("Content-Type", meta.mimeType || "application/octet-stream");
  res.setHeader("Accept-Ranges", "bytes");
  res.setHeader("Content-Length", String(contentLength));
  res.setHeader("Content-Disposition", `inline; filename="${sanitizeFilename(meta.fileName)}"`);
  if (parsedRange) {
    res.setHeader("Content-Range", `bytes ${start}-${end}/${totalSize}`);
  }
  if (req.method === "HEAD") {
    res.end();
    return;
  }

  let closed = false;
  req.on("close", () => {
    closed = true;
  });

  const c = await ensureClient();
  const streamAttempt = async (currentMeta) => {
    const location = new Api.InputDocumentFileLocation({
      id: currentMeta.doc.id,
      accessHash: currentMeta.doc.accessHash,
      fileReference: currentMeta.doc.fileReference,
      thumbSize: ""
    });
    const alignedOffset = Math.floor(start / CHUNK_SIZE) * CHUNK_SIZE;
    let skip = start - alignedOffset;
    let remaining = contentLength;
    const iter = c.iterDownload({
      file: location,
      offset: bigInt(alignedOffset),
      requestSize: CHUNK_SIZE,
      fileSize: bigInt(totalSize)
    });
    for await (const chunk of iter) {
      if (closed || remaining <= 0) {
        break;
      }
      let buf = chunk;
      if (skip > 0) {
        if (buf.length <= skip) {
          skip -= buf.length;
          continue;
        }
        buf = buf.subarray(skip);
        skip = 0;
      }
      if (buf.length > remaining) {
        buf = buf.subarray(0, remaining);
      }
      remaining -= buf.length;
      if (!res.write(buf)) {
        await new Promise((r) => res.once("drain", r));
      }
    }
  };

  try {
    await streamAttempt(meta);
  } catch (err) {
    const msg = String((err && err.errorMessage) || (err && err.message) || "");
    if (!closed && !res.headersSent && msg.includes("FILE_REFERENCE_EXPIRED")) {
      meta = await getDocMetaCached(chatId, msgId, true);
      if (meta) {
        await streamAttempt(meta);
      }
    } else if (!closed && !res.headersSent) {
      sendJson(res, 502, { ok: false, error: msg || "Stream failed" });
      return;
    }
  }
  if (!res.writableEnded) {
    res.end();
  }
}

async function handleApi(req, res, urlObj) {
  const pathname = urlObj.pathname;

  if (pathname === "/api/health" && req.method === "GET") {
    sendJson(res, 200, {
      ok: true,
      service: "streamx-backend",
      version: VERSION,
      authenticated: clientReady
    });
    return;
  }

  if (pathname === "/api/session" && req.method === "GET") {
    const canExposeToken = isLoopback(req) || isAuthorized(req, urlObj);
    let user = null;
    if (clientReady && client && canExposeToken) {
      try {
        const me = await client.getMe();
        user = {
          id: String(me.id || ""),
          name: [me.firstName, me.lastName].filter(Boolean).join(" ") || me.username || "Telegram User",
          username: me.username || ""
        };
      } catch (ignored) {
      }
    }
    sendJson(res, 200, {
      ok: true,
      authenticated: clientReady,
      hasApiCreds: Boolean(config.apiId && config.apiHash),
      accessToken: canExposeToken ? config.accessToken : "",
      user
    });
    return;
  }

  if (pathname === "/api/auth/send-code" && req.method === "POST") {
    if (!isLoopback(req) && !isAuthorized(req, urlObj)) {
      sendJson(res, 403, { ok: false, error: "Forbidden" });
      return;
    }
    const body = await readJsonBody(req);
    const apiId = Number(body.apiId || config.apiId);
    const apiHash = String(body.apiHash || config.apiHash || "").trim();
    const phoneNumber = String(body.phoneNumber || "").trim();
    if (!apiId || !apiHash || !phoneNumber) {
      sendJson(res, 400, { ok: false, error: "apiId, apiHash, and phoneNumber are required" });
      return;
    }
    if (pendingAuth && pendingAuth.client) {
      try {
        await pendingAuth.client.disconnect();
      } catch (ignored) {
      }
    }
    const tempClient = new TelegramClient(new StringSession(""), apiId, apiHash, {
      connectionRetries: 5
    });
    await tempClient.connect();
    const result = await tempClient.invoke(new Api.auth.SendCode({
      phoneNumber,
      apiId,
      apiHash,
      settings: new Api.CodeSettings({
        allowFlashcall: false,
        currentNumber: false,
        allowAppHash: false
      })
    }));
    pendingAuth = {
      apiId,
      apiHash,
      phoneNumber,
      phoneCodeHash: result.phoneCodeHash,
      client: tempClient
    };
    sendJson(res, 200, { ok: true, phoneCodeHash: result.phoneCodeHash });
    return;
  }

  if (pathname === "/api/auth/verify-code" && req.method === "POST") {
    if (!isLoopback(req) && !isAuthorized(req, urlObj)) {
      sendJson(res, 403, { ok: false, error: "Forbidden" });
      return;
    }
    if (!pendingAuth || !pendingAuth.client) {
      sendJson(res, 400, { ok: false, error: "Request a login code first" });
      return;
    }
    const body = await readJsonBody(req);
    const code = String(body.code || "").trim();
    if (!code) {
      sendJson(res, 400, { ok: false, error: "OTP code is required" });
      return;
    }
    try {
      await pendingAuth.client.invoke(new Api.auth.SignIn({
        phoneNumber: pendingAuth.phoneNumber,
        phoneCodeHash: pendingAuth.phoneCodeHash,
        phoneCode: code
      }));
      const savedSession = pendingAuth.client.session.save();
      client = pendingAuth.client;
      clientReady = true;
      saveConfig({
        apiId: pendingAuth.apiId,
        apiHash: pendingAuth.apiHash,
        session: savedSession,
        accessToken: config.accessToken
      });
      pendingAuth = null;
      sendJson(res, 200, { ok: true, authenticated: true, accessToken: config.accessToken });
    } catch (err) {
      const em = String((err && err.errorMessage) || (err && err.message) || "");
      if (em.includes("SESSION_PASSWORD_NEEDED")) {
        let hint = "";
        try {
          const pwInfo = await pendingAuth.client.invoke(new Api.account.GetPassword({}));
          hint = String(pwInfo.hint || "");
        } catch (ignored) {
        }
        sendJson(res, 200, { ok: true, needsPassword: true, hint });
        return;
      }
      sendJson(res, 400, { ok: false, error: em || "Verification failed" });
    }
    return;
  }

  if (pathname === "/api/auth/verify-password" && req.method === "POST") {
    if (!isLoopback(req) && !isAuthorized(req, urlObj)) {
      sendJson(res, 403, { ok: false, error: "Forbidden" });
      return;
    }
    if (!pendingAuth || !pendingAuth.client) {
      sendJson(res, 400, { ok: false, error: "No pending 2FA login" });
      return;
    }
    const body = await readJsonBody(req);
    const password = String(body.password || "");
    if (!password) {
      sendJson(res, 400, { ok: false, error: "2FA password is required" });
      return;
    }
    try {
      await pendingAuth.client.signInWithPassword(
        { apiId: pendingAuth.apiId, apiHash: pendingAuth.apiHash },
        {
          password: async () => password,
          onError: (err) => {
            throw err;
          }
        }
      );
      const savedSession = pendingAuth.client.session.save();
      client = pendingAuth.client;
      clientReady = true;
      saveConfig({
        apiId: pendingAuth.apiId,
        apiHash: pendingAuth.apiHash,
        session: savedSession,
        accessToken: config.accessToken
      });
      pendingAuth = null;
      sendJson(res, 200, { ok: true, authenticated: true, accessToken: config.accessToken });
    } catch (err) {
      const em = String((err && err.errorMessage) || (err && err.message) || "");
      sendJson(res, 400, { ok: false, error: em || "2FA verification failed" });
    }
    return;
  }

  // All endpoints below require a valid access token.
  if (!isAuthorized(req, urlObj)) {
    sendJson(res, 401, { ok: false, error: "Unauthorized — missing or invalid token" });
    return;
  }

  if (pathname === "/api/auth/logout" && req.method === "POST") {
    if (client) {
      try {
        await client.invoke(new Api.auth.LogOut({}));
      } catch (ignored) {
      }
      try {
        await client.disconnect();
      } catch (ignored) {
      }
      client = null;
    }
    clientReady = false;
    docCache.clear();
    const newToken = crypto.randomBytes(24).toString("hex");
    saveConfig({
      apiId: config.apiId,
      apiHash: config.apiHash,
      session: "",
      accessToken: newToken
    });
    sendJson(res, 200, { ok: true });
    return;
  }

  if (pathname === "/api/chats" && req.method === "GET") {
    const c = await ensureClient();
    const dialogs = await c.getDialogs({ limit: 80 });
    const chats = [{ id: "me", title: "Saved Messages", type: "saved" }];
    for (const d of dialogs) {
      const entity = d.entity;
      if (!entity) continue;
      const id = String(d.id || entity.id || "");
      if (!id) continue;
      const type = d.isChannel ? "channel" : d.isGroup ? "group" : "user";
      chats.push({
        id,
        title: String(d.title || d.name || entity.username || id),
        type
      });
    }
    sendJson(res, 200, { ok: true, chats });
    return;
  }

  if (pathname === "/api/media" && req.method === "GET") {
    const c = await ensureClient();
    const chatId = urlObj.searchParams.get("chatId") || "me";
    const kind = (urlObj.searchParams.get("kind") || "video").toLowerCase();
    const query = (urlObj.searchParams.get("q") || "").trim().toLowerCase();
    const limit = Math.max(10, Math.min(100, Number(urlObj.searchParams.get("limit") || 40)));
    const offsetId = Math.max(0, Number(urlObj.searchParams.get("offsetId") || 0));

    const opts = { limit: Math.min(100, limit * 2) };
    if (offsetId > 0) opts.offsetId = offsetId;
    if (query) opts.search = query;
    if (kind === "video") {
      opts.filter = new Api.InputMessagesFilterVideo();
    } else if (kind === "audio") {
      opts.filter = new Api.InputMessagesFilterMusic();
    }
    // For kind === "all", omit filter so videos, audio, and document subtitles/files are all returned.

    const msgs = await c.getMessages(parseChatPeer(chatId), opts);
    const items = [];
    let lastId = 0;
    for (const msg of msgs) {
      if (!msg || !msg.id) continue;
      lastId = msg.id;
      const meta = parseDocMeta(msg);
      if (!meta || meta.size <= 0) continue;
      if (kind === "video" && !meta.isVideo) continue;
      if (kind === "audio" && !meta.isAudio) continue;
      if (kind === "all" && !meta.isVideo && !meta.isAudio && !meta.isSubtitle) continue;
      if (query) {
        const hay = `${meta.fileName} ${meta.caption}`.toLowerCase();
        if (!hay.includes(query)) continue;
      }
      items.push({
        id: meta.id,
        title: meta.fileName,
        fileName: meta.fileName,
        caption: meta.caption,
        size: meta.size,
        sizeFormatted: meta.sizeFormatted,
        mimeType: meta.mimeType,
        durationSec: meta.durationSec,
        date: meta.date,
        streamUrl: buildStreamUrl(req, chatId, meta.id)
      });
      if (items.length >= limit) break;
    }
    sendJson(res, 200, {
      ok: true,
      chatId,
      kind,
      items,
      nextOffsetId: lastId,
      hasMore: msgs.length >= opts.limit
    });
    return;
  }

  // Exact contract called by StreamX PlayerActivity.openTelegramExtrasPicker()
  if (pathname === "/api/user/extras" && req.method === "GET") {
    const c = await ensureClient();
    const chatId = urlObj.searchParams.get("chatId") || "me";
    const kind = (urlObj.searchParams.get("kind") || "subtitle").toLowerCase();
    const msgs = await c.getMessages(parseChatPeer(chatId), { limit: 100 });
    const items = [];
    for (const msg of msgs) {
      const meta = parseDocMeta(msg);
      if (!meta || meta.size <= 0) continue;
      if (kind === "audio" && !meta.isAudio) continue;
      if (kind === "subtitle" && !meta.isSubtitle) continue;
      items.push({
        id: meta.id,
        fileName: meta.fileName,
        size: meta.size,
        sizeFormatted: meta.sizeFormatted,
        mimeType: meta.mimeType,
        streamUrl: buildStreamUrl(req, chatId, meta.id)
      });
    }
    sendJson(res, 200, { ok: true, items });
    return;
  }

  const streamMatch = /^\/api\/stream\/([^/]+)\/(\d+)$/.exec(pathname);
  if (streamMatch && (req.method === "GET" || req.method === "HEAD")) {
    const chatId = decodeURIComponent(streamMatch[1]);
    const msgId = streamMatch[2];
    await handleStream(req, res, chatId, msgId);
    return;
  }

  sendJson(res, 404, { ok: false, error: "Not found" });
}

function createServer() {
  return http.createServer(async (req, res) => {
    try {
      const urlObj = new URL(req.url || "/", `http://${req.headers.host || `${HOST}:${PORT}`}`);
      if (urlObj.pathname === "/" || urlObj.pathname === "/index.html") {
        const html = fs.readFileSync(INDEX_HTML_PATH, "utf8");
        res.statusCode = 200;
        setSecurityHeaders(res);
        res.setHeader("Content-Type", "text/html; charset=utf-8");
        res.setHeader("Content-Length", Buffer.byteLength(html));
        res.end(html);
        return;
      }
      if (urlObj.pathname.startsWith("/api/")) {
        await handleApi(req, res, urlObj);
        return;
      }
      sendJson(res, 404, { ok: false, error: "Not found" });
    } catch (err) {
      if (!res.headersSent) {
        sendJson(res, 500, { ok: false, error: String((err && err.message) || "Server error") });
      } else if (!res.writableEnded) {
        res.end();
      }
    }
  });
}

async function main() {
  config = loadConfig();
  await initSavedClient();
  const server = createServer();
  server.listen(PORT, HOST, () => {
    console.log("========================================");
    console.log(`StreamX Telegram Backend v${VERSION}`);
    console.log(`Listening: http://${HOST}:${PORT}`);
    console.log(`Config:    ${CONFIG_PATH}`);
    if (HOST !== "127.0.0.1" && HOST !== "localhost") {
      console.log(`Token:     ${config.accessToken}`);
    }
    console.log("========================================");
  });
}

if (require.main === module) {
  main();
}

module.exports = { parseRangeHeader, sanitizeFilename, formatBytes, tokensEqual, isLoopback };
