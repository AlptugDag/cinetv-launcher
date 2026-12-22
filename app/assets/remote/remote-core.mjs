// CineTV Remote Control Haptics & Service Worker Caching Core Logic
// Pure, zero-dependency module testable in Node.js (node:test) and usable in browser/SW contexts.

export const HAPTIC_PROFILES = Object.freeze({
  "ok-sharp": Object.freeze([22, 18, 10]),
  "ok-hold": Object.freeze([28, 30, 42]),
  "airmouse-hum": Object.freeze([4, 14, 4]),
  "airmouse-hum-fast": Object.freeze([6, 12, 5]),
  "scroll-hum": Object.freeze([5, 16, 6]),
  "scroll-step": Object.freeze([8, 14, 6]),
  "repeat-hum": Object.freeze([5, 18, 5]),
  "dpad-step": Object.freeze([11]),
  "dpad-hum": Object.freeze([6, 16, 5]),
  "nav-action": Object.freeze([12, 20, 8]),
  "rocker-detent": Object.freeze([9, 14, 12]),
  "media-transport": Object.freeze([15, 18, 12]),
  "mode-toggle-on": Object.freeze([10, 22, 18]),
  "mode-toggle-off": Object.freeze([16, 20, 8]),
  "numpad-tap": Object.freeze([7]),
  "utility-tap": Object.freeze([8, 12, 6]),
  "power-arm": Object.freeze([26, 36, 26]),
  "power-off": Object.freeze([40, 45, 65]),
  "voice-start": Object.freeze([14, 24, 22])
});

/**
 * Maps an Android TV keycode and interaction context to a nuanced haptic profile.
 */
export function resolveKeyHapticProfile(keyCode, options = {}) {
  const code = Number(keyCode);
  const { isHold = false, isRepeat = false } = options;

  if (code === 23 || code === 66) {
    const type = isHold ? "ok-hold" : "ok-sharp";
    return { type, pattern: Array.from(HAPTIC_PROFILES[type]) };
  }
  if (code >= 19 && code <= 22) {
    const type = isRepeat ? "dpad-hum" : "dpad-step";
    return { type, pattern: Array.from(HAPTIC_PROFILES[type]) };
  }
  if (code === 24 || code === 25 || code === 164 || code === 166 || code === 167) {
    const type = isRepeat ? "repeat-hum" : "rocker-detent";
    return { type, pattern: Array.from(HAPTIC_PROFILES[type]) };
  }
  if (code === 85 || code === 86 || code === 87 || code === 88 || code === 89 || code === 90) {
    const type = isRepeat ? "repeat-hum" : "media-transport";
    return { type, pattern: Array.from(HAPTIC_PROFILES[type]) };
  }
  if (code === 3 || code === 4 || code === 82 || code === 165 || code === 172 || code === 178) {
    return { type: "nav-action", pattern: Array.from(HAPTIC_PROFILES["nav-action"]) };
  }
  if ((code >= 7 && code <= 16) || code === 67) {
    return { type: "numpad-tap", pattern: Array.from(HAPTIC_PROFILES["numpad-tap"]) };
  }
  return { type: "utility-tap", pattern: Array.from(HAPTIC_PROFILES["utility-tap"]) };
}

/**
 * Computes a velocity-modulated continuous soft hum pattern for the air mouse.
 */
export function computeAirMouseHumPattern(dx = 0, dy = 0) {
  const mag = Math.hypot(Number(dx) || 0, Number(dy) || 0);
  if (mag < 0.35) {
    return { type: "airmouse-hum", pattern: [3, 16, 3], intensity: "subtle" };
  }
  if (mag > 14) {
    return { type: "airmouse-hum", pattern: Array.from(HAPTIC_PROFILES["airmouse-hum-fast"]), intensity: "vivid" };
  }
  return { type: "airmouse-hum", pattern: Array.from(HAPTIC_PROFILES["airmouse-hum"]), intensity: "smooth" };
}

/**
 * Computes a continuous soft hum pattern when scrolling (two-finger scroll, touchpad drag scroll, or deck scroll).
 */
export function computeScrollHumPattern(delta = 0, stepped = false) {
  if (stepped) {
    return { type: "scroll-step", pattern: Array.from(HAPTIC_PROFILES["scroll-step"]) };
  }
  const abs = Math.abs(Number(delta) || 0);
  if (abs > 16) {
    return { type: "scroll-hum", pattern: [6, 14, 6] };
  }
  return { type: "scroll-hum", pattern: Array.from(HAPTIC_PROFILES["scroll-hum"]) };
}

/**
 * Creates a stateful haptic controller that manages discrete pulses and continuous soft hums
 * with cadence throttling so hums feel smooth and never cancel sharp OK pulses.
 */
