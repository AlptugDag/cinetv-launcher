import test from "node:test";
import assert from "node:assert/strict";
import fs from "node:fs";
import vm from "node:vm";
import path from "node:path";
import { fileURLToPath } from "node:url";
import {
  HAPTIC_PROFILES,
  resolveKeyHapticProfile,
  computeAirMouseHumPattern,
  computeScrollHumPattern,
  createHapticController,
  classifyCacheRequest,
  normalizePosterCacheKey,
  getPosterMirrorFallbacks,
  normalizeMetadataCacheKey,
  buildOfflinePosterSvg,
  synthesizeMetadataFallback,
  ReconnectionController,
  extractCastUrl,
  classifyCastInput,
  normalizeTvIdentityKey,
  selectPreferredPeerUrl,
  clearPairingStateUrl,
  isSameTvEntry,
  upsertSavedTvEntry,
  mergeDiscoveredTvs,
  forgetTvFromSavedList,
  parseQrTvTarget,
  clampQrZoom,
  computeZoomCropRect,
  computePinchZoom,
  TV_THEMES,
  normalizeThemeId,
  getThemeTokens,
  formatDvdCardMeta,
  computeBookletEditionCode,
  computeDvdCaseDimensions,
  computeDvdParallaxRig,
  resolveDvdThemeLighting
} from "./remote-core.mjs";

const __dirname = path.dirname(fileURLToPath(import.meta.url));

test("Nuanced Haptics: OK tap emits sharp pulse and long-press OK emits hold pulse", () => {
  const okTap = resolveKeyHapticProfile(23, { isHold: false });
  assert.equal(okTap.type, "ok-sharp");
  assert.deepEqual(okTap.pattern, [22, 18, 10]);

  const enterTap = resolveKeyHapticProfile(66, { isHold: false });
  assert.equal(enterTap.type, "ok-sharp");
  assert.deepEqual(enterTap.pattern, [22, 18, 10]);

  const okHold = resolveKeyHapticProfile(23, { isHold: true });
  assert.equal(okHold.type, "ok-hold");
  assert.deepEqual(okHold.pattern, [28, 30, 42]);
});

test("Nuanced Haptics: Distinct profiles for D-pad, Volume/Channel rockers, Navigation, Media, and Numpad", () => {
  assert.equal(resolveKeyHapticProfile(19).type, "dpad-step");
  assert.equal(resolveKeyHapticProfile(20, { isRepeat: true }).type, "dpad-hum");
  assert.equal(resolveKeyHapticProfile(24).type, "rocker-detent");
  assert.equal(resolveKeyHapticProfile(25, { isRepeat: true }).type, "repeat-hum");
  assert.equal(resolveKeyHapticProfile(4).type, "nav-action");
  assert.equal(resolveKeyHapticProfile(3).type, "nav-action");
  assert.equal(resolveKeyHapticProfile(85).type, "media-transport");
  assert.equal(resolveKeyHapticProfile(8).type, "numpad-tap");
});

test("Nuanced Haptics: Continuous soft hum for air mouse and scrolling with cadence throttling", () => {
  const calls = [];
  const states = [];
  const haptics = createHapticController({
    vibrate: pattern => calls.push(pattern),
    onStateChange: st => states.push(st),
    humIntervalMs: 50
  });

  // 1. Air mouse move triggers soft hum immediately
  const m1 = haptics.airMouseMove(4, 3, 1000);
  assert.equal(m1.triggered, true);
  assert.equal(m1.type, "airmouse-hum");
  assert.equal(m1.humActive, true);
  assert.deepEqual(calls[0], [4, 14, 4]);

  // 2. Subsequent move within 50ms throttle window stays in hum state without spamming vibrate
  const m2 = haptics.airMouseMove(5, 4, 1020);
  assert.equal(m2.triggered, false);
  assert.equal(m2.humActive, true);
  assert.equal(calls.length, 1);

  // 3. Fast air mouse move after throttle window emits vivid soft hum
  const m3 = haptics.airMouseMove(18, 12, 1060);
  assert.equal(m3.triggered, true);
  assert.deepEqual(calls[1], [6, 12, 5]);

  // 4. Scroll move emits scroll-hum and scroll-step
  const s1 = haptics.scrollMove(10, false, 1120);
  assert.equal(s1.triggered, true);
  assert.equal(s1.type, "scroll-hum");
  assert.deepEqual(calls[2], [5, 16, 6]);

  const s2 = haptics.scrollMove(20, true, 1135);
  assert.equal(s2.triggered, true);
  assert.equal(s2.type, "scroll-step");
  assert.deepEqual(calls[3], [8, 14, 6]);

  // 5. OK tap fires sharp pulse and stopHum immediately after does not cancel it
  haptics.okTap(1200);
  assert.deepEqual(calls[4], [22, 18, 10]);
  haptics.stopHum(1210);
  assert.equal(calls.length, 5);
});

