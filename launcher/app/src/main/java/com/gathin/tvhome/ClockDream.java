package com.gathin.tvhome;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.media.MediaMetadataRetriever;
import android.os.Handler;
import android.os.Looper;
import android.service.dreams.DreamService;
import android.util.Log;
import android.view.View;
import android.widget.ImageView;
import android.widget.TextView;

import java.io.File;
import java.util.Calendar;
import java.util.Random;

/**
 * Screensaver (DreamService): Theme-Aware StandBy Screensaver with large 110sp digits,
 * Gregorian date capsule, Islamic Hijri date, next prayer countdown capsule, and subtle
 * drift to prevent burn-in over long sessions.
 *
 * <p>Automatically adapts its visual style to the active Aura TV Home theme:
 * <ul>
 *   <li><b>Frosted Glass:</b> Translucent Apple TV glass plaque & capsule over a deep atmospheric backdrop (shifts to ruby glass in Wind Down mode 22:00–06:00).</li>
 *   <li><b>Neumorphism (Light):</b> Warm porcelain Soft UI canvas (#EDEAE4) with 3D extruded clock plaque & recessed date cavity.</li>
 *   <li><b>Neumorphism Dark:</b> Deep charcoal-navy Soft UI canvas (#171A22) with 3D extruded dark clock plaque & recessed date cavity.</li>
 *   <li><b>Dark Glow:</b> Pitch-black OLED (#000000) with cyber neon cyan (#00F0FF) glowing rim and digits.</li>
 * </ul>
 */
public class ClockDream extends DreamService {

    private static final String TAG = "TvHome.ClockDream";
    private static final String WALL_PREFS = "wallpaper_prefs";
    private static final String KEY_SCREENSAVER_WALLPAPER = "screensaver_wallpaper_mode";
    private static final String KEY_SCREENSAVER_TIMEOUT_MIN = "screensaver_timeout_min";
    private static final String KEY_ACTIVE_WALLPAPER_PATH = "active_wallpaper_path";
    private static volatile String sCachedWallPath = null;
    private static volatile Bitmap sCachedWallBitmap = null;

    public static int getTimeoutMinutes(Context context) {
        if (context == null) return 10;
        return context.getSharedPreferences(WALL_PREFS, Context.MODE_PRIVATE)
                .getInt(KEY_SCREENSAVER_TIMEOUT_MIN, 10);
    }

    public static void setTimeoutMinutes(Context context, int minutes) {
        if (context == null) return;
        context.getSharedPreferences(WALL_PREFS, Context.MODE_PRIVATE)
                .edit()
                .putInt(KEY_SCREENSAVER_TIMEOUT_MIN, minutes)
                .apply();
    }

    public static int nextTimeoutMinutes(int current) {
        if (current <= 0) return 10;
        if (current < 20) return 20;
        if (current < 30) return 30;
        if (current < 60) return 60;
        return 0;
    }

    public static String getTimeoutLabel(int minutes) {
        if (minutes <= 0) return "Off";
        if (minutes == 60) return "1 Jam";
        return minutes + " Menit";
    }

    public static boolean isWallpaperMode(Context context) {
        if (context == null) return false;
        return context.getSharedPreferences(WALL_PREFS, Context.MODE_PRIVATE)
                .getBoolean(KEY_SCREENSAVER_WALLPAPER, false);
    }

    public static void setWallpaperMode(Context context, boolean enabled) {
        if (context == null) return;
        context.getSharedPreferences(WALL_PREFS, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_SCREENSAVER_WALLPAPER, enabled)
                .apply();
    }

    public static void saveActiveWallpaperPath(Context context, String path) {
        if (context == null || path == null || path.isEmpty()) return;
        context.getSharedPreferences(WALL_PREFS, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_ACTIVE_WALLPAPER_PATH, path)
                .apply();
        if (!path.equals(sCachedWallPath)) {
            sCachedWallPath = null;
            sCachedWallBitmap = null;
        }
    }

