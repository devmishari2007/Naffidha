package com.defha.naffidha;

import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Shared dark violet/cyan styling helpers (programmatic UI, RTL). */
public final class Ui {
    private Ui() {}

    public static final int BG = Color.rgb(14, 11, 30);          // #0E0B1E
    public static final int CARD = Color.rgb(27, 23, 53);        // #1B1735
    public static final int CARD_SOFT = Color.rgb(36, 31, 68);
    public static final int VIOLET = Color.rgb(124, 92, 255);    // #7C5CFF
    public static final int CYAN = Color.rgb(34, 211, 238);      // #22D3EE
    public static final int TEXT = Color.rgb(240, 238, 255);
    public static final int MUTED = Color.rgb(168, 162, 200);
    public static final int GREEN = Color.rgb(52, 211, 153);
    public static final int RED = Color.rgb(248, 113, 113);
    public static final int AMBER = Color.rgb(251, 191, 36);

    public static int dp(Context ctx, float value) {
        return (int) TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, value,
                ctx.getResources().getDisplayMetrics());
    }

    public static GradientDrawable rounded(int color, float radiusDp, Context ctx) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(ctx, radiusDp));
        return d;
    }

    public static GradientDrawable roundedStroke(int color, int strokeColor,
                                                 float radiusDp, Context ctx) {
        GradientDrawable d = rounded(color, radiusDp, ctx);
        d.setStroke(dp(ctx, 1), strokeColor);
        return d;
    }

    public static GradientDrawable gradient(Context ctx, float radiusDp) {
        GradientDrawable d = new GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{VIOLET, CYAN});
        d.setCornerRadius(dp(ctx, radiusDp));
        return d;
    }

    public static TextView text(Context ctx, String value, float sizeSp, int color) {
        TextView t = new TextView(ctx);
        t.setText(value);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp);
        t.setTextColor(color);
        t.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        t.setTextDirection(View.TEXT_DIRECTION_RTL);
        t.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        return t;
    }

    public static LinearLayout card(Context ctx) {
        LinearLayout card = new LinearLayout(ctx);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        card.setBackground(rounded(CARD, 18, ctx));
        int pad = dp(ctx, 16);
        card.setPadding(pad, pad, pad, pad);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(ctx, 14);
        card.setLayoutParams(lp);
        return card;
    }

    public static TextView primaryButton(Context ctx, String label) {
        TextView b = text(ctx, label, 16, Color.WHITE);
        b.setGravity(Gravity.CENTER);
        b.setBackground(gradient(ctx, 14));
        b.setPadding(dp(ctx, 18), dp(ctx, 12), dp(ctx, 18), dp(ctx, 12));
        b.setClickable(true);
        b.setFocusable(true);
        return b;
    }

    public static TextView softButton(Context ctx, String label) {
        TextView b = text(ctx, label, 15, TEXT);
        b.setGravity(Gravity.CENTER);
        b.setBackground(rounded(CARD_SOFT, 14, ctx));
        b.setPadding(dp(ctx, 16), dp(ctx, 10), dp(ctx, 16), dp(ctx, 10));
        b.setClickable(true);
        b.setFocusable(true);
        return b;
    }

    public static View spacer(Context ctx, int heightDp) {
        View v = new View(ctx);
        v.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(ctx, heightDp)));
        return v;
    }
}