test("Service Worker Caching Strategy: Request classification separates posters, metadata, shell, and live bypass", () => {
  assert.equal(
    classifyCacheRequest({ url: "https://image.tmdb.org/t/p/w500/abc.jpg", method: "GET", destination: "image" }),
    "poster"
  );
  assert.equal(
    classifyCacheRequest({ url: "https://images.metahub.space/poster/medium/tt0060827/img", method: "GET" }),
    "poster"
  );
  assert.equal(
    classifyCacheRequest({ url: "http://localhost:3000/api/catalog/trending?k=secret&type=movie&page=1", method: "GET" }),
    "metadata"
  );
  assert.equal(
    classifyCacheRequest({ url: "http://localhost:3000/api/catalog/details?k=secret&tmdb=680", method: "GET" }),
    "metadata"
  );
  assert.equal(
    classifyCacheRequest({ url: "https://api.themoviedb.org/3/trending/movie/week?api_key=xyz", method: "GET" }),
    "metadata"
  );
  assert.equal(
    classifyCacheRequest({ url: "http://localhost:3000/api/key?k=secret&c=23", method: "GET" }),
    "bypass"
  );
  assert.equal(
    classifyCacheRequest({ url: "http://localhost:3000/api/mouse?k=secret&dx=4&dy=2", method: "GET" }),
    "bypass"
  );
  assert.equal(
    classifyCacheRequest({ url: "http://localhost:3000/", method: "GET", mode: "navigate" }),
    "shell"
  );
  assert.equal(
    classifyCacheRequest({ url: "http://localhost:3000/remote/", method: "GET", mode: "navigate" }),
    "shell"
  );
});

test("Service Worker Caching Strategy: Canonical key normalization and offline metadata synthesis", () => {
  const k1 = normalizeMetadataCacheKey("http://localhost:3000/api/catalog/trending?k=tokenA&page=1&type=movie&seed=12");
  const k2 = normalizeMetadataCacheKey("http://localhost:3000/api/catalog/trending?type=movie&k=tokenB&page=1&fresh=1");
  assert.equal(k1, k2);
  assert.equal(k1, "http://localhost:3000/api/catalog/trending?page=1&type=movie");

  const p1 = normalizePosterCacheKey("https://media.themoviedb.org/t/p/w500/xyz.jpg?v=1");
  assert.equal(p1, "https://image.tmdb.org/t/p/w500/xyz.jpg");

  const mirrors = getPosterMirrorFallbacks("https://image.tmdb.org/t/p/w500/xyz.jpg");
  assert.ok(mirrors.includes("https://media.themoviedb.org/t/p/w500/xyz.jpg"));
  assert.ok(mirrors.includes("https://image.tmdb.org/t/p/w342/xyz.jpg"));

  const sampleCatalog = [
    { tmdb: 680, imdb: "tt0110912", title: "Ucuz Roman", year: 1994, rating: 8.9, overview: "Tarantino klasiği" },
    { tmdb: 157336, imdb: "tt0816692", title: "Yıldızlararası", year: 2014, rating: 8.7, overview: "Uzay solucan deliği" }
  ];
  const det = synthesizeMetadataFallback("/api/catalog/details", { tmdb: "157336" }, sampleCatalog);
  assert.equal(det.ok, true);
  assert.equal(det.offlineCached, true);
  assert.equal(det.title, "Yıldızlararası");

  const srch = synthesizeMetadataFallback("/api/catalog/search", { q: "uzay" }, sampleCatalog);
  assert.equal(srch, null);

  const trending = synthesizeMetadataFallback("/api/catalog/trending", {}, sampleCatalog);
  assert.equal(trending.ok, true);
  assert.equal(trending.results.length, 2);

  const svg = buildOfflinePosterSvg("Yıldızlararası");
  assert.ok(svg.includes("<svg"));
  assert.ok(svg.includes("Yıldızlararası"));
});

