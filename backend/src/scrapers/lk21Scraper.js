const axios = require('axios');
const cheerio = require('cheerio');

// Daftar mirror domain LK21/Dunia21 yang sering aktif atau berganti
const LK21_MIRRORS = [
  'https://tv.lk21official.my',
  'https://lk21official.cx',
  'https://lk21.lat',
  'https://layarkaca21.uno',
  'https://tv2.lk21official.cx'
];

const USER_AGENT = 'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/122.0.0.0 Safari/537.36';

/**
 * Membersihkan judul untuk pencarian URL yang lebih akurat
 */
function cleanTitle(title) {
  return title
    .replace(/[:\-–—]/g, ' ')
    .replace(/[^\w\s]/gi, '')
    .replace(/\s+/g, ' ')
    .trim();
}

/**
 * Mencari film di LK21 dan mengekstrak link stream / embed player
 */
async function scrapeLK21(title, year) {
  const query = cleanTitle(title);
  console.log(`[LK21 Scraper] Mencari: "${query}" (Tahun: ${year || 'Semua'})...`);

  for (const mirror of LK21_MIRRORS) {
    try {
      const searchUrl = `${mirror}/?s=${encodeURIComponent(query)}`;
      console.log(`[LK21 Scraper] Mencoba mirror: ${searchUrl}`);

      const response = await axios.get(searchUrl, {
        headers: {
          'User-Agent': USER_AGENT,
          'Accept': 'text/html,application/xhtml+xml,application/xml;q=0.9,image/webp,*/*;q=0.8',
          'Accept-Language': 'id-ID,id;q=0.9,en-US;q=0.8,en;q=0.7',
          'Referer': mirror
        },
        timeout: 3500
      });

      const $ = cheerio.load(response.data);
      const searchResults = [];

      // Parsing hasil pencarian LK21
      $('.search-item, article.item, .gallery-item, .film-item').each((_, el) => {
        const item = $(el);
        const titleText = item.find('h2, .entry-title, .title, h3').text().trim();
        const movieUrl = item.find('a').first().attr('href');
        const yearText = item.find('.year, .date, span.year').text().trim();

        if (titleText && movieUrl) {
          searchResults.push({
            title: titleText,
            url: movieUrl,
            year: yearText
          });
        }
      });

      console.log(`[LK21 Scraper] Ditemukan ${searchResults.length} hasil dari ${mirror}`);

      if (searchResults.length > 0) {
        // Cari hasil yang paling cocok berdasarkan judul dan tahun
        let matched = searchResults.find(r => {
          const normTitle = r.title.toLowerCase();
          const target = query.toLowerCase();
          const matchTitle = normTitle.includes(target) || target.includes(normTitle);
          const matchYear = year ? r.year.includes(String(year)) || normTitle.includes(String(year)) : true;
          return matchTitle && matchYear;
        }) || searchResults[0];

        console.log(`[LK21 Scraper] Mencocokkan: "${matched.title}" -> ${matched.url}`);

        // Ambil halaman detail film untuk mengekstrak iframe embed
        const detailRes = await axios.get(matched.url, {
          headers: { 'User-Agent': USER_AGENT, 'Referer': mirror },
          timeout: 8000
        });

        const detail$ = cheerio.load(detailRes.data);
        const servers = [];

        // Ekstraksi iframe player
        detail$('iframe').each((_, iframe) => {
          let src = detail$(iframe).attr('src') || detail$(iframe).attr('data-src');
          if (src && !src.includes('ads') && !src.includes('google') && !src.includes('facebook')) {
            if (src.startsWith('//')) src = 'https:' + src;
            servers.push({
              name: `Server LK21 (Embed ${servers.length + 1})`,
              url: src,
              type: 'embed'
            });
          }
        });

        // Ekstraksi link server alternatif (Fembed, Streamwish, Filelions, dll)
        detail$('a.btn-watch, a.btn-stream, .player-option a, ul.nav-tabs a').each((_, a) => {
          let href = detail$(a).attr('href') || detail$(a).attr('data-url');
          const serverName = detail$(a).text().trim() || `Server ${servers.length + 1}`;
          if (href && (href.startsWith('http') || href.startsWith('//'))) {
            if (href.startsWith('//')) href = 'https:' + href;
            servers.push({
              name: `Server ${serverName}`,
              url: href,
              type: 'embed'
            });
          }
        });

        if (servers.length > 0) {
          return {
            success: true,
            source: 'LK21',
            movieTitle: matched.title,
            movieUrl: matched.url,
            primaryStreamUrl: servers[0].url,
            servers: servers
          };
        }
      }
    } catch (err) {
      console.warn(`[LK21 Scraper] Mirror ${mirror} gagal: ${err.message}`);
    }
  }

  return { success: false, message: 'Film tidak ditemukan di mirror LK21 yang aktif' };
}

module.exports = { scrapeLK21 };
