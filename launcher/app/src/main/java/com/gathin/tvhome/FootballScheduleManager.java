package com.gathin.tvhome;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.util.LruCache;
import android.widget.ImageView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TimeZone;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

/**
 * Manages fetching, caching, and parsing real-time football/soccer match fixtures & live scores.
 * Uses dual-engine fetching:
 * 1. ESPN Public Scoreboard & Calendar API (100% unblocked on all Indonesian ISPs, zero API key)
 * 2. LiveScore Stage & Date API with DNS-over-HTTPS / Direct TLS SNI fallback (for Liga 1 Indonesia & full coverage)
 */
public final class FootballScheduleManager {
    private static final String TAG = "FootballSchedule";
    private static final String PREFS_NAME = "football_widget_cache";

    public static final String MODE_NONE = "none";
    public static final String MODE_MINIMAL = "minimal"; // Marquee Running Text Pill
    public static final String MODE_LARGE = "large";     // Full Card View (3 Fixtures)

    public static final String LEAGUE_ALL = "all";
    public static final String LEAGUE_EPL = "eng.1";
    public static final String LEAGUE_UCL = "uefa.champions";
    public static final String LEAGUE_LALIGA = "esp.1";
    public static final String LEAGUE_SERIEA = "ita.1";
    public static final String LEAGUE_BUNDESLIGA = "ger.1";
    public static final String LEAGUE_IDN = "idn.1";
    public static final String LEAGUE_IDN2 = "idn.2";
    public static final String LEAGUE_UEFA = "uefa";

    public static final String PREFIX_TEAM = "team:";
    public static final String PREFIX_IDN_TEAM = "idn_team:";

    public static final class LeagueOption {
        public final String code;
        public final String label;
        public final String shortName;
        public final String badge;
        public final String liveScoreStage;
        public final String keywords;

        public LeagueOption(String code, String label, String shortName, String badge, String liveScoreStage, String keywords) {
            this.code = code;
            this.label = label;
            this.shortName = shortName;
            this.badge = badge;
            this.liveScoreStage = liveScoreStage;
            this.keywords = keywords;
        }
    }

    public static final class ClubOption {
        public final String filterCode;
        public final String name;
        public final String subtitle;

        public ClubOption(String filterCode, String name, String subtitle) {
            this.filterCode = filterCode;
            this.name = name;
            this.subtitle = subtitle;
        }
    }

    public interface ClubSearchCallback {
        void onResult(List<ClubOption> clubs);
    }

    public static final LeagueOption[] LEAGUE_CATALOG = {
            new LeagueOption(LEAGUE_ALL, "🌟 Semua Jadwal Populer (Otomatis)", "Semua Jadwal Populer", "ALL", null, "semua all populer otomatis top"),
            new LeagueOption("eng.1", "🏴󠁧󠁢󠁥󠁮󠁧󠁿 Premier League (Inggris)", "Premier League", "EPL", "england/premier-league", "inggris england epl premier league"),
            new LeagueOption("uefa.champions", "🏆 UEFA Champions League", "Champions League", "UCL", "champions-league/league-stage", "ucl champions league eropa uefa"),
            new LeagueOption("esp.1", "🇪🇸 La Liga (Spanyol)", "La Liga", "LALIGA", "spain/laliga", "spanyol spain la liga laliga"),
            new LeagueOption("ita.1", "🇮🇹 Serie A (Italia)", "Serie A", "SERIE A", "italy/serie-a", "italia italy serie a"),
            new LeagueOption("ger.1", "🇩🇪 Bundesliga (Jerman)", "Bundesliga", "BUNDESLIGA", "germany/bundesliga", "jerman germany bundesliga"),
            new LeagueOption("fra.1", "🇫🇷 Ligue 1 (Prancis)", "Ligue 1", "LIGUE 1", "france/ligue-1", "prancis france ligue 1"),
            new LeagueOption("idn.1", "🇮🇩 Liga 1 Indonesia (Super League)", "Liga 1 Indonesia", "LIGA 1", "indonesia/super-league", "indonesia bri liga 1 super league"),
            new LeagueOption("idn.2", "🇮🇩 Liga 2 Indonesia (Championship)", "Liga 2 Indonesia", "LIGA 2", null, "indonesia liga 2 pegadaian championship persipura psbs"),
            new LeagueOption("uefa.europa", "🟠 UEFA Europa League", "Europa League", "UEL", "europa-league/league-stage", "uel europa league eropa uefa"),
            new LeagueOption("uefa.europa.conf", "🟢 UEFA Conference League", "Conference League", "UECL", null, "uecl conference league eropa uefa"),
            new LeagueOption("eng.fa", "🏆 FA Cup (Inggris)", "FA Cup", "FA CUP", null, "inggris england fa cup piala"),
            new LeagueOption("eng.league_cup", "🏆 Carabao Cup (Inggris)", "Carabao Cup", "EFL CUP", null, "inggris england carabao efl league cup"),
            new LeagueOption("eng.2", "🏴󠁧󠁢󠁥󠁮󠁧󠁿 EFL Championship (Inggris)", "Championship", "EFL", null, "inggris england championship divisi 2"),
            new LeagueOption("esp.copa_del_rey", "🏆 Copa del Rey (Spanyol)", "Copa del Rey", "COPA", null, "spanyol spain copa del rey piala"),
            new LeagueOption("ita.coppa_italia", "🏆 Coppa Italia (Italia)", "Coppa Italia", "COPPA", null, "italia italy coppa italia piala"),
            new LeagueOption("ger.dfb_pokal", "🏆 DFB-Pokal (Jerman)", "DFB-Pokal", "POKAL", null, "jerman germany dfb pokal piala"),
            new LeagueOption("ned.1", "🇳🇱 Eredivisie (Belanda)", "Eredivisie", "EREDIVISIE", null, "belanda netherlands eredivisie"),
            new LeagueOption("por.1", "🇵🇹 Primeira Liga (Portugal)", "Primeira Liga", "LIGA PT", null, "portugal primeira liga"),
            new LeagueOption("tur.1", "🇹🇷 Süper Lig (Turki)", "Süper Lig", "SUPER LIG", null, "turki turkey super lig"),
            new LeagueOption("ksa.1", "🇸🇦 Saudi Pro League (Arab Saudi)", "Saudi Pro League", "SPL", null, "arab saudi pro league roshn al nassr al hilal"),
            new LeagueOption("jpn.1", "🇯🇵 J1 League (Jepang)", "J1 League", "J1", null, "jepang japan j1 league"),
            new LeagueOption("afc.champions", "🌏 AFC Champions League", "AFC Champions League", "ACL", null, "asia afc champions league acl"),
            new LeagueOption("usa.1", "🇺🇸 MLS (Amerika Serikat)", "MLS", "MLS", null, "amerika usa mls inter miami"),
            new LeagueOption("bra.1", "🇧🇷 Brasileirão (Brasil)", "Brasileirão", "BRA", null, "brasil brazil brasileirao serie a"),
            new LeagueOption("arg.1", "🇦🇷 Liga Profesional (Argentina)", "Liga Argentina", "ARG", null, "argentina liga profesional"),
            new LeagueOption("mex.1", "🇲🇽 Liga MX (Meksiko)", "Liga MX", "LIGA MX", null, "meksiko mexico liga mx"),
            new LeagueOption("conmebol.libertadores", "🏆 Copa Libertadores", "Copa Libertadores", "LIBERTADORES", null, "amerika selatan conmebol libertadores"),
            new LeagueOption(LEAGUE_UEFA, "🇪🇺 UEFA Nations League", "UEFA Nations League", "UEFA", null, "eropa uefa nations league timnas"),
            new LeagueOption("fifa.world", "🌍 Piala Dunia / Kualifikasi FIFA", "Piala Dunia FIFA", "FIFA", null, "piala dunia world cup kualifikasi fifa timnas"),
            new LeagueOption("fifa.friendly", "🌐 Uji Coba Internasional (FIFA)", "FIFA Friendly", "FRIENDLY", null, "uji coba friendly internasional timnas fifa")
    };

    public static final ClubOption[] POPULAR_CLUBS = {
            new ClubOption("team:86:Real Madrid", "Real Madrid", "La Liga • Spanyol"),
            new ClubOption("team:83:Barcelona", "Barcelona", "La Liga • Spanyol"),
            new ClubOption("team:360:Manchester United", "Manchester United", "Premier League • Inggris"),
            new ClubOption("team:364:Liverpool", "Liverpool", "Premier League • Inggris"),
            new ClubOption("team:359:Arsenal", "Arsenal", "Premier League • Inggris"),
            new ClubOption("team:382:Manchester City", "Manchester City", "Premier League • Inggris"),
            new ClubOption("team:363:Chelsea", "Chelsea", "Premier League • Inggris"),
            new ClubOption("team:367:Tottenham Hotspur", "Tottenham Hotspur", "Premier League • Inggris"),
            new ClubOption("team:103:AC Milan", "AC Milan", "Serie A • Italia"),
            new ClubOption("team:110:Inter Milan", "Inter Milan", "Serie A • Italia"),
            new ClubOption("team:111:Juventus", "Juventus", "Serie A • Italia"),
            new ClubOption("team:132:Bayern Munich", "Bayern Munich", "Bundesliga • Jerman"),
            new ClubOption("team:124:Borussia Dortmund", "Borussia Dortmund", "Bundesliga • Jerman"),
            new ClubOption("team:160:Paris Saint-Germain", "Paris Saint-Germain", "Ligue 1 • Prancis"),
            new ClubOption("team:817:Al Nassr", "Al Nassr", "Saudi Pro League • Arab Saudi"),
            new ClubOption("team:20232:Inter Miami CF", "Inter Miami CF", "MLS • Amerika Serikat"),
            new ClubOption("team:4895:Timnas Indonesia", "Timnas Indonesia", "Internasional • AFC / FIFA"),
            new ClubOption("idn_team:Persib", "Persib Bandung", "Liga 1 Indonesia"),
            new ClubOption("idn_team:Persija", "Persija Jakarta", "Liga 1 Indonesia"),
            new ClubOption("idn_team:Persebaya", "Persebaya Surabaya", "Liga 1 Indonesia"),
            new ClubOption("idn_team:Arema", "Arema FC", "Liga 1 Indonesia"),
            new ClubOption("idn_team:Borneo", "Borneo FC", "Liga 1 Indonesia"),
            new ClubOption("idn_team:Persipura", "Persipura Jayapura", "Liga 2 Indonesia"),
            new ClubOption("idn_team:PSBS", "PSBS Biak", "Liga 2 Indonesia")
    };