test("Service Worker Runtime: Caches posters and metadata when online and serves cached responses when connection is unstable/offline", async () => {
  const swCode = fs.readFileSync(path.join(__dirname, "sw.js"), "utf8");
  const listeners = {};
  const stores = new Map();
  let networkOnline = true;

  const mockCaches = {
    async open(name) {
      if (!stores.has(name)) stores.set(name, new Map());
      const map = stores.get(name);
      return {
        async match(reqOrUrl) {
          const key = typeof reqOrUrl === "string" ? reqOrUrl : reqOrUrl.url;
          const res = map.get(key);
          return res ? res.clone() : undefined;
        },
        async put(reqOrUrl, res) {
          const key = typeof reqOrUrl === "string" ? reqOrUrl : reqOrUrl.url;
          map.set(key, res.clone());
        },
        async add(url) {
          const full = new URL(url, "http://localhost:3000/").toString();
          map.set(full, new Response("shell", { status: 200 }));
        },
        async keys() {
          return Array.from(map.keys()).map(url => ({ url }));
        },
        async delete(reqOrKey) {
          const key = typeof reqOrKey === "string" ? reqOrKey : reqOrKey.url;
          return map.delete(key);
        }
      };
    },
    async keys() {
      return Array.from(stores.keys());
    },
    async delete(name) {
      return stores.delete(name);
    }
  };

  const mockFetch = async (reqOrUrl) => {
    if (!networkOnline) {
      throw new Error("Network unstable / disconnected");
    }
    const url = typeof reqOrUrl === "string" ? reqOrUrl : reqOrUrl.url;
    if (url.includes("image.tmdb.org") || url.includes("media.themoviedb.org")) {
      return new Response("MOCK_JPEG_BYTES", { status: 200, headers: { "Content-Type": "image/jpeg" } });
    }
    if (url.includes("/api/catalog/trending")) {
      return new Response(
        JSON.stringify({
          ok: true,
          results: [
            { tmdb: 27205, title: "Başlangıç", year: 2010, rating: 8.8, poster: "https://image.tmdb.org/t/p/w500/inc.jpg", overview: "Rüya içinde rüya" }
          ]
        }),
        { status: 200, headers: { "Content-Type": "application/json" } }
      );
    }
    return new Response("OK", { status: 200 });
  };

  const sandbox = {
    self: {
      location: new URL("http://localhost:3000/sw.js"),
      skipWaiting: () => Promise.resolve(),
      clients: { claim: () => Promise.resolve() },
      addEventListener(type, fn) {
        listeners[type] = fn;
      }
    },
    caches: mockCaches,
    fetch: mockFetch,
    Response,
    Request,
    URL,
    URLSearchParams,
    AbortController,
    setTimeout,
    clearTimeout,
    Promise
  };

  vm.runInNewContext(swCode, sandbox);

  // 1. Online metadata request populates cinetv-metadata-v1.0.0.52
  let pendingWaitUntil = [];
  let respondedPromise = null;
  const reqMetaOnline = new Request("http://localhost:3000/api/catalog/trending?k=tok1&type=movie&page=1");
  listeners.fetch({
    request: reqMetaOnline,
    waitUntil: p => pendingWaitUntil.push(p),
    respondWith: p => { respondedPromise = p; }
  });
  const resOnline = await respondedPromise;
  await Promise.all(pendingWaitUntil);
  const dataOnline = await resOnline.json();
  assert.equal(dataOnline.ok, true);
  assert.equal(dataOnline.results[0].title, "Başlangıç");

  // 2. Online poster request populates cinetv-posters-v1.0.0.52
  pendingWaitUntil = [];
  respondedPromise = null;
  const reqPosterOnline = new Request("https://image.tmdb.org/t/p/w500/inc.jpg");
  listeners.fetch({
    request: reqPosterOnline,
    waitUntil: p => pendingWaitUntil.push(p),
    respondWith: p => { respondedPromise = p; }
  });
  const resPosterOnline = await respondedPromise;
  await Promise.all(pendingWaitUntil);
  assert.equal(await resPosterOnline.text(), "MOCK_JPEG_BYTES");

  // 3. Simulate unstable/dropped internet connection
  networkOnline = false;

  // Metadata request with a different token still hits canonical metadata cache
  pendingWaitUntil = [];
  respondedPromise = null;
  const reqMetaOffline = new Request("http://localhost:3000/api/catalog/trending?k=tok2&type=movie&page=1");
  listeners.fetch({
    request: reqMetaOffline,
    waitUntil: p => pendingWaitUntil.push(p),
    respondWith: p => { respondedPromise = p; }
  });
  const resOffline = await respondedPromise;
  const dataOffline = await resOffline.json();
  assert.equal(dataOffline.ok, true);
  assert.equal(dataOffline.results[0].title, "Başlangıç");

  // Uncached details request when offline synthesizes movie details from cached catalog snapshot
  pendingWaitUntil = [];
  respondedPromise = null;
  const reqDetailsOffline = new Request("http://localhost:3000/api/catalog/details?k=tok2&tmdb=27205");
  listeners.fetch({
    request: reqDetailsOffline,
    waitUntil: p => pendingWaitUntil.push(p),
    respondWith: p => { respondedPromise = p; }
  });
  const resDetailsOffline = await respondedPromise;
  const dataDetailsOffline = await resDetailsOffline.json();
  assert.equal(dataDetailsOffline.ok, true);
  assert.equal(dataDetailsOffline.offlineCached, true);
  assert.equal(dataDetailsOffline.title, "Başlangıç");

  // Cached poster request when offline returns cached image bytes immediately
  pendingWaitUntil = [];
  respondedPromise = null;
  listeners.fetch({
    request: new Request("https://media.themoviedb.org/t/p/w500/inc.jpg"),
    waitUntil: p => pendingWaitUntil.push(p),
    respondWith: p => { respondedPromise = p; }
  });
  const resPosterOffline = await respondedPromise;
  assert.equal(await resPosterOffline.text(), "MOCK_JPEG_BYTES");

  // Uncached poster request when offline returns SVG placeholder instead of broken image
  pendingWaitUntil = [];
  respondedPromise = null;
  listeners.fetch({
    request: new Request("https://image.tmdb.org/t/p/w500/never_cached.jpg"),
    waitUntil: p => pendingWaitUntil.push(p),
    respondWith: p => { respondedPromise = p; }
  });
  const resUncachedPoster = await respondedPromise;
  assert.equal(resUncachedPoster.headers.get("X-CineTV-Cache"), "fallback-svg");
  assert.ok((await resUncachedPoster.text()).includes("<svg"));
});

