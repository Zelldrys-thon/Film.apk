const express = require('express');
const cors = require('cors');
const axios = require('axios');
const { scrapeLK21 } = require('./scrapers/lk21Scraper');
const { resolveEmbedStreams } = require('./scrapers/embedResolver');
const analyticsRoutes = require('./analytics/routes');

const app = express();
const PORT = process.env.PORT || 3000;

// In-memory TTL Cache untuk mempercepat pengambilan stream & subtitle secara instan
const streamCache = new Map();
const subtitleCache = new Map();
const STREAM_CACHE_TTL_MS = 30 * 60 * 1000; // 30 menit
const SUBTITLE_CACHE_TTL_MS = 60 * 60 * 1000; // 60 menit

function getFromCache(cacheMap, key) {
  const entry = cacheMap.get(key);
  if (!entry) return null;
  if (Date.now() > entry.expiresAt) {
    cacheMap.delete(key);
    return null;
  }
  return entry.data;
}

function saveToCache(cacheMap, key, data, ttlMs, maxSize = 200) {
  if (cacheMap.size >= maxSize) {
    const oldestKey = cacheMap.keys().next().value;
    if (oldestKey) cacheMap.delete(oldestKey);
  }
  cacheMap.set(key, { data, expiresAt: Date.now() + ttlMs });
}

app.use(cors());
app.use(express.json());

// Pasang rute Analytics & Dashboard Developer
app.use(analyticsRoutes);

// Endpoint Health Check
app.get('/health', (req, res) => {
  res.json({
    status: 'ok',
    service: 'Film APK Streaming Backend Scraper',
    timestamp: new Date().toISOString()
  });
});

// Endpoint Utama: Pencarian & Ekstraksi Video Stream
app.get('/api/stream', async (req, res) => {
  const { title, year, tmdb_id } = req.query;

  if (!title && !tmdb_id) {
    return res.status(400).json({
      success: false,
      message: 'Parameter "title" atau "tmdb_id" wajib disertakan.'
    });
  }

  const cacheKey = `${tmdb_id || ''}_${(title || '').toLowerCase()}_${year || ''}`;
  const cached = getFromCache(streamCache, cacheKey);
  if (cached) {
    return res.json({ ...cached, cached: true });
  }

  console.log(`[API /api/stream] Request masuk untuk: "${title}" (Tahun: ${year}, TMDB ID: ${tmdb_id})`);

  let lk21Result = null;

  // 1. Coba scraping ke mirror LK21 secara paralel (dibatasi ketat 2.8 detik di scraper)
  if (title) {
    try {
      lk21Result = await scrapeLK21(title, year);
    } catch (e) {
      console.warn(`[Scraper Warning] Gagal scraping LK21: ${e.message}`);
    }
  }

  // 2. Siapkan fallback embed servers
  const fallbackResult = resolveEmbedStreams(tmdb_id, title, year);

  // 3. Gabungkan server jika LK21 berhasil, atau gunakan fallback jika LK21 gagal/diblokir
  let payload;
  if (lk21Result && lk21Result.success && lk21Result.servers.length > 0) {
    const allServers = [
      ...fallbackResult.servers,
      ...lk21Result.servers
    ];

    payload = {
      success: true,
      source: 'TMDB + LK21',
      title: lk21Result.movieTitle || title,
      year: year || null,
      primaryStreamUrl: allServers[0].url,
      primaryStreamType: allServers[0].type,
      servers: allServers
    };
  } else {
    payload = {
      success: fallbackResult.success,
      source: 'TMDB Stream Resolver',
      title: title || 'Film Bioskop',
      year: year || null,
      primaryStreamUrl: fallbackResult.primaryStreamUrl,
      primaryStreamType: fallbackResult.primaryStreamType,
      servers: fallbackResult.servers
    };
  }

  if (payload.success && payload.servers.length > 0) {
    saveToCache(streamCache, cacheKey, payload, STREAM_CACHE_TTL_MS);
  }
  return res.json(payload);
});

// Endpoint Tambahan: Resolusi & Proxy Subtitle Film
app.get('/api/subtitles', async (req, res) => {
  const { tmdb_id, imdb_id, title } = req.query;

  if (!tmdb_id && !imdb_id) {
    return res.status(400).json({
      success: false,
      message: 'Parameter "tmdb_id" atau "imdb_id" wajib disertakan.'
    });
  }

  let resolvedImdbId = imdb_id;

  // Jika hanya ada tmdb_id, ambil imdb_id dari TMDB API
  if (!resolvedImdbId && tmdb_id) {
    try {
      const tmdbRes = await axios.get(`https://api.themoviedb.org/3/movie/${tmdb_id}?api_key=e9e9d8da18ae29fc430845952232787c`, { timeout: 5000 });
      resolvedImdbId = tmdbRes.data && tmdbRes.data.imdb_id;
    } catch (_) {}
  }

  if (!resolvedImdbId) {
    return res.json({
      success: false,
      subtitles: [],
      message: 'IMDb ID tidak ditemukan untuk film ini.'
    });
  }

  try {
    const subRes = await axios.get(`https://opensubtitles-v3.strem.io/subtitles/movie/${resolvedImdbId}.json`, {
      headers: { 'User-Agent': 'Film-Backend-Proxy' },
      timeout: 8000
    });

    const rawSubs = (subRes.data && subRes.data.subtitles) || [];
    const validSubs = rawSubs
      .filter(s => (s.season == null || s.season === 0) && (s.episode == null || s.episode === 0) && s.url)
      .map(s => {
        const langCode = s.lang === 'ind' ? 'id' : s.lang === 'eng' ? 'en' : (s.lang || 'id');
        const displayLang = langCode === 'id' ? 'Bahasa Indonesia' : langCode === 'en' ? 'English' : langCode;
        return {
          id: String(s.id),
          language: langCode,
          displayLanguage: displayLang,
          url: s.url,
          format: s.subtitleFileName && s.subtitleFileName.endsWith('.vtt') ? 'vtt' : 'srt',
          fileName: s.subtitleFileName
        };
      });

    return res.json({
      success: validSubs.length > 0,
      subtitles: validSubs,
      message: validSubs.length > 0 ? null : 'Subtitle tidak tersedia untuk film ini'
    });
  } catch (err) {
    return res.json({
      success: false,
      subtitles: [],
      message: `Gagal memuat subtitle: ${err.message}`
    });
  }
});

app.listen(PORT, '0.0.0.0', () => {
  console.log(`====================================================`);
  console.log(`🚀 Film APK Backend Scraper berjalan di http://0.0.0.0:${PORT}`);
  console.log(`- Health check: http://localhost:${PORT}/health`);
  console.log(`- Stream API: http://localhost:${PORT}/api/stream?title=Dune&year=2024&tmdb_id=693134`);
  console.log(`- Subtitle API: http://localhost:${PORT}/api/subtitles?tmdb_id=693134`);
  console.log(`- Developer Dashboard: http://localhost:${PORT}/developer`);
  console.log(`====================================================`);
});