    // Format: {key, displayName, tier ("1"=BRI Super League, "2"=Pegadaian Championship), ileagueSlug, extraKeywords}
    private static final String[][] IDN_CLUBS = {
            // Liga 1 Indonesia (BRI Super League 2026-27 — 18 klub)
            {"Persib", "Persib Bandung", "1", "persib_bandung", "maung bandung"},
            {"Persija", "Persija Jakarta", "1", "persija_jakarta", "macan kemayoran"},
            {"Persebaya", "Persebaya Surabaya", "1", "persebaya_surabaya", "bajul ijo bonek"},
            {"Arema", "Arema FC", "1", "arema_fc", "singo edan malang"},
            {"Bali United", "Bali United", "1", "bali_united_fc", "serdadu tridatu"},
            {"Borneo", "Borneo FC", "1", "borneo_fc_samarinda", "pesut etam samarinda"},
            {"PSM", "PSM Makassar", "1", "psm_makassar", "juku eja"},
            {"Persik", "Persik Kediri", "1", "persik_kediri", "macan putih"},
            {"Madura United", "Madura United", "1", "madura_united_fc", "laskar sape kerrab"},
            {"Dewa United", "Dewa United", "1", "dewa_united_banten_fc", "banten"},
            {"Persita", "Persita Tangerang", "1", "persita", "pendekar cisadane"},
            {"PSIM", "PSIM Yogyakarta", "1", "psim_yogyakarta", "laskar mataram jogja"},
            {"PSS", "PSS Sleman", "1", "pss_sleman_", "super elja"},
            {"Persijap", "Persijap Jepara", "1", "persijap_jepara", "laskar kalinyamat"},
            {"Bhayangkara", "Bhayangkara FC", "1", "bhayangkara_lampung_fc", "lampung presisi"},
            {"Java United", "Java United FC", "1", "java_united_fc", "malut united"},
            {"Garudayaksa", "Garudayaksa FC", "1", "garudayaksa_fc", "garuda"},
            {"Isenmulang", "Isenmulang Kalteng", "1", "isenmulang_kalteng_fc", "kalteng putra"},
            // Liga 2 Indonesia (Pegadaian Championship 2026-27 — 20 klub)
            {"Persipura", "Persipura Jayapura", "2", "persipura_jayapura", "mutiara hitam papua"},
            {"PSBS", "PSBS Biak", "2", "psbs_biak", "badai pasifik papua numfor"},
            {"Persis", "Persis Solo", "2", "persis_solo", "laskar sambernyawa"},
            {"PSIS", "PSIS Semarang", "2", "psis_semarang", "mahesa jenar"},
            {"Semen Padang", "Semen Padang FC", "2", "semen_padang_fc", "kabau sirah"},
            {"Barito", "PS Barito Putera", "2", "ps_barito_putera", "laskar antasari banjarmasin"},
            {"PSMS", "PSMS Medan", "2", "psms_medan", "ayam kinantan"},
            {"Persela", "Persela Lamongan", "2", "persela_lamongan_", "laskar joko tingkir"},
            {"Deltras", "Deltras FC", "2", "deltras_fc", "sidoarjo the lobster"},
            {"Persiraja", "Persiraja Banda Aceh", "2", "persiraja_banda_aceh", "laskar rencong"},
            {"Persiba", "Persiba Balikpapan", "2", "persiba_balikpapan", "beruang madu"},
            {"PSPS", "PSPS Pekanbaru", "2", "psps_pekanbaru", "askar bertuah riau"},
            {"RANS", "RANS Nusantara FC", "2", "rans_nusantara_fc", "rans"},
            {"Kendal Tornado", "Kendal Tornado FC", "2", "kendal_tornado_fc", "tornado kendal"},
            {"Adhyaksa", "Adhyaksa FC Bekasi", "2", "adhyaksa_fc_bekasi", "bekasi"},
            {"Sumsel United", "Sumsel United", "2", "sumsel_united", "palembang sumsel"},
            {"Persiku", "Persiku Kudus", "2", "persiku_kudus", "macan muria"},
            {"Persikad", "Persikad", "2", "persikad", "depok"},
            {"PSGC", "PSGC Ciamis", "2", "psgc_ciamis", "ciamis"},
            {"De Red", "De Red FC", "2", "de_red_fc", "dered"}
    };

    private static final String KEY_MODE = "widget_mode";
    private static final String KEY_LEAGUE_FILTER = "league_filter";
    private static final String KEY_CACHE_JSON = "cached_events_json_v5";
    private static final String KEY_CACHE_LEAGUE = "cached_league_v5";
    private static final String KEY_LAST_UPDATE = "last_update_ts_v5";
    private static volatile String sILeagueL1Slug = "BRI_SUPER_LEAGUE_2026-27";
    private static volatile String sILeagueL2Slug = "PEGADAIAN_CHAMPIONSHIP_2026-27";
    private static volatile long sILeagueSlugCheckedMs = 0L;

    // Lightweight 64-slot crest cache + 2-thread loader (zero main-thread I/O)
    private static final LruCache<String, Bitmap> sCrestMemCache = new LruCache<>(64);
    private static final ExecutorService sCrestExecutor = Executors.newFixedThreadPool(2);
    private static final Handler sMainHandler = new Handler(Looper.getMainLooper());
    private static final Map<String, String> sDohHostIps = new HashMap<>();
    private static volatile boolean sLiveScoreCdnDirectOnly = false;

    // 15-minute cache interval normally; 2-minute live refresh when a match is LIVE or at kick-off
    private static final long CACHE_TTL_MS = 15 * 60 * 1000L;
    private static final long LIVE_CACHE_TTL_MS = 2 * 60 * 1000L;
    private static volatile boolean isSyncing = false;
    private static volatile long lastFailedAttemptMs = 0L;
    private static final Object MATCH_CACHE_LOCK = new Object();
    private static String sCachedJsonStr = null;
    private static List<MatchItem> sCachedMatches = Collections.emptyList();
    private static String sCachedMarquee = null;
    private static volatile String sDohHost = null;
    private static volatile String sDohIp = null;
    private static volatile long sDohExpiresMs = 0L;

    public static class MatchItem {
        public final String id;
        public final String leagueName;
        public final String leagueCode;
        public final String homeTeam;
        public final String awayTeam;
        public final String homeShort;
        public final String awayShort;
        public final String homeScore;
        public final String awayScore;
        public final String statusDetail;
        public final boolean isLive;
        public final boolean isFinished;
        public final String timeStr;
        public final long timestamp;
        public final String homeLogo;
        public final String awayLogo;

        public MatchItem(String id, String leagueName, String leagueCode,
                         String homeTeam, String awayTeam,
                         String homeShort, String awayShort,
                         String homeScore, String awayScore,
                         String statusDetail, boolean isLive, boolean isFinished,
                         String timeStr, long timestamp,
                         String homeLogo, String awayLogo) {
            this.id = id;
            this.leagueName = leagueName;
            this.leagueCode = leagueCode;
            this.homeTeam = homeTeam;
            this.awayTeam = awayTeam;
            this.homeShort = homeShort;
            this.awayShort = awayShort;
            this.homeScore = homeScore;
            this.awayScore = awayScore;
            this.statusDetail = statusDetail;
            this.isLive = isLive;
            this.isFinished = isFinished;
            this.timeStr = timeStr;
            this.timestamp = timestamp;
            this.homeLogo = homeLogo != null ? homeLogo : "";
            this.awayLogo = awayLogo != null ? awayLogo : "";
        }

        public String getScoreOrVs() {
            if (isLive || isFinished) {
                String hs = homeScore.isEmpty() ? "0" : homeScore;
                String as = awayScore.isEmpty() ? "0" : awayScore;
                return (isFinished ? "FT " : "") + hs + " - " + as;
            }
            return timeStr;
        }

        public String getCompactSummary() {
            StringBuilder sb = new StringBuilder();
            if (isLive) {
                sb.append("🔴 LIVE ").append(statusDetail.isEmpty() ? "" : statusDetail + " ");
                sb.append(homeTeam).append(" ").append(homeScore).append("-").append(awayScore).append(" ").append(awayTeam);
            } else if (isFinished) {
                sb.append("[").append(leagueCode).append(" FT] ").append(homeTeam).append(" ")
                  .append(homeScore).append("-").append(awayScore).append(" ").append(awayTeam);
            } else {
                sb.append("[").append(leagueCode).append("] ").append(homeTeam).append(" vs ").append(awayTeam)
                  .append(" (").append(timeStr).append(")");
            }
            return sb.toString();
        }
    }

    private FootballScheduleManager() {}

    public static String getWidgetMode(Context context) {
        if (context == null) return MODE_NONE;
        SharedPreferences sp = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        return sp.getString(KEY_MODE, MODE_NONE);
    }

    public static void setWidgetMode(Context context, String mode) {
        if (context == null) return;
        SharedPreferences sp = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        sp.edit().putString(KEY_MODE, mode).apply();
    }

    public static String getLeagueFilter(Context context) {
        if (context == null) return LEAGUE_ALL;
        SharedPreferences sp = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        return sp.getString(KEY_LEAGUE_FILTER, LEAGUE_ALL);
    }

    public static void setLeagueFilter(Context context, String league) {
        if (context == null) return;
        SharedPreferences sp = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        sp.edit().putString(KEY_LEAGUE_FILTER, league).apply();
    }

    public static String cycleNextLeague(Context context) {
        String cur = getLeagueFilter(context);
        String next;
        if (LEAGUE_ALL.equals(cur)) {
            next = LEAGUE_EPL;
        } else if (LEAGUE_EPL.equals(cur)) {
            next = LEAGUE_UCL;
        } else if (LEAGUE_UCL.equals(cur)) {
            next = LEAGUE_LALIGA;
        } else if (LEAGUE_LALIGA.equals(cur)) {
            next = LEAGUE_SERIEA;
        } else if (LEAGUE_SERIEA.equals(cur)) {
            next = LEAGUE_BUNDESLIGA;
        } else if (LEAGUE_BUNDESLIGA.equals(cur)) {
            next = LEAGUE_IDN;
        } else if (LEAGUE_IDN.equals(cur)) {
            next = LEAGUE_UEFA;
        } else {
            next = LEAGUE_ALL;
        }
        setLeagueFilter(context, next);
        return next;
    }

    public static boolean isClubFilter(String filter) {
        return filter != null && (filter.startsWith(PREFIX_TEAM) || filter.startsWith(PREFIX_IDN_TEAM));
    }

    public static String getLeagueDisplayName(String leagueCode) {
        if (leagueCode == null || leagueCode.isEmpty()) return "Semua Jadwal Populer";
        if (leagueCode.startsWith(PREFIX_TEAM)) {
            String rest = leagueCode.substring(PREFIX_TEAM.length());
            int sep = rest.indexOf(':');
            return sep >= 0 && sep + 1 < rest.length() ? rest.substring(sep + 1) : "Klub Favorit";
        }
        if (leagueCode.startsWith(PREFIX_IDN_TEAM)) {
            String key = leagueCode.substring(PREFIX_IDN_TEAM.length());
            for (String[] c : IDN_CLUBS) {
                if (c[0].equalsIgnoreCase(key)) return c[1];
            }
            return key;
        }
        for (LeagueOption opt : LEAGUE_CATALOG) {
            if (opt.code.equals(leagueCode)) return opt.shortName;
        }
        return "Semua Jadwal Populer";
    }

    public static List<LeagueOption> searchLeagues(String query) {
        String q = query == null ? "" : query.trim().toLowerCase(Locale.ROOT);
        List<LeagueOption> out = new ArrayList<>();
        for (LeagueOption opt : LEAGUE_CATALOG) {
            if (q.isEmpty()
                    || opt.label.toLowerCase(Locale.ROOT).contains(q)
                    || opt.shortName.toLowerCase(Locale.ROOT).contains(q)
                    || opt.code.toLowerCase(Locale.ROOT).contains(q)
                    || opt.keywords.contains(q)) {
                out.add(opt);
            }
        }
        return out;
    }

    private static int clubLeaguePriority(String slug, String name) {
        String s = slug == null ? "" : slug.toLowerCase(Locale.ROOT);
        String n = name == null ? "" : name.toLowerCase(Locale.ROOT);
        // Deprioritize women's, youth, B/II reserve squads
        if (s.contains(".w") || s.contains("women") || s.endsWith("w")
                || n.contains("women") || n.contains("femeni") || n.contains("femenino")
                || n.endsWith(" ii") || n.endsWith(" b") || n.contains(" u19") || n.contains(" u21") || n.contains(" u23")) {
            return 100;
        }
        if (s.equals("eng.1") || s.equals("esp.1") || s.equals("ita.1") || s.equals("ger.1") || s.equals("fra.1")) return 1;
        if (s.equals("ksa.1") || s.equals("ned.1") || s.equals("por.1") || s.equals("tur.1") || s.equals("usa.1")) return 2;
        if (s.equals("eng.2") || s.equals("bra.1") || s.equals("arg.1") || s.equals("mex.1") || s.equals("jpn.1") || s.equals("idn.1")) return 3;
        if (s.startsWith("fifa.") || s.startsWith("uefa.") || s.startsWith("afc.")) return 4;
        return 10;
    }

