package com.edward.bytewatch;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.MotionEvent;
import android.view.View;

import java.util.ArrayList;
import java.util.List;

/** Stacked bars: mobile data (blue) under Wi-Fi (violet). Tap a bar to pick it. */
public class BarChart extends View {
    public static final class Bar {
        public String label, title;
        public long a, b; // mobile, wifi
        public long total() { return a + b; }
    }

    public interface OnPick { void picked(int index); }

    private List<Bar> bars = new ArrayList<>();
    private int selected = -1;
    private OnPick listener;
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG), grid = new Paint(Paint.ANTI_ALIAS_FLAG), text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private final Path clip = new Path();
    private int left, plotTop, plotBottom;

    public BarChart(Context c) {
        super(c);
        grid.setStyle(Paint.Style.STROKE);
        grid.setStrokeWidth(Math.max(1, Ui.dp(c, 1) / 2f));
        grid.setPathEffect(new DashPathEffect(new float[]{Ui.dp(c, 3), Ui.dp(c, 4)}, 0));
        text.setTextSize(Ui.dp(c, 10));
    }

    public void set(List<Bar> b, int sel) { bars = b; selected = sel; invalidate(); }
    public void onPick(OnPick l) { listener = l; }

    @Override protected void onDraw(Canvas c) {
        int w = getWidth(), h = getHeight();
        Context ctx = getContext();
        left = Ui.dp(ctx, 52);
        plotTop = Ui.dp(ctx, 8);
        plotBottom = h - Ui.dp(ctx, 22);
        long max = 1024;
        for (Bar b : bars) max = Math.max(max, b.total());
        long scale = 1024;
        while (scale < max) scale *= 2;
        if (scale > max * 1.6 && scale > 2048) scale = (long) (max * 1.15);

        grid.setColor(Ui.BORDER);
        text.setColor(Ui.MUTED);
        text.setTextAlign(Paint.Align.RIGHT);
        for (int i = 0; i <= 2; i++) {
            float y = plotBottom - (plotBottom - plotTop) * i / 2f;
            c.drawLine(left, y, w, y, grid);
            c.drawText(Ui.bytes(scale * i / 2), left - Ui.dp(ctx, 6), y + Ui.dp(ctx, 4), text);
        }
        if (bars.isEmpty()) return;
        float slot = (w - left) / (float) bars.size();
        float bw = Math.max(Ui.dp(ctx, 3), Math.min(Ui.dp(ctx, 26), slot * 0.62f));
        text.setTextAlign(Paint.Align.CENTER);
        for (int i = 0; i < bars.size(); i++) {
            Bar b = bars.get(i);
            float cx = left + slot * i + slot / 2;
            boolean dim = selected >= 0 && selected != i;
            if (b.total() > 0) {
                float ha = (plotBottom - plotTop) * (b.a / (float) scale);
                float hb = (plotBottom - plotTop) * (b.b / (float) scale);
                float total = Math.max(Ui.dp(ctx, 2), ha + hb);
                rect.set(cx - bw / 2, plotBottom - total, cx + bw / 2, plotBottom);
                float r = Math.min(Ui.dp(ctx, 5), bw / 2);
                c.save();
                clip.reset();
                clip.addRoundRect(rect, r, r, Path.Direction.CW);
                c.clipPath(clip);
                p.setColor(fade(Ui.MOBILE, dim));
                c.drawRect(rect.left, plotBottom - Math.max(ha, total - hb), rect.right, plotBottom, p);
                p.setColor(fade(Ui.WIFI, dim));
                c.drawRect(rect.left, rect.top, rect.right, rect.top + hb, p);
                c.restore();
            }
            if (b.label != null && !b.label.isEmpty()) {
                text.setColor(selected == i ? Ui.TEXT : Ui.MUTED);
                c.drawText(b.label, cx, h - Ui.dp(ctx, 6), text);
            }
        }
    }

    private static int fade(int color, boolean dim) {
        if (!dim) return color;
        return (color & 0x00FFFFFF) | 0x55000000;
    }

    @Override public boolean onTouchEvent(MotionEvent e) {
        if (e.getAction() == MotionEvent.ACTION_DOWN) return true;
        if (e.getAction() == MotionEvent.ACTION_UP && !bars.isEmpty() && e.getX() >= left) {
            float slot = (getWidth() - left) / (float) bars.size();
            int i = (int) ((e.getX() - left) / slot);
            if (i >= 0 && i < bars.size() && listener != null) {
                performClick();
                listener.picked(i == selected ? -1 : i);
            }
            return true;
        }
        return super.onTouchEvent(e);
    }

    @Override public boolean performClick() { return super.performClick(); }
}
