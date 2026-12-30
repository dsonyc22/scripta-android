package com.scripta.app.ui;

import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

/**
 * Shared UI dimension, drawable, and styled chip/button helpers.
 */
public final class UiUtils {

    private UiUtils() {}

    public static int dp(Context ctx, float dp) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, dp, ctx.getResources().getDisplayMetrics()));
    }

    public static GradientDrawable roundedBg(int fillColor, float radiusDp, int strokeColor, float strokeDp, Context ctx) {
        GradientDrawable gd = new GradientDrawable();
        gd.setShape(GradientDrawable.RECTANGLE);
        gd.setColor(fillColor);
        gd.setCornerRadius(dp(ctx, radiusDp));
        if (strokeDp > 0) {
            gd.setStroke(dp(ctx, strokeDp), strokeColor);
        }
        return gd;
    }

    public static TextView makeChip(Context ctx, String label, boolean selected, View.OnClickListener listener) {
        TextView tv = new TextView(ctx);
        tv.setText(label);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        tv.setGravity(Gravity.CENTER);
        tv.setSingleLine(true);
        int ph = dp(ctx, 11);
        int pv = dp(ctx, 6);
        tv.setPadding(ph, pv, ph, pv);
        styleChip(ctx, tv, selected);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMarginEnd(dp(ctx, 6));
        tv.setLayoutParams(lp);
        if (listener != null) tv.setOnClickListener(listener);
        return tv;
    }

    public static void styleChip(Context ctx, TextView tv, boolean selected) {
        if (selected) {
            tv.setTextColor(0xFFFFFFFF);
            tv.setBackground(roundedBg(0xFF2E4C6D, 16, 0, 0, ctx));
        } else {
            tv.setTextColor(0xFF1F1E1C);
            tv.setBackground(roundedBg(0xFFEDE8DD, 16, 0xFFD9D2C4, 1, ctx));
        }
    }

    public static TextView makeAccentChip(Context ctx, String label, boolean selected, View.OnClickListener listener) {
        TextView tv = makeChip(ctx, label, selected, listener);
        styleAccentChip(ctx, tv, selected);
        return tv;
    }

    public static void styleAccentChip(Context ctx, TextView tv, boolean selected) {
        if (selected) {
            tv.setTextColor(0xFFFFFFFF);
            tv.setBackground(roundedBg(0xFFC45D3E, 16, 0, 0, ctx));
        } else {
            tv.setTextColor(0xFF1F1E1C);
            tv.setBackground(roundedBg(0xFFEDE8DD, 16, 0xFFD9D2C4, 1, ctx));
        }
    }

    public static void toast(Context ctx, String msg) {
        Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show();
    }
}