    public static void searchClubsAsync(String query, ClubSearchCallback callback) {
        if (callback == null) return;
        final String trimmed = query == null ? "" : query.trim();
        final Handler main = new Handler(Looper.getMainLooper());
        if (trimmed.isEmpty()) {
            List<ClubOption> popular = new ArrayList<>();
            Collections.addAll(popular, POPULAR_CLUBS);
            main.post(() -> callback.onResult(popular));
            return;
        }
        new Thread(() -> {
            List<ClubOption> results = new ArrayList<>();
            Set<String> seenNames = new HashSet<>();
            String qLower = trimmed.toLowerCase(Locale.ROOT);

            // 1. Local Indonesian Liga 1 & Liga 2 clubs match first (so official ileague.id data takes priority over stale ESPN idn.1)
            for (String[] c : IDN_CLUBS) {
                String k0 = c[0].toLowerCase(Locale.ROOT);
                String k1 = c[1].toLowerCase(Locale.ROOT);
                String k4 = c.length > 4 ? c[4].toLowerCase(Locale.ROOT) : "";
                if (k0.contains(qLower) || k1.contains(qLower) || k4.contains(qLower)) {
                    String norm = k1.trim();
                    if (seenNames.add(norm)) {
                        seenNames.add(k0.trim());
                        results.add(new ClubOption(PREFIX_IDN_TEAM + c[0], c[1], ""));
                    }
                }
            }

            // 2. ESPN Global Soccer Team Search API — sort main men's top-flight teams first & deduplicate by club name
            try {
                String encoded = java.net.URLEncoder.encode(trimmed, "UTF-8");
                String url = "https://site.web.api.espn.com/apis/common/v3/search?query=" + encoded + "&limit=18&type=team&sport=soccer";
                String body = httpGetString(url, false);
                if (body != null) {
                    JSONObject root = new JSONObject(body);
                    JSONArray items = root.optJSONArray("items");
                    if (items != null) {
                        List<Object[]> candidates = new ArrayList<>();
                        for (int i = 0; i < items.length(); i++) {
                            JSONObject obj = items.optJSONObject(i);
                            if (obj == null) continue;
                            String id = obj.optString("id", "").trim();
                            String name = obj.optString("displayName", obj.optString("name", "")).trim();
                            if (id.isEmpty() || name.isEmpty()) continue;
                            String slug = obj.optString("defaultLeagueSlug", obj.optString("league", ""));
                            int prio = clubLeaguePriority(slug, name);
                            candidates.add(new Object[]{prio, i, id, name});
                        }
                        Collections.sort(candidates, (a, b) -> {
                            int cmp = Integer.compare((Integer) a[0], (Integer) b[0]);
                            return cmp != 0 ? cmp : Integer.compare((Integer) a[1], (Integer) b[1]);
                        });
                        for (Object[] c : candidates) {
                            int prio = (Integer) c[0];
                            String id = (String) c[2];
                            String name = (String) c[3];
                            // Skip women's / reserve squads unless user explicitly typed "women" / "ii" / "u21"
                            if (prio >= 100 && !qLower.contains("women") && !qLower.contains("wanita")
                                    && !qLower.contains("u19") && !qLower.contains("u21") && !qLower.contains("u23")) {
                                continue;
                            }
                            String norm = name.toLowerCase(Locale.ROOT);
                            if (seenNames.add(norm)) {
                                results.add(new ClubOption(PREFIX_TEAM + id + ":" + name, name, ""));
                                if (results.size() >= 12) break;
                            }
                        }
                    }
                }
            } catch (Exception e) {
                Log.w(TAG, "Club search failed: " + e.getMessage());
            }

            // 3. Fallback to popular clubs local filter if network returned nothing
            if (results.isEmpty()) {
                for (ClubOption c : POPULAR_CLUBS) {
                    String norm = c.name.toLowerCase(Locale.ROOT);
                    if (norm.contains(qLower) && seenNames.add(norm)) {
                        results.add(new ClubOption(c.filterCode, c.name, ""));
                    }
                }
            }

            main.post(() -> callback.onResult(results));
        }, "football-club-search").start();
    }

    private static String resolveSlugLabel(String slug) {
        if (slug == null || slug.isEmpty()) return "Klub Sepak Bola";
        for (LeagueOption opt : LEAGUE_CATALOG) {
            if (opt.code.equalsIgnoreCase(slug)) return opt.shortName;
        }
        return slug.toUpperCase(Locale.ROOT);
    }

    private static boolean hasLiveOrKickoffMatch(Context context, long now) {
        List<MatchItem> cached = getCachedMatches(context);
        for (MatchItem m : cached) {
            if (m.isLive) return true;
            if (!m.isFinished && m.timestamp > 0
                    && now >= (m.timestamp - 3 * 60_000L)
                    && now <= (m.timestamp + 150 * 60_000L)) {
                return true;
            }
        }
        return false;
    }

    public static void syncForce(Context context, Runnable onUpdated) {
        if (context == null) return;
        SharedPreferences sp = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        sp.edit().remove(KEY_LAST_UPDATE).remove(KEY_CACHE_JSON).apply();
        lastFailedAttemptMs = 0L;
        syncIfDue(context, onUpdated);
    }

    public static void syncIfDue(Context context, Runnable onUpdated) {
        if (context == null) return;
        String mode = getWidgetMode(context);
        if (MODE_NONE.equals(mode)) return;

        SharedPreferences sp = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        long last = sp.getLong(KEY_LAST_UPDATE, 0);
        String cachedLeague = sp.getString(KEY_CACHE_LEAGUE, "");
        String cachedJson = sp.getString(KEY_CACHE_JSON, "");
        String currentFilter = getLeagueFilter(context);
        long now = System.currentTimeMillis();

        boolean hasValidCache = cachedJson != null && cachedJson.length() > 5 && currentFilter.equals(cachedLeague);
        long ttlMs = hasValidCache && hasLiveOrKickoffMatch(context, now) ? LIVE_CACHE_TTL_MS : CACHE_TTL_MS;
        if (hasValidCache && (now - last < ttlMs)) {
            if (onUpdated != null) {
                new Handler(Looper.getMainLooper()).post(onUpdated);
            }
            return;
        }

        if (isSyncing) return;
        if (!hasValidCache && (now - lastFailedAttemptMs < 8_000L)) {
            return;
        }

        isSyncing = true;
        new Thread(() -> {
            try {
                String filter = getLeagueFilter(context);
                List<MatchItem> matches = fetchMatchesForFilter(filter);

                if (!matches.isEmpty()) {
                    JSONArray arr = new JSONArray();
                    for (MatchItem m : matches) {
                        JSONObject obj = new JSONObject();
                        obj.put("id", m.id);
                        obj.put("leagueName", m.leagueName);
                        obj.put("leagueCode", m.leagueCode);
                        obj.put("homeTeam", m.homeTeam);
                        obj.put("awayTeam", m.awayTeam);
                        obj.put("homeShort", m.homeShort);
                        obj.put("awayShort", m.awayShort);
                        obj.put("homeScore", m.homeScore);
                        obj.put("awayScore", m.awayScore);
                        obj.put("statusDetail", m.statusDetail);
                        obj.put("isLive", m.isLive);
                        obj.put("isFinished", m.isFinished);
                        obj.put("timeStr", m.timeStr);
                        obj.put("timestamp", m.timestamp);
                        obj.put("homeLogo", m.homeLogo);
                        obj.put("awayLogo", m.awayLogo);
                        arr.put(obj);
                    }

                    sp.edit()
                            .putString(KEY_CACHE_JSON, arr.toString())
                            .putString(KEY_CACHE_LEAGUE, filter)
                            .putLong(KEY_LAST_UPDATE, System.currentTimeMillis())
                            .apply();
                } else {
                    // Never lock out retries for 15 minutes when offline or empty
                    lastFailedAttemptMs = System.currentTimeMillis();
                }

                if (onUpdated != null) {
                    new Handler(Looper.getMainLooper()).post(onUpdated);
                }
            } catch (Exception e) {
                lastFailedAttemptMs = System.currentTimeMillis();
                Log.w(TAG, "Football sync failed: " + e.getMessage());
            } finally {
                isSyncing = false;
            }
        }, "football-sync").start();
    }

    private static List<MatchItem> fetchMatchesForFilter(String filter) {
        if (filter != null && filter.startsWith(PREFIX_TEAM)) {
            String rest = filter.substring(PREFIX_TEAM.length());
            int sep = rest.indexOf(':');
            String teamId = sep >= 0 ? rest.substring(0, sep) : rest;
            String teamName = (sep >= 0 && sep + 1 < rest.length()) ? rest.substring(sep + 1) : "Klub";
            List<MatchItem> espn = fetchTeamScheduleFromEspn(teamId, teamName, 12);
            if (!espn.isEmpty()) return espn;
            // Fallback for previously saved Indonesian clubs via ESPN ID (e.g. PSBS Biak)
            String[] idnClub = findIdnClub(teamName);
            if (idnClub != null) {
                return fetchIndonesianClubSchedule(idnClub[0], 12);
            }
            return espn;
        }
        if (filter != null && filter.startsWith(PREFIX_IDN_TEAM)) {
            String key = filter.substring(PREFIX_IDN_TEAM.length());
            return fetchIndonesianClubSchedule(key, 12);
        }
        if (LEAGUE_IDN.equals(filter)) {
            List<MatchItem> idn = fetchILeagueCompetition("1", "Liga 1 Indonesia", "LIGA 1", 12);
            if (idn.isEmpty()) {
                idn = fetchStageFromLiveScore("indonesia/super-league", "Liga 1 Indonesia", "LIGA 1", 12);
            }
            if (idn.isEmpty()) {
                idn = fetchLeagueFromEspn("idn.1", "Liga 1 Indonesia", "LIGA 1", 12);
            }
            return idn;
        }
        if (LEAGUE_IDN2.equals(filter)) {
            return fetchILeagueCompetition("2", "Liga 2 Indonesia", "LIGA 2", 12);
        }
        if (LEAGUE_UEFA.equals(filter)) {
            List<MatchItem> uefa = fetchLeagueFromEspn("uefa.nations", "UEFA Nations League", "UEFA", 12);
            if (uefa.isEmpty()) {
                uefa = fetchUefaNationsLeague(12);
            }
            return uefa;
        }
        if (filter != null && !LEAGUE_ALL.equals(filter)) {
            for (LeagueOption opt : LEAGUE_CATALOG) {
                if (opt.code.equals(filter)) {
                    if (opt.liveScoreStage != null) {
                        return fetchSingleLeague(opt.code, opt.liveScoreStage, opt.shortName, opt.badge, 12);
                    }
                    return fetchLeagueFromEspn(opt.code, opt.shortName, opt.badge, 12);
                }
            }
            return fetchLeagueFromEspn(filter, filter.toUpperCase(Locale.ROOT), filter.toUpperCase(Locale.ROOT), 12);
        }

        // LEAGUE_ALL: Gather genuine top-flight matches across major leagues
        List<MatchItem> combined = new ArrayList<>();
        Set<String> seenIds = new HashSet<>();

        String[][] leagues = {
                {"uefa.nations", null, "UEFA Nations League", "UEFA"},
                {"eng.1", "england/premier-league", "Premier League", "EPL"},
                {"uefa.champions", "champions-league/league-stage", "Champions League", "UCL"},
                {"esp.1", "spain/laliga", "La Liga", "LALIGA"},
                {"ita.1", "italy/serie-a", "Serie A", "SERIE A"},
                {"ger.1", "germany/bundesliga", "Bundesliga", "BUNDESLIGA"}
        };

        for (String[] lg : leagues) {
            List<MatchItem> items = fetchLeagueFromEspn(lg[0], lg[2], lg[3], 4);
            if (items.isEmpty() && lg[1] != null) {
                items = fetchStageFromLiveScore(lg[1], lg[2], lg[3], 4);
            }
            for (MatchItem m : items) {
                String key = (m.homeTeam + "_" + m.awayTeam).toLowerCase(Locale.ROOT);
                if (seenIds.add(key)) combined.add(m);
            }
        }

        // Also include Liga 1 Indonesia upcoming fixtures
        List<MatchItem> idnItems = fetchILeagueCompetition("1", "Liga 1 Indonesia", "LIGA 1", 3);
        if (idnItems.isEmpty()) {
            idnItems = fetchStageFromLiveScore("indonesia/super-league", "Liga 1 Indonesia", "LIGA 1", 3);
        }
        for (MatchItem m : idnItems) {
            String key = (m.homeTeam + "_" + m.awayTeam).toLowerCase(Locale.ROOT);
            if (seenIds.add(key)) combined.add(m);
        }

        sortMatches(combined);
        if (combined.size() > 15) {
            return new ArrayList<>(combined.subList(0, 15));
        }
        return combined;
    }

    private static List<MatchItem> fetchSingleLeague(String espnSlug, String liveScoreStage, String leagueName, String leagueCode, int limit) {
        List<MatchItem> items = fetchLeagueFromEspn(espnSlug, leagueName, leagueCode, limit);
        if (!items.isEmpty()) return items;
        return fetchStageFromLiveScore(liveScoreStage, leagueName, leagueCode, limit);
    }

