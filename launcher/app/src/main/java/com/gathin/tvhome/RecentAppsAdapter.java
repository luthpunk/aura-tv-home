package com.gathin.tvhome;

import android.graphics.Outline;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.List;

public class RecentAppsAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {
    private static final int VIEW_TYPE_APP = 1;
    private static final int VIEW_TYPE_CLOSE_ALL = 2;

    public interface OnRecentAppInteractionListener {
        void onAppClicked(RecentAppItem item);
        void onAppClosed(RecentAppItem item, int position, View itemView);
        void onCloseAllClicked();
        void onCardFocused(int position, View itemView);
    }

    private final List<RecentAppItem> items = new ArrayList<>();
    private final OnRecentAppInteractionListener listener;

    public RecentAppsAdapter(OnRecentAppInteractionListener listener) {
        this.listener = listener;
    }

    public void setItems(List<RecentAppItem> newItems) {
        items.clear();
        if (newItems != null && !newItems.isEmpty()) {
            // Put "Tutup Semua" at index 0 (leftmost) so 1x Left press reaches it immediately
            items.add(RecentAppItem.createCloseAll());
            items.addAll(newItems);
        }
        notifyDataSetChanged();
    }

    public void removeItem(int position) {
        if (position >= 0 && position < items.size()) {
            items.remove(position);
            notifyItemRemoved(position);
            // If only Close All remains, clear everything
            if (items.size() == 1 && items.get(0).isCloseAll) {
                items.clear();
                notifyDataSetChanged();
            }
        }
    }

    public void clearAll() {
        items.clear();
        notifyDataSetChanged();
    }

    public boolean isEmpty() {
        return items.isEmpty();
    }

    public List<RecentAppItem> getItems() {
        return items;
    }

    @Override
    public int getItemViewType(int position) {
        return items.get(position).isCloseAll ? VIEW_TYPE_CLOSE_ALL : VIEW_TYPE_APP;
    }

