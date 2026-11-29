package com.gathin.tvhome;

import android.accessibilityservice.AccessibilityService;
import android.app.ActivityManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.media.AudioManager;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.os.UserManager;
import android.provider.Settings;
import android.util.Log;
import android.view.KeyEvent;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedList;
import java.util.List;
import java.util.Locale;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.TimeUnit;

public class HomeKeyService extends AccessibilityService {

    private static final String TAG = "TvHome.HomeKey";
    private static HomeKeyService instance;
    private final Handler homeHandler = new Handler(Looper.getMainLooper());

    private String targetForceStopPackage = null;
    private final Queue<String> forceStopQueue = new LinkedList<>();
    private boolean isProcessingForceStop = false;
    private boolean isWaitingForConfirmDialog = false;

    private boolean isProcessingRestart = false;
    private boolean isWaitingForRestartConfirm = false;
    private long lastRestartClickTime = 0L;
    private int restartScrollAttempts = 0;

    /** Scancodes of remote buttons that should open Settings (config.xml, settings_key_scancodes). */
    private int[] settingsScancodes = new int[0];

    /**
     * Known stock Android TV / Google TV / OEM launcher packages as fallback for Android 11+
     * package visibility, supplemented dynamically via PackageManager CATEGORY_HOME query.
     */
    private static final Set<String> FALLBACK_STOCK_LAUNCHERS = new HashSet<>(Arrays.asList(
            "com.google.android.apps.tv.launcherx",
            "com.google.android.tvlauncher",
            "com.google.android.leanbacklauncher",
            "com.mitv.tvhome",
            "com.xiaomi.mitv.tvhome",
            "com.mi.tv.launcher",
            "com.tcl.cyberui",
            "com.tcl.tv",
            "com.tcl.home",
            "com.hisense.vidaa.launcher",
            "com.hisense.launcher",
            "com.jamdeo.tv.launcher",
            "com.sony.dtv.osat.home",
            "com.sony.dtv.homelauncher",
            "com.skyworth.launcher",
            "com.coocaa.os.launcher",
            "com.tianci.launcher",
            "com.changhong.launcher",
            "com.konka.launcher",
            "com.haier.launcher",
            "com.sharp.launcher",
            "com.toshiba.launcher",
            "com.polytron.launcher",
            "com.amazon.tv.launcher",
            "com.android.tv.launcher",
            "com.android.launcher",
            "com.android.launcher3",
            "com.dangbei.tvlauncher",
            "com.droidlogic.launcher",
            "com.amlogic.launcher",
            "com.rockchip.launcher"
    ));

    /** System / critical packages that must NEVER be overridden. */
    private static final Set<String> PROTECTED_SYSTEM_PACKAGES = new HashSet<>(Arrays.asList(
            "android",
            "com.android.systemui",
            "com.android.settings",
            "com.android.tv.settings",
            "com.xiaomi.mitv.settings",
            "com.android.packageinstaller",
            "com.google.android.packageinstaller",
            "com.android.tv.provision",
            "com.google.android.tungsten.setupwraith"
    ));

    private static final long OVERRIDE_COOLDOWN_MS = 1500L;
    private static final long LOOP_WINDOW_MS = 10_000L;
    private static final int LOOP_MAX_ATTEMPTS = 3;

    private final Set<String> stockLauncherPackages = new HashSet<>();
    private long lastStockOverrideTime = 0L;
    private long overrideWindowStartMs = 0L;
    private int overrideAttemptsInWindow = 0;
    private boolean overrideYielded = false;

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        instance = this;
        settingsScancodes = getResources().getIntArray(R.array.settings_key_scancodes);
        overrideYielded = false;
        overrideAttemptsInWindow = 0;
        overrideWindowStartMs = 0L;
        lastStockOverrideTime = 0L;
        refreshStockLauncherPackages();
        Log.i(TAG, "HomeKeyService connected (tracked stock launchers: " + stockLauncherPackages.size() + ")");