    /**
     * Primary Engine: ESPN Public Scoreboard + Calendar API.
     * Unblocked on all Indonesian ISPs (Indihome, Telkomsel, Biznet, XL, FirstMedia).
     */
    private static List<MatchItem> fetchLeagueFromEspn(String slug, String defaultLeagueName, String leagueCode, int limit) {
        List<MatchItem> upcomingAndLive = new ArrayList<>();
        List<MatchItem> recentFinished = new ArrayList<>();
        long now = System.currentTimeMillis();

        try {
            SimpleDateFormat ymdFmt = new SimpleDateFormat("yyyyMMdd", Locale.US);
            ymdFmt.setTimeZone(TimeZone.getTimeZone("UTC"));
            String todayUtc = ymdFmt.format(new Date(now - 6 * 3600_000L));

            // 1. Discover exact upcoming matchday dates via ESPN ondays calendar
            List<String> targetDates = new ArrayList<>();
            String ondaysJson = httpGetString("https://sports.core.api.espn.com/v2/sports/soccer/leagues/" + slug + "/calendar/ondays", false);
            if (ondaysJson != null) {
                JSONObject root = new JSONObject(ondaysJson);
                JSONObject evDate = root.optJSONObject("eventDate");
                JSONArray dates = evDate != null ? evDate.optJSONArray("dates") : null;
                if (dates != null) {
                    for (int i = 0; i < dates.length(); i++) {
                        String raw = dates.optString(i, "");
                        if (raw.length() >= 10) {
                            String ymd = raw.substring(0, 10).replace("-", "");
                            if (ymd.compareTo(todayUtc) >= 0) {
                                targetDates.add(ymd);
                                if (targetDates.size() >= 2) break;
                            }
                        }
                    }
                }
            }

            // 2. Fetch scoreboard for discovered upcoming dates (or default scoreboard if none)
            if (targetDates.isEmpty()) {
                String sbJson = httpGetString("https://site.api.espn.com/apis/site/v2/sports/soccer/" + slug + "/scoreboard", false);
                if (sbJson != null) {
                    parseEspnScoreboardJson(sbJson, defaultLeagueName, leagueCode, now, upcomingAndLive, recentFinished);
                }
            } else {
                for (String d : targetDates) {
                    String sbJson = httpGetString("https://site.api.espn.com/apis/site/v2/sports/soccer/" + slug + "/scoreboard?dates=" + d, false);
                    if (sbJson != null) {
                        parseEspnScoreboardJson(sbJson, defaultLeagueName, leagueCode, now, upcomingAndLive, recentFinished);
                    }
                    if (upcomingAndLive.size() >= limit) break;
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "ESPN fetch failed for " + slug + ": " + e.getMessage());
        }

        List<MatchItem> result = !upcomingAndLive.isEmpty() ? upcomingAndLive : recentFinished;
        sortMatches(result);
        if (result.size() > limit) {
            return new ArrayList<>(result.subList(0, limit));
        }
        return result;
    }

    private static List<MatchItem> fetchTeamScheduleFromEspn(String teamId, String teamName, int limit) {
        List<MatchItem> upcomingAndLive = new ArrayList<>();
        List<MatchItem> recentFinished = new ArrayList<>();
        Set<String> seenIds = new HashSet<>();
        long now = System.currentTimeMillis();
        try {
            // 1. Fetch upcoming & live fixtures across ALL competitions (?fixture=true is required by ESPN API)
            String fixturesUrl = "https://site.api.espn.com/apis/site/v2/sports/soccer/all/teams/" + teamId + "/schedule?fixture=true";
            String fixturesBody = httpGetString(fixturesUrl, false);
            if (fixturesBody != null) {
                List<MatchItem> tmpUp = new ArrayList<>();
                List<MatchItem> tmpFin = new ArrayList<>();
                parseEspnScoreboardJson(fixturesBody, teamName, "CLUB", now, tmpUp, tmpFin);
                for (MatchItem m : tmpUp) {
                    if (seenIds.add(m.id)) upcomingAndLive.add(m);
                }
                for (MatchItem m : tmpFin) {
                    if (seenIds.add(m.id)) recentFinished.add(m);
                }
            }

            // 2. Also check default /schedule for any currently LIVE match (or fallback results when off-season)
            String resultsUrl = "https://site.api.espn.com/apis/site/v2/sports/soccer/all/teams/" + teamId + "/schedule";
            String resultsBody = httpGetString(resultsUrl, false);
            if (resultsBody != null) {
                List<MatchItem> tmpUp = new ArrayList<>();
                List<MatchItem> tmpFin = new ArrayList<>();
                parseEspnScoreboardJson(resultsBody, teamName, "CLUB", now, tmpUp, tmpFin);
                for (MatchItem m : tmpUp) {
                    if (seenIds.add(m.id)) upcomingAndLive.add(m);
                }
                for (MatchItem m : tmpFin) {
                    if (seenIds.add(m.id)) recentFinished.add(m);
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "ESPN team schedule fetch failed for " + teamId + ": " + e.getMessage());
        }

        // Prioritize LIVE first, then nearest upcoming matches; only show finished matches if no upcoming fixtures exist
        Collections.sort(upcomingAndLive, (a, b) -> {
            if (a.isLive != b.isLive) return a.isLive ? -1 : 1;
            return Long.compare(a.timestamp, b.timestamp);
        });
        if (!upcomingAndLive.isEmpty()) {
            return upcomingAndLive.size() > limit
                    ? new ArrayList<>(upcomingAndLive.subList(0, limit))
                    : upcomingAndLive;
        }
        Collections.sort(recentFinished, (a, b) -> Long.compare(b.timestamp, a.timestamp));
        int finCap = Math.min(limit, 5);
        return recentFinished.size() > finCap
                ? new ArrayList<>(recentFinished.subList(0, finCap))
                : recentFinished;
    }

    private static String[] findIdnClub(String query) {
        if (query == null || query.trim().isEmpty()) return null;
        String q = query.trim().toLowerCase(Locale.ROOT);
        for (String[] c : IDN_CLUBS) {
            if (c[0].equalsIgnoreCase(q) || c[1].equalsIgnoreCase(q)) return c;
        }
        for (String[] c : IDN_CLUBS) {
            String k0 = c[0].toLowerCase(Locale.ROOT);
            String k1 = c[1].toLowerCase(Locale.ROOT);
            String k4 = c.length > 4 ? c[4].toLowerCase(Locale.ROOT) : "";
            if (q.contains(k0) || k0.contains(q) || q.contains(k1) || k1.contains(q) || k4.contains(q)) {
                return c;
            }
        }
        return null;
    }

    private static List<MatchItem> fetchIndonesianClubSchedule(String key, int limit) {
        String[] club = findIdnClub(key);
        if (club != null) {
            discoverILeagueSeasonSlugs();
            boolean isLiga2 = "2".equals(club[2]);
            String compSlug = isLiga2 ? sILeagueL2Slug : sILeagueL1Slug;
            String leagueName = isLiga2 ? "Liga 2 Indonesia" : "Liga 1 Indonesia";
            String leagueCode = isLiga2 ? "LIGA 2" : "LIGA 1";
            String clubSlug = club[3];

            List<MatchItem> matches = fetchILeagueClubSchedule(compSlug, clubSlug, leagueName, leagueCode, limit);
            if (!matches.isEmpty()) {
                return matches;
            }
        }
        // Fallback to LiveScore / ESPN for Liga 1
        String qLower = key != null ? key.toLowerCase(Locale.ROOT) : "";
        List<MatchItem> idn = fetchStageFromLiveScore("indonesia/super-league", "Liga 1 Indonesia", "LIGA 1", 200);
        if (idn.isEmpty()) {
            idn = fetchLeagueFromEspn("idn.1", "Liga 1 Indonesia", "LIGA 1", 200);
        }
        List<MatchItem> filtered = new ArrayList<>();
        for (MatchItem m : idn) {
            if (m.homeTeam.toLowerCase(Locale.ROOT).contains(qLower)
                    || m.awayTeam.toLowerCase(Locale.ROOT).contains(qLower)) {
                filtered.add(m);
                if (filtered.size() >= limit) break;
            }
        }
        return filtered;
    }

    /**
     * Auto-discovers active PT LIB / I-League season slugs from https://ileague.id/ (cached 6 hours)
     * so Liga 1 (BRI Super League) and Liga 2 (Pegadaian Championship) keep working across seasons.
     */
    private static void discoverILeagueSeasonSlugs() {
        long now = System.currentTimeMillis();
        if (now - sILeagueSlugCheckedMs < 6 * 3600_000L) return;
        sILeagueSlugCheckedMs = now;
        try {
            String html = httpGetString("https://ileague.id/", false);
            if (html == null || html.isEmpty()) return;
            Matcher m1 = Pattern.compile("(BRI_SUPER_LEAGUE_\\d{4}-\\d{2})").matcher(html);
            if (m1.find()) sILeagueL1Slug = m1.group(1);
            Matcher m2 = Pattern.compile("(PEGADAIAN_CHAMPIONSHIP_\\d{4}-\\d{2})").matcher(html);
            if (m2.find()) sILeagueL2Slug = m2.group(1);
        } catch (Exception ignored) {}
    }

    private static Map<String, String[]> fetchILeagueLiveScores(String compSlug) {
        Map<String, String[]> liveMap = new HashMap<>();
        try {
            String html = httpGetString("https://ileague.id/home/index/" + compSlug, false);
            if (html == null || html.isEmpty()) return liveMap;
            Pattern livePat = Pattern.compile("id=\"live_\\d+\">\\s*(\\d+\\s*:\\s*\\d+)\\s*<");
            Pattern titlePat = Pattern.compile("title=\"([^\"]+)\"");
            Matcher lm = livePat.matcher(html);
            while (lm.find()) {
                String scoreStr = lm.group(1).replaceAll("\\s+", "");
                String[] parts = scoreStr.split(":");
                if (parts.length != 2) continue;
                int start = Math.max(0, lm.start() - 360);
                int end = Math.min(html.length(), lm.end() + 360);
                String window = html.substring(start, end);
                List<String> titles = new ArrayList<>();
                Matcher tm = titlePat.matcher(window);
                while (tm.find()) {
                    titles.add(tm.group(1).trim().toUpperCase(Locale.ROOT));
                }
                if (titles.size() >= 2) {
                    String pairKey = normalizeILeagueKey(titles.get(0)) + "|" + normalizeILeagueKey(titles.get(1));
                    liveMap.put(pairKey, new String[]{parts[0], parts[1]});
                }
            }
        } catch (Exception ignored) {}
        return liveMap;
    }

    private static String normalizeILeagueKey(String raw) {
        if (raw == null) return "";
        return raw.toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]", "");
    }

    private static List<MatchItem> fetchILeagueClubSchedule(String compSlug, String clubSlug,
                                                            String leagueName, String leagueCode, int limit) {
        List<MatchItem> upcomingAndLive = new ArrayList<>();
        List<MatchItem> recentFinished = new ArrayList<>();
        try {
            Map<String, String[]> liveScores = fetchILeagueLiveScores(compSlug);
            String html = httpGetString("https://ileague.id/clubs/single/" + compSlug + "/" + clubSlug, false);
            if (html != null && !html.isEmpty()) {
                parseILeagueHtmlBlocks(html, leagueName, leagueCode, liveScores, upcomingAndLive, recentFinished);
            }
        } catch (Exception e) {
            Log.w(TAG, "I-League club fetch failed for " + clubSlug + ": " + e.getMessage());
        }
        return finalizeILeagueList(upcomingAndLive, recentFinished, limit);
    }

    private static List<MatchItem> fetchILeagueCompetition(String tier, String leagueName, String leagueCode, int limit) {
        discoverILeagueSeasonSlugs();
        String compSlug = "2".equals(tier) ? sILeagueL2Slug : sILeagueL1Slug;
        List<MatchItem> upcomingAndLive = new ArrayList<>();
        List<MatchItem> recentFinished = new ArrayList<>();
        try {
            Map<String, String[]> liveScores = fetchILeagueLiveScores(compSlug);
            String curHtml = httpGetString("https://ileague.id/fixtures/index/" + compSlug, false);
            if (curHtml != null && !curHtml.isEmpty()) {
                parseILeagueHtmlBlocks(curHtml, leagueName, leagueCode, liveScores, upcomingAndLive, recentFinished);
                // Discover current matchweek & fetch next matchweek if we need more upcoming fixtures
                if (upcomingAndLive.size() < limit) {
                    Matcher gwM = Pattern.compile("<option value=\"(\\d+)\"\\s+selected").matcher(curHtml);
                    if (gwM.find()) {
                        int gw = Integer.parseInt(gwM.group(1));
                        String nextHtml = httpGetString("https://ileague.id/fixtures/index/" + compSlug + "/" + (gw + 1) + "/0", false);
                        if (nextHtml != null && !nextHtml.isEmpty()) {
                            parseILeagueHtmlBlocks(nextHtml, leagueName, leagueCode, liveScores, upcomingAndLive, recentFinished);
                        }
                    }
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "I-League competition fetch failed for " + compSlug + ": " + e.getMessage());
        }
        return finalizeILeagueList(upcomingAndLive, recentFinished, limit);
    }

    private static List<MatchItem> finalizeILeagueList(List<MatchItem> upcomingAndLive,
                                                       List<MatchItem> recentFinished, int limit) {
        Collections.sort(upcomingAndLive, (a, b) -> {
            if (a.isLive != b.isLive) return a.isLive ? -1 : 1;
            return Long.compare(a.timestamp, b.timestamp);
        });
        if (!upcomingAndLive.isEmpty()) {
            return upcomingAndLive.size() > limit
                    ? new ArrayList<>(upcomingAndLive.subList(0, limit))
                    : upcomingAndLive;
        }
        Collections.sort(recentFinished, (a, b) -> Long.compare(b.timestamp, a.timestamp));
        int finCap = Math.min(limit, 5);
        return recentFinished.size() > finCap
                ? new ArrayList<>(recentFinished.subList(0, finCap))
                : recentFinished;
    }

    private static void parseILeagueHtmlBlocks(String html, String leagueName, String leagueCode,
                                               Map<String, String[]> liveScores,
                                               List<MatchItem> upcomingAndLive, List<MatchItem> recentFinished) {
        Pattern blockPat = Pattern.compile(
                "<a\\s+class=\"table-row\"\\s+href=\"https://ileague\\.id/result/detail/[^/]+/(\\d{4}-\\d{2}-\\d{2})/([^/]+)/([^\"/]+)\"[^>]*>(.*?)</a>",
                Pattern.DOTALL);
        Pattern boldPat = Pattern.compile("<b[^>]*>([^<]+)</b>");
        Pattern logoPat = Pattern.compile("src=\"(https://assets\\.ileague\\.id/uploads/images/logo/[^\"]+)\"");
        Pattern badgePat = Pattern.compile("<span\\s+class=\"badge[^>]*>(.*?)</span>\\s*</td>", Pattern.DOTALL);
        Pattern scorePat = Pattern.compile("(\\d+)\\s*:\\s*(\\d+)");
        Pattern timePat = Pattern.compile("(\\d{2}):(\\d{2})");

        long now = System.currentTimeMillis();
        Set<String> seen = new HashSet<>();
        for (MatchItem ex : upcomingAndLive) seen.add(ex.id);
        for (MatchItem ex : recentFinished) seen.add(ex.id);

        Matcher bm = blockPat.matcher(html);
        while (bm.find()) {
            String dateStr = bm.group(1);
            String homeSlug = bm.group(2);
            String awaySlug = bm.group(3);
            String inner = bm.group(4);
            String matchId = "il_" + dateStr + "_" + homeSlug + "_" + awaySlug;
            if (!seen.add(matchId)) continue;

            List<String> teams = new ArrayList<>();
            Matcher tm = boldPat.matcher(inner);
            while (tm.find()) {
                String t = tm.group(1).trim();
                if (!t.isEmpty()) teams.add(t);
            }
            if (teams.size() < 2) continue;

            String rawHome = teams.get(0);
            String rawAway = teams.get(1);
            String homeName = formatILeagueTeamName(rawHome);
            String awayName = formatILeagueTeamName(rawAway);

            List<String> logos = new ArrayList<>();
            Matcher lm = logoPat.matcher(inner);
            while (lm.find()) {
                logos.add(lm.group(1).trim());
                if (logos.size() >= 2) break;
            }
            String homeLogo = logos.size() > 0 ? logos.get(0) : "";
            String awayLogo = logos.size() > 1 ? logos.get(1) : "";

            String badgeText = "";
            Matcher badgeM = badgePat.matcher(inner);
            if (badgeM.find()) {
                badgeText = badgeM.group(1).replaceAll("<[^>]+>", " ").replaceAll("\\s+", " ").trim();
            }

            boolean isFinished = badgeText.toUpperCase(Locale.ROOT).contains("FT");
            boolean isLive = false;
            String homeScore = "";
            String awayScore = "";
            String statusDetail = "";
            int hour = 15, minute = 30;

            String pairKey = normalizeILeagueKey(rawHome) + "|" + normalizeILeagueKey(rawAway);
            if (!isFinished && liveScores != null && liveScores.containsKey(pairKey)) {
                String[] ls = liveScores.get(pairKey);
                isLive = true;
                homeScore = ls[0];
                awayScore = ls[1];
                statusDetail = "";
            } else if (isFinished) {
                Matcher sm = scorePat.matcher(badgeText);
                if (sm.find()) {
                    homeScore = sm.group(1);
                    awayScore = sm.group(2);
                }
            } else {
                Matcher tmm = timePat.matcher(badgeText);
                if (tmm.find()) {
                    hour = Integer.parseInt(tmm.group(1));
                    minute = Integer.parseInt(tmm.group(2));
                }
            }

            long ts = now;
            try {
                String[] dp = dateStr.split("-");
                Calendar cal = Calendar.getInstance(TimeZone.getTimeZone("Asia/Jakarta"));
                cal.set(Integer.parseInt(dp[0]), Integer.parseInt(dp[1]) - 1, Integer.parseInt(dp[2]), hour, minute, 0);
                cal.set(Calendar.MILLISECOND, 0);
                ts = cal.getTimeInMillis();
            } catch (Exception ignored) {}

            // If kickoff already passed within 2h15m and not marked FT yet, mark LIVE so active match stays highlighted
            if (!isFinished && !isLive && ts <= now && (now - ts) < 135 * 60_000L) {
                isLive = true;
                statusDetail = "";
                if (homeScore.isEmpty()) homeScore = "0";
                if (awayScore.isEmpty()) awayScore = "0";
            }

            String timeStr = formatTimestampWib(ts);
            MatchItem item = new MatchItem(
                    matchId, leagueName, leagueCode,
                    homeName, awayName, makeShortName(homeName), makeShortName(awayName),
                    homeScore, awayScore, statusDetail, isLive, isFinished,
                    timeStr, ts, homeLogo, awayLogo
            );

            if (isFinished) {
                recentFinished.add(item);
            } else if (isLive || ts >= now - 3 * 3600_000L) {
                upcomingAndLive.add(item);
            }
        }
    }

    private static String formatILeagueTeamName(String raw) {
        if (raw == null) return "";
        String cleaned = raw.trim().replaceAll("\\s+", " ");
        String upper = cleaned.toUpperCase(Locale.ROOT);
        if (upper.equals("BORNEO FC SAMARINDA")) return "Borneo FC";
        if (upper.equals("DEWA UNITED BANTEN FC")) return "Dewa United";
        if (upper.equals("BALI UNITED FC")) return "Bali United";
        if (upper.equals("MADURA UNITED FC")) return "Madura United";
        if (upper.equals("BHAYANGKARA LAMPUNG FC")) return "Bhayangkara FC";
        if (upper.equals("PERSITA")) return "Persita Tangerang";
        if (upper.equals("ISENMULANG KALTENG FC")) return "Isenmulang Kalteng";
        String[] words = cleaned.toLowerCase(Locale.ROOT).split(" ");
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < words.length; i++) {
            String w = words[i];
            if (w.isEmpty()) continue;
            if (sb.length() > 0) sb.append(' ');
            String wu = w.toUpperCase(Locale.ROOT);
            if (wu.equals("FC") || wu.equals("PS") || wu.equals("PSBS") || wu.equals("PSIS")
                    || wu.equals("PSMS") || wu.equals("PSIM") || wu.equals("PSS") || wu.equals("PSM")
                    || wu.equals("PSPS") || wu.equals("PSGC") || wu.equals("RANS")) {
                sb.append(wu);
            } else {
                sb.append(Character.toUpperCase(w.charAt(0))).append(w.substring(1));
            }
        }
        return sb.toString();
    }

    private static String extractEspnLogo(JSONObject teamObj) {
        if (teamObj == null) return "";
        String direct = teamObj.optString("logo", "").trim();
        if (!direct.isEmpty()) return direct;
        JSONArray logos = teamObj.optJSONArray("logos");
        if (logos != null && logos.length() > 0) {
            JSONObject first = logos.optJSONObject(0);
            if (first != null) {
                return first.optString("href", "").trim();
            }
        }
        return "";
    }

    /**
     * Loads a crisp 64px club crest asynchronously with memory + disk caching and a clean
     * circular monogram fallback so the widget never shows empty/broken placeholders.
     */
    public static void loadTeamCrest(Context context, String logoUrl, String teamShort, ImageView target) {
        if (context == null || target == null) return;
        String url = logoUrl != null ? logoUrl.trim() : "";
        String tagKey = !url.isEmpty() ? url : ("mono:" + (teamShort != null ? teamShort : ""));
        target.setTag(tagKey);

        if (!url.isEmpty()) {
            Bitmap mem = sCrestMemCache.get(url);
            if (mem != null && !mem.isRecycled()) {
                target.setImageBitmap(mem);
                return;
            }
        }

        // Instant clean monogram placeholder while fetching (or when club has no logo URL)
        target.setImageBitmap(getOrCreateMonogram(teamShort));
        if (url.isEmpty()) return;

        final Context appCtx = context.getApplicationContext();
        sCrestExecutor.execute(() -> {
            Bitmap bmp = loadCrestBitmapBlocking(appCtx, url);
            if (bmp != null) {
                sCrestMemCache.put(url, bmp);
                sMainHandler.post(() -> {
                    if (tagKey.equals(target.getTag())) {
                        target.setImageBitmap(bmp);
                    }
                });
            }
        });
    }

    private static Bitmap getOrCreateMonogram(String rawShort) {
        String label = (rawShort != null && !rawShort.trim().isEmpty())
                ? rawShort.trim().replaceAll("\\s+", "").toUpperCase(Locale.ROOT)
                : "FC";
        if (label.length() > 3) label = label.substring(0, 3);
        String key = "mono_" + label;
        Bitmap cached = sCrestMemCache.get(key);
        if (cached != null && !cached.isRecycled()) return cached;

        int sz = 64;
        Bitmap bmp = Bitmap.createBitmap(sz, sz, Bitmap.Config.ARGB_8888);
        Canvas cv = new Canvas(bmp);
        Paint bg = new Paint(Paint.ANTI_ALIAS_FLAG);
        int hash = Math.abs(label.hashCode());
        int[] palette = {0xFF2563EB, 0xFF0891B2, 0xFF059669, 0xFF4F46E5, 0xFFDC2626, 0xFF7C3AED, 0xFF334155};
        bg.setColor(palette[hash % palette.length]);
        cv.drawCircle(sz / 2f, sz / 2f, sz / 2f - 2f, bg);

        Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
        ring.setStyle(Paint.Style.STROKE);
        ring.setStrokeWidth(2.5f);
        ring.setColor(0x66FFFFFF);
        cv.drawCircle(sz / 2f, sz / 2f, sz / 2f - 3f, ring);

        Paint txt = new Paint(Paint.ANTI_ALIAS_FLAG);
        txt.setColor(0xFFFFFFFF);
        txt.setTextAlign(Paint.Align.CENTER);
        txt.setTypeface(Typeface.DEFAULT_BOLD);
        txt.setTextSize(label.length() <= 2 ? 24f : 19f);
        Paint.FontMetrics fm = txt.getFontMetrics();
        float baseline = (sz / 2f) - (fm.ascent + fm.descent) / 2f;
        cv.drawText(label, sz / 2f, baseline, txt);

        sCrestMemCache.put(key, bmp);
        return bmp;
    }

    private static Bitmap loadCrestBitmapBlocking(Context appCtx, String urlStr) {
        try {
            File dir = new File(appCtx.getCacheDir(), "team_crests");
            if (!dir.exists()) dir.mkdirs();
            File diskFile = new File(dir, Integer.toHexString(urlStr.hashCode()) + ".png");
            if (diskFile.exists() && diskFile.length() > 128) {
                Bitmap fromDisk = BitmapFactory.decodeFile(diskFile.getAbsolutePath());
                if (fromDisk != null) return fromDisk;
            }

            Bitmap raw = null;
            boolean isLiveScoreCdn = urlStr.contains("livescore.com");
            if (!isLiveScoreCdn || !sLiveScoreCdnDirectOnly) {
                HttpURLConnection conn = null;
                try {
                    conn = (HttpURLConnection) new URL(urlStr).openConnection();
                    conn.setConnectTimeout(2500);
                    conn.setReadTimeout(3500);
                    conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Android TV)");
                    if (conn.getResponseCode() == 200) {
                        try (InputStream is = conn.getInputStream()) {
                            raw = BitmapFactory.decodeStream(is);
                        }
                    }
                } catch (Exception ignored) {
                } finally {
                    if (conn != null) conn.disconnect();
                }
            }

            // Fallback via Direct-IP DoH (8.8.8.8 / 1.1.1.1) + Direct TLS SNI if ISP DNS blocks livescore.com CDN
            if (raw == null && isLiveScoreCdn) {
                byte[] bytes = downloadBytesViaDirectTls(urlStr);
                if (bytes != null && bytes.length > 64) {
                    raw = BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
                    if (raw != null) {
                        sLiveScoreCdnDirectOnly = true;
                    }
                }
            }

            if (raw != null) {
                int targetSz = 64;
                Bitmap scaled;
                if (raw.getWidth() > targetSz || raw.getHeight() > targetSz) {
                    float ratio = Math.min((float) targetSz / raw.getWidth(), (float) targetSz / raw.getHeight());
                    int nw = Math.max(1, Math.round(raw.getWidth() * ratio));
                    int nh = Math.max(1, Math.round(raw.getHeight() * ratio));
                    scaled = Bitmap.createScaledBitmap(raw, nw, nh, true);
                    if (scaled != raw) raw.recycle();
                } else {
                    scaled = raw;
                }
                try (FileOutputStream fos = new FileOutputStream(diskFile)) {
                    scaled.compress(Bitmap.CompressFormat.PNG, 95, fos);
                } catch (Exception ignored) {}
                return scaled;
            }
        } catch (Exception ignored) {}
        return null;
    }