test("ReconnectionController: Automatically manages reconnecting state, backoff, and recovery", async () => {
  const stateTransitions = [];
  let recoveredMeta = null;
  let probeShouldSucceed = false;

  const ctrl = new ReconnectionController({
    minBackoffMs: 20,
    maxBackoffMs: 100,
    backgroundBackoffMs: 200,
    jitterRatio: 0,
    probeFn: async () => {
      if (probeShouldSucceed) return { name: "Salon TV", ok: true };
      throw new Error("unreachable");
    },
    onStateChange: st => stateTransitions.push(st.status),
    onRecovered: meta => { recoveredMeta = meta; }
  });

  assert.equal(ctrl.isOnline, true);
  assert.equal(ctrl.isReconnecting, false);

  // Failure triggers reconnecting state
  ctrl.notifyFailure(new Error("network_failed"));
  assert.equal(ctrl.isOnline, false);
  assert.equal(ctrl.isReconnecting, true);
  assert.equal(stateTransitions[stateTransitions.length - 1], "reconnecting");

  // Probe fails initially
  await ctrl.triggerProbe();
  assert.equal(ctrl.isOnline, false);
  assert.equal(ctrl.isReconnecting, true);

  // TV comes back online: probe succeeds automatically
  probeShouldSucceed = true;
  await ctrl.triggerProbe();
  assert.equal(ctrl.isOnline, true);
  assert.equal(ctrl.isReconnecting, false);
  assert.equal(stateTransitions[stateTransitions.length - 1], "connected");
  assert.equal(recoveredMeta.name, "Salon TV");

  // Immediate probe schedules fast wakeup
  ctrl.notifyFailure(new Error("wifi_hiccup"));
  assert.equal(ctrl.isOnline, false);
  ctrl.scheduleProbe(true);
  await new Promise(r => setTimeout(r, 65));
  assert.equal(ctrl.isOnline, true);

  ctrl.destroy();
});