export function createHapticController(options = {}) {
  const vibrateFn = typeof options.vibrate === "function" ? options.vibrate : () => false;
  const onStateChange = typeof options.onStateChange === "function" ? options.onStateChange : () => {};
  const humIntervalMs = Number(options.humIntervalMs) > 0 ? Number(options.humIntervalMs) : 52;

  let lastHumAt = -Infinity;
  let lastDiscreteAt = -Infinity;
  let humActive = false;
  let lastType = "idle";
  let lastPattern = [];

  function emit(type, pattern, nowMs = Date.now(), isHum = false) {
    const cleanPattern = Array.isArray(pattern) ? pattern.map(n => Math.max(1, Math.round(Number(n) || 1))) : [10];
    lastType = type;
    lastPattern = cleanPattern;
    if (isHum) {
      humActive = true;
      lastHumAt = nowMs;
    } else {
      humActive = false;
      lastDiscreteAt = nowMs;
    }
    try {
      vibrateFn(cleanPattern);
    } catch (_) {}
    onStateChange({
      type: lastType,
      pattern: lastPattern,
      humActive
    });
    return { type: lastType, pattern: lastPattern, humActive, triggered: true };
  }

  return {
    okTap(nowMs = Date.now()) {
      return emit("ok-sharp", HAPTIC_PROFILES["ok-sharp"], nowMs, false);
    },
    okHold(nowMs = Date.now()) {
      return emit("ok-hold", HAPTIC_PROFILES["ok-hold"], nowMs, false);
    },
    keyPress(keyCode, opts = {}, nowMs = Date.now()) {
      const prof = resolveKeyHapticProfile(keyCode, opts);
      if (opts && opts.isRepeat) {
        if (nowMs - lastHumAt < humIntervalMs) {
          return { type: prof.type, pattern: prof.pattern, humActive: true, triggered: false };
        }
        return emit(prof.type, prof.pattern, nowMs, true);
      }
      return emit(prof.type, prof.pattern, nowMs, false);
    },
    airMouseMove(dx, dy, nowMs = Date.now()) {
      if (nowMs - lastHumAt < humIntervalMs) {
        return { type: "airmouse-hum", pattern: lastPattern, humActive: true, triggered: false };
      }
      const hum = computeAirMouseHumPattern(dx, dy);
      return emit(hum.type, hum.pattern, nowMs, true);
    },
    scrollMove(delta, stepped = false, nowMs = Date.now()) {
      if (!stepped && nowMs - lastHumAt < humIntervalMs) {
        return { type: "scroll-hum", pattern: lastPattern, humActive: true, triggered: false };
      }
      const hum = computeScrollHumPattern(delta, stepped);
      return emit(hum.type, hum.pattern, nowMs, !stepped);
    },
    modeToggle(enabled, nowMs = Date.now()) {
      const type = enabled ? "mode-toggle-on" : "mode-toggle-off";
      return emit(type, HAPTIC_PROFILES[type], nowMs, false);
    },
    powerTap(armed, nowMs = Date.now()) {
      const type = armed ? "power-off" : "power-arm";
      return emit(type, HAPTIC_PROFILES[type], nowMs, false);
    },
    voiceTap(nowMs = Date.now()) {
      return emit("voice-start", HAPTIC_PROFILES["voice-start"], nowMs, false);
    },
    stopHum(nowMs = Date.now()) {
      const wasHum = humActive;
      humActive = false;
      // Only send a 0 cancellation if a hum was active and we did not just fire a discrete pulse
      if (wasHum && nowMs - lastDiscreteAt > 90) {
        try {
          vibrateFn(0);
        } catch (_) {}
      }
      onStateChange({
        type: lastType,
        pattern: lastPattern,
        humActive: false
      });
      return { wasHum, humActive: false };
    },
    getState() {
      return {
        type: lastType,
        pattern: lastPattern.slice(),
        humActive
      };
    }
  };
}

// ============================================================================
// Service Worker Caching Strategy Pure Helpers
// ============================================================================

const LIVE_BYPASS_PATHS = [
  "/api/key",
  "/api/mouse",
  "/api/text",
  "/api/power",
  "/api/sleep",
  "/api/open",
  "/api/cast/",
  "/api/peers",
  "/api/tv/",
  "/api/browse/",
  "/api/shot",
  "/api/pair/",
  "/api/party/",
  "/api/files/upload",
  "/api/files/upload64",
  "/api/files/delete",
  "/api/files/rename",
  "/api/files/mkdir",
  "/api/wallpaper",
  "/api/apk/install"
];

const METADATA_PATH_PREFIXES = [
  "/api/catalog/trending",
  "/api/catalog/details",
  "/api/catalog/similar",
  "/api/catalog/person",
  "/api/watchlist",
  "/api/info",
  "/api/hello"
];

/**
 * Classifies an incoming request into 'poster', 'metadata', 'shell', or 'bypass'.
 */
export function classifyCacheRequest(reqInfo) {
  if (!reqInfo || !reqInfo.url) return "bypass";
  const method = String(reqInfo.method || "GET").toUpperCase();
  if (method !== "GET") return "bypass";

  let parsed;
  try {
    parsed = new URL(reqInfo.url, "http://localhost:3000");
  } catch (_) {
    return "bypass";
  }

  const host = parsed.hostname.toLowerCase();
  const pathname = parsed.pathname;

  for (const prefix of LIVE_BYPASS_PATHS) {
    if (pathname === prefix || pathname.startsWith(prefix)) {
      return "bypass";
    }
  }

  // 1. Movie Posters, Backdrops & Cast Photos
  if (
    host === "image.tmdb.org" ||
    host === "media.themoviedb.org" ||
    host.endsWith(".metahub.space") ||
    pathname === "/api/poster" ||
    pathname.startsWith("/api/poster/")
  ) {
    return "poster";
  }

  // 2. Movie Metadata & Catalog Endpoints (Local TV API + TMDB + Cinemeta)
  for (const metaPrefix of METADATA_PATH_PREFIXES) {
    if (pathname === metaPrefix || pathname.startsWith(metaPrefix + "/")) {
      return "metadata";
    }
  }
  if (
    host === "api.themoviedb.org" ||
    host === "v3-cinemeta.strem.io" ||
    host === "cinemeta-catalogs.strem.io"
  ) {
    return "metadata";
  }

  // 3. Static Poster/Image Assets (excluding icons which belong to shell or poster)
  if (
    reqInfo.destination === "image" ||
    /\.(jpe?g|webp|avif)(\?.*)?$/i.test(pathname)
  ) {
    return "poster";
  }

  // 4. App Shell (HTML navigation, manifest, icons, fonts, core scripts)
  if (
    reqInfo.mode === "navigate" ||
    pathname === "/" ||
    pathname === "/index.html" ||
    pathname === "/remote" ||
    pathname === "/remote/" ||
    pathname.endsWith("/manifest.webmanifest") ||
    pathname.endsWith("/remote-core.mjs") ||
    pathname.endsWith("/jsqr.min.js") ||
    /\.(png|svg|ico|css|woff2?)(\?.*)?$/i.test(pathname)
  ) {
    return "shell";
  }

  return "bypass";
}

/**
 * Normalizes a poster URL for high-hit-rate cache lookups across sessions.
 */
export function normalizePosterCacheKey(rawUrl) {
  try {
    const u = new URL(rawUrl, "http://localhost:3000");
    // Normalize media.themoviedb.org mirror to image.tmdb.org canonical key
    if (u.hostname === "media.themoviedb.org" && u.pathname.startsWith("/t/p/")) {
      u.hostname = "image.tmdb.org";
    }
    u.searchParams.delete("_t");
    u.searchParams.delete("v");
    return u.toString();
  } catch (_) {
    return String(rawUrl || "");
  }
}

/**
 * Returns alternative mirror URLs for a TMDB poster when the primary CDN is unstable.
 */
export function getPosterMirrorFallbacks(rawUrl) {
  const out = [];
  const s = String(rawUrl || "");
  if (!s) return out;
  if (s.includes("image.tmdb.org/t/p/")) {
    out.push(s.replace("image.tmdb.org/t/p/", "media.themoviedb.org/t/p/"));
    if (s.includes("/w500/")) {
      out.push(s.replace("/w500/", "/w342/"));
      out.push(s.replace("image.tmdb.org/t/p/w500/", "media.themoviedb.org/t/p/w342/"));
    }
  } else if (s.includes("media.themoviedb.org/t/p/")) {
    out.push(s.replace("media.themoviedb.org/t/p/", "image.tmdb.org/t/p/"));
    if (s.includes("/w500/")) {
      out.push(s.replace("/w500/", "/w342/"));
    }
  }
  return out;
}