        // One-shot cold-boot / service-start check: if the TV just booted onto a stock launcher,
        // bring Aura TV Home to the front without using BootReceiver or any extra permission.
        homeHandler.postDelayed(() -> {
            if (instance != this || overrideYielded || MainActivity.isForeground()) return;
            if (isProcessingRestart || isProcessingForceStop || !isUserUnlockedSafe()) return;

            String activePkg = null;
            try {
                AccessibilityNodeInfo root = getRootInActiveWindow();
                if (root != null) {
                    CharSequence p = root.getPackageName();
                    if (p != null) activePkg = p.toString();
                    root.recycle();
                }
            } catch (Exception ignored) {}

            if (activePkg != null) {
                maybeOverrideStockLauncher(activePkg, null, "service_connected");
            } else if (SystemClock.elapsedRealtime() < 90_000L) {
                // Early cold boot before active window package settles: launch Aura once safely
                launchAuraHome("cold_boot_connect");
            }
        }, 1200L);
    }

    @Override
    public void onDestroy() {
        homeHandler.removeCallbacksAndMessages(null);
        if (instance == this) instance = null;
        super.onDestroy();
    }

    private void refreshStockLauncherPackages() {
        stockLauncherPackages.clear();
        stockLauncherPackages.addAll(FALLBACK_STOCK_LAUNCHERS);
        try {
            PackageManager pm = getPackageManager();
            Intent homeIntent = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME);
            List<ResolveInfo> infos = pm.queryIntentActivities(homeIntent, PackageManager.MATCH_DEFAULT_ONLY);
            if (infos != null) {
                for (ResolveInfo ri : infos) {
                    if (ri.activityInfo == null || ri.activityInfo.packageName == null) continue;
                    String pkg = ri.activityInfo.packageName;
                    if (pkg.equals(getPackageName())) continue;
                    if (PROTECTED_SYSTEM_PACKAGES.contains(pkg)) continue;
                    String lower = pkg.toLowerCase(Locale.ROOT);
                    if (lower.contains("resolver") || lower.contains("fallback") || lower.contains("setup")) continue;
                    stockLauncherPackages.add(pkg);
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "Failed to query CATEGORY_HOME packages", e);
        }
        stockLauncherPackages.remove(getPackageName());
        stockLauncherPackages.removeAll(PROTECTED_SYSTEM_PACKAGES);
    }

    private boolean isUserUnlockedSafe() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            try {
                UserManager um = getSystemService(UserManager.class);
                if (um != null && !um.isUserUnlocked()) return false;
            } catch (Exception ignored) {}
        }
        return true;
    }

    private boolean isStockLauncherPackage(String pkg) {
        if (pkg == null || pkg.isEmpty()) return false;
        if (pkg.equals(getPackageName())) return false;
        if (PROTECTED_SYSTEM_PACKAGES.contains(pkg)) return false;
        return stockLauncherPackages.contains(pkg);
    }

    private void maybeOverrideStockLauncher(String pkg, String clsName, String source) {
        if (overrideYielded) return;
        if (isProcessingRestart || isProcessingForceStop) return;
        if (MainActivity.isForeground()) return;
        if (!isUserUnlockedSafe()) return;
        if (!isStockLauncherPackage(pkg)) return;

        // On Google TV (launcherx), Quick Settings / Dashboard / Reauth also run inside the same
        // package. Only intercept its main HomeActivity during window state changes.
        if ("com.google.android.apps.tv.launcherx".equals(pkg)
                && "window_state".equals(source)
                && (clsName == null || !clsName.contains("HomeActivity"))) {
            return;
        }

        long now = SystemClock.uptimeMillis();
        if (now - lastStockOverrideTime < OVERRIDE_COOLDOWN_MS) return;

        if (overrideWindowStartMs == 0L || (now - overrideWindowStartMs) > LOOP_WINDOW_MS) {
            overrideWindowStartMs = now;
            overrideAttemptsInWindow = 0;
        }
        overrideAttemptsInWindow++;

        // Circuit breaker: if TV firmware keeps reclaiming foreground rapidly, yield cleanly
        // so the TV stays stable on the stock launcher (user can press Home or disable stock via ADB).
        if (overrideAttemptsInWindow > LOOP_MAX_ATTEMPTS) {
            overrideYielded = true;
            Log.w(TAG, "Stock launcher (" + pkg + ") repeatedly reclaimed foreground — yielding auto-override for this session");
            homeHandler.post(() -> TvToast.show(
                    HomeKeyService.this,
                    "Launcher bawaan TV ini melindungi layar utama. Gunakan tombol Home atau nonaktifkan launcher bawaan secara manual.",
                    true));
            return;
        }

        lastStockOverrideTime = now;
        launchAuraHome(source + ":" + pkg);
    }

    private void launchAuraHome(String reason) {
        try {
            Log.i(TAG, "Overriding stock launcher -> Aura TV Home (" + reason + ")");
            Intent home = new Intent(this, MainActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                            | Intent.FLAG_ACTIVITY_SINGLE_TOP
                            | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
            startActivity(home);
        } catch (Exception e) {
            Log.w(TAG, "Failed to launch Aura TV Home (" + reason + ")", e);
        }
    }

    public static boolean isAccessibilityActive() {
        return instance != null;
    }

    private static boolean tryRootCommand(String cmd) {
        try {
            Process p = Runtime.getRuntime().exec(new String[]{"su", "-c", cmd});
            boolean finished = p.waitFor(450, TimeUnit.MILLISECONDS);
            return finished && p.exitValue() == 0;
        } catch (Exception ignored) {
            return false;
        }
    }

    private static boolean tryDirectCommand(String... cmd) {
        try {
            Process p = Runtime.getRuntime().exec(cmd);
            boolean finished = p.waitFor(350, TimeUnit.MILLISECONDS);
            return finished && p.exitValue() == 0;
        } catch (Exception ignored) {
            return false;
        }
    }

    public static boolean sleepScreen() {
        if (instance != null && android.os.Build.VERSION.SDK_INT >= 28) {
            Log.i(TAG, "Executing GLOBAL_ACTION_LOCK_SCREEN to turn off TV display");
            return instance.performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN);
        }
        return false;
    }

    public static boolean restartTv(Context context) {
        // 1. Rooted / Unlocked STB: direct reboot via su or permissive /system/bin/reboot (verified via exitValue == 0)
        if (tryRootCommand("reboot") || tryDirectCommand("reboot")) {
            return true;
        }
        // 2. System broadcast (works on system-signed STB ROMs; throws SecurityException on non-root TV)
        try {
            Intent intent = new Intent(Intent.ACTION_REBOOT);
            intent.putExtra("nowait", 1);
            intent.putExtra("interval", 1);
            intent.putExtra("window", 0);
            context.sendBroadcast(intent);
            return true;
        } catch (Exception ignored) {}
        // 3. Non-root Android TV with Accessibility enabled
        if (instance != null) {
            Log.i(TAG, "Starting automated TV restart via accessibility service");
            instance.startAutomatedRestart(context);
            return true;
        }
        return false;
    }

    public static boolean turnOffTv(Context context) {
        // 1. Rooted / System-signed STB shutdown first if Accessibility is not active
        if (instance == null) {
            if (tryRootCommand("reboot -p") || tryRootCommand("input keyevent 26") || tryDirectCommand("reboot", "-p")) {
                return true;
            }
            try {
                Intent intent = new Intent("android.intent.action.ACTION_REQUEST_SHUTDOWN");
                intent.putExtra("android.intent.extra.KEY_CONFIRM", false);
                intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                context.startActivity(intent);
                return true;
            } catch (Exception ignored) {}
            return false;
        }
        // 2. Non-root Android TV / STB with Accessibility enabled:
        // Execute GLOBAL_ACTION_LOCK_SCREEN first (calls PowerManager.goToSleep() directly in system_server).
        Log.i(TAG, "Attempting TV power off / sleep via accessibility service");
        if (android.os.Build.VERSION.SDK_INT >= 28) {
            boolean locked = instance.performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN);
            if (locked) return true;
        }
        boolean dialog = instance.performGlobalAction(GLOBAL_ACTION_POWER_DIALOG);
        return dialog;
    }

    private void startAutomatedRestart(Context context) {
        isProcessingRestart = true;
        isWaitingForRestartConfirm = false;
        lastRestartClickTime = 0L;
        restartScrollAttempts = 0;
        homeHandler.removeCallbacksAndMessages(null);

        // Step A: Try system power dialog first (works on TVs that display a global power menu)
        performGlobalAction(GLOBAL_ACTION_POWER_DIALOG);

        // Step B: If the TV firmware ignores GLOBAL_ACTION_POWER_DIALOG (no dialog appears within 400ms),
        // automatically open Device Info / About Settings where every Android TV has "Mulai ulang" / "Restart".
        homeHandler.postDelayed(() -> {
            if (!isProcessingRestart || isWaitingForRestartConfirm) return;
            AccessibilityNodeInfo root = getRootInActiveWindow();
            String pkg = (root != null && root.getPackageName() != null) ? root.getPackageName().toString() : "";
            if (pkg.isEmpty() || pkg.equals(getPackageName())) {
                Log.i(TAG, "Power dialog not shown by TV firmware; opening Device Info Settings for Restart");
                try {
                    Intent aboutIntent = new Intent(Settings.ACTION_DEVICE_INFO_SETTINGS);
                    aboutIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
                    startActivity(aboutIntent);
                } catch (Exception e) {
                    try {
                        Intent settingsIntent = new Intent(Settings.ACTION_SETTINGS);
                        settingsIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                        startActivity(settingsIntent);
                    } catch (Exception ignored) {}
                }
            } else {
                handleRestartAccessibilityTree(root);
            }
        }, 400);

        // Safety timeout: clear restart automation state after 5 seconds if not completed
        homeHandler.postDelayed(() -> {
            isProcessingRestart = false;
            isWaitingForRestartConfirm = false;
        }, 5000);
    }

    public static boolean tryRootForceStop(String pkg) {
        if (pkg == null || pkg.isEmpty() || !pkg.matches("[a-zA-Z0-9._]+")) return false;
        return tryRootCommand("am force-stop " + pkg);
    }

    public static void forceStopApp(Context context, String pkg) {
        if (pkg == null || pkg.isEmpty() || pkg.equals(context.getPackageName())) return;

        // 1. Send MEDIA_STOP to release audio/video playback locks (SmartTube, YouTube, Spotify, IPTV)
        try {
            AudioManager am = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
            if (am != null) {
                am.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_STOP));
                am.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_STOP));
            }
        } catch (Exception ignored) {}

        // 2. Kill background processes
        try {
            ActivityManager actMgr = (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
            if (actMgr != null) {
                actMgr.killBackgroundProcesses(pkg);
            }
        } catch (Exception ignored) {}

        // 3. Rooted STB: silent instant force-stop without flashing App Info
        if (tryRootForceStop(pkg)) {
            Log.i(TAG, "Force-stopped via root: " + pkg);
            return;
        }

        // 4. Non-root Smart TV: automated force-stop via accessibility if available
        if (instance != null) {
            instance.queueForceStop(pkg);
        }
    }

    public static void forceStopAll(Context context, List<String> packages) {
        if (packages == null || packages.isEmpty()) return;
        // Stop media and kill background for all
        try {
            AudioManager am = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
            if (am != null) {
                am.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_STOP));
                am.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_STOP));
            }
            ActivityManager actMgr = (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
            if (actMgr != null) {
                for (String pkg : packages) {
                    actMgr.killBackgroundProcesses(pkg);
                }
            }
        } catch (Exception ignored) {}

        List<String> remaining = new ArrayList<>();
        for (String pkg : packages) {
            if (pkg == null || pkg.equals(context.getPackageName()) || pkg.contains("com.android.tv.settings")) continue;
            if (!tryRootForceStop(pkg)) {
                remaining.add(pkg);
            }
        }

        if (instance != null && !remaining.isEmpty()) {
            for (String pkg : remaining) {
                instance.queueForceStop(pkg);
            }
        }
    }

    private synchronized void queueForceStop(String pkg) {
        forceStopQueue.offer(pkg);
        if (!isProcessingForceStop) {
            processNextForceStop();
        }
    }

    private synchronized void processNextForceStop() {
        if (forceStopQueue.isEmpty()) {
            isProcessingForceStop = false;
            isWaitingForConfirmDialog = false;
            targetForceStopPackage = null;
            return;
        }
        isProcessingForceStop = true;
        isWaitingForConfirmDialog = false;
        targetForceStopPackage = forceStopQueue.poll();
        try {
            Intent intent = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
            intent.setData(Uri.parse("package:" + targetForceStopPackage));
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION);
            startActivity(intent);

            // Safety timeout: give TV enough time (2500ms) to render App Info + confirm dialog
            homeHandler.removeCallbacksAndMessages(null);
            homeHandler.postDelayed(() -> {
                if (isProcessingForceStop) {
                    isProcessingForceStop = false;
                    isWaitingForConfirmDialog = false;
                    targetForceStopPackage = null;
                    performGlobalAction(GLOBAL_ACTION_BACK);
                    homeHandler.postDelayed(this::processNextForceStop, 120);
                }
            }, 2500);
        } catch (Exception e) {
            processNextForceStop();
        }
    }

    private boolean clickNodeOrAncestor(AccessibilityNodeInfo node) {
        if (node == null) return false;
        AccessibilityNodeInfo cur = node;
        for (int i = 0; i < 4; i++) {
            if (cur.isClickable() && cur.isEnabled()) {
                boolean res = cur.performAction(AccessibilityNodeInfo.ACTION_CLICK);
                Log.d(TAG, "Clicked ancestor node: " + cur.getClassName() + " -> " + res);
                return res;
            }
            AccessibilityNodeInfo parent = cur.getParent();
            if (parent == null) break;
            cur = parent;
        }
        return node.performAction(AccessibilityNodeInfo.ACTION_CLICK);
    }

    private boolean clickClickableNodeOrAncestor(AccessibilityNodeInfo node) {
        if (node == null) return false;
        AccessibilityNodeInfo cur = node;
        for (int i = 0; i < 5; i++) {
            if (cur.isClickable() && cur.isEnabled()) {
                boolean res = cur.performAction(AccessibilityNodeInfo.ACTION_CLICK);
                if (res) {
                    Log.d(TAG, "Clicked clickable node/ancestor: " + cur.getClassName());
                    return true;
                }
            }
            AccessibilityNodeInfo parent = cur.getParent();
            if (parent == null) break;
            cur = parent;
        }
        return false;
    }

    private boolean scrollFirstScrollable(AccessibilityNodeInfo node) {
        if (node == null) return false;
        if (node.isScrollable()) {
            if (node.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)) {
                return true;
            }
        }
        int count = node.getChildCount();
        for (int i = 0; i < count; i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child != null && scrollFirstScrollable(child)) {
                return true;
            }
        }
        return false;
    }

    private void handleRestartAccessibilityTree(AccessibilityNodeInfo root) {
        if (root == null || !isProcessingRestart) return;
        String pkg = root.getPackageName() != null ? root.getPackageName().toString() : "";
        if (pkg.equals(getPackageName())) return;

        try {
            String[] restartKeywords = {"Mulai ulang", "Restart", "Reboot", "Muat ulang"};
            if (isWaitingForRestartConfirm) {
                if (SystemClock.uptimeMillis() - lastRestartClickTime < 220L) return;
                String[] confirmKeywords = {"Mulai ulang", "Restart", "Reboot", "OK", "Ya"};
                for (String kw : confirmKeywords) {
                    List<AccessibilityNodeInfo> nodes = root.findAccessibilityNodeInfosByText(kw);
                    for (int i = nodes.size() - 1; i >= 0; i--) {
                        AccessibilityNodeInfo n = nodes.get(i);
                        CharSequence txt = n.getText();
                        String t = txt != null ? txt.toString().trim() : "";
                        if (t.equalsIgnoreCase(kw) || t.toLowerCase(Locale.ROOT).startsWith(kw.toLowerCase(Locale.ROOT))) {
                            if (clickClickableNodeOrAncestor(n)) {
                                Log.i(TAG, "Confirmed TV Restart button: " + t);
                                isProcessingRestart = false;
                                isWaitingForRestartConfirm = false;
                                homeHandler.removeCallbacksAndMessages(null);
                                return;
                            }
                        }
                    }
                }
                return;
            }

            for (String kw : restartKeywords) {
                List<AccessibilityNodeInfo> nodes = root.findAccessibilityNodeInfosByText(kw);
                for (AccessibilityNodeInfo n : nodes) {
                    CharSequence txt = n.getText();
                    String t = txt != null ? txt.toString().trim() : "";
                    if (t.equalsIgnoreCase(kw) || t.toLowerCase(Locale.ROOT).contains(kw.toLowerCase(Locale.ROOT))) {
                        if (clickClickableNodeOrAncestor(n)) {
                            Log.i(TAG, "Clicked initial TV Restart item: " + t);
                            isWaitingForRestartConfirm = true;
                            lastRestartClickTime = SystemClock.uptimeMillis();
                            homeHandler.postDelayed(() -> {
                                if (isProcessingRestart && isWaitingForRestartConfirm) {
                                    AccessibilityNodeInfo r = getRootInActiveWindow();
                                    if (r != null) handleRestartAccessibilityTree(r);
                                }
                            }, 320);
                            return;
                        }
                    }
                }
            }

            // If in Settings and Restart is further down the list, scroll down to reveal it
            if (restartScrollAttempts < 5 && scrollFirstScrollable(root)) {
                restartScrollAttempts++;
                homeHandler.postDelayed(() -> {
                    if (isProcessingRestart && !isWaitingForRestartConfirm) {
                        AccessibilityNodeInfo r = getRootInActiveWindow();
                        if (r != null) handleRestartAccessibilityTree(r);
                    }
                }, 250);
            }
        } catch (Exception e) {
            Log.w(TAG, "Error during automated restart accessibility traversal", e);
        }
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        if (isProcessingRestart) {
            AccessibilityNodeInfo root = getRootInActiveWindow();
            if (root != null) {
                handleRestartAccessibilityTree(root);
            }
            return;
        }
        if (!isProcessingForceStop || targetForceStopPackage == null) {
            if (event != null && event.getEventType() == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
                CharSequence pkgCs = event.getPackageName();
                if (pkgCs != null) {
                    String fgPkg = pkgCs.toString();
                    RecentAppsManager.recordForegroundApp(this, fgPkg);
                    CharSequence clsCs = event.getClassName();
                    maybeOverrideStockLauncher(
                            fgPkg,
                            clsCs != null ? clsCs.toString() : null,
                            "window_state");
                }
            }
            return;
        }

        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) return;

        try {
            // Step 1: Check for confirmation button ("OK" / "Ya" / "Force stop" / "Paksa berhenti")
            if (isWaitingForConfirmDialog) {
                String[] confirmLabels = {"OK", "Ya", "Force stop", "Paksa berhenti", "Paksa henti"};
                List<AccessibilityNodeInfo> okNodes = new ArrayList<>();
                for (String lbl : confirmLabels) {
                    okNodes.addAll(root.findAccessibilityNodeInfosByText(lbl));
                }
                okNodes.addAll(root.findAccessibilityNodeInfosByViewId("com.android.tv.settings:id/guidedactions_item_title"));
                okNodes.addAll(root.findAccessibilityNodeInfosByViewId("android:id/button1"));

                for (AccessibilityNodeInfo ok : okNodes) {
                    CharSequence text = ok.getText();
                    String t = text != null ? text.toString().trim().toLowerCase(Locale.ROOT) : "";
                    if (t.equals("ok") || t.equals("ya") || t.equals("force stop")
                            || t.equals("paksa berhenti") || t.equals("paksa henti")) {
                        Log.i(TAG, "Confirming Force Stop (" + t + ") for: " + targetForceStopPackage);
                        clickNodeOrAncestor(ok);
                        isProcessingForceStop = false;
                        isWaitingForConfirmDialog = false;
                        targetForceStopPackage = null;
                        homeHandler.removeCallbacksAndMessages(null);
                        performGlobalAction(GLOBAL_ACTION_BACK);
                        homeHandler.postDelayed(this::processNextForceStop, 120);
                        return;
                    }
                }
                return;
            }

            // Step 2: Check for "Force stop" / "Paksa berhenti" / "Paksa henti" button
            List<AccessibilityNodeInfo> forceStopButtons = new ArrayList<>();
            forceStopButtons.addAll(root.findAccessibilityNodeInfosByText("Force stop"));
            forceStopButtons.addAll(root.findAccessibilityNodeInfosByText("Paksa berhenti"));
            forceStopButtons.addAll(root.findAccessibilityNodeInfosByText("Paksa henti"));
            if (forceStopButtons.isEmpty()) {
                forceStopButtons.addAll(root.findAccessibilityNodeInfosByViewId("com.android.tv.settings:id/force_stop"));
            }
            if (forceStopButtons.isEmpty()) {
                forceStopButtons.addAll(root.findAccessibilityNodeInfosByViewId("com.android.settings:id/force_stop_button"));
            }

            for (AccessibilityNodeInfo btn : forceStopButtons) {
                CharSequence text = btn.getText();
                String t = text != null ? text.toString().toLowerCase(Locale.ROOT) : "";
                if (t.contains("force stop") || t.contains("paksa berhenti") || t.contains("paksa henti")) {
                    if (btn.isEnabled()) {
                        Log.i(TAG, "Clicking Force Stop button for: " + targetForceStopPackage);
                        isWaitingForConfirmDialog = true;
                        clickNodeOrAncestor(btn);
                        return;
                    } else {
                        // Already force stopped
                        Log.i(TAG, "Force Stop button already disabled for: " + targetForceStopPackage);
                        isProcessingForceStop = false;
                        isWaitingForConfirmDialog = false;
                        targetForceStopPackage = null;
                        homeHandler.removeCallbacksAndMessages(null);
                        performGlobalAction(GLOBAL_ACTION_BACK);
                        homeHandler.postDelayed(this::processNextForceStop, 120);
                        return;
                    }
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "Error during accessibility force stop", e);
        }
    }

    private boolean isHomeLongPressed = false;
    private long lastHomeTapUptimeMs = 0L;
    private static final long DOUBLE_HOME_WINDOW_MS = 320L;
    private final Runnable singleHomeRunnable = () -> {
        lastHomeTapUptimeMs = 0L;
        if (RecentAppsActivity.isForeground()) {
            RecentAppsActivity.dismissFromGlobal();
        } else {
            Intent home = new Intent(Intent.ACTION_MAIN)
                    .addCategory(Intent.CATEGORY_HOME)
                    .setPackage(getPackageName())
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
            try {
                startActivity(home);
            } catch (Exception ignored) {}
        }
    };
    private final Runnable longPressHomeRunnable = new Runnable() {
        @Override
        public void run() {
            isHomeLongPressed = true;
            lastHomeTapUptimeMs = 0L;
            homeHandler.removeCallbacks(singleHomeRunnable);
            Log.i(TAG, "Hold Home button detected -> Opening Settings Popup globally");
            openSettingsPopupGlobal();
        }
    };

    public static void openRecentAppsGlobal(Context ctx) {
        if (ctx == null) return;
        try {
            Intent intent = new Intent(ctx, RecentAppsActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            ctx.startActivity(intent);
        } catch (Exception e) {
            Log.w(TAG, "Failed to launch RecentAppsActivity", e);
        }
    }

    public static void openSettingsPopupGlobal() {
        if (instance == null) return;
        if (MainActivity.isForeground()) {
            MainActivity.openSettingsFromGlobal();
        } else {
            Intent intent = new Intent(instance, MainActivity.class)
                    .putExtra("open_settings", true)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            try {
                instance.startActivity(intent);
            } catch (Exception e) {
                Log.w(TAG, "Failed to launch MainActivity for settings", e);
            }
        }
    }

    /**
     * Only matches custom/OEM remote scancodes configured in settings_key_scancodes.
     * Standard KeyEvent.KEYCODE_SETTINGS is intentionally NOT intercepted here so Smart TV
     * firmware Quick Settings / Picture & Sound menus continue working natively.
     */
    private boolean isCustomSettingsScancode(KeyEvent event) {
        int scan = event.getScanCode();
        for (int code : settingsScancodes) {
            if (scan == code) return true;
        }
        return false;
    }

    private void openSystemSettingsSafe() {
        try {
            PackageManager pm = getPackageManager();
            Intent intent = new Intent(Settings.ACTION_SETTINGS)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            if (intent.resolveActivity(pm) != null) {
                startActivity(intent);
                return;
            }
            Intent miui = new Intent()
                    .setComponent(new ComponentName(
                            "com.xiaomi.mitv.settings",
                            "com.xiaomi.mitv.settings.entry.MainActivity"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            if (miui.resolveActivity(pm) != null) {
                startActivity(miui);
                return;
            }
            startActivity(intent);
        } catch (Exception e) {
            Log.w(TAG, "Failed to open system settings from custom scancode", e);
        }
    }

    @Override
    protected boolean onKeyEvent(KeyEvent event) {
        if (isCustomSettingsScancode(event)) {
            if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()) {
                openSystemSettingsSafe();
            }
            return true;
        }

        int keyCode = event.getKeyCode();
        if (keyCode == KeyEvent.KEYCODE_APP_SWITCH) {
            return true; // Live apps disabled per request
        }

        if (keyCode != KeyEvent.KEYCODE_ALL_APPS && keyCode != KeyEvent.KEYCODE_HOME) return false;

        if (event.getAction() == KeyEvent.ACTION_DOWN) {
            if (event.isLongPress() || (event.getFlags() & KeyEvent.FLAG_LONG_PRESS) != 0 || event.getRepeatCount() > 0) {
                if (!isHomeLongPressed) {
                    isHomeLongPressed = true;
                    homeHandler.removeCallbacks(longPressHomeRunnable);
                    openSettingsPopupGlobal();
                }
                return true;
            }
            if (event.getRepeatCount() == 0) {
                isHomeLongPressed = false;
                homeHandler.removeCallbacks(longPressHomeRunnable);
                homeHandler.postDelayed(longPressHomeRunnable, 450);
            }
            return true;
        }

        if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()) {
            homeHandler.removeCallbacks(longPressHomeRunnable);
            if (isHomeLongPressed) {
                isHomeLongPressed = false;
                return true;
            }
            long now = SystemClock.uptimeMillis();
            if (lastHomeTapUptimeMs > 0L && (now - lastHomeTapUptimeMs) <= DOUBLE_HOME_WINDOW_MS) {
                // Double-press Home -> open Recent Apps (or Close All if already in Recent Apps)
                homeHandler.removeCallbacks(singleHomeRunnable);
                lastHomeTapUptimeMs = 0L;
                if (RecentAppsActivity.isForeground()) {
                    RecentAppsActivity.triggerCloseAllFromGlobal();
                } else {
                    openRecentAppsGlobal(this);
                }
                return true;
            }
            lastHomeTapUptimeMs = now;
            homeHandler.removeCallbacks(singleHomeRunnable);
            homeHandler.postDelayed(singleHomeRunnable, DOUBLE_HOME_WINDOW_MS);
            return true;
        }
        return true;
    }

    @Override
    public void onInterrupt() {
    }
}
