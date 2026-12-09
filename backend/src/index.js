const express = require('express');
const http = require('http');
const path = require('path');
const cors = require('cors');
const axios = require('axios');
const analyticsRoutes = require('./analytics/routes');
const { attachWatchPartySocket } = require('./watchparty/socketServer');

const app = express();
const PORT = process.env.PORT || 3000;

const OMEGATECH_BASE_URL = 'https://api.omegatech.app/api/movie/MovieBox-pro';
const OMEGATECH_TIMEOUT_MS = 12000;

// In-memory TTL Cache untuk mempercepat respons stream & subtitle
const streamCache = new Map();
const STREAM_CACHE_TTL_MS = 15 * 60 * 1000; // 15 menit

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

function formatByteSize(rawSize) {
  const bytes = Number(rawSize);
  if (!Number.isFinite(bytes) || bytes <= 0) return '';
  const mb = bytes / (1024 * 1024);
  const gb = mb / 1024;
  if (gb >= 1) return `${gb.toFixed(2)} GB`;
  if (mb >= 1) return `${mb.toFixed(1)} MB`;
  return `${Math.max(1, Math.round(bytes / 1024))} KB`;
}

app.use(cors());
app.use(express.json({ limit: '4mb' }));

// Pasang rute Analytics, VIP Licensing & Dashboard Developer
app.use(analyticsRoutes);

// Endpoint Health Check
app.get('/health', (req, res) => {
  res.json({
    status: 'ok',
    service: 'CinemaHub Backend (OmegaTech MovieBox-pro + Analytics & VIP)',
    timestamp: new Date().toISOString()
  });
});

// Endpoint Stream & Download Eksklusif OmegaTech MovieBox-pro
app.get('/api/stream', async (req, res) => {
  const subjectId = String(req.query.subjectId || '').trim();
  const detailPath = String(req.query.detailPath || '').trim();
  const se = parseInt(req.query.se, 10) || 0;
  const ep = parseInt(req.query.ep, 10) || 0;

  if (!subjectId || !detailPath) {
    return res.status(400).json({
      success: false,
      statusCode: 400,
      message: 'Parameter "subjectId" dan "detailPath" wajib disertakan.'
    });
  }

  const cacheKey = `${subjectId}_${detailPath}_s${se}_e${ep}`;
  const cached = getFromCache(streamCache, cacheKey);
  if (cached) {
    return res.json({ ...cached, cached: true });
  }

  try {
    let response = await axios.get(OMEGATECH_BASE_URL, {
      params: { action: 'download', subjectId, detailPath, se, ep },
      timeout: OMEGATECH_TIMEOUT_MS,
      validateStatus: () => true
    });

    let data = response.data || {};
    const hasInitialStreams = response.status === 200 && data.success === true && data.statusCode === 200 &&
      ((Array.isArray(data.qualities) && data.qualities.length > 0) ||
       (Array.isArray(data.availableStreams) && data.availableStreams.length > 0) ||
       Boolean(data.bestQualityUrl));

    if (!hasInitialStreams) {
      const srcRes = await axios.get(OMEGATECH_BASE_URL, {
        params: { action: 'sources', subjectId, detailPath, se, ep },
        timeout: OMEGATECH_TIMEOUT_MS,
        validateStatus: () => true
      });
      if (srcRes.status === 200 && srcRes.data && srcRes.data.success === true) {
        response = srcRes;
        data = srcRes.data;
      }
    }

    if (response.status !== 200 || data.success !== true || data.statusCode !== 200) {
      return res.status(response.status >= 400 ? response.status : 502).json({
        success: false,
        statusCode: data.statusCode || response.status,
        message: data.error || data.message || 'Sumber video OmegaTech tidak tersedia.'
      });
    }

    const rawQualities = Array.isArray(data.qualities) && data.qualities.length > 0
      ? data.qualities
      : Array.isArray(data.availableStreams)
        ? data.availableStreams
        : [];

    const parseResInt = (rawRes, rawQ) => {
      const m1 = String(rawRes || '').match(/(\d{3,4})/);
      if (m1) return parseInt(m1[1], 10);
      const m2 = String(rawQ || '').match(/(\d{3,4})/);
      return m2 ? parseInt(m2[1], 10) : 720;
    };

    const qualities = rawQualities
      .filter(q => q && (q.directUrl || q.streamUrl || q.url))
      .map(q => {
        const resInt = parseResInt(q.resolution, q.quality);
        return {
          quality: q.quality || `${resInt}p`,
          resolution: resInt,
          format: q.format || 'mp4',
          size: q.size || null,
          readableSize: formatByteSize(q.size),
          streamUrl: q.streamUrl || q.url || q.directUrl,
          downloadUrl: q.downloadUrl || q.streamUrl || q.url || q.directUrl,
          directUrl: q.directUrl || null
        };
      });

    const payload = {
      success: qualities.length > 0 || Boolean(data.bestQualityUrl),
      statusCode: 200,
      source: data.source || 'proxy.omegatech.app',
      subjectId,
      detailPath,
      season: se,
      episode: ep,
      isMovie: Boolean(data.isMovie),
      qualities,
      bestQuality: data.bestQuality || qualities[0] || null,
      bestQualityUrl: data.bestQualityUrl || (qualities[0] && qualities[0].streamUrl) || null,
      subtitles: Array.isArray(data.subtitles) ? data.subtitles : [],
      audioTracks: Array.isArray(data.audioTracks) ? data.audioTracks : []
    };

    if (payload.success) {
      saveToCache(streamCache, cacheKey, payload, STREAM_CACHE_TTL_MS);
    }
    return res.json(payload);
  } catch (err) {
    return res.status(504).json({
      success: false,
      statusCode: 504,
      message: `Gagal menghubungi OmegaTech MovieBox-pro: ${err.message}`
    });
  }
});

// Endpoint Halaman Watch Party
app.get('/watch-party', (req, res) => {
  res.sendFile(path.join(__dirname, 'analytics/public/watchparty.html'));
});

// Endpoint Proxy Subtitle Cadangan (OpenSubtitles)
app.get('/api/subtitles', async (req, res) => {
  const { imdb_id } = req.query;
  if (!imdb_id) {
    return res.json({ success: false, subtitles: [], message: 'imdb_id tidak disertakan.' });
  }

  try {
    const subRes = await axios.get(`https://opensubtitles-v3.strem.io/subtitles/movie/${imdb_id}.json`, {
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

const server = http.createServer(app);
if (require.main === module) {
  attachWatchPartySocket(server);
  server.listen(PORT, '0.0.0.0', () => {
    console.log(`====================================================`);
    console.log(`🚀 CinemaHub Backend berjalan di http://0.0.0.0:${PORT}`);
    console.log(`- Health check: http://localhost:${PORT}/health`);
    console.log(`- Stream API (OmegaTech): http://localhost:${PORT}/api/stream?subjectId=...&detailPath=...&se=0&ep=0`);
    console.log(`- Watch Party (Socket.IO): http://localhost:${PORT}/watch-party`);
    console.log(`- Developer Dashboard: http://localhost:${PORT}/developer`);
    console.log(`====================================================`);
  });
}

module.exports = app;
