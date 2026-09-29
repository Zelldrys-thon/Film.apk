/**
 * Fallback Embed Stream Resolver
 * Memberikan server cadangan berbasis TMDB ID jika LK21 sedang terblokir Kominfo / Cloudflare
 */
function resolveEmbedStreams(tmdbId, title, year) {
  const servers = [];

  if (tmdbId) {
    servers.push({
      name: 'Server 1 (MultiEmbed Ultra HD)',
      url: `https://multiembed.mov/?video_id=${tmdbId}&tmdb=1`,
      type: 'embed'
    });

    servers.push({
      name: 'Server 2 (VidSrc Stream VIP)',
      url: `https://vidsrc.to/embed/movie/${tmdbId}`,
      type: 'embed'
    });

    servers.push({
      name: 'Server 3 (2Embed Fast)',
      url: `https://www.2embed.cc/embed/${tmdbId}`,
      type: 'embed'
    });

    servers.push({
      name: 'Server 4 (AutoEmbed Pro)',
      url: `https://player.autoembed.cc/embed/movie/${tmdbId}`,
      type: 'embed'
    });
  }

  // Sample HLS testing stream (Big Buck Bunny) jika ingin menguji direct stream
  servers.push({
    name: 'Server 5 (Demo Test HLS Stream)',
    url: 'https://test-streams.mux.dev/x36xhzz/x36xhzz.m3u8',
    type: 'hls'
  });

  return {
    success: true,
    source: 'EmbedResolver',
    movieTitle: title || 'Film Bioskop',
    primaryStreamUrl: servers[0].url,
    servers: servers
  };
}

module.exports = { resolveEmbedStreams };