    private static String resolveHostViaDoh(String host) {
        synchronized (sDohHostIps) {
            String cached = sDohHostIps.get(host);
            if (cached != null) return cached;
        }
        String[] endpoints = new String[] {
                "https://8.8.8.8/resolve?name=" + host + "&type=A",
                "https://1.1.1.1/dns-query?name=" + host + "&type=A",
                "https://dns.google/resolve?name=" + host + "&type=A"
        };
        for (String endpoint : endpoints) {
            HttpURLConnection dohConn = null;
            try {
                URL dohUrl = new URL(endpoint);
                dohConn = (HttpURLConnection) dohUrl.openConnection();
                dohConn.setConnectTimeout(2500);
                dohConn.setReadTimeout(2500);
                dohConn.setRequestProperty("Accept", "application/dns-json");
                dohConn.setRequestProperty("User-Agent", "Mozilla/5.0 (Android TV)");
                if (dohConn.getResponseCode() == 200) {
                    try (BufferedReader br = new BufferedReader(new InputStreamReader(dohConn.getInputStream(), StandardCharsets.UTF_8))) {
                        StringBuilder sb = new StringBuilder();
                        String line;
                        while ((line = br.readLine()) != null) sb.append(line);
                        JSONObject dnsJson = new JSONObject(sb.toString());
                        JSONArray answers = dnsJson.optJSONArray("Answer");
                        if (answers != null) {
                            for (int i = 0; i < answers.length(); i++) {
                                JSONObject a = answers.optJSONObject(i);
                                if (a != null && a.optInt("type") == 1) {
                                    String ip = a.optString("data", "").trim();
                                    if (!ip.isEmpty()) {
                                        synchronized (sDohHostIps) {
                                            sDohHostIps.put(host, ip);
                                        }
                                        return ip;
                                    }
                                }
                            }
                        }
                    }
                }
            } catch (Exception ignored) {
            } finally {
                if (dohConn != null) dohConn.disconnect();
            }
        }
        if ("lsm-static-prod.livescore.com".equalsIgnoreCase(host)) {
            return "34.107.154.30";
        }
        return null;
    }

