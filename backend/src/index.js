const express = require('express');
const cors = require('cors');
const { scrapeLK21 } = require('./scrapers/lk21Scraper');
const { resolveEmbedStreams } = require('./scrapers/embedResolver');

const app = express();
const PORT = process.env.PORT || 3000;

app.use(cors());
app.use(express.json());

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

  console.log(`[API /api/stream] Request masuk untuk: "${title}" (Tahun: ${year}, TMDB ID: ${tmdb_id})`);

  let lk21Result = null;

  // 1. Coba scraping ke mirror LK21 terlebih dahulu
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
  if (lk21Result && lk21Result.success && lk21Result.servers.length > 0) {
    // Prioritaskan direct streams (HLS/MP4) untuk ExoPlayer native playback
    const nativeStreams = fallbackResult.servers.filter(s => s.type !== 'embed');
    const embedStreams = [
      ...lk21Result.servers,
      ...fallbackResult.servers.filter(s => s.type === 'embed')
    ];
    const allServers = [...nativeStreams, ...embedStreams];

    return res.json({
      success: true,
      source: 'Direct Stream + LK21',
      title: lk21Result.movieTitle || title,
      year: year || null,
      primaryStreamUrl: allServers[0].url,
      primaryStreamType: allServers[0].type,
      servers: allServers
    });
  } else {
    // Fallback murni
    return res.json({
      success: true,
      source: 'Embed Fallback (LK21 Terblokir/Tidak Ada)',
      title: title || 'Film Bioskop',
      year: year || null,
      primaryStreamUrl: fallbackResult.primaryStreamUrl,
      primaryStreamType: fallbackResult.servers[0].type,
      servers: fallbackResult.servers
    });
  }
});

app.listen(PORT, '0.0.0.0', () => {
  console.log(`====================================================`);
  console.log(`🚀 Film APK Backend Scraper berjalan di http://0.0.0.0:${PORT}`);
  console.log(`- Health check: http://localhost:${PORT}/health`);
  console.log(`- Stream API: http://localhost:${PORT}/api/stream?title=Dune&year=2024&tmdb_id=693134`);
  console.log(`====================================================`);
});
