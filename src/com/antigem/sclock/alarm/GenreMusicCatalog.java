package com.antigem.sclock.alarm;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.provider.MediaStore;

import com.antigem.sclock.R;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Pattern;

public class GenreMusicCatalog {
    public static final String SIMPMUSIC_PKG = "com.maxrave.simpmusic";

    private static final String PREFS_HISTORY = "sclock_music_history";
    private static final String KEY_RECENT_TRACKS = "recent_tracks";
    private static final String KEY_RECENT_QUERIES = "recent_queries";
    private static final String KEY_LAST_DEBUG = "last_pick_debug";
    private static final String KEY_CACHE_PREFIX = "cached_pool_";
    private static final String KEY_CACHE_TS_PREFIX = "cached_ts_";
    private static final int MAX_RECENT_TRACKS = 50;
    private static final int MAX_RECENT_QUERIES = 6;
    private static final int MAX_CACHED_PER_GENRE = 45;
    private static final long CACHE_REFRESH_MIN_INTERVAL_MS = 10 * 60 * 1000L;

    private static final ExecutorService CACHE_EXEC = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "sclock-music-cache");
        t.setDaemon(true);
        return t;
    });

    private static final String YTM_SEARCH_URL = "https://music.youtube.com/youtubei/v1/search?prettyPrint=false";
    private static final String YTM_SONGS_FILTER = "EgWKAQIIAWoMEAMQBBAJEAoQBRAV";

    private static final SecureRandom RNG = new SecureRandom();
    private static final Pattern VALID_VID_PAT = Pattern.compile("^[A-Za-z0-9_-]{11}$");
    private static final Object HISTORY_LOCK = new Object();

    // In-memory mirror when Context is null
    private static final List<String> MEM_RECENT_TRACKS = new ArrayList<>();
    private static final List<String> MEM_RECENT_QUERIES = new ArrayList<>();

    private static final String[] JUNK_TITLE_TOKENS = {
            "top 10", "топ 10", "compilation", "подборка", "interview", "интервью",
            "reaction", "реакция", "type beat", "snippet", "сниппет",
            "1 hour", "full album", "podcast", "explained", "did #",
            "official audio", "official video", "music video", "lyrics",
            "slowed", "sped up", "reverb", "nightcore"
    };

    public static class GenreInfo {
        public final String id;
        public final int titleResId;
        public final String fallbackTitle;
        public final String customRaw;
        public final List<String> trackIds;
        public final List<String> searchQueries;

        public GenreInfo(String id, int titleResId, String fallbackTitle, String customRaw, List<String> trackIds, List<String> queries) {
            this.id = id;
            this.titleResId = titleResId;
            this.fallbackTitle = fallbackTitle;
            this.customRaw = customRaw;
            this.trackIds = trackIds;
            this.searchQueries = queries;
        }

        public String getDisplayName(Context ctx) {
            if (ctx == null) {
                return customRaw != null ? "Artists: " + customRaw : fallbackTitle;
            }
            if (customRaw != null) {
                return ctx.getString(R.string.genre_custom_prefix, customRaw);
            }
            return titleResId != 0 ? ctx.getString(titleResId) : fallbackTitle;
        }
    }

    private static class SongCandidate {
        final String videoId;
        final String title;
        final String subtitle;

        SongCandidate(String videoId, String title, String subtitle) {
            this.videoId = videoId;
            this.title = title != null ? title : "";
            this.subtitle = subtitle != null ? subtitle : "";
        }
    }

    private static final Map<String, GenreInfo> GENRES = new LinkedHashMap<>();

    static {
        // 44 unique, verified YouTube Music audio IDs across 12 artists (zero duplicates, zero non-songs)
        GENRES.put("hiphop", new GenreInfo("hiphop", R.string.genre_hiphop, "Hip-Hop / Trap", null,
                Arrays.asList(
                        // Playboi Carti
                        "WBM_bJOEdgg", "4xtwjLqdaj0", "mRsebLsMCpk", "b5sXonDoX_I", "0UYNFJr9xgo",
                        // Платина
                        "Tp4SEhJ2xBs", "d5THj6L6nuU", "U9gdNxK1khk", "1T5bVGakQzs", "tqt_XBbgoGc",
                        // Young Thug
                        "92KEMb3h6Vs", "O1MFY-c6KXg", "qouA-xzhYZo", "p4iSDgSRaRg",
                        // Yeat
                        "w1GBTgxIvcY", "0CxacijBc8s", "UcPcH3k07jo", "6qaFTDYUS30",
                        // Ken Carson
                        "KavaUJxnNVU", "qZq56xfSqLc", "yuV3CYEoIbs",
                        // Travis Scott
                        "NQbkGDoD7B0", "e74FMh7wEy4", "2nR1zrNzgcY", "4Lk6xbu-W2w",
                        // Kai Angel
                        "cYIf9_bdx-w", "AiI1VjmXKeo", "TKExNq8dtw0",
                        // 9mice
                        "7d50-HDUUJc", "bE-OHkgouuA", "4udajjo_Xoc",
                        // Big Baby Tape
                        "a3ed7JB2Ils", "tSLQTfsmrkY", "wTK-zPdaENk", "G9AG8shrvrM",
                        // Future
                        "JQcmaM4t_Tw", "j3OzH8URrng", "Rr1Cdli5nE8",
                        // Destroy Lonely
                        "kUFsOYkTsAE", "D-Gxpsg5X1k", "fzhBdSRgln4",
                        // Don Toliver
                        "N1cL8kc-YQg", "XL-K00W7lfI", "cUdA40kee6A"
                ),
                Arrays.asList(
                        "Playboi Carti",
                        "Платина",
                        "Young Thug",
                        "Yeat",
                        "Ken Carson",
                        "Travis Scott",
                        "Kai Angel",
                        "9mice",
                        "Big Baby Tape",
                        "Future",
                        "Destroy Lonely",
                        "Don Toliver"
                )));

        GENRES.put("lofi", new GenreInfo("lofi", R.string.genre_lofi, "Lo-Fi / Chill", null,
                Arrays.asList("5yx6BWlEVcY", "rFZHOHl-L8A", "CLeZyIID9Bo", "4t4AQ15yj1M", "S_MOd40zlYU", "jfKfPfyJRdk"),
                Arrays.asList("lofi hip hop", "chillhop beats", "Nujabes", "Jinsang lofi")));

        GENRES.put("pop", new GenreInfo("pop", R.string.genre_pop, "Pop / Energetic", null,
                Arrays.asList("fHI8X4OXluQ", "XXYlFuWEuKI", "4NRXx6U8ABQ", "TUVcZfQe-Kw", "WHuBW3qKm9g", "N000qglmmY0"),
                Arrays.asList("The Weeknd", "Dua Lipa", "Billie Eilish", "SZA", "Bruno Mars")));

        GENRES.put("electronic", new GenreInfo("electronic", R.string.genre_electronic, "Electronic / EDM", null,
                Arrays.asList("6MAzUT1YhWE", "l4UkYBr1NnA", "neRduvq83X4", "93ASUImTedo", "YT5Kk9YX7ks", "nBsltqimKII", "Z92JGegBYm0"),
                Arrays.asList("Fred again", "Disclosure", "Calvin Harris", "RUFUS DU SOL", "Kaytranada")));

        GENRES.put("phonk", new GenreInfo("phonk", R.string.genre_phonk, "Phonk / Drive", null,
                Arrays.asList("qWg2ADHExzk", "jMId1dGEiak", "URhQ9iJHIsU", "PTZgxW_3LIQ", "Rj4RfirEoQQ"),
                Arrays.asList("KORDHELL", "INTERWORLD phonk", "PlayaPhonk", "DVRST", "MoonDeity")));

        GENRES.put("rock", new GenreInfo("rock", R.string.genre_rock, "Rock / Alternative", null,
                Arrays.asList("kXYiU_JCYtU", "8qJcbeO3Ajs", "7i4s-NXfkPk", "bpOSxM0rNPM", "cX9kwfkHIcM", "pqrUQrAcfo4"),
                Arrays.asList("Linkin Park", "Arctic Monkeys", "Deftones", "Nirvana", "Radiohead")));

        GENRES.put("jazz", new GenreInfo("jazz", R.string.genre_jazz, "Jazz / Lounge", null,
                Arrays.asList("yzlV5VVfjnE", "jCoZEbsoYh4", "uj-fZfscY9Y", "Dx5qFachd3A"),
                Arrays.asList("Bill Evans", "Miles Davis", "Chet Baker", "Robert Glasper")));

        GENRES.put("classical", new GenreInfo("classical", R.string.genre_classical, "Classical / Piano", null,
                Arrays.asList("sR2W2scFS4Y", "VUCI-1vIbUo", "eUDVUZZyA0M"),
                Arrays.asList("Ludovico Einaudi", "Max Richter", "Hans Zimmer", "Chopin nocturne")));

        GENRES.put("random", new GenreInfo("random", R.string.genre_random, "Any random genre", null,
                new ArrayList<>(),
                Arrays.asList("Playboi Carti", "Платина", "The Weeknd", "Fred again", "DVRST", "Arctic Monkeys", "lofi hip hop")));
    }

    public static List<GenreInfo> allGenres() {
        return new ArrayList<>(GENRES.values());
    }

    public static GenreInfo getGenre(String id) {
        if (id == null) return GENRES.get("hiphop");
        if (id.startsWith("custom:")) {
            String raw = id.substring("custom:".length()).trim();
            List<String> queries = new ArrayList<>();
            for (String part : raw.split("[,;]+")) {
                String t = part.trim();
                if (!t.isEmpty()) queries.add(t);
            }
            if (queries.isEmpty()) queries.add("Playboi Carti");
            return new GenreInfo(id, R.string.genre_custom_prefix, "Artists: " + raw, raw, GENRES.get("hiphop").trackIds, queries);
        }
        GenreInfo g = GENRES.get(id.toLowerCase(Locale.US));
        return g != null ? g : GENRES.get("hiphop");
    }

    public static String pickStaticUrl(String genreId) {
        return pickStaticUrl(null, genreId);
    }

    public static String pickStaticUrl(Context ctx, String genreId) {
        List<String> pool = new ArrayList<>();
        if ("random".equalsIgnoreCase(genreId)) {
            for (GenreInfo gi : GENRES.values()) {
                if (!gi.trackIds.isEmpty()) pool.addAll(gi.trackIds);
            }
        } else {
            GenreInfo g = getGenre(genreId);
            if (!g.trackIds.isEmpty()) pool.addAll(g.trackIds);
        }
        if (pool.isEmpty()) pool.addAll(GENRES.get("hiphop").trackIds);

        List<String> recent = loadHistory(ctx, KEY_RECENT_TRACKS, MEM_RECENT_TRACKS);
        String chosen = pickIdAvoidingRecent(pool, recent);
        recordHistory(ctx, KEY_RECENT_TRACKS, MEM_RECENT_TRACKS, chosen, MAX_RECENT_TRACKS);
        saveLastDebug(ctx, "static|" + (genreId != null ? genreId : "hiphop") + "|" + chosen);
        return "https://music.youtube.com/watch?v=" + chosen;
    }

    public static String pickDynamicOrStaticUrl(String genreOrUrl) {
        return pickDynamicOrStaticUrl(null, genreOrUrl);
    }

    public static String pickDynamicOrStaticUrl(Context ctx, String genreOrUrl) {
        if (genreOrUrl != null && (genreOrUrl.startsWith("http://") || genreOrUrl.startsWith("https://"))) {
            return genreOrUrl;
        }

        GenreInfo g;
        if ("random".equalsIgnoreCase(genreOrUrl)) {
            List<GenreInfo> concrete = new ArrayList<>();
            for (GenreInfo gi : GENRES.values()) {
                if (!"random".equals(gi.id) && gi.searchQueries != null && !gi.searchQueries.isEmpty()) {
                    concrete.add(gi);
                }
            }
            g = concrete.isEmpty() ? GENRES.get("hiphop") : concrete.get(RNG.nextInt(concrete.size()));
        } else {
            g = getGenre(genreOrUrl);
        }

        List<String> recentTracks = loadHistory(ctx, KEY_RECENT_TRACKS, MEM_RECENT_TRACKS);
        List<String> recentQueries = loadHistory(ctx, KEY_RECENT_QUERIES, MEM_RECENT_QUERIES);
        Set<String> recentTrackSet = new HashSet<>(recentTracks);

        if (g.searchQueries != null && !g.searchQueries.isEmpty()) {
            List<String> triedQueries = new ArrayList<>();
            // Try up to 2 distinct fresh queries if the first fails or returns only already-played songs
            for (int attempt = 0; attempt < 2; attempt++) {
                String q = pickQueryAvoidingRecent(g.searchQueries, recentQueries, triedQueries);
                if (q == null) break;
                triedQueries.add(q);

                List<SongCandidate> songs = queryYtmSongs(q);
                if (songs.isEmpty()) continue;

                List<String> fetchedIds = new ArrayList<>(songs.size());
                for (SongCandidate c : songs) fetchedIds.add(c.videoId);
                mergeIntoCachePool(ctx, cacheKeyFor(genreOrUrl), fetchedIds);

                List<SongCandidate> fresh = new ArrayList<>();
                for (SongCandidate c : songs) {
                    if (!recentTrackSet.contains(c.videoId)) {
                        fresh.add(c);
                    }
                }
                List<SongCandidate> usable = !fresh.isEmpty() ? fresh : songs;
                // Even if all were in long history, still avoid the very last 10 played tracks if possible
                if (fresh.isEmpty() && recentTracks.size() > 10) {
                    Set<String> lastTen = new HashSet<>(recentTracks.subList(recentTracks.size() - 10, recentTracks.size()));
                    List<SongCandidate> semiFresh = new ArrayList<>();
                    for (SongCandidate c : songs) {
                        if (!lastTen.contains(c.videoId)) semiFresh.add(c);
                    }
                    if (!semiFresh.isEmpty()) usable = semiFresh;
                }

                if (!fresh.isEmpty() || attempt == 1 || g.searchQueries.size() == 1) {
                    SongCandidate chosen = usable.get(RNG.nextInt(usable.size()));
                    recordHistory(ctx, KEY_RECENT_QUERIES, MEM_RECENT_QUERIES, q, MAX_RECENT_QUERIES);
                    recordHistory(ctx, KEY_RECENT_TRACKS, MEM_RECENT_TRACKS, chosen.videoId, MAX_RECENT_TRACKS);
                    saveLastDebug(ctx, "ytm|" + q + "|" + chosen.videoId + "|" + chosen.title + "|" + chosen.subtitle);
                    return "https://music.youtube.com/watch?v=" + chosen.videoId;
                }
            }
        }

        return pickStaticUrl(ctx, genreOrUrl);
    }

    public static String getLastPickDebug(Context ctx) {
        if (ctx == null) return "";
        synchronized (HISTORY_LOCK) {
            return ctx.getSharedPreferences(PREFS_HISTORY, Context.MODE_PRIVATE)
                    .getString(KEY_LAST_DEBUG, "");
        }
    }

    public static boolean hasCachedTracks(Context ctx, String genreOrUrl) {
        if (ctx == null) return false;
        return !loadCachePool(ctx, cacheKeyFor(genreOrUrl)).isEmpty();
    }

    /**
     * Picks a non-repeating SimpMusic URL instantaneously (< 2ms, zero network I/O)
     * from the cached YTM pool + verified static tracks, then refreshes cache asynchronously.
     */
    public static String pickInstantUrl(Context ctx, String genreOrUrl) {
        if (genreOrUrl != null && (genreOrUrl.startsWith("http://") || genreOrUrl.startsWith("https://"))) {
            return genreOrUrl;
        }

        List<String> recentTracks = loadHistory(ctx, KEY_RECENT_TRACKS, MEM_RECENT_TRACKS);
        String cacheKey = cacheKeyFor(genreOrUrl);
        List<String> cached = loadCachePool(ctx, cacheKey);

        Set<String> recentSet = new HashSet<>(recentTracks);
        List<String> freshCached = new ArrayList<>();
        for (String id : cached) {
            if (!recentSet.contains(id)) {
                freshCached.add(id);
            }
        }

        String chosen;
        String source;
        if (!freshCached.isEmpty()) {
            chosen = freshCached.get(RNG.nextInt(freshCached.size()));
            source = "cache";
        } else {
            List<String> combined = new ArrayList<>(cached);
            if ("random".equalsIgnoreCase(genreOrUrl)) {
                for (GenreInfo gi : GENRES.values()) {
                    if (!gi.trackIds.isEmpty()) combined.addAll(gi.trackIds);
                }
            } else {
                GenreInfo g = getGenre(genreOrUrl);
                if (!g.trackIds.isEmpty()) combined.addAll(g.trackIds);
            }
            if (combined.isEmpty()) {
                combined.addAll(GENRES.get("hiphop").trackIds);
            }
            chosen = pickIdAvoidingRecent(combined, recentTracks);
            source = cached.contains(chosen) ? "cache" : "static";
        }

        recordHistory(ctx, KEY_RECENT_TRACKS, MEM_RECENT_TRACKS, chosen, MAX_RECENT_TRACKS);
        saveLastDebug(ctx, source + "|" + (genreOrUrl != null ? genreOrUrl : "hiphop") + "|" + chosen + "|pool=" + cached.size());

        if (ctx != null) {
            refreshGenreCacheAsync(ctx, genreOrUrl, true);
        }
        return "https://music.youtube.com/watch?v=" + chosen;
    }

    /**
     * Refreshes the cached YTM song pool for a genre on a background thread.
     */
    public static void refreshGenreCacheAsync(Context ctx, String genreOrUrl, boolean force) {
        if (ctx == null) return;
        if (genreOrUrl != null && (genreOrUrl.startsWith("http://") || genreOrUrl.startsWith("https://"))) {
            return;
        }
        final Context appCtx = ctx.getApplicationContext() != null ? ctx.getApplicationContext() : ctx;
        final String cacheKey = cacheKeyFor(genreOrUrl);

        if (!force) {
            long lastTs;
            synchronized (HISTORY_LOCK) {
                lastTs = appCtx.getSharedPreferences(PREFS_HISTORY, Context.MODE_PRIVATE)
                        .getLong(KEY_CACHE_TS_PREFIX + cacheKey, 0L);
            }
            int poolSize = loadCachePool(appCtx, cacheKey).size();
            if (poolSize >= 15 && (System.currentTimeMillis() - lastTs) < CACHE_REFRESH_MIN_INTERVAL_MS) {
                return;
            }
        }

        CACHE_EXEC.execute(() -> {
            try {
                GenreInfo g;
                if ("random".equalsIgnoreCase(genreOrUrl)) {
                    List<GenreInfo> concrete = new ArrayList<>();
                    for (GenreInfo gi : GENRES.values()) {
                        if (!"random".equals(gi.id) && gi.searchQueries != null && !gi.searchQueries.isEmpty()) {
                            concrete.add(gi);
                        }
                    }
                    g = concrete.isEmpty() ? GENRES.get("hiphop") : concrete.get(RNG.nextInt(concrete.size()));
                } else {
                    g = getGenre(genreOrUrl);
                }
                if (g.searchQueries == null || g.searchQueries.isEmpty()) return;

                List<String> recentQueries = loadHistory(appCtx, KEY_RECENT_QUERIES, MEM_RECENT_QUERIES);
                List<String> tried = new ArrayList<>();
                List<String> fetchedIds = new ArrayList<>();

                int rounds = Math.min(2, g.searchQueries.size());
                for (int i = 0; i < rounds; i++) {
                    String q = pickQueryAvoidingRecent(g.searchQueries, recentQueries, tried);
                    if (q == null) break;
                    tried.add(q);
                    List<SongCandidate> songs = queryYtmSongs(q);
                    if (!songs.isEmpty()) {
                        recordHistory(appCtx, KEY_RECENT_QUERIES, MEM_RECENT_QUERIES, q, MAX_RECENT_QUERIES);
                        recentQueries.add(q);
                        for (SongCandidate c : songs) {
                            fetchedIds.add(c.videoId);
                        }
                    }
                }
                if (!fetchedIds.isEmpty()) {
                    mergeIntoCachePool(appCtx, cacheKey, fetchedIds);
                }
            } catch (Throwable ignored) {}
        });
    }

    private static String cacheKeyFor(String genreOrUrl) {
        if (genreOrUrl == null || genreOrUrl.trim().isEmpty()) return "hiphop";
        String norm = genreOrUrl.trim().toLowerCase(Locale.US).replaceAll("[^a-z0-9_]+", "_");
        if (norm.isEmpty()) return "hiphop";
        return norm.length() > 48 ? norm.substring(0, 48) : norm;
    }

    private static List<String> loadCachePool(Context ctx, String cacheKey) {
        List<String> out = new ArrayList<>();
        if (ctx == null || cacheKey == null) return out;
        synchronized (HISTORY_LOCK) {
            String raw = ctx.getSharedPreferences(PREFS_HISTORY, Context.MODE_PRIVATE)
                    .getString(KEY_CACHE_PREFIX + cacheKey, "");
            if (raw != null && !raw.isEmpty()) {
                for (String s : raw.split("\n")) {
                    String t = s.trim();
                    if (VALID_VID_PAT.matcher(t).matches()) out.add(t);
                }
            }
        }
        return out;
    }

    private static void mergeIntoCachePool(Context ctx, String cacheKey, List<String> newIds) {
        if (ctx == null || cacheKey == null || newIds == null || newIds.isEmpty()) return;
        synchronized (HISTORY_LOCK) {
            Set<String> merged = new LinkedHashSet<>();
            for (String id : newIds) {
                if (id != null) {
                    String t = id.trim();
                    if (VALID_VID_PAT.matcher(t).matches()) merged.add(t);
                }
            }
            if (merged.isEmpty()) return;
            for (String existing : loadCachePool(ctx, cacheKey)) {
                if (merged.size() >= MAX_CACHED_PER_GENRE) break;
                merged.add(existing);
            }
            StringBuilder sb = new StringBuilder();
            int count = 0;
            for (String id : merged) {
                if (count >= MAX_CACHED_PER_GENRE) break;
                if (count > 0) sb.append('\n');
                sb.append(id);
                count++;
            }
            ctx.getSharedPreferences(PREFS_HISTORY, Context.MODE_PRIVATE)
                    .edit()
                    .putString(KEY_CACHE_PREFIX + cacheKey, sb.toString())
                    .putLong(KEY_CACHE_TS_PREFIX + cacheKey, System.currentTimeMillis())
                    .apply();
        }
    }

    private static String pickQueryAvoidingRecent(List<String> queries, List<String> recentQueries, List<String> excludeNow) {
        if (queries == null || queries.isEmpty()) return null;
        int avoidCount = Math.min(MAX_RECENT_QUERIES, Math.max(0, queries.size() - 1));
        Set<String> avoid = new HashSet<>(excludeNow);
        if (avoidCount > 0 && !recentQueries.isEmpty()) {
            int start = Math.max(0, recentQueries.size() - avoidCount);
            for (int i = start; i < recentQueries.size(); i++) {
                avoid.add(recentQueries.get(i));
            }
        }
        List<String> fresh = new ArrayList<>();
        for (String q : queries) {
            if (!avoid.contains(q)) fresh.add(q);
        }
        if (!fresh.isEmpty()) {
            return fresh.get(RNG.nextInt(fresh.size()));
        }
        List<String> fallback = new ArrayList<>();
        for (String q : queries) {
            if (!excludeNow.contains(q)) fallback.add(q);
        }
        if (fallback.isEmpty()) return null;
        return fallback.get(RNG.nextInt(fallback.size()));
    }

    private static String pickIdAvoidingRecent(List<String> pool, List<String> recent) {
        // Deduplicate pool first
        List<String> unique = new ArrayList<>(new LinkedHashSet<>(pool));
        Set<String> recentSet = new HashSet<>(recent);
        List<String> fresh = new ArrayList<>();
        for (String id : unique) {
            if (!recentSet.contains(id)) fresh.add(id);
        }
        if (!fresh.isEmpty()) {
            return fresh.get(RNG.nextInt(fresh.size()));
        }
        // If entire pool was played, exclude the most recent half so we never repeat back-to-back
        int keepOut = Math.min(unique.size() - 1, Math.min(15, recent.size()));
        if (keepOut > 0) {
            Set<String> veryRecent = new HashSet<>(recent.subList(recent.size() - keepOut, recent.size()));
            List<String> semiFresh = new ArrayList<>();
            for (String id : unique) {
                if (!veryRecent.contains(id)) semiFresh.add(id);
            }
            if (!semiFresh.isEmpty()) {
                return semiFresh.get(RNG.nextInt(semiFresh.size()));
            }
        }
        return unique.get(RNG.nextInt(unique.size()));
    }

    /**
     * Queries YouTube Music InnerTube WEB_REMIX API with the official "Songs" filter.
     * Returns verified song candidates (no compilations, interviews, snippets, or duplicate titles).
     */
    private static List<SongCandidate> queryYtmSongs(String query) {
        List<SongCandidate> allValid = new ArrayList<>();
        List<SongCandidate> officialLinked = new ArrayList<>();
        List<SongCandidate> artistMatched = new ArrayList<>();
        List<SongCandidate> artistAlbumMatched = new ArrayList<>();
        HttpURLConnection conn = null;
        try {
            JSONObject client = new JSONObject();
            client.put("clientName", "WEB_REMIX");
            client.put("clientVersion", "1.20250101.01.00");
            client.put("hl", "en");
            client.put("gl", "US");

            JSONObject ctxObj = new JSONObject();
            ctxObj.put("client", client);

            JSONObject payload = new JSONObject();
            payload.put("context", ctxObj);
            payload.put("query", query);
            payload.put("params", YTM_SONGS_FILTER);

            byte[] bodyBytes = payload.toString().getBytes(StandardCharsets.UTF_8);

            URL url = new URL(YTM_SEARCH_URL);
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("POST");
            conn.setDoOutput(true);
            conn.setConnectTimeout(3500);
            conn.setReadTimeout(4000);
            conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
            conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/125.0 Safari/537.36");
            conn.setRequestProperty("Origin", "https://music.youtube.com");
            conn.setRequestProperty("Referer", "https://music.youtube.com/");

            try (OutputStream os = conn.getOutputStream()) {
                os.write(bodyBytes);
            }

            if (conn.getResponseCode() != 200) {
                return allValid;
            }

            StringBuilder sb = new StringBuilder(65536);
            try (BufferedReader br = new BufferedReader(new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8))) {
                char[] buf = new char[8192];
                int n;
                int total = 0;
                while ((n = br.read(buf)) > 0 && total < 450_000) {
                    sb.append(buf, 0, n);
                    total += n;
                }
            }

            JSONObject root = new JSONObject(sb.toString());
            Set<String> seenIds = new HashSet<>();
            Set<String> seenNormTitles = new HashSet<>();
            List<String> queryTokens = extractMeaningfulTokens(query);

            collectYtmSongs(root, seenIds, seenNormTitles, queryTokens,
                    allValid, officialLinked, artistMatched, artistAlbumMatched);
        } catch (Exception ignored) {
        } finally {
            if (conn != null) conn.disconnect();
        }
        if (artistAlbumMatched.size() >= 3) return artistAlbumMatched;
        if (artistMatched.size() >= 3) return artistMatched;
        if (officialLinked.size() >= 3) return officialLinked;
        return !artistMatched.isEmpty() ? artistMatched : allValid;
    }

    private static void collectYtmSongs(
            Object node,
            Set<String> seenIds,
            Set<String> seenNormTitles,
            List<String> queryTokens,
            List<SongCandidate> allValid,
            List<SongCandidate> officialLinked,
            List<SongCandidate> artistMatched,
            List<SongCandidate> artistAlbumMatched) {
        if (allValid.size() >= 25 || node == null) return;
        if (node instanceof JSONObject) {
            JSONObject obj = (JSONObject) node;
            JSONObject item = obj.optJSONObject("musicResponsiveListItemRenderer");
            if (item != null) {
                JSONObject pid = item.optJSONObject("playlistItemData");
                String vid = pid != null ? pid.optString("videoId", "") : "";
                if (VALID_VID_PAT.matcher(vid).matches() && !seenIds.contains(vid)) {
                    String title = "";
                    String subtitle = "";
                    JSONArray cols = item.optJSONArray("flexColumns");
                    JSONObject subCol = null;
                    if (cols != null && cols.length() > 0) {
                        title = readFlexColumnText(cols.optJSONObject(0));
                    }
                    if (cols != null && cols.length() > 1) {
                        subCol = cols.optJSONObject(1);
                        subtitle = readFlexColumnText(subCol);
                    }

                    if (!isJunkTrack(title, subtitle)) {
                        String normTitle = normalizeTitle(title);
                        if (normTitle.isEmpty() || !seenNormTitles.contains(normTitle)) {
                            seenIds.add(vid);
                            if (!normTitle.isEmpty()) seenNormTitles.add(normTitle);
                            SongCandidate cand = new SongCandidate(vid, title, subtitle);
                            allValid.add(cand);
                            boolean hasArtist = hasLinkedArtistRun(subCol);
                            boolean hasAlbum = hasLinkedAlbumRun(subCol);
                            if (hasArtist && hasAlbum) {
                                officialLinked.add(cand);
                            }
                            if (hasArtist && matchesArtistSubtitle(subtitle, queryTokens)) {
                                artistMatched.add(cand);
                                if (hasAlbum) {
                                    artistAlbumMatched.add(cand);
                                }
                            }
                        }
                    }
                }
                return;
            }
            Iterator<String> keys = obj.keys();
            while (keys.hasNext() && allValid.size() < 25) {
                collectYtmSongs(obj.opt(keys.next()), seenIds, seenNormTitles, queryTokens,
                        allValid, officialLinked, artistMatched, artistAlbumMatched);
            }
        } else if (node instanceof JSONArray) {
            JSONArray arr = (JSONArray) node;
            for (int i = 0; i < arr.length() && allValid.size() < 25; i++) {
                collectYtmSongs(arr.opt(i), seenIds, seenNormTitles, queryTokens,
                        allValid, officialLinked, artistMatched, artistAlbumMatched);
            }
        }
    }

    private static boolean hasLinkedArtistRun(JSONObject col) {
        return hasLinkedRunType(col, "MUSIC_PAGE_TYPE_ARTIST", "UC");
    }

    private static boolean hasLinkedAlbumRun(JSONObject col) {
        return hasLinkedRunType(col, "MUSIC_PAGE_TYPE_ALBUM", "MPRE");
    }

    private static boolean hasLinkedRunType(JSONObject col, String targetPageType, String browsePrefix) {
        if (col == null) return false;
        JSONObject rend = col.optJSONObject("musicResponsiveListItemFlexColumnRenderer");
        if (rend == null) return false;
        JSONObject text = rend.optJSONObject("text");
        if (text == null) return false;
        JSONArray runs = text.optJSONArray("runs");
        if (runs == null) return false;
        for (int i = 0; i < runs.length(); i++) {
            JSONObject r = runs.optJSONObject(i);
            if (r == null) continue;
            JSONObject nav = r.optJSONObject("navigationEndpoint");
            if (nav == null) continue;
            JSONObject browse = nav.optJSONObject("browseEndpoint");
            if (browse == null) continue;
            String browseId = browse.optString("browseId", "");
            JSONObject cfgs = browse.optJSONObject("browseEndpointContextSupportedConfigs");
            JSONObject mcfg = cfgs != null ? cfgs.optJSONObject("browseEndpointContextMusicConfig") : null;
            String pageType = mcfg != null ? mcfg.optString("pageType", "") : "";
            if (targetPageType.equals(pageType) || browseId.startsWith(browsePrefix)) {
                return true;
            }
        }
        return false;
    }

    private static String readFlexColumnText(JSONObject col) {
        if (col == null) return "";
        JSONObject rend = col.optJSONObject("musicResponsiveListItemFlexColumnRenderer");
        if (rend == null) return "";
        JSONObject text = rend.optJSONObject("text");
        if (text == null) return "";
        JSONArray runs = text.optJSONArray("runs");
        if (runs == null) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < runs.length(); i++) {
            JSONObject r = runs.optJSONObject(i);
            if (r != null) sb.append(r.optString("text", ""));
        }
        return sb.toString().trim();
    }

    private static boolean isJunkTrack(String title, String subtitle) {
        String tl = (title != null ? title : "").toLowerCase(Locale.ROOT);
        for (String tok : JUNK_TITLE_TOKENS) {
            if (tl.contains(tok)) return true;
        }
        // Skip tracks longer than 10 minutes (mixes/podcasts) or shorter than 45s (interludes/intros)
        if (subtitle != null && !subtitle.isEmpty()) {
            String[] parts = subtitle.split("•");
            String last = parts[parts.length - 1].trim();
            String[] tc = last.split(":");
            try {
                if (tc.length == 3) {
                    return true; // >= 1 hour
                } else if (tc.length == 2) {
                    int mins = Integer.parseInt(tc[0].trim());
                    int secs = Integer.parseInt(tc[1].trim());
                    int totalSec = mins * 60 + secs;
                    if (totalSec > 600 || totalSec < 45) return true;
                }
            } catch (NumberFormatException ignored) {}
        }
        return false;
    }

    private static String normalizeTitle(String title) {
        if (title == null) return "";
        String s = title.toLowerCase(Locale.ROOT);
        // Strip parenthetical suffixes like "(feat. ...)", "(Official Audio)", "[Explicit]"
        int p1 = s.indexOf('(');
        if (p1 > 0) s = s.substring(0, p1);
        int p2 = s.indexOf('[');
        if (p2 > 0) s = s.substring(0, p2);
        return s.replaceAll("[^\\p{L}\\p{N}]+", " ").trim();
    }

    private static List<String> extractMeaningfulTokens(String query) {
        List<String> out = new ArrayList<>();
        if (query == null) return out;
        for (String w : query.toLowerCase(Locale.ROOT).split("\\s+")) {
            if (w.length() >= 3 && !w.equals("the") && !w.equals("and") && !w.equals("hip") && !w.equals("hop")) {
                out.add(w);
            }
        }
        return out;
    }

    private static boolean matchesArtistSubtitle(String subtitle, List<String> queryTokens) {
        if (subtitle == null || subtitle.isEmpty() || queryTokens.isEmpty()) return false;
        // First segment before '•' is the artist name(s)
        int dot = subtitle.indexOf('•');
        String artistPart = (dot > 0 ? subtitle.substring(0, dot) : subtitle).toLowerCase(Locale.ROOT);
        for (String tok : queryTokens) {
            if (artistPart.contains(tok)) return true;
        }
        return false;
    }

    private static List<String> loadHistory(Context ctx, String key, List<String> memFallback) {
        synchronized (HISTORY_LOCK) {
            if (ctx == null) {
                return new ArrayList<>(memFallback);
            }
            SharedPreferences sp = ctx.getSharedPreferences(PREFS_HISTORY, Context.MODE_PRIVATE);
            String raw = sp.getString(key, "");
            List<String> list = new ArrayList<>();
            if (raw != null && !raw.isEmpty()) {
                for (String s : raw.split("\n")) {
                    String t = s.trim();
                    if (!t.isEmpty()) list.add(t);
                }
            }
            return list;
        }
    }

    private static void recordHistory(Context ctx, String key, List<String> memFallback, String value, int maxSize) {
        if (value == null || value.trim().isEmpty()) return;
        String clean = value.trim();
        synchronized (HISTORY_LOCK) {
            List<String> list = loadHistory(ctx, key, memFallback);
            list.remove(clean);
            list.add(clean);
            while (list.size() > maxSize) {
                list.remove(0);
            }
            memFallback.clear();
            memFallback.addAll(list);
            if (ctx != null) {
                StringBuilder sb = new StringBuilder();
                for (int i = 0; i < list.size(); i++) {
                    if (i > 0) sb.append('\n');
                    sb.append(list.get(i));
                }
                ctx.getSharedPreferences(PREFS_HISTORY, Context.MODE_PRIVATE)
                        .edit()
                        .putString(key, sb.toString())
                        .apply();
            }
        }
    }

    private static void saveLastDebug(Context ctx, String info) {
        if (ctx == null) return;
        synchronized (HISTORY_LOCK) {
            ctx.getSharedPreferences(PREFS_HISTORY, Context.MODE_PRIVATE)
                    .edit()
                    .putString(KEY_LAST_DEBUG, info)
                    .apply();
        }
    }

    public static boolean isSimpMusicInstalled(Context ctx) {
        try {
            ctx.getPackageManager().getPackageInfo(SIMPMUSIC_PKG, 0);
            return true;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        }
    }

    public static boolean launchSimpMusic(Context ctx, String directUrl) {
        String url = (directUrl != null && (directUrl.startsWith("http://") || directUrl.startsWith("https://")))
                ? directUrl : pickStaticUrl(ctx, directUrl);
        Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        if (isSimpMusicInstalled(ctx)) {
            intent.setPackage(SIMPMUSIC_PKG);
        }
        try {
            ctx.startActivity(intent);
            return true;
        } catch (Exception e) {
            try {
                Intent fallback = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
                fallback.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                ctx.startActivity(fallback);
                return true;
            } catch (Exception ignored) {
                return false;
            }
        }
    }

    public static Uri pickRandomAudioFromFolder(Context ctx, String treeUriStr, String genreKeyword) {
        if (treeUriStr != null && treeUriStr.startsWith("content://")) {
            try {
                Uri treeUri = Uri.parse(treeUriStr);
                List<Uri> found = new ArrayList<>();
                collectAudioDocs(ctx, treeUri, DocumentsContract.getTreeDocumentId(treeUri), found, 0);
                if (!found.isEmpty()) {
                    return found.get(RNG.nextInt(found.size()));
                }
            } catch (Exception ignored) {}
        }
        return pickRandomLocalAudio(ctx, genreKeyword);
    }

    private static void collectAudioDocs(Context ctx, Uri treeUri, String parentDocId, List<Uri> out, int depth) {
        if (depth > 3 || out.size() > 500) return;
        Uri childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId);
        String[] cols = {
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_MIME_TYPE,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME
        };
        try (Cursor c = ctx.getContentResolver().query(childrenUri, cols, null, null, null)) {
            if (c == null) return;
            while (c.moveToNext()) {
                String docId = c.getString(0);
                String mime = c.getString(1);
                String name = c.getString(2);
                if (DocumentsContract.Document.MIME_TYPE_DIR.equals(mime)) {
                    collectAudioDocs(ctx, treeUri, docId, out, depth + 1);
                } else if ((mime != null && mime.startsWith("audio/")) || isAudioExt(name)) {
                    out.add(DocumentsContract.buildDocumentUriUsingTree(treeUri, docId));
                }
            }
        } catch (Exception ignored) {}
    }

    private static boolean isAudioExt(String name) {
        if (name == null) return false;
        String lower = name.toLowerCase(Locale.US);
        return lower.endsWith(".mp3") || lower.endsWith(".m4a") || lower.endsWith(".flac")
                || lower.endsWith(".ogg") || lower.endsWith(".wav") || lower.endsWith(".aac")
                || lower.endsWith(".opus");
    }

    public static Uri pickRandomLocalAudio(Context ctx, String genreKeyword) {
        List<Uri> allMatches = new ArrayList<>();
        List<Uri> genreMatches = new ArrayList<>();
        String[] proj = {MediaStore.Audio.Media._ID, MediaStore.Audio.Media.TITLE, MediaStore.Audio.Media.DATA};
        try (Cursor c = ctx.getContentResolver().query(
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, proj,
                MediaStore.Audio.Media.IS_MUSIC + "!= 0", null, null)) {
            if (c != null) {
                String kw = genreKeyword != null ? genreKeyword.toLowerCase(Locale.US) : "";
                while (c.moveToNext()) {
                    long id = c.getLong(0);
                    String path = c.getString(2);
                    Uri contentUri = Uri.withAppendedPath(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, String.valueOf(id));
                    allMatches.add(contentUri);
                    if (!kw.isEmpty() && !kw.equals("random") && path != null && path.toLowerCase(Locale.US).contains(kw)) {
                        genreMatches.add(contentUri);
                    }
                }
            }
        } catch (Exception ignored) {}

        if (!genreMatches.isEmpty()) return genreMatches.get(RNG.nextInt(genreMatches.size()));
        if (!allMatches.isEmpty()) return allMatches.get(RNG.nextInt(allMatches.size()));
        return null;
    }
}
