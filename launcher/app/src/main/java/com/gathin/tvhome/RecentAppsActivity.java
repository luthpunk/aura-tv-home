package com.gathin.tvhome;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.graphics.Rect;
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

        tvRamText = findViewById(R.id.tvRamText);
        pbRam = findViewById(R.id.pbRam);
        rvRecentApps = findViewById(R.id.rvRecentApps);
        tvEmptyRecents = findViewById(R.id.tvEmptyRecents);
        tvBottomHint = findViewById(R.id.tvBottomHint);

        LinearLayoutManager layoutManager = new LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false);
        rvRecentApps.setLayoutManager(layoutManager);

        // Center-padded horizontal 3D CoverFlow deck (-96dp overlap so angled cards fan out like a book)
        density = getResources().getDisplayMetrics().density;
        int screenW = getResources().getDisplayMetrics().widthPixels;
        int cardW = Math.round(420 * density);
        int sidePad = Math.max(Math.round(64 * density), (screenW - cardW) / 2);
        rvRecentApps.setPadding(sidePad, Math.round(28 * density), sidePad, Math.round(28 * density));

        final int overlapPx = Math.round(96 * density);
        final int closeAllGapPx = Math.round(24 * density);

        rvRecentApps.addItemDecoration(new RecyclerView.ItemDecoration() {
            @Override
            public void getItemOffsets(@NonNull Rect outRect, @NonNull View view, @NonNull RecyclerView parent, @NonNull RecyclerView.State state) {
                int pos = parent.getChildAdapterPosition(view);
                int total = state.getItemCount();
                if (pos > 0) {
                    if (pos == total - 1 && adapter != null && !adapter.isEmpty() && adapter.getItems().get(pos).isCloseAll) {
                        outRect.left = closeAllGapPx;
                    } else {
                        outRect.left = -overlapPx;
                    }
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
        rvRecentApps.setAdapter(adapter);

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

            // Give initial focus to first card and apply 3D CoverFlow fan immediately
            focusedPosition = 0;
            rvRecentApps.postDelayed(() -> {
                applyCoverFlowTransforms(0, false);
                RecyclerView.ViewHolder vh = rvRecentApps.findViewHolderForAdapterPosition(0);
                if (vh != null) {
                    View focusTarget = vh.itemView.findViewById(R.id.cardContainer);
                    if (focusTarget != null) {
                        focusTarget.requestFocus();
                    }
                }
            }, 80);
        }
    }

    @Override
    public void onCardFocused(int position, View itemView) {
        focusedPosition = position;
        applyCoverFlowTransforms(position, true);
        if (itemView != null && rvRecentApps != null && rvRecentApps.getWidth() > 0) {
            int rvCenter = rvRecentApps.getWidth() / 2;
            int itemCenter = (itemView.getLeft() + itemView.getRight()) / 2;
            int dx = itemCenter - rvCenter;
            if (Math.abs(dx) > 4) {
                rvRecentApps.smoothScrollBy(dx, 0);
            }
        }
    }

    /**
     * Hardware-accelerated 3D CoverFlow / folded-book effect:
     * Focused card opens flat (0 deg) in front; cards to its left/right angle inward (+/-24 deg)
     * with reduced scale, depth, and alpha.
     */
    private void applyCoverFlowTransforms(int targetFocusPos, boolean animate) {
        if (rvRecentApps == null) return;
        float camDist = 6000f * density;
        int childCount = rvRecentApps.getChildCount();
        for (int i = 0; i < childCount; i++) {
            View child = rvRecentApps.getChildAt(i);
            if (child == null) continue;
            int pos = rvRecentApps.getChildAdapterPosition(child);
            if (pos == RecyclerView.NO_POSITION) continue;

            child.setCameraDistance(camDist);
            int delta = pos - targetFocusPos;
            int absDelta = Math.abs(delta);

            float rotY;
            float scale;
            float alpha;
            float transZ;
            float transY;

            if (delta == 0) {
                rotY = 0f;
                scale = 1.07f;
                alpha = 1.0f;
                transZ = 72f * density;
                transY = -6f * density;
            } else {
                float angle = Math.min(32f, 23f + (absDelta - 1) * 4f);
                rotY = delta < 0 ? angle : -angle;
                scale = Math.max(0.76f, 0.87f - (absDelta - 1) * 0.04f);
                alpha = Math.max(0.42f, 0.78f - (absDelta - 1) * 0.12f);
                transZ = Math.max(0f, (30f - absDelta * 8f) * density);
                transY = 4f * density;
            }

            if (animate) {
                child.animate()
                        .rotationY(rotY)
                        .scaleX(scale)
                        .scaleY(scale)
                        .alpha(alpha)
                        .translationY(transY)
                        .translationZ(transZ)
                        .setDuration(200)
                        .setInterpolator(coverFlowInterpolator)
                        .start();
            } else {
                child.setRotationY(rotY);
                child.setScaleX(scale);
                child.setScaleY(scale);
                child.setAlpha(alpha);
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
        itemView.animate()
                .translationY(-380f)
                .alpha(0f)
                .setDuration(220)
                .withEndAction(() -> {
                    itemView.setTranslationY(0f);
                    itemView.setAlpha(1f);
                    RecentAppsManager.killApp(this, item.packageName);
                    adapter.removeItem(position);
                    updateRamStats();
                    if (adapter.isEmpty()) {
                        showEmptyState();
                        new Handler(Looper.getMainLooper()).postDelayed(this::finish, 600);
                    } else {
                        int nextPos = Math.min(position, adapter.getItemCount() - 1);
                        focusedPosition = nextPos;
                        rvRecentApps.postDelayed(() -> {
                            applyCoverFlowTransforms(nextPos, true);
                            RecyclerView.ViewHolder vh = rvRecentApps.findViewHolderForAdapterPosition(nextPos);
                            if (vh != null) {
                                View target = vh.itemView.findViewById(R.id.cardContainer);
                                if (target == null) target = vh.itemView.findViewById(R.id.btnCircle);
                                if (target != null) target.requestFocus();
                            }
                        }, 60);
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