    private static byte[] downloadBytesViaDirectTls(String urlStr) {
        Socket rawSocket = null;
        SSLSocket sslSocket = null;
        try {
            URL url = new URL(urlStr);
            String host = url.getHost();
            String path = url.getFile();
            String ip = resolveHostViaDoh(host);
            if (ip == null) return null;

            rawSocket = new Socket();
            rawSocket.connect(new InetSocketAddress(ip, 443), 3500);
            rawSocket.setSoTimeout(4500);

            SSLSocketFactory factory = (SSLSocketFactory) SSLSocketFactory.getDefault();
            sslSocket = (SSLSocket) factory.createSocket(rawSocket, host, 443, true);
            sslSocket.startHandshake();
            if (!HttpsURLConnection.getDefaultHostnameVerifier().verify(host, sslSocket.getSession())) {
                return null;
            }

            // Use HTTP/1.0 so server returns raw binary PNG without chunked framing
            String req = "GET " + path + " HTTP/1.0\r\n"
                    + "Host: " + host + "\r\n"
                    + "User-Agent: Mozilla/5.0 (Android TV)\r\n"
                    + "Connection: close\r\n\r\n";
            OutputStream os = sslSocket.getOutputStream();
            os.write(req.getBytes(StandardCharsets.US_ASCII));
            os.flush();

            InputStream is = sslSocket.getInputStream();
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = is.read(buf)) != -1) {
                baos.write(buf, 0, n);
            }
            byte[] all = baos.toByteArray();
            // Locate \r\n\r\n header/body boundary
            int bodyStart = -1;
            for (int i = 0; i < all.length - 3; i++) {
                if (all[i] == '\r' && all[i + 1] == '\n' && all[i + 2] == '\r' && all[i + 3] == '\n') {
                    bodyStart = i + 4;
                    break;
                }
            }
            if (bodyStart <= 0 || bodyStart >= all.length) return null;
            String headerStr = new String(all, 0, bodyStart, StandardCharsets.US_ASCII);
            if (!headerStr.contains(" 200 ")) return null;

