import http from 'http';
import fs from 'fs';
import path from 'path';
import { fileURLToPath } from 'url';

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const PORT = 3000;

const MIME_TYPES = {
  '.html': 'text/html; charset=utf-8',
  '.css': 'text/css; charset=utf-8',
  '.js': 'application/javascript; charset=utf-8',
  '.mjs': 'application/javascript; charset=utf-8',
  '.json': 'application/json; charset=utf-8',
  '.webmanifest': 'application/manifest+json; charset=utf-8',
  '.png': 'image/png',
  '.jpg': 'image/jpeg',
  '.jpeg': 'image/jpeg',
  '.gif': 'image/gif',
  '.svg': 'image/svg+xml',
  '.webp': 'image/webp',
  '.ico': 'image/x-icon',
  '.ttf': 'font/ttf'
};

const SAMPLE_MOVIES = [
  {
    title: 'In the Mood for Love',
    originalTitle: 'Fa yeung nin wa',
    year: 2000,
    rating: 8.1,
    imdbScore: 8.1,
    rtScore: 92,
    letterboxdScore: 4.4,
    type: 'movie',
    tmdbId: 843,
    imdbId: 'tt0118694',
    poster: 'https://image.tmdb.org/t/p/w500/iYypPT4bhqXfq1b6EnmxvRt6b2Y.jpg',
    backdrop: 'https://image.tmdb.org/t/p/w1280/n4GJFGzsc7NinI1VeGDXIcQjtU2.jpg',
    overview: '1962 Hong Kongunda yan yana dairelere taşınan iki komşu, eşlerinin kendilerini aldattığını fark eder.',
    directors: [
      { id: 12453, name: 'Wong Kar-wai', role: 'Yönetmen', photo: '' }
    ],
    cast: [
      { id: 1337, name: 'Tony Leung Chiu-wai', role: 'Chow Mo-wan', photo: '' },
      { id: 1338, name: 'Maggie Cheung', role: 'Su Li-zhen', photo: '' }
    ]
  },
  {
    title: 'Oldboy',
    originalTitle: 'Oldeuboi',
    year: 2003,
    rating: 8.3,
    imdbScore: 8.3,
    rtScore: 83,
    letterboxdScore: 4.4,
    type: 'movie',
    tmdbId: 670,
    imdbId: 'tt0364569',
    poster: 'https://image.tmdb.org/t/p/w500/pWDtjs568ZfOTMbURQBYuT4Qxka.jpg',
    backdrop: 'https://image.tmdb.org/t/p/w1280/47L2A2yP6Y0F3.jpg',
    overview: 'Sebebini bilmeden 15 yıl boyunca bir odada tutsak edilen Oh Dae-su, serbest bırakıldığında intikam ve gerçeğin peşine düşer.',
    directors: [
      { id: 10099, name: 'Park Chan-wook', role: 'Yönetmen', photo: '' }
    ],
    cast: [
      { id: 6890, name: 'Choi Min-sik', role: 'Oh Dae-su', photo: '' },
      { id: 10100, name: 'Yoo Ji-tae', role: 'Lee Woo-jin', photo: '' },
      { id: 10101, name: 'Kang Hye-jung', role: 'Mi-do', photo: '' }
    ]
  },
  {
    title: 'Prisoners',
    originalTitle: 'Prisoners',
    year: 2013,
    rating: 8.1,
    imdbScore: 8.2,
    rtScore: 81,
    letterboxdScore: 4.2,
    type: 'movie',
    tmdbId: 146233,
    imdbId: 'tt1392214',
    poster: 'https://image.tmdb.org/t/p/w500/tuZhZ6biFMr5n9YSVuHOJnNL1uU.jpg',
    backdrop: 'https://image.tmdb.org/t/p/w1280/prisoners.jpg',
    overview: 'Küçük kızı kaçırılan çaresiz bir baba, polis soruşturması sonuçsuz kalınca adaleti kendi elleriyle sağlamaya karar verir.',
    directors: [
      { id: 137427, name: 'Denis Villeneuve', role: 'Yönetmen', photo: '' }
    ],
    cast: [
      { id: 6968, name: 'Hugh Jackman', role: 'Keller Dover', photo: '' },
      { id: 131, name: 'Jake Gyllenhaal', role: 'Detective Loki', photo: '' }
    ]
  },
  {
    title: 'Blade Runner 2049',
    originalTitle: 'Blade Runner 2049',
    year: 2017,
    rating: 8.0,
    imdbScore: 8.0,
    rtScore: 88,
    letterboxdScore: 4.1,
    type: 'movie',
    tmdbId: 335984,
    imdbId: 'tt1856101',
    poster: 'https://image.tmdb.org/t/p/w500/gajva2L0rPYkEWjzgFlBXCAVBE5.jpg',
    backdrop: 'https://image.tmdb.org/t/p/w1280/ilRyazdMJwN05exqhwK4tMKBYZs.jpg',
    overview: 'Genç bir Blade Runner olan K, toplumu kaosa sürükleyebilecek uzun süredir gömülü bir sırrı ortaya çıkarır.',
    directors: [
      { id: 137427, name: 'Denis Villeneuve', role: 'Yönetmen', photo: '' }
    ],
    cast: [
      { id: 30614, name: 'Ryan Gosling', role: 'K', photo: '' },
      { id: 3, name: 'Harrison Ford', role: 'Rick Deckard', photo: '' }
    ]
  }
];