test("Smart Phone-to-TV Cast: extracts clean URLs from share text, classifies inputs, and bypasses SW cache", () => {
  assert.equal(
    extractCastUrl("Bu filmi izle! https://www.imdb.com/title/tt0816692/?ref=share."),
    "https://www.imdb.com/title/tt0816692/?ref=share"
  );
  assert.equal(extractCastUrl("Interstellar"), "");

  const imdb = classifyCastInput("https://m.imdb.com/title/tt1375666/");
  assert.equal(imdb.kind, "imdb_title");
  assert.equal(imdb.imdbId, "tt1375666");

  const tmdb = classifyCastInput("https://www.themoviedb.org/movie/27205-inception");
  assert.equal(tmdb.kind, "tmdb_title");
  assert.equal(tmdb.tmdbId, 27205);

  const yt = classifyCastInput("https://youtu.be/YoHD9XEInc0");
  assert.equal(yt.kind, "youtube");

  const hls = classifyCastInput("https://stream.example.com/movie/index.m3u8?hd=1");
  assert.equal(hls.kind, "direct_stream");

  const title = classifyCastInput("Dune Part Two");
  assert.equal(title.kind, "search_query");

  // /api/cast/smart must always bypass SW cache
  assert.equal(
    classifyCacheRequest({ url: "http://192.168.1.50:9443/api/cast/smart", method: "POST" }),
    "bypass"
  );
  assert.equal(
    classifyCacheRequest({ url: "http://192.168.1.50:9443/api/cast/status", method: "GET" }),
    "bypass"
  );
  assert.equal(
    classifyCacheRequest({ url: "http://192.168.1.50:8080/api/peers?scan=1", method: "GET" }),
    "bypass"
  );
  assert.equal(
    classifyCacheRequest({ url: "http://192.168.1.50:8080/api/peers/scan", method: "GET" }),
    "bypass"
  );
});

test("Multi-TV Discovery: deduplicates HTTP/HTTPS peers by canonical LAN IP and prefers HTTPS when on HTTPS", () => {
  assert.equal(normalizeTvIdentityKey("https://192-168-1-64.local-ip.sh:9443/"), "192.168.1.64");
  assert.equal(normalizeTvIdentityKey("http://192.168.1.64:8080/"), "192.168.1.64");
  assert.equal(normalizeTvIdentityKey("https://alptugdag.github.io/cinetv-launcher/remote/#p=ctv_abc"), "relay:ctv_abc");

  const peer = {
    name: "Yatak Odası TV",
    ip: "192.168.1.64",
    port: 8080,
    url: "http://192.168.1.64:8080/",
    secureUrl: "https://192-168-1-64.local-ip.sh:9443/"
  };
  assert.equal(selectPreferredPeerUrl(peer, "https:"), "https://192-168-1-64.local-ip.sh:9443/");
  assert.equal(selectPreferredPeerUrl(peer, "http:"), "http://192.168.1.64:8080/");

  const merged = mergeDiscoveredTvs({
    currentUrl: "https://192-168-1-50.local-ip.sh:9443/",
    currentIp: "192.168.1.50",
    currentProtocol: "https:",
    livePeers: [
      { name: "Self Echo", ip: "192.168.1.50", url: "http://192.168.1.50:8080/" },
      peer
    ],
    savedTvs: [
      { name: "Old Salon", url: "http://192.168.1.50:8080/" },
      { name: "Yatak Odası Eski", url: "http://192.168.1.64:8080/" },
      { name: "Mutfak TV", url: "http://192.168.1.90:8080/" }
    ]
  });

  assert.equal(merged.length, 2);
  assert.equal(merged[0].name, "Yatak Odası TV");
  assert.equal(merged[0].live, true);
  assert.equal(merged[0].url, "https://192-168-1-64.local-ip.sh:9443/");
  assert.equal(merged[1].name, "Mutfak TV");
  assert.equal(merged[1].live, false);
});

test("QR TV Scanner: parses CineTV LAN, HTTPS local-ip.sh, Relay, and JSON QR codes while rejecting invalid/unsafe payloads", () => {
  const lan = parseQrTvTarget("http://192.168.1.64:8080/?k=deadbeef1234#remote");
  assert.equal(lan.ok, true);
  assert.equal(lan.kind, "lan");
  assert.equal(lan.url, "http://192.168.1.64:8080/?k=deadbeef1234#remote");

  const httpsLan = parseQrTvTarget("https://192-168-1-64.local-ip.sh:9443/?k=abcd1234");
  assert.equal(httpsLan.ok, true);
  assert.equal(httpsLan.kind, "https_lan");

  const relay = parseQrTvTarget("https://alptugdag.github.io/cinetv-launcher/remote/#p=ctv_room2&k=9999");
  assert.equal(relay.ok, true);
  assert.equal(relay.kind, "relay");

  const bareIp = parseQrTvTarget("192.168.1.72");
  assert.equal(bareIp.ok, true);
  assert.equal(bareIp.url, "http://192.168.1.72:8080/");

  const jsonQr = parseQrTvTarget('{"name":"Misafir TV","url":"http://192.168.1.88:8080/?k=abc"}');
  assert.equal(jsonQr.ok, true);
  assert.equal(jsonQr.label, "Misafir TV");

  // Unsafe & non-CineTV QR codes must be rejected
  assert.equal(parseQrTvTarget("javascript:alert(1)").ok, false);
  assert.equal(parseQrTvTarget("WIFI:T:WPA;S:EvWifi;P:123456;;").ok, false);
  assert.equal(parseQrTvTarget("https://example.com/menu").ok, false);
  assert.equal(parseQrTvTarget("Merhaba dünya").ok, false);
});

