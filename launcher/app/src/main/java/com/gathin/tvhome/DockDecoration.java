package com.gathin.tvhome;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

/**
 * Draws the dock tray behind the first (dock) row and adds a gap below it.
 * Dynamically adapts to the active theme:
 * - Frosted Glass: blurred wallpaper backdrop, translucent veil and specular glass rim.
 * - Neumorphism: soft tactile dark clay tray with dual-lighting bevel and rich soft shadow.
 * - Dark Glow: deep pitch-black OLED tray with cyber neon cyan rim.
 */
public class DockDecoration extends RecyclerView.ItemDecoration {

    private int dockSize;
    private final float density;

    public void setDockSize(int dockSize) {
        this.dockSize = dockSize;
    }
    private final Paint band = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint trayShadowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final GlassRim edge;
    private Glider glider;
    private final int[] at = new int[2], gliderAt = new int[2];
    private final Backdrop.Fill blur = new Backdrop.Fill();

    // Zero-allocation reusable shader matrix and normalized gradients for tray bevel rim
    private static final Matrix TRAY_RIM_MATRIX = new Matrix();
    private static final LinearGradient TRAY_RIM_LIGHT_GRAD = new LinearGradient(
            0f, 0f, 1f, 1f,
            new int[]{0x99DCDCDC, 0x33D4D4D4, 0x42141414},
            new float[]{0f, 0.48f, 1f}, Shader.TileMode.CLAMP);
    private static final LinearGradient TRAY_RIM_DARK_GRAD = new LinearGradient(
            0f, 0f, 1f, 1f,
            new int[]{0xB3343A4D, 0x40282D3B, 0x8C05060A},
            new float[]{0f, 0.48f, 1f}, Shader.TileMode.CLAMP);

    // Theme-specific paints
    private final Paint darkTrayFill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint darkTrayRim = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint darkTrayShadow = new Paint(Paint.ANTI_ALIAS_FLAG);

    private final Paint neuTrayFill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint neuTrayRim = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint neuTrayShadow = new Paint(Paint.ANTI_ALIAS_FLAG);

    private final RectF rect = new RectF();
    private final RectF tileBounds = new RectF();
    private final RectF shadowRect = new RectF();
    private final RectF clipArea = new RectF();
    /** The tray as last drawn, in the grid's coordinates: where the focus shape shows on it. */
    final RectF area = new RectF();

    DockDecoration(int dockSize, float density) {
        this.dockSize = dockSize;
        this.density = density;

        // Frosted Glass
        band.setColor(0x12FFFFFF);
        trayShadowPaint.setColor(0x38000000);
        trayShadowPaint.setMaskFilter(new android.graphics.BlurMaskFilter(14f * density, android.graphics.BlurMaskFilter.Blur.NORMAL));
        edge = new GlassRim(1.5f * density, 0xD9FFFFFF, 0x1AFFFFFF, 0.5f);

        // Dark Glow: Deep OLED black tray with subtle thin cyber cyan outline and OLED shadow
        darkTrayFill.setColor(0xEE08080C);
        darkTrayRim.setStyle(Paint.Style.STROKE);
        darkTrayRim.setStrokeWidth(1.1f * density);
        darkTrayRim.setColor(0x3300F0FF); // Sleek thin cyber neon cyan rim
        darkTrayShadow.setColor(0x80000000);
        darkTrayShadow.setMaskFilter(new android.graphics.BlurMaskFilter(16f * density, android.graphics.BlurMaskFilter.Blur.NORMAL));

        // Neumorphism Light: Matte neutral grey clay tray
        neuTrayFill.setColor(0xFFC8C8C8);
        neuTrayRim.setStyle(Paint.Style.STROKE);
        neuTrayRim.setStrokeWidth(1.6f * density);
        neuTrayShadow.setColor(0x28000000);
        neuTrayShadow.setMaskFilter(new android.graphics.BlurMaskFilter(16f * density, android.graphics.BlurMaskFilter.Blur.NORMAL));
    }

    /** The focus shape: the tray's glass would hide it, so the tray paints it over the glass itself. */
    void setGlider(Glider glider) {
        this.glider = glider;
    }

    @Override
    public void getItemOffsets(@NonNull Rect outRect, @NonNull View view, @NonNull RecyclerView parent,
                               @NonNull RecyclerView.State state) {
        int pos = parent.getChildAdapterPosition(view);
        if (pos >= 0 && pos < dockSize) {
            outRect.top = (int) (6 * density);
            outRect.bottom = (int) (12 * density);
        }
    }