let partyState = {
  v: 1,
  mode: 'none',
  phase: 'lobby',
  hostId: '',
  you: '',
  players: [],
  chambers: [
    { title: '', owner: '', ownerName: '', poster: '', year: 0 },
    { title: '', owner: '', ownerName: '', poster: '', year: 0 },
    { title: '', owner: '', ownerName: '', poster: '', year: 0 },
    { title: '', owner: '', ownerName: '', poster: '', year: 0 },
    { title: '', owner: '', ownerName: '', poster: '', year: 0 },
    { title: '', owner: '', ownerName: '', poster: '', year: 0 }
  ],
  empty: 6,
  turnId: '',
  turnName: '',
  turnLeft: 30,
  chosenFilm: '',
  lastShot: -1
};

let uploadedFiles = [
  { name: 'Nuvio-Mod.apk', path: '/sdcard/Download/Nuvio-Mod.apk', isDir: false, size: 18450200, modified: Date.now() - 120000, ext: 'apk' },
  { name: 'CineTV-Profile.json', path: '/sdcard/Download/CineTV-Profile.json', isDir: false, size: 4210, modified: Date.now() - 360000, ext: 'json' }
];

let savedShots = [];

function sendJson(res, obj, status = 200) {
  const body = JSON.stringify(obj);
  res.writeHead(status, {
    'Content-Type': 'application/json; charset=utf-8',
    'Cache-Control': 'no-store',
    'Access-Control-Allow-Origin': '*'
  });
  res.end(body);
}