test("TV Theme Parity: normalizes all 6 TV room themes, legacy aliases, and unknown fallbacks", () => {
  for (const id of ["glass", "metal", "cinema", "closet", "neon", "redcarpet"]) {
    assert.equal(normalizeThemeId(id), id);
    const tokens = getThemeTokens(id);
    assert.equal(tokens.id, id);
    assert.ok(tokens.bg.startsWith("#"));
    assert.ok(tokens.accent.startsWith("#"));
    assert.equal(typeof tokens.caseShell, "number");
  }
  assert.equal(Object.keys(TV_THEMES).length, 6);
  assert.equal(normalizeThemeId("cinetv"), "glass");
  assert.equal(normalizeThemeId("aurora"), "metal");
  assert.equal(normalizeThemeId("dvdstore"), "closet");
  assert.equal(normalizeThemeId("oled"), "redcarpet");
  assert.equal(normalizeThemeId("unknown_theme"), "glass");
  assert.equal(normalizeThemeId(""), "glass");
});

test("Mobile 3D DVD Metadata & Booklet Edition: formats clean unboxed metadata and deterministic edition code", () => {
  assert.equal(formatDvdCardMeta({ type: "movie", year: 2014, rating: 8.7 }), "2014 · ★ 8.7");
  assert.equal(formatDvdCardMeta({ type: "series", year: 2022, rating: 9.1 }, { series: "Dizi" }), "Dizi · 2022 · ★ 9.1");
  assert.equal(formatDvdCardMeta({ type: "movie", year: 0, rating: 0 }), "");

  const e1 = computeBookletEditionCode("Yıldızlararası", 2014);
  const e2 = computeBookletEditionCode("Yıldızlararası", 2014);
  const e3 = computeBookletEditionCode("Başlangıç", 2010);
  assert.equal(e1, e2);
  assert.match(e1, /^N° [1-9]\d{2}$/);
  assert.notEqual(e1, e3);
});

test("Three.js 3D DVD Showcase: case proportions, parallax kinematics, shadow breathing, and PBR lighting", () => {
  const dims = computeDvdCaseDimensions(1);
  assert.ok(dims.height > dims.width);
  assert.ok(dims.artWidth < dims.width && dims.artHeight < dims.height);
  assert.equal(Number((dims.spineRadius * 2).toFixed(4)), Number(dims.depth.toFixed(4)));

  const rigCenter = computeDvdParallaxRig({ pointerX: 0, pointerY: 0, timeSec: 0 });
  const rigRight = computeDvdParallaxRig({ pointerX: 1, pointerY: -1, timeSec: Math.PI / 2.84 });
  assert.ok(rigRight.targetYaw > rigCenter.targetYaw);
  assert.ok(rigRight.targetPitch > 0);
  assert.ok(rigRight.shadowOpacity < rigCenter.shadowOpacity);
  assert.ok(rigRight.shadowScale < rigCenter.shadowScale);
  assert.ok(rigRight.glimmerPhase >= 0 && rigRight.glimmerPhase < 1);

  const neonLight = resolveDvdThemeLighting("neon");
  const cinemaLight = resolveDvdThemeLighting("cinema");
  assert.equal(neonLight.rimRedColor, 0xff1f4b);
  assert.notEqual(neonLight.keyColor, cinemaLight.keyColor);
});