    @NonNull
    @Override
    public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        LayoutInflater inflater = LayoutInflater.from(parent.getContext());
        if (viewType == VIEW_TYPE_CLOSE_ALL) {
            View view = inflater.inflate(R.layout.item_recent_close_all, parent, false);
            return new CloseAllViewHolder(view);
        } else {
            View view = inflater.inflate(R.layout.item_recent_app, parent, false);
            return new AppViewHolder(view);
        }
    }

    @Override
    public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
        RecentAppItem item = items.get(position);
        if (holder instanceof AppViewHolder) {
            ((AppViewHolder) holder).bind(item, listener);
        } else if (holder instanceof CloseAllViewHolder) {
            ((CloseAllViewHolder) holder).bind(listener);
        }
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    static class AppViewHolder extends RecyclerView.ViewHolder {
        private final TextView tvAppLabel;
        private final FrameLayout cardContainer;
        private final ImageView ivBanner;
        private final View focusRim;

        public AppViewHolder(@NonNull View itemView) {
            super(itemView);
            tvAppLabel = itemView.findViewById(R.id.tvAppLabel);
            tvAppLabel.setFontVariationSettings("'wght' 500");
            cardContainer = itemView.findViewById(R.id.cardContainer);
            ivBanner = itemView.findViewById(R.id.ivBanner);
            focusRim = itemView.findViewById(R.id.focusRim);

            float density = itemView.getResources().getDisplayMetrics().density;
            final float radiusPx = 18f * density;
            cardContainer.setOutlineProvider(new ViewOutlineProvider() {
                @Override
                public void getOutline(View view, Outline outline) {
                    outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), radiusPx);
                }
            });
            cardContainer.setClipToOutline(true);

            ThemeManager.getActiveTheme(itemView.getContext());
            boolean isDark = ThemeManager.isDarkGlow(itemView.getContext());
            boolean isNeu = ThemeManager.isNeumorphism(itemView.getContext());
            boolean isNeuDark = ThemeManager.isNeumorphismDark(itemView.getContext());
            int rimColor = isDark ? 0xFF00F0FF : (isNeu ? (isNeuDark ? 0xE693C5FD : 0xE660A5FA) : 0xE6FFFFFF);

            GradientDrawable rimBg = new GradientDrawable();
            rimBg.setColor(0x00000000);
            rimBg.setCornerRadius(radiusPx);
            rimBg.setStroke(Math.max(2, Math.round(2f * density)), rimColor);
            focusRim.setBackground(rimBg);

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                cardContainer.setOutlineAmbientShadowColor(0x99000000);
                cardContainer.setOutlineSpotShadowColor(0xDD000000);
            }
        }

        public void bind(RecentAppItem item, OnRecentAppInteractionListener listener) {
            tvAppLabel.setText(item.label);
            tvAppLabel.setAlpha(cardContainer.hasFocus() ? 1.0f : 0.45f);
            focusRim.setVisibility(cardContainer.hasFocus() ? View.VISIBLE : View.GONE);

            if (item.banner != null) {
                ivBanner.setScaleType(ImageView.ScaleType.CENTER_CROP);
                ivBanner.setImageDrawable(item.banner);
            } else if (item.icon != null) {
                ivBanner.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
                ivBanner.setImageDrawable(item.icon);
            }

            cardContainer.setOnFocusChangeListener((v, hasFocus) -> {
                tvAppLabel.animate().alpha(hasFocus ? 1.0f : 0.45f).setDuration(180).start();
                focusRim.setVisibility(hasFocus ? View.VISIBLE : View.GONE);
                if (hasFocus) {
                    int pos = getBindingAdapterPosition();
                    if (listener != null && pos != RecyclerView.NO_POSITION) {
                        listener.onCardFocused(pos, itemView);
                    }
                }
            });

            cardContainer.setOnClickListener(v -> {
                if (listener != null) listener.onAppClicked(item);
            });

            cardContainer.setOnKeyListener((v, keyCode, event) -> {
                if (keyCode == KeyEvent.KEYCODE_DPAD_UP && event.getAction() == KeyEvent.ACTION_DOWN) {
                    if (listener != null) {
                        int pos = getBindingAdapterPosition();
                        if (pos != RecyclerView.NO_POSITION) {
                            listener.onAppClosed(item, pos, itemView);
                        }
                    }
                    return true;
                }
                return false;
            });
        }
    }

    static class CloseAllViewHolder extends RecyclerView.ViewHolder {
        private final FrameLayout btnCircle;
        private final GradientDrawable unfocusedBg;
        private final GradientDrawable focusedBg;

        public CloseAllViewHolder(@NonNull View itemView) {
            super(itemView);
            btnCircle = itemView.findViewById(R.id.btnCircle);

            float density = itemView.getResources().getDisplayMetrics().density;
            TextView tvCloseAll = itemView.findViewById(R.id.tvCloseAllText);
            if (tvCloseAll != null) tvCloseAll.setFontVariationSettings("'wght' 500");

            ThemeManager.getActiveTheme(itemView.getContext());
            boolean isDark = ThemeManager.isDarkGlow(itemView.getContext());
            boolean isNeu = ThemeManager.isNeumorphism(itemView.getContext());
            boolean isNeuDark = ThemeManager.isNeumorphismDark(itemView.getContext());
            int focusStroke = isDark ? 0xFF00F0FF : (isNeu ? (isNeuDark ? 0xFF93C5FD : 0xFF60A5FA) : 0xFFFFFFFF);

            unfocusedBg = new GradientDrawable();
            unfocusedBg.setShape(GradientDrawable.OVAL);
            unfocusedBg.setColor(0x99121622);
            unfocusedBg.setStroke(Math.max(1, Math.round(1.5f * density)), isDark ? 0x5500F0FF : 0x55FFFFFF);

            focusedBg = new GradientDrawable();
            focusedBg.setShape(GradientDrawable.OVAL);
            focusedBg.setColor(0xD9381820);
            focusedBg.setStroke(Math.max(2, Math.round(2.5f * density)), focusStroke);

            btnCircle.setBackground(unfocusedBg);

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                btnCircle.setOutlineAmbientShadowColor(0x80000000);
                btnCircle.setOutlineSpotShadowColor(0xC0000000);
            }
        }

        public void bind(OnRecentAppInteractionListener listener) {
            btnCircle.setBackground(btnCircle.hasFocus() ? focusedBg : unfocusedBg);
            btnCircle.setOnFocusChangeListener((v, hasFocus) -> {
                btnCircle.setBackground(hasFocus ? focusedBg : unfocusedBg);
                btnCircle.animate()
                        .scaleX(hasFocus ? 1.05f : 0.96f)
                        .scaleY(hasFocus ? 1.05f : 0.96f)
                        .setDuration(180)
                        .start();
                if (hasFocus) {
                    int pos = getBindingAdapterPosition();
                    if (listener != null && pos != RecyclerView.NO_POSITION) {
                        listener.onCardFocused(pos, itemView);
                    }
                }
            });

            btnCircle.setOnClickListener(v -> {
                if (listener != null) listener.onCloseAllClicked();
            });

            btnCircle.setOnKeyListener((v, keyCode, event) -> {
                if ((keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER)
                        && event.getAction() == KeyEvent.ACTION_DOWN) {
                    if (listener != null) listener.onCloseAllClicked();
                    return true;
                }
                return false;
            });
        }
    }
}