    private static Bitmap loadWallpaperBitmap(Context context, String path) {
        if (path == null || path.isEmpty()) return null;
        if (path.equals(sCachedWallPath) && sCachedWallBitmap != null && !sCachedWallBitmap.isRecycled()) {
            return sCachedWallBitmap;
        }
        File f = new File(path);
        if (!f.exists() || f.length() == 0) return null;
        Bitmap bmp = null;
        try {
            if (path.toLowerCase(java.util.Locale.ROOT).endsWith(".mp4")) {
                MediaMetadataRetriever mmr = new MediaMetadataRetriever();
                try {
                    mmr.setDataSource(path);
                    bmp = mmr.getFrameAtTime(1_000_000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC);
                    if (bmp == null) bmp = mmr.getFrameAtTime(0L);
                } finally {
                    try { mmr.release(); } catch (Exception ignored) {}
                }
            } else {
                BitmapFactory.Options bounds = new BitmapFactory.Options();
                bounds.inJustDecodeBounds = true;
                BitmapFactory.decodeFile(path, bounds);
                int reqW = context.getResources().getDisplayMetrics().widthPixels;
                int reqH = context.getResources().getDisplayMetrics().heightPixels;
                int inSample = 1;
                while (bounds.outWidth / inSample > reqW && bounds.outHeight / inSample > reqH) {
                    inSample *= 2;
                }
                BitmapFactory.Options opts = new BitmapFactory.Options();
                opts.inSampleSize = Math.max(1, inSample);
                opts.inPreferredConfig = Bitmap.Config.RGB_565;
                bmp = BitmapFactory.decodeFile(path, opts);
            }
        } catch (Throwable t) {
            Log.w(TAG, "Failed to load screensaver wallpaper: " + t.getMessage());
        }
        if (bmp != null) {
            sCachedWallPath = path;
            sCachedWallBitmap = bmp;
        }
        return bmp;
    }