test("Multi-TV Relay Discovery & Pairing Reset URL Cleanup", () => {
  const peer = {
    name: "Yatak Odası TV",
    ip: "192.168.1.64",
    port: 8080,
    url: "http://192.168.1.64:8080/",
    secureUrl: "https://192-168-1-64.local-ip.sh:9443/",
    relayPeerId: "cinetv-bedroom-02"
  };
  assert.equal(
    selectPreferredPeerUrl(peer, "https:", {
      isRelay: true,
      relayBaseUrl: "https://alptugdag.github.io/cinetv-launcher/remote/"
    }),
    "https://alptugdag.github.io/cinetv-launcher/remote/#p=cinetv-bedroom-02"
  );

  const merged = mergeDiscoveredTvs({
    currentUrl: "https://alptugdag.github.io/cinetv-launcher/remote/#p=cinetv-salon-01",
    currentIp: "192.168.1.50",
    currentRelayPeerId: "cinetv-salon-01",
    livePeers: [
      { name: "Salon TV", ip: "192.168.1.50", port: 8080, relayPeerId: "cinetv-salon-01" },
      peer
    ],
    savedTvs: [],
    currentProtocol: "https:",
    isRelay: true,
    relayBaseUrl: "https://alptugdag.github.io/cinetv-launcher/remote/"
  });
  assert.equal(merged.length, 1);
  assert.equal(merged[0].name, "Yatak Odası TV");
  assert.equal(merged[0].url, "https://alptugdag.github.io/cinetv-launcher/remote/#p=cinetv-bedroom-02");

  assert.equal(
    clearPairingStateUrl("https://alptugdag.github.io/cinetv-launcher/remote/?k=abc#p=cinetv-salon-01&k=abc&s=remote", { clearPeer: true }),
    "/cinetv-launcher/remote/#s=remote"
  );
  assert.equal(
    clearPairingStateUrl("http://192.168.1.50:8080/?k=secret#k=secret", { clearPeer: false }),
    "/"
  );
});

test("Forget TV, cinetv- QR Payloads, and Local jsQR Shell Caching", () => {
  const saved = [
    { name: "Salon TV", url: "https://192-168-1-50.local-ip.sh:9443", ip: "192.168.1.50", relayPeerId: "cinetv-salon-01" },
    { name: "Yatak Odası TV", url: "http://192.168.1.64:8080", ip: "192.168.1.64", relayPeerId: "cinetv-bedroom-02" },
    { name: "Çalışma Odası TV", url: "https://alptugdag.github.io/cinetv-launcher/remote/#p=cinetv-office-03", ip: "", relayPeerId: "cinetv-office-03" }
  ];

  // Removing by IP/URL drops Salon TV even when accessed via plain LAN IP
  const afterDropSalon = forgetTvFromSavedList(saved, { url: "http://192.168.1.50:8080/", ip: "192.168.1.50" });
  assert.equal(afterDropSalon.length, 2);
  assert.deepEqual(afterDropSalon.map(x => x.name), ["Yatak Odası TV", "Çalışma Odası TV"]);

  // Removing by relayPeerId drops Çalışma Odası TV
  const afterDropOffice = forgetTvFromSavedList(afterDropSalon, { relayPeerId: "cinetv-office-03" });
  assert.equal(afterDropOffice.length, 1);
  assert.equal(afterDropOffice[0].name, "Yatak Odası TV");

  // parseQrTvTarget supports both ctv_ and cinetv- raw peer IDs as well as GitHub Relay URLs
  const rawCinetv = parseQrTvTarget("cinetv-salon-99ab", "https://alptugdag.github.io", "/cinetv-launcher/remote/");
  assert.equal(rawCinetv.ok, true);
  assert.equal(rawCinetv.kind, "relay");
  assert.equal(rawCinetv.url, "https://alptugdag.github.io/cinetv-launcher/remote/#p=cinetv-salon-99ab");

  const relayUrl = parseQrTvTarget("https://alptugdag.github.io/cinetv-launcher/remote/#p=cinetv-salon-99ab&k=tok123");
  assert.equal(relayUrl.ok, true);
  assert.equal(relayUrl.kind, "relay");

  const unsafe = parseQrTvTarget("javascript:alert(1)");
  assert.equal(unsafe.ok, false);

  // Local jsqr.min.js is cached as shell asset for offline QR decoding
  assert.equal(classifyCacheRequest({ url: "https://192-168-1-50.local-ip.sh:9443/jsqr.min.js", method: "GET" }), "shell");
  assert.equal(classifyCacheRequest({ url: "https://alptugdag.github.io/cinetv-launcher/remote/jsqr.min.js", method: "GET" }), "shell");
});

