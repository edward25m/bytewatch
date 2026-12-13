package com.edward.bytewatch;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Shader;
import android.view.View;

/** The moving download/upload graph for the last 60 seconds. */
public class LiveGraph extends View {
    public static final int N = 60;
    private final long[] down = new long[N], up = new long[N];
    private int pos;
    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG), fill = new Paint(Paint.ANTI_ALIAS_FLAG),
            grid = new Paint(Paint.ANTI_ALIAS_FLAG), label = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();

    public LiveGraph(Context c) {
        super(c);
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeWidth(Ui.dp(c, 2));
        line.setStrokeJoin(Paint.Join.ROUND);
        grid.setStyle(Paint.Style.STROKE);
        grid.setStrokeWidth(Math.max(1, Ui.dp(c, 1) / 2f));
        grid.setPathEffect(new DashPathEffect(new float[]{Ui.dp(c, 3), Ui.dp(c, 4)}, 0));
        label.setTextSize(Ui.dp(c, 10));
    }

    public void push(long d, long u) {
        pos = (pos + 1) % N;
        down[pos] = d;
        up[pos] = u;
        invalidate();
    }

    @Override protected void onDraw(Canvas c) {
        int w = getWidth(), h = getHeight();
        int left = Ui.dp(getContext(), 58), top = Ui.dp(getContext(), 6), bottom = h - Ui.dp(getContext(), 6);
        long max = 16 * 1024;
        for (int i = 0; i < N; i++) max = Math.max(max, Math.max(down[i], up[i]));
        long scale = 16 * 1024;
        while (scale < max) scale *= 2;

        grid.setColor(Ui.BORDER);
        label.setColor(Ui.MUTED);
        label.setTextAlign(Paint.Align.RIGHT);
        for (int i = 0; i <= 2; i++) {
            float y = bottom - (bottom - top) * i / 2f;
            c.drawLine(left, y, w, y, grid);
            c.drawText(Ui.speed(scale * i / 2), left - Ui.dp(getContext(), 6), y + Ui.dp(getContext(), 4), label);
        }
        series(c, up, scale, left, top, w, bottom, Ui.UP);
        series(c, down, scale, left, top, w, bottom, Ui.DOWN);
    }

    private void series(Canvas c, long[] data, long scale, int left, int top, int right, int bottom, int color) {
        path.reset();
        float step = (right - left) / (float) (N - 1);
        for (int i = 0; i < N; i++) {
            long v = data[(pos + 1 + i) % N];
            float x = left + step * i;
            float y = bottom - (bottom - top) * Math.min(1f, v / (float) scale);
            if (i == 0) path.moveTo(x, y); else path.lineTo(x, y);
        }
        Path area = new Path(path);
        area.lineTo(right, bottom);
        area.lineTo(left, bottom);
        area.close();
        fill.setShader(new LinearGradient(0, top, 0, bottom, (color & 0x00FFFFFF) | (Ui.dark ? 0x70000000 : 0x50000000), color & 0x00FFFFFF, Shader.TileMode.CLAMP));
        c.drawPath(area, fill);
        line.setColor(color);
        c.drawPath(path, line);
    }
}
