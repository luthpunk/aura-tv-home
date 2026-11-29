package com.gathin.tvhome;

import android.app.ActivityManager;
import android.app.usage.UsageStats;
import android.app.usage.UsageStatsManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.provider.Settings;
import android.util.Log;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

public class RecentAppsManager {
    private static final String TAG = "TvHome.RecentApps";
    private static final String PREFS_NAME = "recent_apps_prefs";
    private static final String KEY_HISTORY = "recent_history";
    private static final int MAX_RECENTS = 12;

    private static final Set<String> SYSTEM_PACKAGES_FILTER = new HashSet<>(Arrays.asList(
            "com.android.systemui",
            "com.android.tv.frameworkpackagestubs",
            "com.android.providers.tv",
            "com.android.providers.settings",
            "com.google.android.inputmethod.latin",
            "com.google.android.katniss",
            "com.google.android.speech.pumpkin",
            "com.google.android.apps.assistant",
            "com.xiaomi.mitv.setupwizard",
            "com.xiaomi.mitv.tvsettings",
            "com.xiaomi.mitv.services",
            "com.xiaomi.mitv.mediaexplorer",
            "com.xiaomi.mitv.livetv",
            "com.google.android.tv.remote.service"
    ));

    public static class MemoryStats {
        public final long totalBytes;
        public final long usedBytes;
        public final long availBytes;
        public final int percentUsed;
        public final String formattedText;

        public MemoryStats(long totalBytes, long availBytes) {
            this.totalBytes = totalBytes;
            this.availBytes = availBytes;
            this.usedBytes = Math.max(0, totalBytes - availBytes);
            this.percentUsed = totalBytes > 0 ? (int) ((usedBytes * 100) / totalBytes) : 0;

            double usedGb = usedBytes / (1024.0 * 1024.0 * 1024.0);
            double totalGb = totalBytes / (1024.0 * 1024.0 * 1024.0);
            this.formattedText = String.format(Locale.US, "RAM %.1f GB terpakai dari %.1f GB", usedGb, totalGb);
        }
    }

    public static MemoryStats getMemoryStats(Context context) {
        ActivityManager am = (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
        ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
        if (am != null) {
            am.getMemoryInfo(mi);
            return new MemoryStats(mi.totalMem, mi.availMem);
        }
        return new MemoryStats(2L * 1024 * 1024 * 1024, 500L * 1024 * 1024);
    }

    public static void recordAppLaunch(Context context, String packageName) {
        recordAppUsed(context, packageName, true);
    }

    /** Called by HomeKeyService when a foreground window changes; ignores non-launchable/system packages and recently closed apps. */
    public static void recordForegroundApp(Context context, String packageName) {
        recordAppUsed(context, packageName, false);
    }

    private static void recordAppUsed(Context context, String packageName, boolean explicitLaunch) {
        if (context == null || packageName == null || packageName.isEmpty()) return;
        if (!isValidUserApp(packageName, context.getPackageName())) return;
        if (!explicitLaunch && !isLaunchableApp(context, packageName)) return;
        try {
            SharedPreferences sp = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
            if (!explicitLaunch) {
                long closedAt = sp.getLong("closed_" + packageName, 0L);
                if (closedAt > 0L && (System.currentTimeMillis() - closedAt) < 5000L) {
                    return;
                }
            }
            String saved = sp.getString(KEY_HISTORY, "");
            List<String> list = new ArrayList<>();
            list.add(packageName);
            if (!saved.isEmpty()) {
                String[] parts = saved.split(",");
                for (String p : parts) {
                    if (!p.equals(packageName) && !p.isEmpty() && list.size() < MAX_RECENTS) {
                        list.add(p);
                    }
                }
            }
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < list.size(); i++) {
                if (i > 0) sb.append(",");
                sb.append(list.get(i));
            }
            sp.edit()
                    .putString(KEY_HISTORY, sb.toString())
                    .remove("closed_" + packageName)
                    .apply();
        } catch (Exception e) {
            Log.w(TAG, "Failed to record app launch", e);
        }
    }

    private static boolean isLaunchableApp(Context context, String pkg) {
        try {
            PackageManager pm = context.getPackageManager();
            if (pm == null) return false;
            if (pm.getLeanbackLaunchIntentForPackage(pkg) != null) return true;
            if (pm.getLaunchIntentForPackage(pkg) != null) return true;
        } catch (Exception ignored) {}
        return false;
    }

    public static List<String> getTrackedRecentPackages(Context context) {
        List<String> result = new ArrayList<>();
        if (context == null) return result;
        try {
            SharedPreferences sp = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
            String saved = sp.getString(KEY_HISTORY, "");
            if (!saved.isEmpty()) {
                String self = context.getPackageName();
                for (String pkg : saved.split(",")) {
                    if (isValidUserApp(pkg, self)) result.add(pkg);
                }
            }
        } catch (Exception ignored) {}
        return result;
    }