            int bodyLen = all.length - bodyStart;
            byte[] body = new byte[bodyLen];
            System.arraycopy(all, bodyStart, body, 0, bodyLen);
            return body;
        } catch (Exception ignored) {
            return null;
        } finally {
            try { if (sslSocket != null) sslSocket.close(); } catch (Exception ignored) {}
            try { if (rawSocket != null) rawSocket.close(); } catch (Exception ignored) {}
        }
    }

    private static String extractEspnScore(JSONObject competitor) {
        if (competitor == null) return "0";
        Object raw = competitor.opt("score");
        if (raw instanceof JSONObject) {
            return ((JSONObject) raw).optString("displayValue", "0");
        }
        return competitor.optString("score", "0");
    }

    private static void parseEspnScoreboardJson(String json, String defaultLeagueName, String leagueCode, long now,
                                                List<MatchItem> upcomingAndLive, List<MatchItem> recentFinished) {
        try {
            JSONObject root = new JSONObject(json);
            JSONArray events = root.optJSONArray("events");
            if (events == null) return;

            SimpleDateFormat isoFmt = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm'Z'", Locale.US);
            isoFmt.setTimeZone(TimeZone.getTimeZone("UTC"));
            SimpleDateFormat isoSecFmt = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US);
            isoSecFmt.setTimeZone(TimeZone.getTimeZone("UTC"));

            for (int i = 0; i < events.length(); i++) {
                JSONObject ev = events.optJSONObject(i);
                if (ev == null) continue;

                String id = ev.optString("id", String.valueOf(i));
                String dateStr = ev.optString("date", "");
                long ts = now;
                try {
                    Date d = dateStr.length() > 17 ? isoSecFmt.parse(dateStr) : isoFmt.parse(dateStr);
                    if (d != null) ts = d.getTime();
                } catch (Exception ignored) {}

                JSONArray comps = ev.optJSONArray("competitions");
                if (comps == null || comps.length() == 0) continue;
                JSONObject comp = comps.optJSONObject(0);
                if (comp == null) continue;

                JSONObject statusObj = ev.optJSONObject("status");
                if (statusObj == null) statusObj = comp.optJSONObject("status");
                JSONObject typeObj = statusObj != null ? statusObj.optJSONObject("type") : null;
                String state = typeObj != null ? typeObj.optString("state", "pre") : "pre";
                String shortDetail = typeObj != null ? typeObj.optString("shortDetail", "") : "";

                boolean isLive = "in".equalsIgnoreCase(state);
                boolean isFinished = "post".equalsIgnoreCase(state);

                JSONArray competitors = comp.optJSONArray("competitors");
                if (competitors == null || competitors.length() < 2) continue;

                JSONObject homeComp = competitors.optJSONObject(0);
                JSONObject awayComp = competitors.optJSONObject(1);
                for (int c = 0; c < competitors.length(); c++) {
                    JSONObject item = competitors.optJSONObject(c);
                    if (item == null) continue;
                    if ("home".equalsIgnoreCase(item.optString("homeAway"))) homeComp = item;
                    else if ("away".equalsIgnoreCase(item.optString("homeAway"))) awayComp = item;
                }
                if (homeComp == null || awayComp == null) continue;

                JSONObject hTeam = homeComp.optJSONObject("team");
                JSONObject aTeam = awayComp.optJSONObject("team");
                String rawHome = hTeam != null ? hTeam.optString("displayName", hTeam.optString("name", "Home")) : "Home";
                String rawAway = aTeam != null ? aTeam.optString("displayName", aTeam.optString("name", "Away")) : "Away";

                String homeName = cleanTeamName(rawHome);
                String awayName = cleanTeamName(rawAway);
                String homeShort = hTeam != null ? hTeam.optString("abbreviation", makeShortName(homeName)) : makeShortName(homeName);
                String awayShort = aTeam != null ? aTeam.optString("abbreviation", makeShortName(awayName)) : makeShortName(awayName);
                String homeLogo = extractEspnLogo(hTeam);
                String awayLogo = extractEspnLogo(aTeam);

                String homeScore = extractEspnScore(homeComp);
                String awayScore = extractEspnScore(awayComp);
                String timeStr = formatTimestampWib(ts);

                // In team schedule mode, show the actual competition name from league/season
                String matchLeagueName = defaultLeagueName;
                if ("CLUB".equals(leagueCode)) {
                    JSONObject leagueObj = ev.optJSONObject("league");
                    String lgName = leagueObj != null ? leagueObj.optString("name", leagueObj.optString("shortName", "")).trim() : "";
                    if (!lgName.isEmpty()) {
                        matchLeagueName = lgName.replaceFirst("^(Spanish|English|Italian|German|French)\\s+", "");
                    } else {
                        JSONObject seasonObj = ev.optJSONObject("season");
                        String seasonName = seasonObj != null ? seasonObj.optString("displayName", "") : "";
                        if (!seasonName.isEmpty()) {
                            matchLeagueName = seasonName.replaceFirst("^\\d{4}(-\\d{2})?\\s+", "");
                        }
                    }
                }

                MatchItem match = new MatchItem(
                        id, matchLeagueName, leagueCode,
                        homeName, awayName, homeShort, awayShort,
                        homeScore, awayScore,
                        isLive ? shortDetail : "", isLive, isFinished,
                        timeStr, ts, homeLogo, awayLogo
                );

                if (isFinished) {
                    recentFinished.add(match);
                } else {
                    upcomingAndLive.add(match);
                }
            }
        } catch (Exception ignored) {}
    }

    /**
     * Secondary Engine: LiveScore Stage API with automatic DoH / Direct TLS SNI fallback
     * if the local ISP router blocks DNS resolution for livescore.com.
     */
    private static List<MatchItem> fetchStageFromLiveScore(String stagePath, String defaultLeagueName, String leagueCode, int limit) {
        List<MatchItem> list = new ArrayList<>();
        try {
            String urlStr = "https://prod-public-api.livescore.com/v1/api/app/stage/soccer/" + stagePath + "/7";
            String body = httpGetString(urlStr, true);
            if (body != null) {
                long now = System.currentTimeMillis();
                JSONObject root = new JSONObject(body);
                JSONArray stages = root.optJSONArray("Stages");
                if (stages != null) {
                    for (int s = 0; s < stages.length(); s++) {
                        JSONObject stage = stages.optJSONObject(s);
                        if (stage == null) continue;
                        String snm = stage.optString("Snm", defaultLeagueName);
                        JSONArray events = stage.optJSONArray("Events");
                        if (events == null) continue;

                        for (int e = 0; e < events.length(); e++) {
                            JSONObject ev = events.optJSONObject(e);
                            if (ev == null) continue;
                            MatchItem item = parseEventObject(ev, snm, leagueCode, now);
                            if (item != null) {
                                list.add(item);
                            }
                        }
                    }
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "Error fetching stage " + stagePath + ": " + e.getMessage());
        }

        sortMatches(list);
        if (list.size() > limit) {
            return new ArrayList<>(list.subList(0, limit));
        }
        return list;
    }

    private static List<MatchItem> fetchUefaNationsLeague(int limit) {
        List<MatchItem> results = new ArrayList<>();
        Calendar cal = Calendar.getInstance(TimeZone.getTimeZone("Asia/Jakarta"));
        SimpleDateFormat ymdFmt = new SimpleDateFormat("yyyyMMdd", Locale.US);
        ymdFmt.setTimeZone(TimeZone.getTimeZone("Asia/Jakarta"));

        for (int i = 0; i < 6; i++) {
            Calendar dayCal = (Calendar) cal.clone();
            dayCal.add(Calendar.DAY_OF_YEAR, i);
            String dateStr = ymdFmt.format(dayCal.getTime());
            results.addAll(fetchDayStrictTopTier(dateStr, LEAGUE_UEFA));
            if (results.size() >= limit) break;
        }
        return results;
    }

    private static List<MatchItem> fetchDayStrictTopTier(String dateStr, String filter) {
        List<MatchItem> list = new ArrayList<>();
        try {
            String urlStr = "https://prod-public-api.livescore.com/v1/api/app/date/soccer/" + dateStr + "/7";
            String body = httpGetString(urlStr, true);
            if (body != null) {
                long now = System.currentTimeMillis();
                JSONObject root = new JSONObject(body);
                JSONArray stages = root.optJSONArray("Stages");
                if (stages != null) {
                    for (int s = 0; s < stages.length(); s++) {
                        JSONObject stage = stages.optJSONObject(s);
                        if (stage == null) continue;

                        String cnm = stage.optString("Cnm", "");
                        String snm = stage.optString("Snm", "");
                        String ccd = stage.optString("Ccd", "").toLowerCase(Locale.ROOT);
                        String scd = stage.optString("Scd", "").toLowerCase(Locale.ROOT);

                        if (!strictStageMatches(filter, ccd, scd)) {
                            continue;
                        }

                        String leagueCode = getShortLeagueCode(ccd, scd, snm);
                        JSONArray events = stage.optJSONArray("Events");
                        if (events == null) continue;

                        for (int e = 0; e < events.length(); e++) {
                            JSONObject ev = events.optJSONObject(e);
                            if (ev == null) continue;
                            MatchItem item = parseEventObject(ev, cnm + " - " + snm, leagueCode, now);
                            if (item != null) {
                                list.add(item);
                            }
                        }
                    }
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "Error fetching LiveScore for " + dateStr + ": " + e.getMessage());
        }
        return list;
    }

    /**
     * Performs an HTTPS GET request. If useDohFallback is true and standard DNS fails/blocks,
     * resolves the host via Google DNS-over-HTTPS (dns.google) and performs a direct TLS SNI request.
     */
    private static String httpGetString(String urlStr, boolean useDohFallback) {
        HttpURLConnection conn = null;
        try {
            URL url = new URL(urlStr);
            conn = (HttpURLConnection) url.openConnection();
            conn.setConnectTimeout(4500);
            conn.setReadTimeout(4500);
            conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Android TV)");
            if (conn.getResponseCode() == 200) {
                try (BufferedReader br = new BufferedReader(new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8))) {
                    StringBuilder sb = new StringBuilder();
                    String line;
                    while ((line = br.readLine()) != null) sb.append(line);
                    return sb.toString();
                }
            }
        } catch (Exception e) {
            if (useDohFallback) {
                return httpGetViaDirectTls(urlStr);
            }
        } finally {
            if (conn != null) conn.disconnect();
        }
        return useDohFallback ? httpGetViaDirectTls(urlStr) : null;
    }

    private static String httpGetViaDirectTls(String urlStr) {
        Socket rawSocket = null;
        SSLSocket sslSocket = null;
        try {
            URL url = new URL(urlStr);
            String host = url.getHost();
            String path = url.getFile();
            String ip = "34.54.215.216"; // Default LiveScore Anycast CDN IP

            // Query Google DoH for fresh A record (10-min in-memory cache per host)
            long now = System.currentTimeMillis();
            if (host.equals(sDohHost) && sDohIp != null && now < sDohExpiresMs) {
                ip = sDohIp;
            } else {
                HttpURLConnection dohConn = null;
                try {
                    URL dohUrl = new URL("https://dns.google/resolve?name=" + host + "&type=A");
                    dohConn = (HttpURLConnection) dohUrl.openConnection();
                    dohConn.setConnectTimeout(2500);
                    dohConn.setReadTimeout(2500);
                    if (dohConn.getResponseCode() == 200) {
                        try (BufferedReader br = new BufferedReader(new InputStreamReader(dohConn.getInputStream(), StandardCharsets.UTF_8))) {
                            StringBuilder sb = new StringBuilder();
                            String line;
                            while ((line = br.readLine()) != null) sb.append(line);
                            JSONObject dnsJson = new JSONObject(sb.toString());
                            JSONArray answers = dnsJson.optJSONArray("Answer");
                            if (answers != null) {
                                for (int i = 0; i < answers.length(); i++) {
                                    JSONObject a = answers.optJSONObject(i);
                                    if (a != null && a.optInt("type") == 1) {
                                        String candidate = a.optString("data", "");
                                        if (!candidate.isEmpty()) {
                                            ip = candidate;
                                            sDohHost = host;
                                            sDohIp = candidate;
                                            sDohExpiresMs = now + 10 * 60 * 1000L;
                                            break;
                                        }
                                    }
                                }
                            }
                        }
                    }
                } catch (Exception ignored) {
                } finally {
                    if (dohConn != null) dohConn.disconnect();
                }
            }

            rawSocket = new Socket();
            rawSocket.connect(new InetSocketAddress(ip, 443), 4000);
            rawSocket.setSoTimeout(4500);

            SSLSocketFactory factory = (SSLSocketFactory) SSLSocketFactory.getDefault();
            sslSocket = (SSLSocket) factory.createSocket(rawSocket, host, 443, true);
            sslSocket.startHandshake();
            if (!HttpsURLConnection.getDefaultHostnameVerifier().verify(host, sslSocket.getSession())) {
                return null;
            }

            String req = "GET " + path + " HTTP/1.1\r\n"
                    + "Host: " + host + "\r\n"
                    + "User-Agent: Mozilla/5.0 (Android TV)\r\n"
                    + "Accept: application/json\r\n"
                    + "Accept-Encoding: identity\r\n"
                    + "Connection: close\r\n\r\n";
            OutputStream out = sslSocket.getOutputStream();
            out.write(req.getBytes(StandardCharsets.UTF_8));
            out.flush();

            BufferedReader br = new BufferedReader(new InputStreamReader(sslSocket.getInputStream(), StandardCharsets.UTF_8));
            String statusLine = br.readLine();
            if (statusLine == null || !statusLine.contains("200")) return null;

            boolean chunked = false;
            String headerLine;
            while ((headerLine = br.readLine()) != null && !headerLine.isEmpty()) {
                if (headerLine.toLowerCase(Locale.ROOT).contains("transfer-encoding: chunked")) {
                    chunked = true;
                }
            }

            StringBuilder body = new StringBuilder();
            if (chunked) {
                String line;
                while ((line = br.readLine()) != null) {
                    String trimmed = line.trim();
                    if (trimmed.startsWith("{") || trimmed.endsWith("}")) {
                        body.append(line);
                    } else {
                        try {
                            int len = Integer.parseInt(trimmed, 16);
                            if (len == 0) break;
                        } catch (NumberFormatException nfe) {
                            body.append(line);
                        }
                    }
                }
            } else {
                String line;
                while ((line = br.readLine()) != null) {
                    body.append(line);
                }
            }
            String res = body.toString();
            int firstBrace = res.indexOf('{');
            int lastBrace = res.lastIndexOf('}');
            if (firstBrace >= 0 && lastBrace > firstBrace) {
                return res.substring(firstBrace, lastBrace + 1);
            }
        } catch (Exception ignored) {
        } finally {
            try { if (sslSocket != null) sslSocket.close(); } catch (Exception ignored) {}
            try { if (rawSocket != null) rawSocket.close(); } catch (Exception ignored) {}
        }
        return null;
    }

    private static void sortMatches(List<MatchItem> list) {
        Collections.sort(list, (a, b) -> {
            if (a.isLive != b.isLive) return a.isLive ? -1 : 1;
            if (a.isFinished != b.isFinished) return a.isFinished ? 1 : -1;
            long dayA = a.timestamp / (24 * 3600_000L);
            long dayB = b.timestamp / (24 * 3600_000L);
            if (dayA != dayB) return Long.compare(dayA, dayB);
            boolean bigA = isBigMatch(a.homeTeam, a.awayTeam);
            boolean bigB = isBigMatch(b.homeTeam, b.awayTeam);
            if (bigA != bigB) return bigA ? -1 : 1;
            return Long.compare(a.timestamp, b.timestamp);
        });
    }

    private static MatchItem parseEventObject(JSONObject ev, String leagueName, String leagueCode, long now) {
        String eps = ev.optString("Eps", "");
        boolean isLive = eps.contains("'") || "HT".equalsIgnoreCase(eps) || "ET".equalsIgnoreCase(eps)
                || "PEN".equalsIgnoreCase(eps) || "In Progress".equalsIgnoreCase(eps);
        boolean isUpcoming = "NS".equalsIgnoreCase(eps);
        if (!isLive && !isUpcoming) return null;

        long esd = ev.optLong("Esd", 0);
        long matchTimestamp = parseEsdToTimestamp(esd);
        if (isUpcoming && matchTimestamp < now - (3 * 3600_000L)) {
            return null;
        }

        JSONArray t1Arr = ev.optJSONArray("T1");
        JSONArray t2Arr = ev.optJSONArray("T2");
        if (t1Arr == null || t1Arr.length() == 0 || t2Arr == null || t2Arr.length() == 0) return null;

        JSONObject t1Obj = t1Arr.optJSONObject(0);
        JSONObject t2Obj = t2Arr.optJSONObject(0);
        if (t1Obj == null || t2Obj == null) return null;

        String rawHome = t1Obj.optString("Nm", "Home");
        String rawAway = t2Obj.optString("Nm", "Away");
        String homeName = cleanTeamName(rawHome);
        String awayName = cleanTeamName(rawAway);
        String homeShort = t1Obj.optString("Abr", "");
        String awayShort = t2Obj.optString("Abr", "");
        if (homeShort.isEmpty()) homeShort = makeShortName(homeName);
        if (awayShort.isEmpty()) awayShort = makeShortName(awayName);

        String homeScore = ev.optString("Tr1", "");
        String awayScore = ev.optString("Tr2", "");
        String statusDetail = isLive ? eps : "";
        String timeStr = formatFriendlyDate(matchTimestamp, esd);
        String eid = ev.optString("Eid", rawHome + "_" + esd);

        String homeImg = t1Obj.optString("Img", "").trim();
        String awayImg = t2Obj.optString("Img", "").trim();
        String homeLogo = !homeImg.isEmpty() ? ("https://lsm-static-prod.livescore.com/medium/" + homeImg) : "";
        String awayLogo = !awayImg.isEmpty() ? ("https://lsm-static-prod.livescore.com/medium/" + awayImg) : "";

        return new MatchItem(
                eid, leagueName, leagueCode,
                homeName, awayName, homeShort, awayShort,
                homeScore, awayScore,
                statusDetail, isLive, false,
                timeStr, matchTimestamp, homeLogo, awayLogo
        );
    }

    /**
     * Strict whitelist of senior top-flight competitions only (excludes U17/U19/U21, Women's, and lower divisions).
     */
    private static boolean strictStageMatches(String filter, String ccd, String scd) {
        if (scd.contains("u17") || scd.contains("u18") || scd.contains("u19") || scd.contains("u20")
                || scd.contains("u21") || scd.contains("women") || ccd.contains("women")
                || ccd.contains("u-17") || ccd.contains("u19") || ccd.contains("youth")) {
            return false;
        }
        if (LEAGUE_UEFA.equals(filter)) {
            return ccd.equals("uefa-nations-league");
        }
        if (LEAGUE_EPL.equals(filter)) {
            return ccd.equals("england") && scd.equals("premier-league");
        }
        if (LEAGUE_UCL.equals(filter)) {
            return ccd.equals("champions-league");
        }
        if (LEAGUE_LALIGA.equals(filter)) {
            return ccd.equals("spain") && scd.equals("laliga");
        }
        if (LEAGUE_SERIEA.equals(filter)) {
            return ccd.equals("italy") && scd.equals("serie-a");
        }
        if (LEAGUE_BUNDESLIGA.equals(filter)) {
            return ccd.equals("germany") && scd.equals("bundesliga");
        }
        if (LEAGUE_IDN.equals(filter)) {
            return ccd.equals("indonesia") && (scd.equals("super-league") || scd.equals("liga-1"));
        }

        // LEAGUE_ALL strict top-tier check
        return (ccd.equals("england") && scd.equals("premier-league"))
                || (ccd.equals("spain") && scd.equals("laliga"))
                || (ccd.equals("italy") && scd.equals("serie-a"))
                || (ccd.equals("germany") && scd.equals("bundesliga"))
                || (ccd.equals("france") && scd.equals("ligue-1"))
                || ccd.equals("champions-league")
                || ccd.equals("europa-league")
                || (ccd.equals("uefa-nations-league") && (scd.startsWith("league-a") || scd.startsWith("league-b") || scd.contains("final")))
                || (ccd.equals("indonesia") && (scd.equals("super-league") || scd.equals("liga-1")));
    }

    private static boolean isBigMatch(String home, String away) {
        return isPopularClub(home) || isPopularClub(away);
    }

    private static boolean isPopularClub(String name) {
        if (name == null) return false;
        String n = name.toLowerCase(Locale.ROOT);
        String[] giants = {
                "arsenal", "man city", "manchester city", "liverpool", "man united", "manchester united",
                "chelsea", "tottenham", "real madrid", "barcelona", "atletico", "ac milan", "milan",
                "inter", "juventus", "napoli", "roma", "bayern", "dortmund", "leverkusen", "psg",
                "paris", "persib", "persija", "persebaya", "arema", "borneo", "bali united", "indonesia",
                "spain", "england", "france", "germany", "italy", "portugal", "netherlands", "brazil", "argentina"
        };
        for (String g : giants) {
            if (n.contains(g)) return true;
        }
        return false;
    }

    public static String cleanTeamName(String name) {
        if (name == null || name.isEmpty()) return "TBD";
        String n = name.trim();
        if (n.equalsIgnoreCase("Manchester United")) return "Man United";
        if (n.equalsIgnoreCase("Manchester City")) return "Man City";
        if (n.equalsIgnoreCase("Tottenham Hotspur")) return "Tottenham";
        if (n.equalsIgnoreCase("Newcastle United")) return "Newcastle";
        if (n.equalsIgnoreCase("Nottingham Forest")) return "Nottm Forest";
        if (n.equalsIgnoreCase("Brighton & Hove Albion") || n.equalsIgnoreCase("Brighton and Hove Albion")) return "Brighton";
        if (n.equalsIgnoreCase("Wolverhampton Wanderers")) return "Wolves";
        if (n.equalsIgnoreCase("West Ham United")) return "West Ham";
        if (n.equalsIgnoreCase("AFC Bournemouth")) return "Bournemouth";
        if (n.equalsIgnoreCase("Borussia M'gladbach") || n.equalsIgnoreCase("Borussia Moenchengladbach")) return "M'gladbach";
        if (n.equalsIgnoreCase("Borussia Dortmund")) return "Dortmund";
        if (n.equalsIgnoreCase("Bayer Leverkusen") || n.equalsIgnoreCase("Bayer 04 Leverkusen")) return "Leverkusen";
        if (n.equalsIgnoreCase("Paris Saint-Germain")) return "PSG";
        if (n.equalsIgnoreCase("Atletico Madrid") || n.equalsIgnoreCase("Atlético Madrid")) return "Atletico";
        if (n.equalsIgnoreCase("Deportivo Alaves") || n.equalsIgnoreCase("Deportivo Alavés")) return "Alaves";
        if (n.equalsIgnoreCase("Deportivo A Coruna")) return "Dep. La Coruna";
        if (n.equalsIgnoreCase("Athletic Club")) return "Athletic Bilbao";
        if (n.equalsIgnoreCase("Internazionale") || n.equalsIgnoreCase("Inter")) return "Inter Milan";
        if (n.equalsIgnoreCase("Hellas Verona")) return "Verona";
        if (n.equalsIgnoreCase("Como 1907")) return "Como";
        if (n.equalsIgnoreCase("Borneo FC Samarinda")) return "Borneo FC";
        if (n.equalsIgnoreCase("Persib Bandung")) return "Persib";
        if (n.equalsIgnoreCase("Persija Jakarta")) return "Persija";
        if (n.equalsIgnoreCase("Persebaya Surabaya")) return "Persebaya";
        if (n.equalsIgnoreCase("Persita Tangerang")) return "Persita";
        if (n.equalsIgnoreCase("Bosnia and Herzegovina")) return "Bosnia";
        if (n.equalsIgnoreCase("North Macedonia")) return "Macedonia";
        if (n.equalsIgnoreCase("1. FC Union Berlin")) return "Union Berlin";
        if (n.equalsIgnoreCase("FC Cologne") || n.equalsIgnoreCase("1. FC Köln")) return "FC Koln";
        if (n.equalsIgnoreCase("TSG Hoffenheim")) return "Hoffenheim";
        if (n.equalsIgnoreCase("SC Freiburg")) return "Freiburg";
        if (n.equalsIgnoreCase("Fenerbahce") || n.equalsIgnoreCase("Fenerbahçe")) return "Fenerbahce";
        if (n.equalsIgnoreCase("Feyenoord Rotterdam")) return "Feyenoord";
        return n;
    }

    private static String getShortLeagueCode(String ccd, String scd, String snm) {
        String lower = (ccd + " " + scd + " " + snm).toLowerCase(Locale.ROOT);
        if (lower.contains("nations")) return "UEFA";
        if (lower.contains("premier")) return "EPL";
        if (lower.contains("champions")) return "UCL";
        if (lower.contains("europa")) return "UEL";
        if (lower.contains("laliga") || lower.contains("la liga")) return "LALIGA";
        if (lower.contains("serie a") || lower.contains("serie-a")) return "SERIE A";
        if (lower.contains("bundesliga")) return "BUNDESLIGA";
        if (lower.contains("indonesia") || lower.contains("liga 1") || lower.contains("super-league")) return "LIGA 1";
        return "BOLA";
    }

    private static String makeShortName(String name) {
        if (name == null || name.isEmpty()) return "TBD";
        if (name.length() <= 4) return name.toUpperCase(Locale.ROOT);
        String[] parts = name.split(" ");
        if (parts.length >= 2 && parts[0].length() <= 3) {
            return (parts[0] + " " + parts[1].substring(0, Math.min(parts[1].length(), 3))).toUpperCase(Locale.ROOT);
        }
        return name.substring(0, Math.min(name.length(), 4)).toUpperCase(Locale.ROOT);
    }

    private static long parseEsdToTimestamp(long esd) {
        if (esd < 20200000000000L) return System.currentTimeMillis();
        try {
            String s = String.valueOf(esd);
            int year = Integer.parseInt(s.substring(0, 4));
            int month = Integer.parseInt(s.substring(4, 6)) - 1;
            int day = Integer.parseInt(s.substring(6, 8));
            int hour = Integer.parseInt(s.substring(8, 10));
            int min = Integer.parseInt(s.substring(10, 12));

            Calendar cal = Calendar.getInstance(TimeZone.getTimeZone("Asia/Jakarta"));
            cal.set(year, month, day, hour, min, 0);
            cal.set(Calendar.MILLISECOND, 0);
            return cal.getTimeInMillis();
        } catch (Exception ignored) {
            return System.currentTimeMillis();
        }
    }

    private static String formatTimestampWib(long timestamp) {
        SimpleDateFormat hmFmt = new SimpleDateFormat("HH:mm", Locale.US);
        hmFmt.setTimeZone(TimeZone.getTimeZone("Asia/Jakarta"));
        String timeOnly = hmFmt.format(new Date(timestamp));
        return formatFriendlyDateWithTime(timestamp, timeOnly);
    }

    private static String formatFriendlyDate(long timestamp, long esd) {
        String s = String.valueOf(esd);
        String timeOnly = (s.length() >= 12) ? s.substring(8, 10) + ":" + s.substring(10, 12) : "TBD";
        return formatFriendlyDateWithTime(timestamp, timeOnly);
    }

    private static String formatFriendlyDateWithTime(long timestamp, String timeOnly) {
        Calendar calMatch = Calendar.getInstance(TimeZone.getTimeZone("Asia/Jakarta"));
        calMatch.setTimeInMillis(timestamp);

        Calendar calNow = Calendar.getInstance(TimeZone.getTimeZone("Asia/Jakarta"));
        Calendar calTomorrow = (Calendar) calNow.clone();
        calTomorrow.add(Calendar.DAY_OF_YEAR, 1);

        if (calMatch.get(Calendar.YEAR) == calNow.get(Calendar.YEAR) &&
            calMatch.get(Calendar.DAY_OF_YEAR) == calNow.get(Calendar.DAY_OF_YEAR)) {
            return "Hari ini " + timeOnly;
        } else if (calMatch.get(Calendar.YEAR) == calTomorrow.get(Calendar.YEAR) &&
                   calMatch.get(Calendar.DAY_OF_YEAR) == calTomorrow.get(Calendar.DAY_OF_YEAR)) {
            return "Besok " + timeOnly;
        }

        long diffDays = (calMatch.getTimeInMillis() - calNow.getTimeInMillis()) / (24 * 3600 * 1000L);
        if (diffDays >= 0 && diffDays < 6) {
            int dow = calMatch.get(Calendar.DAY_OF_WEEK);
            String dayName;
            switch (dow) {
                case Calendar.SUNDAY: dayName = "Min"; break;
                case Calendar.MONDAY: dayName = "Sen"; break;
                case Calendar.TUESDAY: dayName = "Sel"; break;
                case Calendar.WEDNESDAY: dayName = "Rab"; break;
                case Calendar.THURSDAY: dayName = "Kam"; break;
                case Calendar.FRIDAY: dayName = "Jum"; break;
                case Calendar.SATURDAY: dayName = "Sab"; break;
                default: dayName = ""; break;
            }
            return dayName + " " + timeOnly;
        }

        SimpleDateFormat dateFmt = new SimpleDateFormat("d MMM", new Locale("id", "ID"));
        dateFmt.setTimeZone(TimeZone.getTimeZone("Asia/Jakarta"));
        return dateFmt.format(new Date(timestamp)) + " " + timeOnly;
    }

    public static List<MatchItem> getCachedMatches(Context context) {
        if (context == null) return new ArrayList<>();
        SharedPreferences sp = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        String json = sp.getString(KEY_CACHE_JSON, null);
        if (json == null || json.length() <= 5) return new ArrayList<>();

        synchronized (MATCH_CACHE_LOCK) {
            if (json.equals(sCachedJsonStr)) {
                return new ArrayList<>(sCachedMatches);
            }
        }

        List<MatchItem> list = new ArrayList<>();
        try {
            JSONArray arr = new JSONArray(json);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                list.add(new MatchItem(
                        o.optString("id"),
                        o.optString("leagueName"),
                        o.optString("leagueCode"),
                        o.optString("homeTeam"),
                        o.optString("awayTeam"),
                        o.optString("homeShort"),
                        o.optString("awayShort"),
                        o.optString("homeScore"),
                        o.optString("awayScore"),
                        o.optString("statusDetail"),
                        o.optBoolean("isLive"),
                        o.optBoolean("isFinished"),
                        o.optString("timeStr"),
                        o.optLong("timestamp"),
                        o.optString("homeLogo", ""),
                        o.optString("awayLogo", "")
                ));
            }
            synchronized (MATCH_CACHE_LOCK) {
                sCachedJsonStr = json;
                sCachedMatches = Collections.unmodifiableList(list);
                sCachedMarquee = null;
            }
        } catch (Exception ignored) {}
        return new ArrayList<>(list);
    }

    public static String getMarqueeTicker(Context context) {
        List<MatchItem> matches = getCachedMatches(context);
        if (matches.isEmpty()) {
            String league = getLeagueDisplayName(getLeagueFilter(context));
            return "⚽ " + league + ": Memuat jadwal pertandingan terbaru...";
        }

        synchronized (MATCH_CACHE_LOCK) {
            if (sCachedMarquee != null) return sCachedMarquee;
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < Math.min(matches.size(), 12); i++) {
            if (i > 0) sb.append("   •   ");
            sb.append(matches.get(i).getCompactSummary());
        }
        String built = sb.toString();
        synchronized (MATCH_CACHE_LOCK) {
            sCachedMarquee = built;
        }
        return built;
    }
}
