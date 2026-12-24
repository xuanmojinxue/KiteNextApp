package a.moxue.kitenext;

import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.widget.Button;
import android.widget.LinearLayout;

import java.util.Locale;

/** Unified Light / Dark / Follow-System theme palette & compact UI helpers. */
public final class ThemePalette {
    public final boolean isDark;
    public final int bg;
    public final int surface;
    public final int surfaceAlt;
    public final int border;
    public final int text;
    public final int muted;
    public final int blue;
    public final int blueSoft;
    public final int green;
    public final int greenSoft;
    public final int greenHalo;
    public final int greenHaloBorder;
    public final int yellow;
    public final int yellowSoft;
    public final int red;
    public final int redSoft;
    public final int halo;
    public final int haloBorder;

    private ThemePalette(boolean dark) {
        this.isDark = dark;
        if (dark) {
            bg = 0xFF0D1117;
            surface = 0xFF161B22;
            surfaceAlt = 0xFF1F2630;
            border = 0xFF2B3442;
            text = 0xFFE6EDF3;
            muted = 0xFF8B949E;
            blue = 0xFF3B82F6;
            blueSoft = 0xFF1A2940;
            green = 0xFF22C55E;
            greenSoft = 0xFF102418;
            greenHalo = 0x1F22C55E;
            greenHaloBorder = 0x5522C55E;
            yellow = 0xFFF59E0B;
            yellowSoft = 0xFF33270F;
            red = 0xFFF85149;
            redSoft = 0xFF3A1F21;
            halo = 0xFF131922;
            haloBorder = 0xFF212B38;
        } else {
            bg = 0xFFF4F6FA;
            surface = 0xFFFFFFFF;
            surfaceAlt = 0xFFEEF2F7;
            border = 0xFFE2E8F0;
            text = 0xFF0F172A;
            muted = 0xFF64748B;
            blue = 0xFF2563EB;
            blueSoft = 0xFFDBEAFE;
            green = 0xFF16A34A;
            greenSoft = 0xFFDCFCE7;
            greenHalo = 0x2216A34A;
            greenHaloBorder = 0x6616A34A;
            yellow = 0xFFD97706;
            yellowSoft = 0xFFFEF3C7;
            red = 0xFFDC2626;
            redSoft = 0xFFFEE2E2;
            halo = 0xFFEBF0F7;
            haloBorder = 0xFFD7E0EC;
        }
    }

    public static ThemePalette resolve(Context ctx, String prefMode) {
        if ("dark".equals(prefMode)) return new ThemePalette(true);
        if ("light".equals(prefMode)) return new ThemePalette(false);
        int night = ctx.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
        return new ThemePalette(night == Configuration.UI_MODE_NIGHT_YES);
    }

    public int dp(Context ctx, int v) {
        return (int) TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, v, ctx.getResources().getDisplayMetrics());
    }

    public GradientDrawable roundRect(int fill, int radius, int strokeW, int strokeColor) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(radius);
        if (strokeW > 0) d.setStroke(strokeW, strokeColor);
        return d;
    }

    public GradientDrawable circle(int fill, int strokeW, int strokeColor) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.OVAL);
        d.setColor(fill);
        d.setStroke(strokeW, strokeColor);
        return d;
    }

    public Button makeBtn(Context ctx, String label, int bgColor, int fgColor, boolean bordered) {
        Button b = new Button(ctx);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextColor(fgColor);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setBackground(roundRect(bgColor, dp(ctx, 12), bordered ? dp(ctx, 1) : 0, border));
        return b;
    }

    public LinearLayout.LayoutParams weightLp(int left, int right) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        lp.leftMargin = left;
        lp.rightMargin = right;
        return lp;
    }

    public static String fmtBytes(long b) {
        if (b < 1024) return b + " B";
        if (b < 1024 * 1024) return String.format(Locale.US, "%.1f KB", b / 1024.0);
        if (b < 1024L * 1024 * 1024) return String.format(Locale.US, "%.1f MB", b / (1024.0 * 1024.0));
        return String.format(Locale.US, "%.2f GB", b / (1024.0 * 1024.0 * 1024.0));
    }

    public static String fmtSpeed(long bytesPerSec) {
        if (bytesPerSec < 1024) return bytesPerSec + " B/s";
        if (bytesPerSec < 1024 * 1024) return String.format(Locale.US, "%.1f KB/s", bytesPerSec / 1024.0);
        return String.format(Locale.US, "%.1f MB/s", bytesPerSec / (1024.0 * 1024.0));
    }

    public static String fmtDuration(long sec) {
        if (sec < 0) sec = 0;
        long h = sec / 3600;
        long m = (sec % 3600) / 60;
        long s = sec % 60;
        return String.format(Locale.US, "%02d:%02d:%02d", h, m, s);
    }
}