    public static List<RecentAppItem> getRecentApps(Context context) {
        List<RecentAppItem> result = new ArrayList<>();
        PackageManager pm = context.getPackageManager();
        ActivityManager am = (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
        if (pm == null || am == null) return result;

        String selfPackage = context.getPackageName();
        SharedPreferences sp = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        LinkedHashSet<String> candidatePackages = new LinkedHashSet<>();

        // 1. Saved recent app history (from launcher launches + Accessibility foreground tracking, newest first)
        try {
            String saved = sp.getString(KEY_HISTORY, "");
            if (!saved.isEmpty()) {
                for (String pkg : saved.split(",")) {
                    if (isValidUserApp(pkg, selfPackage)) {
                        candidatePackages.add(pkg);
                    }
                }
            }
        } catch (Exception ignored) {}

        // 2. UsageStatsManager (respecting closed_<pkg> timestamps)
        try {
            UsageStatsManager usm = (UsageStatsManager) context.getSystemService(Context.USAGE_STATS_SERVICE);
            if (usm != null) {
                long now = System.currentTimeMillis();
                List<UsageStats> stats = usm.queryUsageStats(UsageStatsManager.INTERVAL_BEST, now - 86400000L * 3, now);
                if (stats != null && !stats.isEmpty()) {
                    List<UsageStats> sorted = new ArrayList<>(stats);
                    Collections.sort(sorted, (a, b) -> Long.compare(b.getLastTimeUsed(), a.getLastTimeUsed()));
                    for (UsageStats s : sorted) {
                        if (s.getLastTimeUsed() <= 0 || s.getTotalTimeInForeground() <= 0) continue;
                        String pkg = s.getPackageName();
                        if (!isValidUserApp(pkg, selfPackage)) continue;
                        long closedAt = sp.getLong("closed_" + pkg, 0L);
                        if (s.getLastTimeUsed() <= closedAt) continue;
                        candidatePackages.add(pkg);
                    }
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "UsageStatsManager query failed", e);
        }

        // 3. Running app processes (excluding recently closed packages)
        try {
            List<ActivityManager.RunningAppProcessInfo> runningProcesses = am.getRunningAppProcesses();
            if (runningProcesses != null) {
                for (ActivityManager.RunningAppProcessInfo processInfo : runningProcesses) {
                    if (processInfo.pkgList != null) {
                        for (String pkg : processInfo.pkgList) {
                            if (!isValidUserApp(pkg, selfPackage)) continue;
                            if (sp.getLong("closed_" + pkg, 0L) > 0L) continue;
                            candidatePackages.add(pkg);
                        }
                    }
                }
            }
        } catch (Exception ignored) {}

        // 4. Resolve labels, icons, and intents (launchable user apps only, max MAX_RECENTS)
        for (String pkg : candidatePackages) {
            if (result.size() >= MAX_RECENTS) break;
            try {
                Intent launchIntent = pm.getLeanbackLaunchIntentForPackage(pkg);
                if (launchIntent == null) {
                    launchIntent = pm.getLaunchIntentForPackage(pkg);
                }
                if (launchIntent == null) continue;

                ApplicationInfo appInfo = pm.getApplicationInfo(pkg, 0);
                CharSequence label = appInfo.loadLabel(pm);
                Drawable icon = appInfo.loadIcon(pm);
                ResolveInfo ri = pm.resolveActivity(launchIntent, 0);
                Drawable banner = (ri != null) ? AppAdapter.loadBanner(context, pm, ri) : null;
                if (banner == null) {
                    banner = AppAdapter.generateSolidBanner(context, icon, pkg);
                }

                result.add(new RecentAppItem(pkg, String.valueOf(label), icon, banner, launchIntent));
            } catch (PackageManager.NameNotFoundException ignored) {
            } catch (Exception e) {
                Log.w(TAG, "Error resolving app: " + pkg, e);
            }
        }

        return result;
    }

    public static void killApp(Context context, String packageName) {
        if (packageName == null || packageName.isEmpty()) return;
        try {
            HomeKeyService.forceStopApp(context, packageName);

            SharedPreferences sp = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
            String saved = sp.getString(KEY_HISTORY, "");
            StringBuilder sb = new StringBuilder();
            if (!saved.isEmpty()) {
                for (String p : saved.split(",")) {
                    if (!p.equals(packageName) && !p.isEmpty()) {
                        if (sb.length() > 0) sb.append(",");
                        sb.append(p);
                    }
                }
            }
            sp.edit()
                    .putString(KEY_HISTORY, sb.toString())
                    .putLong("closed_" + packageName, System.currentTimeMillis())
                    .apply();
        } catch (Exception e) {
            Log.e(TAG, "Failed to kill app: " + packageName, e);
        }
    }

    public static void closeAll(Context context, List<RecentAppItem> items) {
        LinkedHashSet<String> pkgs = new LinkedHashSet<>();
        if (items != null) {
            for (RecentAppItem item : items) {
                if (!item.isCloseAll && !item.packageName.isEmpty()) {
                    pkgs.add(item.packageName);
                }
            }
        }

        HomeKeyService.forceStopAll(context, new ArrayList<>(pkgs));

        try {
            long now = System.currentTimeMillis();
            SharedPreferences.Editor ed = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit();
            ed.putString(KEY_HISTORY, "");
            for (String p : pkgs) {
                ed.putLong("closed_" + p, now);
            }
            ed.apply();
        } catch (Exception ignored) {}
    }

    private static boolean isValidUserApp(String pkg, String selfPackage) {
        if (pkg == null || pkg.isEmpty() || pkg.equals(selfPackage)) return false;
        if (SYSTEM_PACKAGES_FILTER.contains(pkg)) return false;
        if (pkg.equals("android")
                || pkg.equals("com.android.settings")
                || pkg.equals("com.android.tv.settings")
                || pkg.equals("com.google.android.apps.tv.launcherx")
                || pkg.equals("com.google.android.tvlauncher")
                || pkg.equals("com.google.android.leanbacklauncher")
                || pkg.startsWith("com.android.internal")
                || pkg.startsWith("com.google.android.inputmethod")
                || pkg.startsWith("com.android.inputmethod")) {
            return false;
        }
        return true;
    }
}
