package dev.glidian.kido;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.drawable.Drawable;
import android.view.View;

import java.util.Locale;

/**
 * A pointy-top hexagon tile for the honeycomb: the channel code and the app's emblem in the theme's color. Every
 * emblem gets about the same area rather than the same box, so wide wordmarks and tall marks weigh the same. The
 * focused hex shows a smaller emblem with the app's name under it; the LINK STATUS list names every hex.
 * Apps without an emblem, and every app while the Logos setting is off, keep the name and a brand-colored bar.
 */
final class HexView extends View {
    final Kido.Look look;
    private final String code;
    private final Drawable emblem;
    private final Paint rim = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint codePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint namePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dot = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path outer = new Path(), inner = new Path();

    HexView(Context c, Kido.Look look, String code) {
        super(c);
        this.look = look;
        this.code = code;
        // look.emblem is 0 when the app has none or the Logos setting is off.
        Drawable d = look.emblem != 0 ? c.getDrawable(look.emblem) : null;
        this.emblem = d != null && d.getIntrinsicWidth() > 0 && d.getIntrinsicHeight() > 0 ? d.mutate() : null;
        setFocusable(true);
        setClickable(true);
        codePaint.setTypeface(Kido.mono);
        codePaint.setTextAlign(Paint.Align.CENTER);
        namePaint.setTextAlign(Paint.Align.CENTER);
        dot.setColor(look.glow);
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        hex(outer, 0, 0, w, h);
        float inset = Kido.px(4);
        hex(inner, inset, inset, w - inset, h - inset);
    }

    private static void hex(Path p, float l, float t, float r, float b) {
        float w = r - l, h = b - t;
        p.reset();
        p.moveTo(l + w / 2, t);
        p.lineTo(r, t + h * 0.25f);
        p.lineTo(r, t + h * 0.75f);
        p.lineTo(l + w / 2, b);
        p.lineTo(l, t + h * 0.75f);
        p.lineTo(l, t + h * 0.25f);
        p.close();
    }

    @Override
    protected void onFocusChanged(boolean gainFocus, int direction, android.graphics.Rect previous) {
        super.onFocusChanged(gainFocus, direction, previous);
        animate().scaleX(gainFocus ? 1.1f : 1f).scaleY(gainFocus ? 1.1f : 1f).setDuration(220).start();
        invalidate();
    }

    @Override
    protected void onDraw(Canvas c) {
        boolean f = isFocused();
        rim.setColor(f ? Kido.FOCUS_RIM : Kido.withAlpha(Kido.AMBER, 0.42f));
        fill.setColor(f ? Kido.ORANGE : 0xFF0B0905);
        c.drawPath(outer, rim);
        c.drawPath(inner, fill);
        if (emblem != null) drawEmblem(c, f);
        else drawName(c, f);
    }

    /** Logo look: the code small at the top, then the emblem; the focused hex adds the name under a smaller emblem. */
    private void drawEmblem(Canvas c, boolean f) {
        float w = getWidth(), h = getHeight();
        float u = w / 232f;   // the hex is 232 design px wide; the sizes below are in those units
        codePaint.setColor(f ? 0xFF1A0D00 : Kido.DIM);
        codePaint.setTextSize(18 * u);
        c.drawText(code, w / 2, h * 0.255f, codePaint);

        float area = (f ? 7000 : 9400) * u * u;
        float maxW = (f ? 128 : 150) * u, maxH = (f ? 76 : 96) * u;
        float cy = h * (f ? 0.466f : 0.519f);
        float iw = emblem.getIntrinsicWidth(), ih = emblem.getIntrinsicHeight();
        float k = (float) Math.sqrt(area / (iw * ih));
        float ew = iw * k, eh = ih * k;
        float fit = Math.min(1f, Math.min(maxW / ew, maxH / eh));
        ew *= fit;
        eh *= fit;
        emblem.setBounds(Math.round(w / 2 - ew / 2), Math.round(cy - eh / 2), Math.round(w / 2 + ew / 2), Math.round(cy + eh / 2));
        emblem.setTint(f ? 0xFF120800 : Kido.AMBER);
        emblem.draw(c);

        if (f) {
            String name = look.name.toUpperCase(Locale.ROOT);
            namePaint.setTypeface(Kido.condBold);
            namePaint.setLetterSpacing(0.08f);
            float size = 20 * u;
            namePaint.setTextSize(size);
            float max = w * 0.7f, width = namePaint.measureText(name);
            if (width > max) namePaint.setTextSize(size * max / width);
            namePaint.setColor(0xFF120800);
            c.drawText(name, w / 2, h * 0.75f, namePaint);
        }
    }

    /** Name look (v0.2): the code, the name on one line, and a bar in the app's brand color. */
    private void drawName(Canvas c, boolean f) {
        float w = getWidth(), h = getHeight();
        codePaint.setColor(f ? 0xFF1A0D00 : Kido.DIM);
        codePaint.setTextSize(Kido.px(22));
        c.drawText(code, w / 2, h * 0.36f, codePaint);

        // Fit the name: one line, shrinking long names rather than wrapping.
        String name = look.name.toUpperCase(Locale.ROOT);
        namePaint.setTypeface(Kido.mincho);
        namePaint.setLetterSpacing(0f);
        float size = Kido.px(34);
        namePaint.setTextSize(size);
        float max = w * 0.78f;
        float width = namePaint.measureText(name);
        if (width > max) namePaint.setTextSize(size * max / width);
        namePaint.setColor(f ? Kido.DARK_TEXT : Kido.CREAM);
        c.drawText(name, w / 2, h * 0.57f, namePaint);

        if (f) {
            dot.setColor(0xFF120800);
            dot.clearShadowLayer();
        } else {
            dot.setColor(look.glow);
            dot.setShadowLayer(Kido.px(10), 0, 0, look.glow);
        }
        float dw = Kido.px(46), dh = Kido.px(7);
        float dy = h * 0.66f;
        c.drawRect(w / 2 - dw / 2, dy, w / 2 + dw / 2, dy + dh, dot);
    }
}