const server = http.createServer((req, res) => {
  const parsedUrl = new URL(req.url || '/', `http://${req.headers.host || 'localhost'}`);
  let urlPath = decodeURIComponent(parsedUrl.pathname);
  const q = Object.fromEntries(parsedUrl.searchParams.entries());

  if (urlPath.startsWith('/api/')) {
    if (urlPath === '/api/ping') return sendJson(res, { ok: true });
    if (urlPath === '/api/pair/request') {
      const id = 'preview-pair-' + Date.now();
      globalThis.__cinetvPreviewPair = { id, at: Date.now() };
      return sendJson(res, { ok: true, id });
    }
    if (urlPath === '/api/pair/claim') {
      const cur = globalThis.__cinetvPreviewPair;
      if (!cur || (q.id && q.id !== cur.id)) {
        return sendJson(res, { ok: false, state: 'expired' });
      }
      if (Date.now() - cur.at >= 1800) {
        return sendJson(res, { ok: true, state: 'allowed', k: 'preview-token-' + (cur.at % 10000) });
      }
      return sendJson(res, { ok: true, state: 'pending' });
    }
    if (urlPath === '/api/info') {
      return sendJson(res, {
        ok: true,
        paired: true,
        token: 'preview-token',
        name: 'CineTV Salon',
        ip: '192.168.1.50',
        port: 3000,
        relayPeerId: 'cinetv-preview-salon01',
        version: '1.0.0.77',
        theme: 'glass',
        themeName: 'Liquid Glass',
        accent: '#8AD8FF',
        accent2: '#A5B4FC',
        securePort: 0,
        hasTmdb: true,
        hasAi: true,
        userName: 'Alptuğ',
        peers: [
          {
            name: 'CineTV Yatak Odası',
            ip: '192.168.1.64',
            port: 8080,
            url: 'http://192.168.1.64:8080/',
            secureUrl: 'https://192-168-1-64.local-ip.sh:9443/',
            relayPeerId: 'cinetv-preview-yatak02',
            method: 'udp'
          }
        ]
      });
    }
    if (urlPath === '/api/cast/smart') {
      const raw = q.input || q.url || q.q || '';
      const reply = (bodyInput) => sendJson(res, {
        ok: true,
        state: 'playing',
        stage: 'Oynatılıyor',
        title: bodyInput || 'Seçilen Film',
        route: 'AlptugPlayer',
        message: 'TV ekranında açıldı'
      });
      if (req.method === 'POST') {
        let body = '';
        req.on('data', c => { body += c; });
        req.on('end', () => {
          try {
            const parsed = JSON.parse(body || '{}');
            reply(parsed.input || parsed.url || parsed.title || raw);
          } catch {
            reply(raw);
          }
        });
        return;
      }
      return reply(raw);
    }
    if (urlPath === '/api/cast/status') {
      return sendJson(res, {
        ok: true,
        state: 'idle',
        stage: 'Hazır',
        title: '',
        route: ''
      });
    }
    if (urlPath === '/api/peers' || urlPath === '/api/peers/scan') {
      return sendJson(res, {
        ok: true,
        scanned: urlPath === '/api/peers/scan' || q.scan === '1',
        selfName: 'CineTV Salon',
        selfIp: '192.168.1.50',
        self: {
          name: 'CineTV Salon',
          ip: '192.168.1.50',
          port: 3000,
          secureUrl: null,
          relayPeerId: 'cinetv-preview-salon01'
        },
        peers: [
          {
            name: 'CineTV Yatak Odası',
            ip: '192.168.1.64',
            port: 8080,
            url: 'http://192.168.1.64:8080/',
            secureUrl: 'https://192-168-1-64.local-ip.sh:9443/',
            relayPeerId: 'cinetv-preview-yatak02',
            method: 'udp'
          }
        ]
      });
    }
    if (urlPath === '/api/system/brain') {
      return sendJson(res, {
        ok: true,
        manufacturer: 'Arçelik',
        model: 'Imperium 9 OLED',
        soc: 'MediaTek (MT9615)',
        apiLevel: 34,
        androidVersion: '14',
        cpuCores: 4,
        ramTotalMb: 3072,
        ramAvailMb: 1640,
        storageTotalGb: 32,
        storageFreeGb: 18,
        resolution: '4K UHD',
        refreshHz: 120,
        hdr: ['Dolby Vision', 'HDR10+', 'HDR10', 'HLG'],
        cecEnabled: true,
        matchFrameRate: 1,
        allm: true,
        audioRoute: 'HDMI eARC',
        volumePercent: 34,
        optimization: { totalRules: 104, healthScore: 96, triggeredCount: 8 }
      });
    }
    if (urlPath === '/api/nuvio/search') {
      const query = (q.q || '').toLowerCase();
      const hits = SAMPLE_MOVIES.filter(m => !query || m.title.toLowerCase().includes(query)).map(m => ({
        ...m,
        nuvioId: m.imdbId,
        nuvioSource: 'Nuvio · Cinemeta'
      }));
      return sendJson(res, { ok: true, results: hits.length ? hits : SAMPLE_MOVIES });
    }
    if (urlPath === '/api/hello') {
      return sendJson(res, {
        ok: true,
        shot: 1,
        tmdb: true,
        theme: 'glass',
        themeName: 'Liquid Glass',
        accent: '#8AD8FF',
        accent2: '#A5B4FC',
        calibration: { supported: true },
        inputFocused: false
      });
    }
    if (urlPath === '/api/status') {
      return sendJson(res, {
        ok: true,
        sleep: 0,
        partyMode: partyState.mode,
        partyV: partyState.v
      });
    }
    if (urlPath === '/api/catalog/trending') {
      return sendJson(res, { ok: true, results: SAMPLE_MOVIES });
    }
    if (urlPath === '/api/catalog/search') {
      const query = (q.q || '').toLowerCase();
      const filtered = query
        ? SAMPLE_MOVIES.filter(m =>
            m.title.toLowerCase().includes(query) ||
            m.overview.toLowerCase().includes(query) ||
            (query.includes('baba') && query.includes('intikam') && (m.tmdbId === 146233 || m.tmdbId === 670))
          )
        : SAMPLE_MOVIES;
      return sendJson(res, {
        ok: true,
        title: q.q ? `${q.q} Seçkisi` : 'Öne Çıkanlar',
        results: filtered.length ? filtered : SAMPLE_MOVIES,
        more: false
      });
    }
    if (urlPath === '/api/catalog/details') {
      const tmdb = Number(q.tmdb || 0);
      const title = (q.title || '').toLowerCase();
      const found = SAMPLE_MOVIES.find(m => m.tmdbId === tmdb || m.title.toLowerCase() === title) || SAMPLE_MOVIES[0];
      return sendJson(res, {
        ok: true,
        tmdbId: found.tmdbId,
        imdbId: found.imdbId,
        title: found.title,
        originalTitle: found.originalTitle,
        year: found.year,
        rating: found.rating,
        imdbScore: found.imdbScore || found.rating,
        rtScore: found.rtScore || 0,
        letterboxdScore: found.letterboxdScore || 0,
        type: found.type,
        poster: found.poster,
        backdrop: found.backdrop,
        overview: found.overview,
        directors: found.directors || [],
        cast: found.cast || []
      });
    }
    if (urlPath === '/api/catalog/person') {
      const personId = Number(q.id || 0);
      const personName = q.name || 'Sanatçı';
      const credits = SAMPLE_MOVIES.filter(m =>
        (m.directors || []).some(d => d.id === personId || d.name === personName) ||
        (m.cast || []).some(c => c.id === personId || c.name === personName)
      );
      return sendJson(res, {
        ok: true,
        id: personId,
        name: personName,
        results: credits.length ? credits : SAMPLE_MOVIES
      });
    }
    if (urlPath === '/api/catalog/similar') {
      return sendJson(res, { ok: true, title: q.title || 'Benzer Filmler', results: SAMPLE_MOVIES });
    }
    if (urlPath === '/api/files/list') {
      return sendJson(res, {
        ok: true,
        dir: '/sdcard/Download',
        root: '/sdcard',
        parent: '/sdcard',
        freeMb: 12480,
        totalMb: 32768,
        items: uploadedFiles,
        screenshotsDir: '/sdcard/CineTV_Screenshots'
      });
    }
    if (urlPath === '/api/files/upload' && req.method === 'POST') {
      let size = 0;
      req.on('data', chunk => { size += chunk.length; });
      req.on('end', () => {
        const name = (q.name || `upload_${Date.now()}.apk`).replace(/[/\\:*?"<>|]/g, '_');
        const ext = name.includes('.') ? name.split('.').pop().toLowerCase() : '';
        const item = {
          name,
          path: `/sdcard/Download/${name}`,
          isDir: false,
          size: size || 1024,
          modified: Date.now(),
          ext
        };
        uploadedFiles = [item, ...uploadedFiles.filter(f => f.name !== name)];
        const installNow = q.install === '1' && ext === 'apk';
        sendJson(res, {
          ok: true,
          path: item.path,
          name: item.name,
          size: item.size,
          installing: installNow
        });
      });
      return;
    }
    if (urlPath === '/api/files/upload64') {
      const name = (q.name || `upload_${Date.now()}.apk`).replace(/[/\\:*?"<>|]/g, '_');
      const ext = name.includes('.') ? name.split('.').pop().toLowerCase() : '';
      const b64Len = (q.data || '').length;
      const chunkBytes = Math.max(0, Math.floor((b64Len * 3) / 4));
      const existing = uploadedFiles.find(f => f.name === name);
      const size = q.append === '1' && existing ? existing.size + chunkBytes : (chunkBytes || 1024);
      const item = {
        name,
        path: `/sdcard/Download/${name}`,
        isDir: false,
        size,
        modified: Date.now(),
        ext
      };
      uploadedFiles = [item, ...uploadedFiles.filter(f => f.name !== name)];
      const installNow = q.install === '1' && ext === 'apk';
      return sendJson(res, {
        ok: true,
        path: item.path,
        name: item.name,
        size: item.size,
        installing: installNow
      });
    }
    if (urlPath === '/api/files/delete') {
      const targetPath = q.path || '';
      uploadedFiles = uploadedFiles.filter(f => f.path !== targetPath && f.name !== targetPath);
      return sendJson(res, { ok: true });
    }
    if (urlPath === '/api/apk/install' || urlPath === '/api/files/open') {
      return sendJson(res, { ok: true, action: 'installing_apk', path: q.path || '' });
    }
    if (urlPath === '/api/shot/list') {
      return sendJson(res, { ok: true, dir: '/sdcard/CineTV_Screenshots', items: savedShots });
    }
    if (urlPath === '/api/shot/take') {
      const name = `CineTV-${Date.now()}.jpg`;
      const shotPath = `/sdcard/CineTV_Screenshots/${name}`;
      savedShots = [{ name, path: shotPath, size: 42100, modified: Date.now() }, ...savedShots];
      return sendJson(res, { ok: true, name, path: shotPath, jpg: '/9j/4AAQSkZJRgABAQEASABIAAD/2wBDAP//////////////////////////////////////////////////////////////////////////////////////wgALCAABAAEBAREA/8QAFBABAAAAAAAAAAAAAAAAAAAAAP/aAAgBAQABPxA=' });
    }
    if (urlPath === '/api/party/join') {
      const id = q.id || 'p1';
      const name = q.name || 'Oyuncu';
      let p = partyState.players.find(x => x.id === id);
      if (!p) {
        p = { id, name, score: 0, color: '#38bdf8', host: partyState.players.length === 0, away: false };
        partyState.players.push(p);
      } else {
        p.name = name;
        p.away = false;
      }
      if (!partyState.hostId) partyState.hostId = p.id;
      partyState.v++;
      return sendJson(res, { ...partyState, you: id });
    }
    if (urlPath === '/api/party/leave') {
      const id = q.id || '';
      partyState.players = partyState.players.filter(x => x.id !== id);
      if (partyState.hostId === id) {
        partyState.hostId = partyState.players[0]?.id || '';
        if (partyState.players[0]) partyState.players[0].host = true;
      }
      if (partyState.players.length === 0) {
        partyState.mode = 'none';
        partyState.phase = 'lobby';
      }
      partyState.v++;
      return sendJson(res, { ok: true, remaining: partyState.players.length });
    }
    if (urlPath === '/api/party/open') {
      partyState.mode = q.game || 'roulette';
      partyState.phase = partyState.mode === 'roulette' ? 'load' : 'lobby';
      partyState.v++;
      return sendJson(res, { ok: true });
    }
    if (urlPath === '/api/party/close') {
      partyState.mode = 'none';
      partyState.phase = 'lobby';
      partyState.v++;
      return sendJson(res, { ok: true });
    }
    if (urlPath === '/api/party/roulette/fill') {
      const mood = (q.mood || '').trim();
      partyState.chambers = SAMPLE_MOVIES.concat(SAMPLE_MOVIES).slice(0, 6).map((m, idx) => ({
        title: mood ? `${m.title}` : m.title,
        owner: 'gamze',
        ownerName: mood ? `Ruh Hali: ${mood}` : 'CineTV',
        poster: m.poster,
        year: m.year
      }));
      partyState.empty = 0;
      partyState.v++;
      return sendJson(res, { ok: true, mood });
    }
    if (urlPath === '/api/party/state') {
      return sendJson(res, { ...partyState, you: q.id || partyState.players[0]?.id || '' });
    }
    return sendJson(res, { ok: true });
  }

  const remoteDir = fs.existsSync(path.join(__dirname, 'app', 'assets', 'remote'))
    ? path.join(__dirname, 'app', 'assets', 'remote')
    : path.join(__dirname, 'launcher', 'assets', 'remote');

  let filePath;
  if (urlPath === '/splash' || urlPath === '/splash/') {
    filePath = path.join(__dirname, 'app', 'assets', 'splash', 'intro.html');
  } else if (/\/(apple-touch-icon[^/]*|cinetv-(?:touch|ios)-icon[^/]*)\.png$/i.test(urlPath)) {
    filePath = path.join(remoteDir, 'cinetv-ios-icon-180.png');
  } else if (/\/(icon-192|icon|icon-maskable-192|icon-maskable-512)\.png$/i.test(urlPath)) {
    filePath = path.join(remoteDir, path.basename(urlPath));
  } else if (/\/manifest\.(webmanifest|json)$/i.test(urlPath)) {
    filePath = path.join(remoteDir, 'manifest.webmanifest');
  } else if (urlPath === '/' || urlPath === '/index.html' || urlPath === '/remote' || urlPath === '/remote/') {
    filePath = path.join(remoteDir, 'index.html');
  } else if (urlPath.startsWith('/static/')) {
    const assetName = urlPath.slice('/static/'.length);
    const candidate1 = path.join(remoteDir, assetName);
    const candidate2 = path.join(__dirname, 'docs', 'remote', 'static', assetName);
    filePath = fs.existsSync(candidate1) ? candidate1 : candidate2;
  } else if (urlPath === '/docs' || urlPath === '/docs/') {
    filePath = path.join(__dirname, 'docs', 'index.html');
  } else {
    const candidateRemote = path.join(remoteDir, urlPath.replace(/^\/+/, ''));
    const candidateDocs = path.join(__dirname, 'docs', urlPath.replace(/^\/+/, ''));
    filePath = fs.existsSync(candidateRemote) ? candidateRemote : candidateDocs;
  }

  const headOnly = req.method === 'HEAD';
  fs.stat(filePath, (err, stats) => {
    if (!err && stats.isDirectory()) {
      filePath = path.join(filePath, 'index.html');
    }
    fs.readFile(filePath, (readErr, content) => {
      if (readErr) {
        if (/\.(png|jpg|jpeg|webp|ico|svg|webmanifest|json)$/i.test(urlPath)) {
          res.writeHead(404, { 'Content-Type': 'text/plain; charset=utf-8' });
          res.end(headOnly ? undefined : 'Not found');
          return;
        }
        const fallback = path.join(remoteDir, 'index.html');
        fs.readFile(fallback, (fbErr, fbContent) => {
          if (fbErr) {
            res.writeHead(404, { 'Content-Type': 'text/plain; charset=utf-8' });
            res.end(headOnly ? undefined : 'Not found');
            return;
          }
          res.writeHead(200, { 'Content-Type': 'text/html; charset=utf-8', 'Content-Length': fbContent.length });
          res.end(headOnly ? undefined : fbContent);
        });
        return;
      }
      const ext = path.extname(filePath).toLowerCase();
      res.writeHead(200, {
        'Content-Type': MIME_TYPES[ext] || 'application/octet-stream',
        'Content-Length': content.length,
        'Cache-Control': ext === '.png' ? 'public, max-age=86400' : 'no-cache'
      });
      res.end(headOnly ? undefined : content);
    });
  });
});

server.listen(PORT, '0.0.0.0', () => {
  console.log(`CineTV server listening on http://0.0.0.0:${PORT}`);
});