    private static boolean applyWallpaperBackdrop(Context context, View root) {
        ImageView wallImg = root.findViewById(R.id.nightstandWallpaper);
        View scrim = root.findViewById(R.id.nightstandScrim);
        View centerContent = root.findViewById(R.id.nightstandContent);
        View ambientLayer = root.findViewById(R.id.nightstandAmbientLayer);
        if (wallImg == null || scrim == null) return false;

        if (!isWallpaperMode(context)) {
            wallImg.setVisibility(View.GONE);
            scrim.setVisibility(View.GONE);
            if (centerContent != null) centerContent.setVisibility(View.VISIBLE);
            if (ambientLayer != null) ambientLayer.setVisibility(View.GONE);
            return false;
        }

        final String path = context.getSharedPreferences(WALL_PREFS, Context.MODE_PRIVATE)
                .getString(KEY_ACTIVE_WALLPAPER_PATH, null);
        if (path == null || path.isEmpty()) {
            wallImg.setVisibility(View.GONE);
            scrim.setVisibility(View.GONE);
            if (centerContent != null) centerContent.setVisibility(View.VISIBLE);
            if (ambientLayer != null) ambientLayer.setVisibility(View.GONE);
            return false;
        }

        // Gentle top-to-bottom vignette: top edge softly dimmed for clock/Now Playing legibility,
        // middle & bottom kept bright so family photos / 4K wallpapers shine clearly.
        GradientDrawable scrimGrad = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0x66000000, 0x10000000, 0x22000000}
        );
        scrim.setBackground(scrimGrad);
        if (centerContent != null) centerContent.setVisibility(View.GONE);
        if (ambientLayer != null) ambientLayer.setVisibility(View.VISIBLE);

        if (path.equals(sCachedWallPath) && sCachedWallBitmap != null && !sCachedWallBitmap.isRecycled()) {
            wallImg.setImageBitmap(sCachedWallBitmap);
            wallImg.setVisibility(View.VISIBLE);
            scrim.setVisibility(View.VISIBLE);
            return true;
        }

        final Context appCtx = context.getApplicationContext();
        new Thread(() -> {
            Bitmap bmp = loadWallpaperBitmap(appCtx, path);
            if (bmp != null) {
                new Handler(Looper.getMainLooper()).post(() -> {
                    if (isWallpaperMode(appCtx)) {
                        wallImg.setImageBitmap(bmp);
                        wallImg.setVisibility(View.VISIBLE);
                        scrim.setVisibility(View.VISIBLE);
                    }
                });
            }
        }, "screensaver-wall-load").start();
        return true;
    }
    private static final long MOVE_MS = 60_000L;
    private static final long DREAM_SLEEP_TIMEOUT_MS = 2L * 60 * 60 * 1000L; // 2 hours

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Random random = new Random();
    private View rootView;
    private View content;
    private long dreamStartTime = 0;

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            NowPlayingManager.updateCurrentMedia(ClockDream.this);
            NowPlayingManager.MediaInfo media = NowPlayingManager.getCurrentInfo();
            boolean musicPlaying = isRealMediaPlaying(media);
            if (dreamStartTime > 0 && !musicPlaying && android.os.SystemClock.elapsedRealtime() - dreamStartTime >= DREAM_SLEEP_TIMEOUT_MS) {
                Log.i(TAG, "Screensaver ran for 2 hours: turning off TV display");
                HomeKeyService.sleepScreen();
                try {
                    Runtime.getRuntime().exec("input keyevent 223");
                } catch (Exception ignored) {
                }
                finish();
                return;
            }
            updateNightstand();
            moveClock();
            handler.postDelayed(this, MOVE_MS);
        }
    };

    @Override
    public void onAttachedToWindow() {
        super.onAttachedToWindow();
        setInteractive(false);   // Any key wakes the TV back to where it was
        setFullscreen(true);
        setScreenBright(false);
        setContentView(R.layout.view_nightstand);

        rootView = findViewById(R.id.nightstandRoot);
        if (rootView != null) {
            rootView.setOnClickListener(v -> finish());
        }
        content = findViewById(R.id.nightstandContent);

        updateNightstand();
    }

    @Override
    public void onDreamingStarted() {
        super.onDreamingStarted();
        dreamStartTime = android.os.SystemClock.elapsedRealtime();
        if (content != null) {
            content.setAlpha(0f);
            content.post(() -> {
                updateNightstand();
                placeClock();
                content.animate().alpha(1f).setDuration(1000).start();
            });
        }
        handler.postDelayed(tick, MOVE_MS);
    }

    @Override
    public void onDreamingStopped() {
        dreamStartTime = 0;
        handler.removeCallbacks(tick);
        if (rootView != null) {
            EqualizerWaveView eq = rootView.findViewById(R.id.nightstandEq);
            if (eq != null) eq.setPlaying(false);
            EqualizerWaveView ambEq = rootView.findViewById(R.id.nightstandAmbientEq);
            if (ambEq != null) ambEq.setPlaying(false);
        }
        super.onDreamingStopped();
    }

    @Override
    public void onDetachedFromWindow() {
        dreamStartTime = 0;
        handler.removeCallbacks(tick);
        super.onDetachedFromWindow();
    }

    private void updateNightstand() {
        if (rootView == null) return;

        TextView hijri = rootView.findViewById(R.id.nightstandHijri);
        if (hijri != null) {
            hijri.setText("🌙 " + PrayerTimes.getHijriDate());
        }

        TextView prayer = rootView.findViewById(R.id.nightstandPrayer);
        if (prayer != null) {
            prayer.setText("🕌 " + PrayerTimes.getNextPrayerSummary(this));
        }

        updateNowPlaying(this, rootView);
        applyThemeStyle(this, rootView);
    }

    private static boolean isRealMediaPlaying(NowPlayingManager.MediaInfo info) {
        return info != null
                && info.isPlaying
                && info.packageName != null
                && !info.packageName.trim().isEmpty();
    }

    /** Updates the compact Now Playing capsule on the screensaver (shown only while real media is actively playing). */
    public static void updateNowPlaying(Context context, View root) {
        if (context == null || root == null) return;
        NowPlayingManager.updateCurrentMedia(context);
        View centerPill = root.findViewById(R.id.nightstandNowPlaying);
        EqualizerWaveView centerEq = root.findViewById(R.id.nightstandEq);
        TextView centerText = root.findViewById(R.id.nightstandNowPlayingText);

        View ambPill = root.findViewById(R.id.nightstandAmbientNowPlaying);
        EqualizerWaveView ambEq = root.findViewById(R.id.nightstandAmbientEq);
        TextView ambText = root.findViewById(R.id.nightstandAmbientNowPlayingText);

        NowPlayingManager.MediaInfo info = NowPlayingManager.getCurrentInfo();
        boolean playing = isRealMediaPlaying(info);
        if (!playing) {
            if (centerEq != null) centerEq.setPlaying(false);
            if (centerPill != null) centerPill.setVisibility(View.GONE);
            if (ambEq != null) ambEq.setPlaying(false);
            if (ambPill != null) ambPill.setVisibility(View.GONE);
            return;
        }

        String title = info.title != null ? info.title.trim() : "";
        String artist = info.artist != null ? info.artist.trim() : "";
        String app = info.appName != null ? info.appName.trim() : "";
        String label;
        if (!title.isEmpty() && !artist.isEmpty()) {
            label = title + "  •  " + artist;
        } else if (!title.isEmpty()) {
            label = title;
        } else if (!app.isEmpty()) {
            label = app;
        } else {
            label = "Sedang Diputar";
        }

        boolean ambient = isWallpaperMode(context)
                && context.getSharedPreferences(WALL_PREFS, Context.MODE_PRIVATE)
                .getString(KEY_ACTIVE_WALLPAPER_PATH, null) != null;

        if (ambient) {
            if (centerEq != null) centerEq.setPlaying(false);
            if (centerPill != null) centerPill.setVisibility(View.GONE);
            if (ambText != null) ambText.setText(label);
            if (ambEq != null) ambEq.setPlaying(true);
            if (ambPill != null) ambPill.setVisibility(View.VISIBLE);
        } else {
            if (ambEq != null) ambEq.setPlaying(false);
            if (ambPill != null) ambPill.setVisibility(View.GONE);
            if (centerText != null) centerText.setText(label);
            if (centerEq != null) centerEq.setPlaying(true);
            if (centerPill != null) centerPill.setVisibility(View.VISIBLE);
        }
    }

    /**
     * Applies the active theme's visual identity (Frosted Glass, Neumorphism Light,
     * Neumorphism Dark, or Dark Glow) to a nightstand screensaver view hierarchy.
     */
    public static void applyThemeStyle(Context context, View root) {
        if (context == null || root == null) return;

        // Ensure ThemeManager & NeumorphicDrawable palette state is synced
        ThemeManager.getActiveTheme(context);
        boolean isNeu = ThemeManager.isNeumorphism(context);
        boolean isNeuDark = ThemeManager.isNeumorphismDark(context);
        boolean isDarkGlow = ThemeManager.isDarkGlow(context);

        float density = context.getResources().getDisplayMetrics().density;

        View clockCard = root.findViewById(R.id.nightstandClockCard);
        TextView clock = root.findViewById(R.id.nightstandClock);
        TextView ampm = root.findViewById(R.id.nightstandAmPm);
        TextView date = root.findViewById(R.id.nightstandDate);
        TextView hijri = root.findViewById(R.id.nightstandHijri);
        TextView prayer = root.findViewById(R.id.nightstandPrayer);
        View npPill = root.findViewById(R.id.nightstandNowPlaying);
        EqualizerWaveView npEq = root.findViewById(R.id.nightstandEq);
        TextView npText = root.findViewById(R.id.nightstandNowPlayingText);
        TextView hint = root.findViewById(R.id.nightstandHint);

        // Always pitch-black OLED canvas (#FF000000) base; optional active wallpaper layer switches to ambient frame layout.
        root.setBackgroundColor(0xFF000000);
        boolean ambientActive = applyWallpaperBackdrop(context, root);
        if (ambientActive) {
            View ambPill = root.findViewById(R.id.nightstandAmbientNowPlaying);
            EqualizerWaveView ambEq = root.findViewById(R.id.nightstandAmbientEq);
            if (ambPill != null) {
                GradientDrawable ambBg = new GradientDrawable();
                ambBg.setCornerRadius(18 * density);
                if (isDarkGlow) {
                    ambBg.setColor(0xB3080C16);
                    ambBg.setStroke(Math.max(1, Math.round(1.1f * density)), 0x8000F0FF);
                } else if (isNeu) {
                    ambBg.setColor(0xB3171A22);
                    ambBg.setStroke(Math.max(1, Math.round(1.0f * density)), 0x6693C5FD);
                } else {
                    ambBg.setColor(0x4D000000);
                    ambBg.setStroke(Math.max(1, Math.round(1.0f * density)), 0x55FFFFFF);
                }
                ambPill.setBackground(ambBg);
            }
            if (ambEq != null) {
                ambEq.setWaveColor(isDarkGlow ? 0xFF00F0FF : (isNeu ? 0xFF93C5FD : 0xFFFFFFFF));
            }
        }

        if (isNeu) {
            // Power-saving dark Soft UI plaque over pitch-black OLED canvas (safe for both Neu Light & Neu Dark)
            if (clockCard != null) {
                if (isNeuDark) {
                    clockCard.setBackground(new NeumorphicDrawable(34 * density, density, NeumorphicDrawable.MODE_EXTRUDED, true));
                } else {
                    GradientDrawable cardBg = new GradientDrawable(
                            GradientDrawable.Orientation.TL_BR,
                            new int[]{0xFF1D222D, 0xFF13161E}
                    );
                    cardBg.setCornerRadius(34 * density);
                    cardBg.setStroke(Math.max(1, Math.round(1.2f * density)), 0x26FFFFFF);
                    clockCard.setBackground(cardBg);
                }
            }
            if (clock != null) {
                clock.setTextColor(0xFFF1F5F9);
                clock.setShadowLayer(0, 0, 0, 0);
            }
            if (ampm != null) {
                ampm.setTextColor(0xFF94A3B8);
                ampm.setShadowLayer(0, 0, 0, 0);
            }
            if (date != null) {
                date.setTextColor(0xFFCBD5E1);
                date.setShadowLayer(0, 0, 0, 0);
                if (isNeuDark) {
                    date.setBackground(new NeumorphicDrawable(22 * density, density, NeumorphicDrawable.MODE_RECESSED, false));
                } else {
                    GradientDrawable dateBg = new GradientDrawable();
                    dateBg.setColor(0xFF141820);
                    dateBg.setCornerRadius(22 * density);
                    dateBg.setStroke(Math.max(1, Math.round(1.0f * density)), 0x24FFFFFF);
                    date.setBackground(dateBg);
                }
            }
            if (hijri != null) {
                hijri.setTextColor(0xFF94A3B8);
                hijri.setShadowLayer(0, 0, 0, 0);
            }
            if (prayer != null) {
                prayer.setTextColor(0xFFE2E8F0);
                prayer.setShadowLayer(0, 0, 0, 0);
                if (isNeuDark) {
                    prayer.setBackground(new NeumorphicDrawable(21 * density, density, NeumorphicDrawable.MODE_EXTRUDED, false));
                } else {
                    GradientDrawable prayerBg = new GradientDrawable();
                    prayerBg.setColor(0xFF1A1F2B);
                    prayerBg.setCornerRadius(21 * density);
                    prayerBg.setStroke(Math.max(1, Math.round(1.0f * density)), 0x26FFFFFF);
                    prayer.setBackground(prayerBg);
                }
            }
            if (npPill != null) {
                if (isNeuDark) {
                    npPill.setBackground(new NeumorphicDrawable(20 * density, density, NeumorphicDrawable.MODE_EXTRUDED, false));
                } else {
                    GradientDrawable npBg = new GradientDrawable();
                    npBg.setColor(0xFF171C26);
                    npBg.setCornerRadius(20 * density);
                    npBg.setStroke(Math.max(1, Math.round(1.0f * density)), 0x26FFFFFF);
                    npPill.setBackground(npBg);
                }
            }
            if (npText != null) {
                npText.setTextColor(0xFFCBD5E1);
                npText.setShadowLayer(0, 0, 0, 0);
            }
            if (npEq != null) npEq.setWaveColor(0xFF93C5FD);
            if (hint != null) {
                hint.setTextColor(0x7394A3B8);
            }
            return;
        }

        if (isDarkGlow) {
            // Dark Glow: Pure pitch-black OLED + vibrant cyber neon cyan glow

            if (clockCard != null) {
                GradientDrawable cardBg = new GradientDrawable();
                cardBg.setShape(GradientDrawable.RECTANGLE);
                cardBg.setColor(0xF2060911);
                cardBg.setCornerRadius(34 * density);
                cardBg.setStroke(Math.max(1, Math.round(1.5f * density)), 0xFF00F0FF);
                clockCard.setBackground(cardBg);
            }
            if (clock != null) {
                clock.setTextColor(0xFFFFFFFF);
                clock.setShadowLayer(16 * density, 0, 0, 0xCC00F0FF);
            }
            if (ampm != null) {
                ampm.setTextColor(0xFF00F0FF);
                ampm.setShadowLayer(8 * density, 0, 0, 0x9900F0FF);
            }
            if (date != null) {
                date.setTextColor(0xFF00F0FF);
                date.setShadowLayer(6 * density, 0, 0, 0x6600F0FF);
                GradientDrawable dateBg = new GradientDrawable();
                dateBg.setShape(GradientDrawable.RECTANGLE);
                dateBg.setColor(0xE6080C16);
                dateBg.setCornerRadius(22 * density);
                dateBg.setStroke(Math.max(1, Math.round(1.2f * density)), 0x9900F0FF);
                date.setBackground(dateBg);
            }
            if (hijri != null) {
                hijri.setTextColor(0xCC9EAFC2);
                hijri.setShadowLayer(4 * density, 0, 1 * density, 0xCC000000);
            }
            if (prayer != null) {
                prayer.setTextColor(0xFFFFFFFF);
                prayer.setShadowLayer(4 * density, 0, 1 * density, 0xCC000000);
                GradientDrawable prayerBg = new GradientDrawable();
                prayerBg.setShape(GradientDrawable.RECTANGLE);
                prayerBg.setColor(0xE60A101D);
                prayerBg.setCornerRadius(21 * density);
                prayerBg.setStroke(Math.max(1, Math.round(1.0f * density)), 0x8000F0FF);
                prayer.setBackground(prayerBg);
            }
            if (npPill != null) {
                GradientDrawable npBg = new GradientDrawable();
                npBg.setShape(GradientDrawable.RECTANGLE);
                npBg.setColor(0xE6080C16);
                npBg.setCornerRadius(20 * density);
                npBg.setStroke(Math.max(1, Math.round(1.0f * density)), 0x8000F0FF);
                npPill.setBackground(npBg);
            }
            if (npText != null) {
                npText.setTextColor(0xE6FFFFFF);
                npText.setShadowLayer(4 * density, 0, 1 * density, 0xCC000000);
            }
            if (npEq != null) npEq.setWaveColor(0xFF00F0FF);
            if (hint != null) {
                hint.setTextColor(0x7300F0FF);
            }
            return;
        }

        // Default: Frosted Glass (Pitch-black OLED canvas + Apple GlassRim plaque; Wind Down ruby 22:00–06:00)
        Calendar cal = Calendar.getInstance();
        int hour = cal.get(Calendar.HOUR_OF_DAY);
        boolean isNightMode = (hour >= 22 || hour < 6);

        if (isNightMode) {
            int red = 0xFFFF453A;
            if (clockCard != null) {
                GradientDrawable cardBg = new GradientDrawable(
                        GradientDrawable.Orientation.TL_BR,
                        new int[]{0x24FF453A, 0x0EFF453A}
                );
                cardBg.setCornerRadius(34 * density);
                cardBg.setStroke(Math.max(1, Math.round(1.4f * density)), 0x59FF453A);
                clockCard.setBackground(cardBg);
            }
            if (clock != null) {
                clock.setTextColor(red);
                clock.setShadowLayer(10 * density, 0, 3 * density, 0x80000000);
            }
            if (ampm != null) ampm.setTextColor(0xCCFF453A);
            if (date != null) {
                date.setTextColor(0xE6FF453A);
                date.setShadowLayer(5 * density, 0, 2 * density, 0x80000000);
                GradientDrawable datePill = new GradientDrawable();
                datePill.setShape(GradientDrawable.RECTANGLE);
                datePill.setColor(0x1FFF453A);
                datePill.setStroke(Math.max(1, Math.round(1.0f * density)), 0x4DFF453A);
                datePill.setCornerRadius(22 * density);
                date.setBackground(datePill);
            }
            if (hijri != null) hijri.setTextColor(0xE6FF453A);
            if (prayer != null) {
                prayer.setTextColor(red);
                GradientDrawable redPill = new GradientDrawable();
                redPill.setShape(GradientDrawable.RECTANGLE);
                redPill.setColor(0x26FF453A);
                redPill.setStroke(Math.max(1, Math.round(1.0f * density)), 0x59FF453A);
                redPill.setCornerRadius(21 * density);
                prayer.setBackground(redPill);
            }
            if (npPill != null) {
                GradientDrawable npBg = new GradientDrawable();
                npBg.setShape(GradientDrawable.RECTANGLE);
                npBg.setColor(0x1FFF453A);
                npBg.setStroke(Math.max(1, Math.round(1.0f * density)), 0x4DFF453A);
                npBg.setCornerRadius(20 * density);
                npPill.setBackground(npBg);
            }
            if (npText != null) npText.setTextColor(0xE6FF453A);
            if (npEq != null) npEq.setWaveColor(red);
            if (hint != null) hint.setTextColor(0x66FF453A);
        } else {
            if (clockCard != null) {
                final float r = 34 * density;
                final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
                fill.setColor(0x18FFFFFF);
                final GlassRim rim = new GlassRim(1.5f * density, 0xCCFFFFFF, 0x1AFFFFFF, 0.45f);
                final RectF rect = new RectF();
                clockCard.setBackground(new Drawable() {
                    @Override
                    public void draw(Canvas canvas) {
                        rect.set(getBounds());
                        canvas.drawRoundRect(rect, r, r, fill);
                        float half = rim.paint.getStrokeWidth() / 2f;
                        rect.inset(half, half);
                        rim.fit(rect);
                        canvas.drawRoundRect(rect, r - half, r - half, rim.paint);
                    }
                    @Override public void setAlpha(int alpha) {}
                    @Override public void setColorFilter(ColorFilter colorFilter) {}
                    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
                });
            }
            if (clock != null) {
                clock.setTextColor(0xFFFFFFFF);
                clock.setShadowLayer(10 * density, 0, 3 * density, 0x80000000);
            }
            if (ampm != null) ampm.setTextColor(0xB3FFFFFF);
            if (date != null) {
                date.setTextColor(0xF2FFFFFF);
                date.setShadowLayer(5 * density, 0, 2 * density, 0x80000000);
                GradientDrawable datePill = new GradientDrawable();
                datePill.setShape(GradientDrawable.RECTANGLE);
                datePill.setColor(0x22FFFFFF);
                datePill.setStroke(Math.max(1, Math.round(1.1f * density)), 0x4DFFFFFF);
                datePill.setCornerRadius(22 * density);
                date.setBackground(datePill);
            }
            if (hijri != null) hijri.setTextColor(0xD9E6E0D2);
            if (prayer != null) {
                prayer.setTextColor(0xFFFFFFFF);
                prayer.setBackgroundResource(R.drawable.pill_bg);
            }
            if (npPill != null) {
                GradientDrawable npBg = new GradientDrawable();
                npBg.setShape(GradientDrawable.RECTANGLE);
                npBg.setColor(0x1AFFFFFF);
                npBg.setStroke(Math.max(1, Math.round(1.0f * density)), 0x45FFFFFF);
                npBg.setCornerRadius(20 * density);
                npPill.setBackground(npBg);
            }
            if (npText != null) npText.setTextColor(0xE6FFFFFF);
            if (npEq != null) npEq.setWaveColor(0xFFFFFFFF);
            if (hint != null) hint.setTextColor(0x59FFFFFF);
        }
    }

    private void moveClock() {
        if (content == null) return;
        content.animate().alpha(0f).setDuration(600).withEndAction(() -> {
            placeClock();
            content.animate().alpha(1f).setDuration(800).start();
        }).start();
    }

    /** Subtle drift to prevent OLED burn-in: nudged up to 1.5% around the center. */
    private void placeClock() {
        if (content == null) return;
        View parent = (View) content.getParent();
        if (parent == null) return;
        int pw = parent.getWidth();
        int ph = parent.getHeight();
        if (pw <= 0 || ph <= 0) return;

        float nudgeX = pw * 0.015f * (2f * random.nextFloat() - 1f);
        float nudgeY = ph * 0.015f * (2f * random.nextFloat() - 1f);
        content.setTranslationX(nudgeX);
        content.setTranslationY(nudgeY);
    }
}