/**
 * Normalizes a metadata request URL by removing ephemeral pairing/auth keys ('k', 'api_key', '_t')
 * and sorting semantic query parameters so identical catalog requests always hit the same cache entry.
 */
export function normalizeMetadataCacheKey(rawUrl) {
  try {
    const u = new URL(rawUrl, "http://localhost:3000");
    const kept = [];
    for (const [key, val] of u.searchParams.entries()) {
      if (key === "k" || key === "api_key" || key === "_t" || key === "fresh" || key === "seed") continue;
      kept.push([key, val]);
    }
    kept.sort((a, b) => (a[0] < b[0] ? -1 : a[0] > b[0] ? 1 : a[1].localeCompare(b[1])));
    const canonicalSearch = new URLSearchParams(kept).toString();
    return `${u.origin}${u.pathname}${canonicalSearch ? "?" + canonicalSearch : ""}`;
  } catch (_) {
    return String(rawUrl || "");
  }
}

/**
 * Generates a sleek offline SVG poster placeholder when a poster has never been cached and network is down.
 */
export function buildOfflinePosterSvg(title = "CineTV") {
  const safe = String(title || "CineTV")
    .replace(/[&<>"']/g, c => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[c]))
    .slice(0, 36);
  return `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 400 600" width="400" height="600">
    <defs>
      <linearGradient id="bg" x1="0" y1="0" x2="1" y2="1">
        <stop offset="0%" stop-color="#111526"/>
        <stop offset="55%" stop-color="#090b14"/>
        <stop offset="100%" stop-color="#05060b"/>
      </linearGradient>
    </defs>
    <rect width="400" height="600" fill="url(#bg)"/>
    <rect x="18" y="18" width="364" height="564" rx="20" fill="none" stroke="rgba(255,255,255,0.14)" stroke-width="2"/>
    <circle cx="200" cy="240" r="54" fill="rgba(139,92,246,0.14)" stroke="rgba(196,181,253,0.35)" stroke-width="2"/>
    <polygon points="188,216 188,264 226,240" fill="rgba(248,250,252,0.78)"/>
    <text x="200" y="345" text-anchor="middle" fill="#f8fafc" font-family="Poppins,system-ui,sans-serif" font-size="20" font-weight="700">${safe}</text>
    <text x="200" y="378" text-anchor="middle" fill="rgba(226,232,240,0.55)" font-family="Poppins,system-ui,sans-serif" font-size="13" font-weight="600">CEVRIMDISI ONBELLEK</text>
  </svg>`;
}

/**
 * Synthesizes a fallback metadata response from cached catalog movies when a specific search/detail/person
 * request fails on an unstable connection and has no exact cache match yet.
 */
export function synthesizeMetadataFallback(pathname, searchParams, cachedMovies = []) {
  const list = Array.isArray(cachedMovies) ? cachedMovies : [];
  const params = searchParams instanceof URLSearchParams
    ? Object.fromEntries(searchParams.entries())
    : (searchParams || {});

  if (pathname.endsWith("/catalog/details")) {
    const tmdb = Number(params.tmdb || 0);
    const imdb = String(params.imdb || "").toLowerCase();
    const title = String(params.title || "").toLowerCase();
    const found = list.find(m =>
      (tmdb > 0 && (Number(m.tmdb) === tmdb || Number(m.tmdbId) === tmdb || Number(m.id) === tmdb)) ||
      (imdb && (String(m.imdb || m.imdbId || "").toLowerCase() === imdb)) ||
      (title && String(m.title || "").toLowerCase() === title)
    ) || list[0] || {
      tmdb: tmdb || 0,
      title: params.title || "CineTV",
      overview: "İnternet bağlantısı kararsız; önbellekteki film bilgileri gösteriliyor.",
      directors: [],
      cast: []
    };
    return {
      ok: true,
      offlineCached: true,
      tmdb: found.tmdb || found.tmdbId || found.id || tmdb,
      imdb: found.imdb || found.imdbId || imdb,
      title: found.title || params.title || "",
      year: found.year || 2024,
      rating: found.rating || 8.0,
      type: found.type || params.type || "movie",
      poster: found.poster || "",
      backdrop: found.backdrop || "",
      overview: found.overview || "",
      directors: Array.isArray(found.directors) ? found.directors : [],
      cast: Array.isArray(found.cast) ? found.cast : []
    };
  }

  if (pathname.endsWith("/catalog/search")) {
    return null;
  }

  return {
    ok: true,
    offlineCached: true,
    results: list
  };
}

/**
 * Automated resilient background reconnection controller for CineTV Remote.
 * Manages connection states (connected, reconnecting, offline),
 * exponential backoff with jitter, battery-optimized background throttling,
 * and seamless background recovery without user intervention.
 */
export class ReconnectionController {
  constructor(options = {}) {
    this.probeFn = options.probeFn || (async () => true);
    this.onStateChange = options.onStateChange || (() => {});
    this.onRecovered = options.onRecovered || (() => {});
    this.minBackoffMs = options.minBackoffMs || 400;
    this.maxBackoffMs = options.maxBackoffMs || 8000;
    this.backgroundBackoffMs = options.backgroundBackoffMs || 15000;
    this.failureThreshold = options.failureThreshold || 1;
    this.jitterRatio = typeof options.jitterRatio === "number" ? options.jitterRatio : 0.2;

    this.isOnline = true;
    this.isReconnecting = false;
    this.consecutiveFailures = 0;
    this.currentBackoffMs = this.minBackoffMs;
    this.timer = null;
    this.probing = false;
    this.destroyed = false;
  }

  notifySuccess(metadata = {}) {
    if (this.destroyed) return;
    const wasOffline = !this.isOnline || this.isReconnecting;
    this.isOnline = true;
    this.isReconnecting = false;
    this.consecutiveFailures = 0;
    this.currentBackoffMs = this.minBackoffMs;
    if (this.timer) {
      clearTimeout(this.timer);
      this.timer = null;
    }
    if (wasOffline) {
      this.onStateChange({ status: "connected", isOnline: true, isReconnecting: false });
      try {
        this.onRecovered(metadata);
      } catch (_) {}
    }
  }

  notifyFailure(error = null, options = {}) {
    if (this.destroyed) return;
    this.consecutiveFailures++;
    const isFatal = options.fatal || this.consecutiveFailures >= this.failureThreshold;
    if (isFatal && (this.isOnline || !this.isReconnecting)) {
      this.isOnline = false;
      this.isReconnecting = true;
      this.onStateChange({
        status: "reconnecting",
        isOnline: false,
        isReconnecting: true,
        consecutiveFailures: this.consecutiveFailures,
        error
      });
    }
    this.scheduleProbe(false, options.isBackground);
  }

  calculateBackoff(isBackground = false) {
    if (isBackground) {
      return this.backgroundBackoffMs;
    }
    const base = Math.min(this.maxBackoffMs, this.currentBackoffMs);
    const jitter = Math.floor(Math.random() * (base * this.jitterRatio));
    return base + jitter;
  }

  scheduleProbe(immediate = false, isBackground = false) {
    if (this.destroyed) return;
    if (this.timer) {
      clearTimeout(this.timer);
      this.timer = null;
    }
    const delay = immediate ? 50 : this.calculateBackoff(isBackground);
    if (!immediate && !isBackground) {
      this.currentBackoffMs = Math.min(this.maxBackoffMs, Math.round(this.currentBackoffMs * 1.5));
    }
    this.timer = setTimeout(() => {
      this.timer = null;
      this.triggerProbe(isBackground);
    }, delay);
  }

  async triggerProbe(isBackground = false) {
    if (this.destroyed || this.probing) return;
    this.probing = true;
    if (!this.isOnline && !this.isReconnecting) {
      this.isReconnecting = true;
      this.onStateChange({ status: "reconnecting", isOnline: false, isReconnecting: true });
    }
    try {
      const res = await this.probeFn();
      if (res) {
        this.notifySuccess(typeof res === "object" ? res : {});
      } else {
        this.notifyFailure(new Error("probe_returned_false"), { isBackground });
      }
    } catch (err) {
      this.notifyFailure(err, { isBackground });
    } finally {
      this.probing = false;
    }
  }

  destroy() {
    this.destroyed = true;
    if (this.timer) {
      clearTimeout(this.timer);
      this.timer = null;
    }
  }
}

// ============================================================================
// Smart Phone-to-TV Film & Link Casting Pure Helpers
// ============================================================================

/**
 * Extracts a clean HTTP(S) URL from shared phone text (e.g., "Watch this! https://imdb.com/title/tt0816692/.").
 * Automatically prepends https:// for bare domains; returns "" for plain movie titles.
 */
export function extractCastUrl(rawInput) {
  const s = String(rawInput || "").trim();
  if (!s) return "";
  const m = s.match(/https?:\/\/[^\s<>"'\])]+/i);
  if (m) {
    return m[0].replace(/[.,;!\])]+$/, "");
  }
  if (!/\s/.test(s) && /^(?:www\.)?[a-z0-9-]+\.[a-z]{2,}(?:\/[^\s]*)?$/i.test(s)) {
    return "https://" + s;
  }
  return "";
}

/**
 * Classifies pasted phone input into a structured cast action:
 * imdb_title | tmdb_title | youtube | direct_stream | web_page | search_query
 */
export function classifyCastInput(rawInput) {
  const trimmed = String(rawInput || "").trim();
  if (!trimmed) return { kind: "empty", url: "", imdbId: "", tmdbId: 0, mediaType: "movie", query: "" };
  if (/^tt\d{6,10}$/i.test(trimmed)) {
    return { kind: "imdb_title", url: "", imdbId: trimmed.toLowerCase(), tmdbId: 0, mediaType: "movie", query: trimmed };
  }
  const url = extractCastUrl(trimmed);
  if (!url) {
    return { kind: "search_query", url: "", imdbId: "", tmdbId: 0, mediaType: "movie", query: trimmed };
  }
  const imdb = url.match(/imdb\.com\/(?:[a-z]{2}\/)?title\/(tt\d{6,10})/i);
  if (imdb) {
    return { kind: "imdb_title", url, imdbId: imdb[1].toLowerCase(), tmdbId: 0, mediaType: "movie", query: "" };
  }
  const tmdb = url.match(/themoviedb\.org\/(movie|tv)\/(\d{1,10})/i);
  if (tmdb) {
    return {
      kind: "tmdb_title",
      url,
      imdbId: "",
      tmdbId: Number(tmdb[2]) || 0,
      mediaType: tmdb[1].toLowerCase() === "tv" ? "series" : "movie",
      query: ""
    };
  }
  if (/youtube\.com\/|youtu\.be\//i.test(url)) {
    return { kind: "youtube", url, imdbId: "", tmdbId: 0, mediaType: "movie", query: "" };
  }
  if (/\.(m3u8|mp4|m4v|mov|webm|mkv|mpd|ts)(\?|#|$)/i.test(url)) {
    return { kind: "direct_stream", url, imdbId: "", tmdbId: 0, mediaType: "movie", query: "" };
  }
  return { kind: "web_page", url, imdbId: "", tmdbId: 0, mediaType: "movie", query: "" };
}

// ============================================================================
// Multi-TV Discovery & QR Code Scanner Pure Helpers
// ============================================================================

/**
 * Extracts a canonical TV identity key (IPv4 or relay peer id) so HTTP and HTTPS
 * (.local-ip.sh) URLs for the same TV never appear as duplicates.
 */
export function normalizeTvIdentityKey(rawUrl, fallbackIp = "") {
  const fb = String(fallbackIp || "").trim();
  if (/^\d{1,3}(\.\d{1,3}){3}$/.test(fb)) return fb;
  const s = String(rawUrl || "").trim();
  if (!s) return "";
  try {
    const u = new URL(s);
    const hash = u.hash || "";
    const relayMatch = hash.match(/(?:^|[#&?])p=([^&]+)/i);
    if (relayMatch && relayMatch[1]) {
      return "relay:" + decodeURIComponent(relayMatch[1]).trim().toLowerCase();
    }
    const host = u.hostname.toLowerCase();
    if (/^\d{1,3}(\.\d{1,3}){3}$/.test(host)) return host;
    const localIpMatch = host.match(/^(\d{1,3})-(\d{1,3})-(\d{1,3})-(\d{1,3})\.local-ip\.sh$/i);
    if (localIpMatch) {
      return `${localIpMatch[1]}.${localIpMatch[2]}.${localIpMatch[3]}.${localIpMatch[4]}`;
    }
    return `${host}:${u.port || (u.protocol === "https:" ? "443" : "80")}`;
  } catch (_) {
    if (/^\d{1,3}(\.\d{1,3}){3}$/.test(s)) return s;
    return s.replace(/\/+$/, "").toLowerCase();
  }
}

/**
 * Picks the best target URL for switching to a discovered peer TV.
 * - When currently connected via GitHub Pages Relay and the peer advertises a relayPeerId,
 *   prefer the same-origin Relay hash target (#p=...) so switching never hits mixed-content or DNS-rebinding blocks.
 * - Preserves HTTPS (required for camera/mic/PWA) when the phone is on HTTPS and the peer supports it.
 */
export function selectPreferredPeerUrl(peer, currentProtocol = "http:", opts = {}) {
  if (!peer || typeof peer !== "object") return "";
  const relayPeerId = typeof peer.relayPeerId === "string" ? peer.relayPeerId.trim() : "";
  if (opts && opts.isRelay && relayPeerId && opts.relayBaseUrl) {
    return `${String(opts.relayBaseUrl).replace(/#.*$/, "")}#p=${encodeURIComponent(relayPeerId)}`;
  }
  const secure = typeof peer.secureUrl === "string" ? peer.secureUrl.trim()
    : (typeof peer.secure === "string" ? peer.secure.trim() : "");
  const plain = typeof peer.url === "string" ? peer.url.trim()
    : (peer.ip ? `http://${peer.ip}:${peer.port || 8080}/` : "");
  if (currentProtocol === "https:" && /^https:\/\//i.test(secure)) {
    return secure;
  }
  return plain || secure;
}

/**
 * Strips pairing credentials (query `k` and hash `k`/`p`) from a URL so resetting pairing
 * never resurrects stale credentials on reload or PWA reopen.
 */
export function clearPairingStateUrl(rawHref, { clearPeer = true } = {}) {
  try {
    const u = new URL(String(rawHref || "http://localhost/"));
    u.searchParams.delete("k");
    if (clearPeer) u.searchParams.delete("p");
    const rawHash = (u.hash || "").replace(/^#/, "");
    if (rawHash && rawHash.includes("=")) {
      const hp = new URLSearchParams(rawHash);
      hp.delete("k");
      if (clearPeer) hp.delete("p");
      const rest = hp.toString();
      u.hash = rest ? "#" + rest : "";
    }
    return u.pathname + u.search + u.hash;
  } catch (_) {
    return "/";
  }
}

function extractTvIdentityTokens(entry = {}) {
  const tokens = new Set();
  if (!entry || typeof entry !== "object") return tokens;
  const rawUrls = [entry.url, entry.secureUrl, entry.secure].filter(Boolean);
  for (const rawUrl of rawUrls) {
    const clean = String(rawUrl).replace(/\/+$/, "").toLowerCase();
    if (clean) tokens.add("url:" + clean);
    const idKey = normalizeTvIdentityKey(rawUrl, entry.ip || "");
    if (idKey) tokens.add("id:" + idKey);
    if (/^\d{1,3}(\.\d{1,3}){3}$/.test(idKey)) tokens.add("ip:" + idKey);
    try {
      const u = new URL(rawUrl);
      const hp = new URLSearchParams((u.hash || "").replace(/^#/, ""));
      const p = (hp.get("p") || u.searchParams.get("p") || "").trim().toLowerCase();
      if (p) tokens.add("relay:" + p);
      const localMatch = u.hostname.toLowerCase().match(/^(\d{1,3})-(\d{1,3})-(\d{1,3})-(\d{1,3})\.local-ip\.sh$/);
      if (localMatch) {
        const ipFromHost = `${localMatch[1]}.${localMatch[2]}.${localMatch[3]}.${localMatch[4]}`;
        tokens.add("ip:" + ipFromHost);
        tokens.add("id:" + ipFromHost);
      }
    } catch (_) {}
  }
  const ip = typeof entry.ip === "string" ? entry.ip.trim() : "";
  if (ip) {
    tokens.add("ip:" + ip);
    tokens.add("id:" + ip);
  }
  const relay = typeof entry.relayPeerId === "string" ? entry.relayPeerId.trim().toLowerCase() : "";
  if (relay) {
    tokens.add("relay:" + relay);
    tokens.add("id:relay:" + relay);
  }
  return tokens;
}

function normalizeTvDisplayNameKey(name) {
  const s = String(name || "").trim().toLowerCase().replace(/\s+/g, " ");
  if (!s || s === "cinetv" || s === "cinetv relay" || s === "bağlı tv" || s === "tv" || /^\d{1,3}(\.\d{1,3}){3}(:\d+)?$/.test(s)) {
    return "";
  }
  return s;
}

function hasSharedToken(aSet, bSet) {
  for (const tok of aSet) {
    if (bSet.has(tok)) return true;
  }
  return false;
}

/**
 * Pure helper: checks whether two TV records represent the same physical TV across LAN/HTTPS/Relay.
 */
export function isSameTvEntry(a, b) {
  if (!a || !b) return false;
  const tokA = extractTvIdentityTokens(a);
  const tokB = extractTvIdentityTokens(b);
  if (hasSharedToken(tokA, tokB)) return true;
  const nameA = normalizeTvDisplayNameKey(a.name);
  const nameB = normalizeTvDisplayNameKey(b.name);
  if (nameA && nameB && nameA === nameB) {
    // Only merge by name when the two records do not contradict each other on both IP and relayPeerId
    const ipA = (a.ip || "").trim();
    const ipB = (b.ip || "").trim();
    const rA = (a.relayPeerId || "").trim().toLowerCase();
    const rB = (b.relayPeerId || "").trim().toLowerCase();
    if (ipA && ipB && ipA !== ipB) return false;
    if (rA && rB && rA !== rB) return false;
    return true;
  }
  return false;
}

/**
 * Pure helper: inserts or updates a TV in the saved list, deduplicating across LAN IP, local-ip.sh,
 * Relay peer ID, and normalized name while preserving known metadata from previous saves.
 */
export function upsertSavedTvEntry(savedTvs = [], incoming = {}, maxItems = 12) {
  const list = Array.isArray(savedTvs) ? savedTvs.filter(x => x && typeof x === "object") : [];
  if (!incoming || !incoming.url) return list.slice(0, maxItems);
  const cleanUrl = String(incoming.url).replace(/\/+$/, "");
  const idKey = normalizeTvIdentityKey(cleanUrl, incoming.ip || "");
  const candidate = {
    name: (incoming.name && String(incoming.name).trim()) || "",
    url: cleanUrl,
    ip: (incoming.ip && String(incoming.ip).trim()) || (/^\d{1,3}(\.\d{1,3}){3}$/.test(idKey) ? idKey : ""),
    secureUrl: (incoming.secureUrl || incoming.secure || "").trim(),
    relayPeerId: (incoming.relayPeerId || "").trim(),
    lastSeen: incoming.lastSeen || Date.now()
  };
  let merged = { ...candidate };
  const rest = [];
  for (const item of list) {
    if (isSameTvEntry(item, merged)) {
      merged = {
        name: normalizeTvDisplayNameKey(merged.name) ? merged.name : (item.name || merged.name || cleanUrl),
        url: merged.url || item.url,
        ip: merged.ip || item.ip || "",
        secureUrl: merged.secureUrl || item.secureUrl || "",
        relayPeerId: merged.relayPeerId || item.relayPeerId || "",
        lastSeen: Math.max(merged.lastSeen || 0, item.lastSeen || 0)
      };
    } else {
      rest.push(item);
    }
  }
  if (!merged.name) merged.name = merged.ip || cleanUrl;
  return [merged, ...rest].slice(0, maxItems);
}

/**
 * Merges live discovered LAN peers and saved TVs, removes the currently connected TV
 * (matching across URL, canonical IPv4, local-ip.sh, Relay peer ID, or non-generic name),
 * marks already-saved live TVs with `saved: true` instead of treating them as brand-new TVs,
 * deduplicates, and sorts live peers first.
 */
export function mergeDiscoveredTvs({
  currentUrl = "",
  currentIp = "",
  currentRelayPeerId = "",
  currentName = "",
  livePeers = [],
  savedTvs = [],
  currentProtocol = "http:",
  isRelay = false,
  relayBaseUrl = ""
} = {}) {
  const currentRecord = {
    url: currentUrl,
    ip: currentIp,
    relayPeerId: currentRelayPeerId,
    name: currentName
  };
  const hasCurrent = Boolean(currentUrl || currentIp || currentRelayPeerId);
  const selectOpts = { isRelay, relayBaseUrl };
  const savedList = Array.isArray(savedTvs) ? savedTvs.filter(s => s && s.url) : [];
  const consumedSaved = new Set();
  const out = [];

  for (const p of (Array.isArray(livePeers) ? livePeers : [])) {
    if (!p) continue;
    const rawCandidate = {
      name: (p.name && String(p.name).trim()) || "",
      url: selectPreferredPeerUrl(p, currentProtocol, selectOpts),
      ip: (p.ip && String(p.ip).trim()) || "",
      secureUrl: p.secureUrl || p.secure || "",
      relayPeerId: (p.relayPeerId && String(p.relayPeerId).trim()) || ""
    };
    if (!rawCandidate.url) continue;
    if (hasCurrent && isSameTvEntry(rawCandidate, currentRecord)) continue;
    if (out.some(existing => isSameTvEntry(existing, rawCandidate))) continue;

    // Cross-match with saved TVs so an already-saved TV is recognized as saved (never shown as a duplicate new TV)
    let matchedSaved = null;
    for (let i = 0; i < savedList.length; i++) {
      if (isSameTvEntry(savedList[i], rawCandidate)) {
        consumedSaved.add(i);
        if (!matchedSaved) matchedSaved = savedList[i];
      }
    }
    const combined = matchedSaved ? {
      name: rawCandidate.name || matchedSaved.name,
      ip: rawCandidate.ip || matchedSaved.ip || "",
      secureUrl: rawCandidate.secureUrl || matchedSaved.secureUrl || "",
      relayPeerId: rawCandidate.relayPeerId || matchedSaved.relayPeerId || "",
      url: rawCandidate.url
    } : rawCandidate;
    // Re-check against current TV after enriching relayPeerId/ip from saved record
    if (hasCurrent && isSameTvEntry(combined, currentRecord)) continue;

    const preferredUrl = selectPreferredPeerUrl(combined, currentProtocol, selectOpts) || combined.url;
    const idKey = normalizeTvIdentityKey(preferredUrl, combined.ip);
    out.push({
      name: (combined.name && String(combined.name).trim()) || combined.ip || preferredUrl.replace(/^https?:\/\//, ""),
      url: preferredUrl,
      ip: combined.ip || (/^\d{1,3}(\.\d{1,3}){3}$/.test(idKey) ? idKey : ""),
      secureUrl: combined.secureUrl || "",
      relayPeerId: combined.relayPeerId || "",
      live: true,
      saved: Boolean(matchedSaved),
      method: p.method || "lan"
    });
  }

  for (let i = 0; i < savedList.length; i++) {
    if (consumedSaved.has(i)) continue;
    const s = savedList[i];
    const preferredUrl = selectPreferredPeerUrl(s, currentProtocol, selectOpts);
    if (!preferredUrl) continue;
    const idKey = normalizeTvIdentityKey(preferredUrl, s.ip);
    const entry = {
      name: (s.name && String(s.name).trim()) || s.ip || preferredUrl.replace(/^https?:\/\//, ""),
      url: preferredUrl,
      ip: s.ip || (/^\d{1,3}(\.\d{1,3}){3}$/.test(idKey) ? idKey : ""),
      secureUrl: s.secureUrl || "",
      relayPeerId: s.relayPeerId || "",
      live: false,
      saved: true,
      method: "saved"
    };
    if (hasCurrent && isSameTvEntry(entry, currentRecord)) continue;
    if (out.some(existing => isSameTvEntry(existing, entry))) continue;
    out.push(entry);
  }

  return out;
}

/**
 * Pure helper: clamps QR camera zoom factor to a safe supported range with 0.1x precision.
 */
export function clampQrZoom(zoom, min = 1, max = 4) {
  const lo = Number.isFinite(Number(min)) && Number(min) > 0 ? Number(min) : 1;
  const hi = Number.isFinite(Number(max)) && Number(max) >= lo ? Number(max) : Math.max(lo, 4);
  const z = Number(zoom);
  if (!Number.isFinite(z)) return lo;
  return Math.round(Math.max(lo, Math.min(hi, z)) * 10) / 10;
}

/**
 * Pure helper: computes the centered source crop rectangle for digital QR zoom decoding.
 */
export function computeZoomCropRect(width, height, zoom = 1) {
  const w = Math.max(0, Math.round(Number(width) || 0));
  const h = Math.max(0, Math.round(Number(height) || 0));
  const z = clampQrZoom(zoom, 1, 6);
  if (!w || !h || z <= 1) return { sx: 0, sy: 0, sw: w, sh: h };
  const sw = Math.max(24, Math.round(w / z));
  const sh = Math.max(24, Math.round(h / z));
  const sx = Math.max(0, Math.round((w - sw) / 2));
  const sy = Math.max(0, Math.round((h - sh) / 2));
  return { sx, sy, sw, sh };
}

/**
 * Pure helper: calculates next zoom level from two-finger pinch gesture distances.
 */
export function computePinchZoom(startZoom, startDist, currentDist, min = 1, max = 4) {
  const sd = Number(startDist);
  const cd = Number(currentDist);
  if (!Number.isFinite(sd) || sd <= 10 || !Number.isFinite(cd) || cd <= 0) {
    return clampQrZoom(startZoom, min, max);
  }
  const ratio = cd / sd;
  return clampQrZoom((Number(startZoom) || 1) * ratio, min, max);
}

/**
 * Pure helper: removes a TV (matched by canonical identity key, URL, LAN IP, Relay peer ID, or entry match)
 * from the saved TVs list without mutating the input array.
 */
export function forgetTvFromSavedList(savedTvs = [], target = {}) {
  if (!Array.isArray(savedTvs)) return [];
  const dropTokens = extractTvIdentityTokens(target);
  const targetName = normalizeTvDisplayNameKey(target.name);
  if (!dropTokens.size && !targetName) return savedTvs.slice();

  return savedTvs.filter(item => {
    if (!item || typeof item !== "object") return false;
    if (isSameTvEntry(item, target)) return false;
    return true;
  });
}

/**
 * Parses a scanned QR code payload into a safe CineTV navigation target.
 * Accepts CineTV LAN URLs, local-ip.sh HTTPS URLs, Relay URLs (#p=...), bare LAN IPv4,
 * cinetv:// links, or JSON {url, name}. Rejects non-TV or unsafe payloads (e.g. javascript:).
 */
export function parseQrTvTarget(rawPayload, currentOrigin = "http://localhost:8080", currentPathname = "/") {
  let s = String(rawPayload || "").trim();
  if (!s) return { ok: false, reason: "empty", url: "", label: "" };

  // Reject unsafe schemes immediately
  if (/^(javascript|data|vbscript|file|tel|mailto|sms|wifi):/i.test(s)) {
    return { ok: false, reason: "unsupported_scheme", url: "", label: "" };
  }

  // Optional JSON QR payload: {"url":"http://192.168.1.50:8080/?k=...","name":"Salon TV"}
  if (s.startsWith("{") && s.endsWith("}")) {
    try {
      const obj = JSON.parse(s);
      if (obj && typeof obj.url === "string") {
        const inner = parseQrTvTarget(obj.url, currentOrigin, currentPathname);
        if (inner.ok && obj.name) inner.label = String(obj.name).trim();
        return inner;
      }
    } catch (_) {
      return { ok: false, reason: "invalid_json", url: "", label: "" };
    }
  }

  // Optional cinetv:// deep link
  if (/^cinetv:\/\//i.test(s)) {
    s = "http://" + s.slice("cinetv://".length);
  }

  // Bare LAN IPv4 with optional port/path (e.g. 192.168.1.50 or 192.168.1.50:8080/?k=abc)
  if (/^(?:10|172\.(?:1[6-9]|2\d|3[01])|192\.168)\.\d{1,3}\.\d{1,3}(?::\d{1,5})?(?:\/[^\s]*)?$/i.test(s)) {
    const hasPort = /^[^/]+:\d+/.test(s);
    const hasSlash = s.includes("/");
    const normalized = hasPort
      ? `http://${s}${hasSlash ? "" : "/"}`
      : `http://${s.replace(/^([^/]+)/, "$1:8080")}${hasSlash ? "" : "/"}`;
    const hostLabel = s.split("/")[0];
    return { ok: true, kind: "lan", url: normalized, label: hostLabel };
  }

  // Full HTTP/HTTPS URL
  if (/^https?:\/\//i.test(s)) {
    let u;
    try {
      u = new URL(s);
    } catch (_) {
      return { ok: false, reason: "invalid_url", url: "", label: "" };
    }
    const host = u.hostname.toLowerCase();
    const isLanIp = /^(?:10|172\.(?:1[6-9]|2\d|3[01])|192\.168)\.\d{1,3}\.\d{1,3}$/.test(host);
    const isLocalIpDomain = /^\d{1,3}-\d{1,3}-\d{1,3}-\d{1,3}\.local-ip\.sh$/.test(host) || host.endsWith(".local");
    const isRelay = /(?:^|[#&?])p=[^&]+/i.test(u.hash || "") || u.searchParams.has("p");
    const hasPairingKey = u.searchParams.has("k") || /(?:^|[#&?])k=[^&]+/i.test(u.hash || "");
    const isCineTvPort = ["8080", "8081", "8765", "9443", "7443", "10443"].includes(u.port);

    if (isLanIp || isLocalIpDomain || isRelay || hasPairingKey || isCineTvPort) {
      const label = isRelay ? "CineTV Relay" : u.host;
      return {
        ok: true,
        kind: isRelay ? "relay" : (isLocalIpDomain ? "https_lan" : "lan"),
        url: u.toString(),
        label
      };
    }
    return { ok: false, reason: "not_cinetv", url: "", label: "" };
  }

  // Bare CineTV Relay peer token (e.g., "ctv_8f9a2b..." or "cinetv-preview-salon01")
  if (/^(?:ctv|cinetv)[_-][a-z0-9_-]{4,64}$/i.test(s)) {
    const base = `${String(currentOrigin || "").replace(/\/+$/, "")}${currentPathname || "/"}`;
    return { ok: true, kind: "relay", url: `${base}#p=${encodeURIComponent(s)}`, label: s };
  }

  return { ok: false, reason: "not_cinetv", url: "", label: "" };
}

// ============================================================================
// TV Room Theme Parity & Physical DVD Case Metadata Helpers
// ============================================================================

const LEGACY_THEME_MAP = Object.freeze({
  cinetv: "glass",
  default: "glass",
  aurora: "metal",
  "six-columns": "cinema",
  scenes: "closet",
  dvdstore: "closet",
  dussehra: "neon",
  oled: "redcarpet",
  amoled: "redcarpet"
});

export const TV_THEMES = Object.freeze({
  glass: Object.freeze({
    id: "glass",
    name: "Liquid Glass",
    bg: "#030812",
    accent: "#8AD8FF",
    accent2: "#A5B4FC",
    caseShell: 0x10223b,
    caseHeader: "#0d1f3a",
    caseSpine: "#0a172c",
    caseTrim: 0x7dd3fc
  }),
  metal: Object.freeze({
    id: "metal",
    name: "Metallic",
    bg: "#0D0F13",
    accent: "#E8EDF4",
    accent2: "#D8BC92",
    caseShell: 0x262b34,
    caseHeader: "#1e232c",
    caseSpine: "#171b22",
    caseTrim: 0xd8bc92
  }),
  cinema: Object.freeze({
    id: "cinema",
    name: "Cinema Hall",
    bg: "#120305",
    accent: "#F0BD5E",
    accent2: "#B91C1C",
    caseShell: 0x30080e,
    caseHeader: "#26060b",
    caseSpine: "#1d0408",
    caseTrim: 0xf0bd5e
  }),
  closet: Object.freeze({
    id: "closet",
    name: "Film Closet",
    bg: "#0F0D0B",
    accent: "#EFE2CC",
    accent2: "#C99D70",
    caseShell: 0x241c15,
    caseHeader: "#1c1510",
    caseSpine: "#16100c",
    caseTrim: 0xc99d70
  }),
  neon: Object.freeze({
    id: "neon",
    name: "Neon Night",
    bg: "#04060F",
    accent: "#FB5675",
    accent2: "#38D9EE",
    caseShell: 0x110e24,
    caseHeader: "#0c0a1c",
    caseSpine: "#080716",
    caseTrim: 0x38d9ee
  }),
  redcarpet: Object.freeze({
    id: "redcarpet",
    name: "Red Carpet",
    bg: "#160205",
    accent: "#F7DC88",
    accent2: "#C81E2E",
    caseShell: 0x3f0710,
    caseHeader: "#30050c",
    caseSpine: "#230308",
    caseTrim: 0xf7dc88
  })
});

export function normalizeThemeId(rawId) {
  const key = String(rawId || "").trim().toLowerCase();
  if (!key) return "glass";
  const mapped = LEGACY_THEME_MAP[key] || key;
  return TV_THEMES[mapped] ? mapped : "glass";
}

export function getThemeTokens(rawId) {
  return TV_THEMES[normalizeThemeId(rawId)];
}

export function formatDvdCardMeta(movie = {}, labels = {}) {
  const parts = [];
  const seriesLabel = labels.series || "Dizi";
  if (movie.type === "series") parts.push(seriesLabel);
  const year = Number(movie.year);
  if (Number.isFinite(year) && year > 1880 && year < 2100) parts.push(String(Math.round(year)));
  const rating = Number(movie.rating);
  if (Number.isFinite(rating) && rating > 0) parts.push(`★ ${rating.toFixed(1)}`);
  return parts.join(" · ");
}

export function computeBookletEditionCode(title, year) {
  const str = String(title || "CineTV");
  let hash = 17;
  for (let i = 0; i < str.length; i++) {
    hash = ((hash * 31) + str.charCodeAt(i)) | 0;
  }
  hash = (hash ^ ((Number(year) || 0) * 31)) | 0;
  const num = (((hash % 899) + 899) % 899) + 100;
  return `N° ${String(num).padStart(3, "0")}`;
}

/**
 * Physical proportions for the composite multi-part Three.js 3D DVD keep-case.
 * Keeps realistic 1:1.41 poster ratio with chamfered bevels, curved spine, and outer sleeve.
 */
export function computeDvdCaseDimensions(scale = 1) {
  const s = Number.isFinite(Number(scale)) && Number(scale) > 0 ? Number(scale) : 1;
  const width = 1.36 * s;
  const height = 1.92 * s;
  const depth = 0.145 * s;
  return {
    width,
    height,
    depth,
    bevelRadius: 0.048 * s,
    bevelThickness: 0.016 * s,
    spineRadius: depth * 0.5,
    artWidth: width * 0.942,
    artHeight: height * 0.952,
    sleeveOffset: 0.006 * s,
    groundY: -1.24 * s
  };
}

/**
 * Deterministic parallax, levitation bob, and glimmer light-sweep kinematics for the 3D DVD showcase.
 */
export function computeDvdParallaxRig({
  pointerX = 0,
  pointerY = 0,
  scrollRatio = 0,
  timeSec = 0,
  spinOffset = 0,
  tiltX = 0,
  tiltY = 0
} = {}) {
  const clamp = (v, min, max) => Math.max(min, Math.min(max, Number(v) || 0));
  const px = clamp(pointerX, -1, 1);
  const py = clamp(pointerY, -1, 1);
  const gx = clamp(tiltX, -1, 1);
  const gy = clamp(tiltY, -1, 1);
  const sr = clamp(scrollRatio, 0, 1);
  const t = Number.isFinite(Number(timeSec)) ? Number(timeSec) : 0;
  const spin = Number.isFinite(Number(spinOffset)) ? Number(spinOffset) : 0;

  const hoverY = Math.sin(t * 1.42) * 0.052;
  const targetYaw = Math.sin(t * 0.62) * 0.22 + px * 0.42 + gx * 0.24 + spin;
  const targetPitch = Math.cos(t * 0.85) * 0.038 - py * 0.22 + gy * 0.14 + sr * 0.18;
  const targetRoll = -px * 0.045 + Math.sin(t * 0.48) * 0.018;
  const glimmerPhase = (t * 0.34 + px * 0.28 + py * 0.18) % 1;
  const shadowOpacity = clamp(0.46 - hoverY * 1.4, 0.24, 0.58);
  const shadowScale = clamp(1.0 - hoverY * 0.85, 0.84, 1.15);

  return {
    hoverY,
    targetYaw,
    targetPitch,
    targetRoll,
    glimmerPhase: glimmerPhase < 0 ? glimmerPhase + 1 : glimmerPhase,
    shadowOpacity,
    shadowScale
  };
}

/**
 * Calibrated Three.js PBR studio lighting and rim glow colors harmonized with Liquid Glass + Neon Red.
 */
export function resolveDvdThemeLighting(rawThemeId = "glass") {
  const tokens = getThemeTokens(rawThemeId);
  const isWarm = tokens.id === "cinema" || tokens.id === "redcarpet" || tokens.id === "closet";
  return {
    themeId: tokens.id,
    keyColor: isWarm ? 0xfff3e6 : 0xf4f7ff,
    keyIntensity: 2.35,
    hemiSkyColor: 0x9ec5ff,
    hemiGroundColor: 0x1a0810,
    hemiIntensity: 0.92,
    rimRedColor: 0xff1f4b,
    rimRedIntensity: 3.1,
    rimCoolColor: tokens.id === "metal" ? 0xe2e8f0 : 0x52a8ff,
    rimCoolIntensity: 1.75,
    caseShellHex: tokens.caseShell,
    trimHex: tokens.caseTrim
  };
}
