package com.mcinject.app;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Outline;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.widget.ImageView;
import android.widget.TextView;

/** 小型 UI 工具：圆角、涟漪按钮、图标方块等，不依赖任何第三方库。 */
final class Ui {
    private Ui() {
    }

    static final int BG = 0xFFE9EEF6;
    static final int CARD = 0xFFFAFBFF;
    static final int RAIL = 0xFFB9E7EA;
    static final int PILL = 0xFFD4D0F6;
    static final int PRIMARY = 0xFF2F6FDB;
    static final int TEXT = 0xFF1F2933;
    static final int SUB = 0xFF6B7785;
    static final int LINE = 0xFFE3E8EF;
    static final int TONAL = 0xFFE3EAFA;
    static final int SOFT = 0xFFF0F4FB;
    static final int DANGER = 0xFFD64545;

    static int dp(Context c, float v) {
        return (int) (v * c.getResources().getDisplayMetrics().density + 0.5f);
    }

    static GradientDrawable rounded(int color, float radiusPx) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(radiusPx);
        return d;
    }

    static GradientDrawable stroke(int fill, int strokeColor, int strokePx, float radiusPx) {
        GradientDrawable d = rounded(fill, radiusPx);
        d.setStroke(strokePx, strokeColor);
        return d;
    }

    static GradientDrawable circle(int color) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.OVAL);
        d.setColor(color);
        return d;
    }

    /** 带涟漪的圆角底。 */
    static Drawable pressable(int fill, float radiusPx) {
        return new RippleDrawable(ColorStateList.valueOf(0x22000000), rounded(fill, radiusPx),
                rounded(0xFFFFFFFF, radiusPx));
    }

    static TextView text(Context c, String s, float sizeSp, int color, boolean bold) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(sizeSp);
        t.setTextColor(color);
        if (bold) {
            t.setTypeface(Typeface.DEFAULT_BOLD);
        }
        return t;
    }

    /** 胶囊按钮（用 TextView 实现，不受系统主题影响）。primary=true 为实心主色。 */
    static TextView button(Context c, String label, boolean primary) {
        TextView t = text(c, label, 13, primary ? 0xFFFFFFFF : PRIMARY, true);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(c, 14), dp(c, 9), dp(c, 14), dp(c, 9));
        t.setBackground(pressable(primary ? PRIMARY : TONAL, dp(c, 20)));
        t.setClickable(true);
        return t;
    }

    /** 禁用时变淡。 */
    static void enable(View v, boolean on) {
        v.setEnabled(on);
        v.setAlpha(on ? 1f : 0.4f);
    }

    /** 带圆角的卡片容器背景色。 */
    static GradientDrawable card(Context c) {
        return rounded(SOFT, dp(c, 14));
    }

    /** 没有自带图标时的“类型方块”：材质=青，MCP=靛，PY=蓝，JS=黄。 */
    static TextView tile(Context c, String type, String name) {
        int color;
        String label;
        if ("mcp".equals(type)) {
            color = 0xFF5C6BC0;
            label = "MCP";
        } else if ("py".equals(type)) {
            color = 0xFF3776AB;
            label = "PY";
        } else if ("js".equals(type)) {
            color = 0xFFE0A800;
            label = "JS";
        } else {
            color = 0xFF26A69A;
            label = name.length() > 0 ? name.substring(0, 1) : "材";
        }
        TextView t = text(c, label, "tex".equals(type) ? 24 : 16, 0xFFFFFFFF, true);
        t.setGravity(Gravity.CENTER);
        t.setBackground(rounded(color, dp(c, 14)));
        return t;
    }

    /** 圆角图片（材质包自带图标）。 */
    static ImageView roundedImage(Context c, Bitmap bmp, final float radiusPx) {
        ImageView iv = new ImageView(c);
        iv.setImageBitmap(bmp);
        iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
        iv.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), radiusPx);
            }
        });
        iv.setClipToOutline(true);
        return iv;
    }
}
