/**
 * Fallback Embed Stream Resolver
 * Memberikan server cadangan berbasis TMDB ID jika LK21 sedang terblokir Kominfo / Cloudflare
 */
function resolveEmbedStreams(tmdbId, title, year) {
  const servers = [];

  if (tmdbId) {
    // 1. VidLink Pro - Server modern, cepat, multi-resolusi & multi-subtitle
    servers.push({
      name: 'Server 1 (VidLink Pro HD)',
      url: `https://vidlink.pro/movie/${tmdbId}`,
      type: 'embed'
    });

    // 2. VidSrc VIP - Server streaming global terpercaya
    servers.push({
      name: 'Server 2 (VidSrc VIP Server)',
      url: `https://vidsrc.pm/embed/movie/${tmdbId}`,
      type: 'embed'
    });

    // 3. AutoEmbed Fast - Server cepat tanpa buffering lama
    servers.push({
      name: 'Server 3 (AutoEmbed Fast Stream)',
      url: `https://autoembed.co/movie/tmdb/${tmdbId}`,
      type: 'embed'
    });

    // 4. MultiEmbed Cinema - Server agregator multi-link
    servers.push({
      name: 'Server 4 (MultiEmbed Cinema)',
      url: `https://multiembed.mov/?video_id=${tmdbId}&tmdb=1`,
      type: 'embed'
    });

    // 5. 2Embed Cinema
    servers.push({
      name: 'Server 5 (2Embed Stream VIP)',
      url: `https://www.2embed.cc/embed/${tmdbId}`,
      type: 'embed'
    });
  }

  return {
    success: servers.length > 0,
    source: 'Dynamic Stream Resolver (TMDB Synced)',
    movieTitle: title || 'Film Bioskop',
    primaryStreamUrl: servers.length > 0 ? servers[0].url : '',
    primaryStreamType: 'embed',
    servers: servers
  };
}

module.exports = { resolveEmbedStreams };