test("LAN TV Discovery Deduplication: saved TV matched via Relay/LAN/name is marked saved:true and never shown as a new TV", () => {
  const savedRelayTv = {
    name: "Oturma Odası TV",
    url: "https://alptugdag.github.io/cinetv-launcher/remote/#p=cinetv-oturma-02",
    ip: "",
    relayPeerId: "cinetv-oturma-02"
  };
  const liveLanPeer = {
    name: "Oturma Odası TV",
    ip: "192.168.1.77",
    port: 8080,
    url: "http://192.168.1.77:8080/",
    secureUrl: "https://192-168-1-77.local-ip.sh:9443/",
    relayPeerId: "cinetv-oturma-02"
  };
  const brandNewPeer = {
    name: "Çocuk Odası TV",
    ip: "192.168.1.88",
    port: 8080,
    url: "http://192.168.1.88:8080/"
  };

  assert.equal(isSameTvEntry(savedRelayTv, liveLanPeer), true);
  assert.equal(isSameTvEntry({ name: "Salon TV", url: "http://192.168.1.50:8080/" }, { name: "Salon TV", url: "https://192-168-1-50.local-ip.sh:9443/" }), true);
  assert.equal(isSameTvEntry({ name: "CineTV", url: "http://192.168.1.50:8080/" }, { name: "CineTV", url: "http://192.168.1.60:8080/" }), false);

  const upserted = upsertSavedTvEntry([savedRelayTv], liveLanPeer, 8);
  assert.equal(upserted.length, 1);
  assert.equal(upserted[0].ip, "192.168.1.77");
  assert.equal(upserted[0].relayPeerId, "cinetv-oturma-02");

  const merged = mergeDiscoveredTvs({
    currentUrl: "https://alptugdag.github.io/cinetv-launcher/remote/#p=cinetv-salon-01",
    currentIp: "192.168.1.50",
    currentRelayPeerId: "cinetv-salon-01",
    currentName: "Salon TV",
    livePeers: [
      { name: "Salon TV", ip: "192.168.1.50", port: 8080, url: "http://192.168.1.50:8080/" },
      liveLanPeer,
      brandNewPeer
    ],
    savedTvs: [
      { name: "Salon TV", url: "http://192.168.1.50:8080/", ip: "192.168.1.50" },
      savedRelayTv,
      { name: "Mutfak TV", url: "http://192.168.1.99:8080/", ip: "192.168.1.99" }
    ],
    currentProtocol: "https:",
    isRelay: true,
    relayBaseUrl: "https://alptugdag.github.io/cinetv-launcher/remote/"
  });

  // Current TV is excluded; Oturma Odası TV appears ONCE with live:true & saved:true; Çocuk Odası TV is new (saved:false); Mutfak TV is offline saved
  assert.equal(merged.length, 3);
  const oturma = merged.find(x => x.name === "Oturma Odası TV");
  const cocuk = merged.find(x => x.name === "Çocuk Odası TV");
  const mutfak = merged.find(x => x.name === "Mutfak TV");
  assert.ok(oturma && oturma.live === true && oturma.saved === true);
  assert.ok(cocuk && cocuk.live === true && cocuk.saved === false);
  assert.ok(mutfak && mutfak.live === false && mutfak.saved === true);
});

test("QR Scanner Zoom Math: clamps zoom range, computes centered crop ROI, and scales pinch gestures", () => {
  assert.equal(clampQrZoom(0.5, 1, 4), 1);
  assert.equal(clampQrZoom(2.345, 1, 4), 2.3);
  assert.equal(clampQrZoom(9, 1, 4), 4);
  assert.equal(clampQrZoom(NaN, 1, 4), 1);

  const roi1 = computeZoomCropRect(1280, 720, 1);
  assert.deepEqual(roi1, { sx: 0, sy: 0, sw: 1280, sh: 720 });

  const roi2 = computeZoomCropRect(1280, 720, 2);
  assert.deepEqual(roi2, { sx: 320, sy: 180, sw: 640, sh: 360 });

  const roi4 = computeZoomCropRect(1000, 1000, 4);
  assert.deepEqual(roi4, { sx: 375, sy: 375, sw: 250, sh: 250 });

  assert.equal(computePinchZoom(1.0, 100, 200, 1, 4), 2);
  assert.equal(computePinchZoom(2.0, 200, 100, 1, 4), 1);
  assert.equal(computePinchZoom(3.0, 100, 200, 1, 4), 4);
});


