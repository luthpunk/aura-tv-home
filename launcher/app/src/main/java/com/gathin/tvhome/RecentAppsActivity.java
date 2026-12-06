package com.gathin.tvhome;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.graphics.Rect;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.util.List;

public class RecentAppsActivity extends Activity implements RecentAppsAdapter.OnRecentAppInteractionListener {
    private static RecentAppsActivity sForegroundInstance = null;

    public static final String ACTION_CLOSE_ALL = "com.gathin.tvhome.ACTION_CLOSE_ALL";

    public static boolean isForeground() {
        return sForegroundInstance != null;
    }

    public static void triggerCloseAllFromGlobal() {
        if (sForegroundInstance != null) {
            sForegroundInstance.onCloseAllClicked();
        }
    }

    public static void dismissFromGlobal() {
        if (sForegroundInstance != null) {
            sForegroundInstance.finish();
        }
    }

    private View ramPill;
    private TextView tvRamText;
    private ProgressBar pbRam;
    private RecyclerView rvRecentApps;
    private TextView tvEmptyRecents;
    private TextView tvBottomHint;
    private RecentAppsAdapter adapter;
    private long lastHomePressTime = 0;
    private int focusedPosition = 0;
    private float density = 1f;
    private final android.view.animation.DecelerateInterpolator coverFlowInterpolator =
            new android.view.animation.DecelerateInterpolator(1.6f);

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_TRANSLUCENT_STATUS | WindowManager.LayoutParams.FLAG_TRANSLUCENT_NAVIGATION);
        setContentView(R.layout.activity_recent_apps);

        ramPill = findViewById(R.id.ramPill);
        tvRamText = findViewById(R.id.tvRamText);
        pbRam = findViewById(R.id.pbRam);
        rvRecentApps = findViewById(R.id.rvRecentApps);
        tvEmptyRecents = findViewById(R.id.tvEmptyRecents);
        tvBottomHint = findViewById(R.id.tvBottomHint);
        TextView tvTitle = findViewById(R.id.tvRecentAppsTitle);
        if (tvTitle != null) tvTitle.setFontVariationSettings("'wght' 500");
        if (tvRamText != null) tvRamText.setFontVariationSettings("'wght' 500");
        if (tvBottomHint != null) tvBottomHint.setFontVariationSettings("'wght' 500");
        if (tvEmptyRecents != null) tvEmptyRecents.setFontVariationSettings("'wght' 500");

        LinearLayoutManager layoutManager = new LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false);
        rvRecentApps.setLayoutManager(layoutManager);

        // Center-padded horizontal 3D Book-Stack CoverFlow deck (320x180dp cards, -170dp tight book overlap)
        density = getResources().getDisplayMetrics().density;
        int screenW = getResources().getDisplayMetrics().widthPixels;
        int cardW = Math.round(320 * density);
        int sidePad = Math.max(Math.round(64 * density), (screenW - cardW) / 2);
        rvRecentApps.setPadding(sidePad, Math.round(24 * density), sidePad, Math.round(24 * density));

        final int overlapPx = Math.round(170 * density);
        final int closeAllGapPx = Math.round(14 * density);

        rvRecentApps.addItemDecoration(new RecyclerView.ItemDecoration() {
            @Override
            public void getItemOffsets(@NonNull Rect outRect, @NonNull View view, @NonNull RecyclerView parent, @NonNull RecyclerView.State state) {
                int pos = parent.getChildAdapterPosition(view);
                if (pos == 1 && adapter != null && !adapter.isEmpty() && adapter.getItems().get(0).isCloseAll) {
                    // Clean breathing gap between leftmost "Tutup Semua" (pos 0) and first app card (pos 1)
                    outRect.left = closeAllGapPx;
                } else if (pos > 1) {
                    outRect.left = -overlapPx;
                } else {
                    outRect.left = 0;
                }
            }
        });

        rvRecentApps.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrolled(@NonNull RecyclerView recyclerView, int dx, int dy) {
                applyCoverFlowTransforms(focusedPosition, false);
            }
        });

        adapter = new RecentAppsAdapter(this);
        rvRecentApps.setItemAnimator(null);
        rvRecentApps.setAdapter(adapter);

        applyRamPillTheme();
        updateRamStats();
        loadRecentApps();
        if (getIntent() != null && ACTION_CLOSE_ALL.equals(getIntent().getAction())) {
            rvRecentApps.post(this::onCloseAllClicked);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        sForegroundInstance = this;
        applyRamPillTheme();
        updateRamStats();
        loadRecentApps();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (intent != null && ACTION_CLOSE_ALL.equals(intent.getAction())) {
            onCloseAllClicked();
            return;
        }
        applyRamPillTheme();
        updateRamStats();
        loadRecentApps();
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (sForegroundInstance == this) {
            sForegroundInstance = null;
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (sForegroundInstance == this) {
            sForegroundInstance = null;
        }
    }

    private void applyRamPillTheme() {
        if (ramPill == null) return;
        ThemeManager.getActiveTheme(this);
        boolean isDark = ThemeManager.isDarkGlow(this);
        boolean isNeu = ThemeManager.isNeumorphism(this);
        boolean isNeuDark = ThemeManager.isNeumorphismDark(this);
        float r = 20f * density;
        if (isDark) {
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(0xEE08090D);
            bg.setCornerRadius(r);
            bg.setStroke(Math.max(1, Math.round(1.25f * density)), 0x8000F0FF);
            ramPill.setBackground(bg);
        } else if (isNeu) {
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(isNeuDark ? 0xE6171A22 : 0xE61E2430);
            bg.setCornerRadius(r);
            bg.setStroke(Math.max(1, Math.round(1.25f * density)), isNeuDark ? 0x8093C5FD : 0x8060A5FA);
            ramPill.setBackground(bg);
        } else {
            ramPill.setBackground(new GlassDrawable(ramPill, r, density, null, 0.6f));
            Backdrop.watch(ramPill);
        }
    }

    private void updateRamStats() {
        RecentAppsManager.MemoryStats stats = RecentAppsManager.getMemoryStats(this);
        tvRamText.setText(stats.formattedText);
        pbRam.setProgress(stats.percentUsed);
    }

    private void loadRecentApps() {
        List<RecentAppItem> apps = RecentAppsManager.getRecentApps(this);
        if (apps.isEmpty()) {
            showEmptyState();
        } else {
            tvEmptyRecents.setVisibility(View.GONE);
            rvRecentApps.setVisibility(View.VISIBLE);
            tvBottomHint.setVisibility(View.VISIBLE);
            adapter.setItems(apps);

            // Start focus directly on leftmost "Tutup Semua" (index 0) so there is zero jump on open
            focusedPosition = 0;
            rvRecentApps.scrollToPosition(0);
            rvRecentApps.post(() -> {
                applyCoverFlowTransforms(0, false);
                RecyclerView.ViewHolder vh = rvRecentApps.findViewHolderForAdapterPosition(0);
                if (vh != null) {
                    View focusTarget = vh.itemView.findViewById(R.id.btnCircle);
                    if (focusTarget == null) focusTarget = vh.itemView.findViewById(R.id.cardContainer);
                    if (focusTarget != null) {
                        focusTarget.requestFocus();
                    }
                }
            });
        }
    }

    @Override
    public void onCardFocused(int position, View itemView) {
        focusedPosition = position;
        applyCoverFlowTransforms(position, true);
        if (itemView != null && rvRecentApps != null && rvRecentApps.getWidth() > 0) {
            int rvCenter = rvRecentApps.getWidth() / 2;
            // When focused on leftmost "Tutup Semua" (pos 0), keep it slightly left of center
            // so the fanned book stack fills the right side evenly without huge blank margins.
            int targetX = (position == 0) ? (rvCenter - Math.round(130 * density)) : rvCenter;
            int itemCenter = (itemView.getLeft() + itemView.getRight()) / 2;
            int dx = itemCenter - targetX;
            if (Math.abs(dx) > 4) {
                rvRecentApps.smoothScrollBy(dx, 0);
            }
        }
    }

    private void focusPosition(int targetPos) {
        if (adapter == null || adapter.isEmpty()) return;
        int count = adapter.getItemCount();
        int clamped = Math.max(0, Math.min(targetPos, count - 1));
        if (clamped == focusedPosition) return;
        SoundEffects.playNav();
        RecyclerView.ViewHolder vh = rvRecentApps.findViewHolderForAdapterPosition(clamped);
        if (vh != null) {
            View target = vh.itemView.findViewById(R.id.cardContainer);
            if (target == null) target = vh.itemView.findViewById(R.id.btnCircle);
            if (target != null) {
                target.requestFocus();
                return;
            }
        }
        rvRecentApps.scrollToPosition(clamped);
        rvRecentApps.post(() -> {
            RecyclerView.ViewHolder h = rvRecentApps.findViewHolderForAdapterPosition(clamped);
            if (h != null) {
                View target = h.itemView.findViewById(R.id.cardContainer);
                if (target == null) target = h.itemView.findViewById(R.id.btnCircle);
                if (target != null) target.requestFocus();
            }
        });
    }

    /**
     * Hardware-accelerated extreme 3D Book-Stack CoverFlow:
     * Focused card swings open flat (0 deg) in center; unfocused app cards fold steeply (+/-56..64 deg)
     * and part cleanly so 4-5 books are visible on both left and right.
     */
    private void applyCoverFlowTransforms(int targetFocusPos, boolean animate) {
        if (rvRecentApps == null) return;
        float camDist = 3600f * density;
        int childCount = rvRecentApps.getChildCount();
        for (int i = 0; i < childCount; i++) {
            View child = rvRecentApps.getChildAt(i);
            if (child == null) continue;
            int pos = rvRecentApps.getChildAdapterPosition(child);
            if (pos == RecyclerView.NO_POSITION) continue;

            child.setCameraDistance(camDist);
            int delta = pos - targetFocusPos;
            int absDelta = Math.abs(delta);
            boolean isCloseAll = (pos == 0 && adapter != null && !adapter.isEmpty() && adapter.getItems().get(0).isCloseAll);

            float rotY;
            float scale;
            float alpha;
            float transX;
            float transY;
            float transZ;

            if (delta == 0) {
                rotY = 0f;
                scale = isCloseAll ? 1.04f : 1.08f;
                alpha = 1.0f;
                transX = 0f;
                transY = -5f * density;
                transZ = 90f * density;
            } else if (isCloseAll) {
                rotY = 38f;
                scale = 0.85f;
                alpha = 0.78f;
                transX = -22f * density;
                transY = 2f * density;
                transZ = 22f * density;
            } else {
                float angle = Math.min(64f, 56f + (absDelta - 1) * 3f);
                rotY = delta < 0 ? angle : -angle;
                scale = Math.max(0.76f, 0.86f - (absDelta - 1) * 0.03f);
                alpha = Math.max(0.45f, 0.82f - (absDelta - 1) * 0.08f);
                // Pull farther angled books inward progressively (-52dp per extra step) so cards #2, #3, #4+
                // stay tightly packed together like books on a shelf instead of drifting apart.
                float basePart = (targetFocusPos == 0) ? 14f : 56f;
                float shiftDp = basePart - 52f * (absDelta - 1);
                transX = (delta < 0 ? -shiftDp : shiftDp) * density;
                transY = 4f * density;
                transZ = Math.max(0f, (42f - absDelta * 9f) * density);
            }

            if (animate) {
                child.animate()
                        .rotationY(rotY)
                        .scaleX(scale)
                        .scaleY(scale)
                        .alpha(alpha)
                        .translationX(transX)
                        .translationY(transY)
                        .translationZ(transZ)
                        .setDuration(210)
                        .setInterpolator(coverFlowInterpolator)
                        .start();
            } else {
                child.setRotationY(rotY);
                child.setScaleX(scale);
                child.setScaleY(scale);
                child.setAlpha(alpha);
                child.setTranslationX(transX);
                child.setTranslationY(transY);
                child.setTranslationZ(transZ);
            }
        }
    }

    private void showEmptyState() {
        rvRecentApps.setVisibility(View.GONE);
        tvBottomHint.setVisibility(View.GONE);
        tvEmptyRecents.setVisibility(View.VISIBLE);
    }

    @Override
    public void onAppClicked(RecentAppItem item) {
        if (item.launchIntent != null) {
            SoundEffects.playSelect();
            try {
                item.launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(item.launchIntent);
                finish();
            } catch (ActivityNotFoundException e) {
                TvToast.show(this, "Tidak dapat membuka aplikasi");
            }
        }
    }

    @Override
    public void onAppClosed(RecentAppItem item, int position, View itemView) {
        SoundEffects.playSelect();
        final String pkg = item.packageName;
        itemView.animate()
                .translationY(-440f * density)
                .scaleX(0.88f)
                .scaleY(0.88f)
                .alpha(0f)
                .setDuration(240)
                .setInterpolator(new android.view.animation.AccelerateInterpolator(1.6f))
                .withEndAction(() -> {
                    itemView.setTranslationY(0f);
                    itemView.setScaleX(1f);
                    itemView.setScaleY(1f);
                    itemView.setAlpha(1f);
                    // Kill on background thread so UI removal & 3D reflow stays 60fps
                    new Thread(() -> {
                        RecentAppsManager.killApp(getApplicationContext(), pkg);
                        runOnUiThread(this::updateRamStats);
                    }, "recent-kill-single").start();
                    adapter.removeItem(position);
                    if (adapter.isEmpty()) {
                        showEmptyState();
                        new Handler(Looper.getMainLooper()).postDelayed(this::finish, 550);
                    } else {
                        int minAppPos = adapter.getItemCount() > 1 ? 1 : 0;
                        int nextPos = Math.max(minAppPos, Math.min(position, adapter.getItemCount() - 1));
                        focusedPosition = nextPos;
                        rvRecentApps.post(() -> {
                            applyCoverFlowTransforms(nextPos, true);
                            RecyclerView.ViewHolder vh = rvRecentApps.findViewHolderForAdapterPosition(nextPos);
                            if (vh != null) {
                                View target = vh.itemView.findViewById(R.id.cardContainer);
                                if (target == null) target = vh.itemView.findViewById(R.id.btnCircle);
                                if (target != null) target.requestFocus();
                            }
                        });
                    }
                })
                .start();
    }

    @Override
    public void onCloseAllClicked() {
        SoundEffects.playSelect();
        rvRecentApps.animate()
                .translationY(-320f)
                .alpha(0f)
                .setDuration(260)
                .withEndAction(() -> {
                    RecentAppsManager.closeAll(this, adapter.getItems());
                    adapter.clearAll();
                    updateRamStats();
                    showEmptyState();
                    TvToast.show(this, "RAM dibersihkan! Semua aplikasi ditutup");
                    new Handler(Looper.getMainLooper()).postDelayed(this::finish, 650);
                })
                .start();
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        int code = event.getKeyCode();
        if (code == KeyEvent.KEYCODE_DPAD_LEFT || code == KeyEvent.KEYCODE_DPAD_RIGHT) {
            if (event.getAction() == KeyEvent.ACTION_DOWN) {
                focusPosition(focusedPosition + (code == KeyEvent.KEYCODE_DPAD_RIGHT ? 1 : -1));
            }
            return true;
        }
        if (code == KeyEvent.KEYCODE_HOME || code == KeyEvent.KEYCODE_ALL_APPS) {
            if (event.getAction() == KeyEvent.ACTION_UP) {
                long now = SystemClock.uptimeMillis();
                if (now - lastHomePressTime < 450) {
                    // Double press Home in Recent Apps -> Trigger Close All!
                    lastHomePressTime = 0;
                    onCloseAllClicked();
                    return true;
                } else {
                    lastHomePressTime = now;
                    return true;
                }
            }
            return true;
        }
        return super.dispatchKeyEvent(event);
    }

    @Override
    public void onBackPressed() {
        finish();
        overridePendingTransition(0, android.R.anim.fade_out);
    }
}