    @Override
    public void onDraw(@NonNull Canvas c, @NonNull RecyclerView parent, @NonNull RecyclerView.State state) {
        boolean any = false;
        int firstCardW = 0;
        for (int i = 0; i < parent.getChildCount(); i++) {
            View child = parent.getChildAt(i);
            int pos = parent.getChildAdapterPosition(child);
            if (pos < 0 || pos >= dockSize) continue;
            View card = child.findViewById(R.id.card);
            if (card == null) continue;
            if (firstCardW == 0) firstCardW = card.getWidth();
            float l = child.getLeft() + card.getLeft();
            float t = child.getTop() + card.getTop() + child.getTranslationY();
            float r = l + card.getWidth();
            float b = t + card.getHeight();
            if (!any) {
                rect.set(l, t, r, b);
                any = true;
            } else {
                rect.union(l, t, r, b);
            }
        }
        Context ctx = parent.getContext();
        boolean isDark = ThemeManager.isDarkGlow(ctx);
        boolean isNeu = ThemeManager.isNeumorphism(ctx);

        if (!any) {
            if (isNeu) {
                drawNeumorphicTileShadows(c, parent);
            }
            return;
        }
        float pad = 14 * density;
        rect.inset(-pad, -pad);
        area.set(rect);
        float radius = (firstCardW > 0 ? AppAdapter.cornerRadius(firstCardW, density) : 12f * density) + pad;

        if (isDark) {
            // Dark Glow: Deep OLED black dock tray with cyber cyan subtle rim
            shadowRect.set(rect);
            shadowRect.offset(0, 4f * density);
            c.drawRoundRect(shadowRect, radius, radius, darkTrayShadow);

            c.drawRoundRect(rect, radius, radius, darkTrayFill);

            drawGlider(c, parent);

            float half = darkTrayRim.getStrokeWidth() / 2f;
            rect.inset(half, half);
            c.drawRoundRect(rect, radius - half, radius - half, darkTrayRim);
        } else if (isNeu) {
            // Neumorphism Light: True 3D extruded ("timbul") warm porcelain dock tray with dual opposing shadows
            NeumorphicDrawable.drawExtruded(c, rect, radius, density, 1f, true);

            drawGlider(c, parent);

            // Re-stroke tray bevel rim so it stays crisp over the glider edge (zero-allocation)
            float half = neuTrayRim.getStrokeWidth() / 2f;
            rect.inset(half, half);
            LinearGradient trayGrad = ThemeManager.isNeuDarkCached() ? TRAY_RIM_DARK_GRAD : TRAY_RIM_LIGHT_GRAD;
            TRAY_RIM_MATRIX.reset();
            TRAY_RIM_MATRIX.setScale(Math.max(1f, rect.width()), Math.max(1f, rect.height()));
            TRAY_RIM_MATRIX.postTranslate(rect.left, rect.top);
            trayGrad.setLocalMatrix(TRAY_RIM_MATRIX);
            neuTrayRim.setShader(trayGrad);
            c.drawRoundRect(rect, radius - half, radius - half, neuTrayRim);

            // Draw optimized 3D Soft UI dual ambient shadows behind visible app tiles (zero lag)
            drawNeumorphicTileShadows(c, parent);
        } else {
            // Default: Frosted Glass
            // Soft drop shadow under the glass dock tray
            shadowRect.set(rect);
            shadowRect.offset(0, 4f * density);
            c.drawRoundRect(shadowRect, radius, radius, trayShadowPaint);

            blur.draw(c, parent, rect, radius, 1f);
            c.drawRoundRect(rect, radius, radius, band);

            drawGlider(c, parent);

            // Drawn just inside the tray, as the pills draw theirs
            float half = edge.paint.getStrokeWidth() / 2f;
            rect.inset(half, half);
            edge.fit(rect);
            c.drawRoundRect(rect, radius - half, radius - half, edge.paint);
        }
    }

    private void drawNeumorphicTileShadows(Canvas c, RecyclerView parent) {
        for (int i = 0; i < parent.getChildCount(); i++) {
            View child = parent.getChildAt(i);
            View card = child.findViewById(R.id.card);
            if (card == null || card.getWidth() <= 0) continue;
            // Glider already renders the rich 11-pass 3D dual shadows for the focused tile!
            if (card.isFocused()) continue;

            float cx = child.getLeft() + card.getLeft() + card.getWidth() * 0.5f;
            float cy = child.getTop() + card.getTop() + child.getTranslationY() + card.getHeight() * 0.5f;
            float sx = card.getScaleX();
            float sy = card.getScaleY();
            float hw = card.getWidth() * sx * 0.5f;
            float hh = card.getHeight() * sy * 0.5f;
            tileBounds.set(cx - hw, cy - hh, cx + hw, cy + hh);
            float tileR = AppAdapter.cornerRadius(card.getWidth(), density) * sx;
            NeumorphicDrawable.drawAmbientDualShadows(c, tileBounds, tileR, density, 1f, AppAdapter.tileShadowScale);
        }
    }

    private void drawGlider(Canvas c, RecyclerView parent) {
        if (glider != null && glider.isShowing()) {
            parent.getLocationInWindow(at);
            glider.getLocationInWindow(gliderAt);
            c.save();
            clipArea.set(rect);
            float shadowBleed = 36f * density;
            clipArea.inset(-shadowBleed, -shadowBleed);
            c.clipRect(clipArea);
            glider.drawShape(c, gliderAt[0] - at[0], gliderAt[1] - at[1], parent);
            c.restore();
        }
    }
}
