package com.defha.naffidha;

import android.app.Activity;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Fallback confirmation card when overlay permission is not granted. */
public class ConfirmActivity extends Activity {
    private boolean answered;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        String title = getIntent().getStringExtra("title");
        String message = getIntent().getStringExtra("message");

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0x99000000);
        root.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        card.setBackground(Ui.roundedStroke(Ui.CARD, Ui.VIOLET, 20, this));
        int pad = Ui.dp(this, 18);
        card.setPadding(pad, pad, pad, pad);

        TextView titleView = Ui.text(this,
                title == null ? "أنفّذ؟" : title, 18, Ui.TEXT);
        titleView.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        card.addView(titleView);

        TextView body = Ui.text(this, message == null ? "" : message, 15, Ui.MUTED);
        body.setLineSpacing(0, 1.25f);
        LinearLayout.LayoutParams bodyLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        bodyLp.topMargin = Ui.dp(this, 8);
        body.setLayoutParams(bodyLp);
        card.addView(body);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);

        TextView ok = Ui.primaryButton(this, "نفّذ");
        LinearLayout.LayoutParams okLp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        okLp.setMarginEnd(Ui.dp(this, 10));
        ok.setLayoutParams(okLp);
        ok.setOnClickListener(v -> answer(true));

        TextView cancel = Ui.softButton(this, "إلغاء");
        cancel.setLayoutParams(new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        cancel.setOnClickListener(v -> answer(false));

        row.addView(ok);
        row.addView(cancel);
        card.addView(Ui.spacer(this, 14));
        card.addView(row);

        FrameLayout.LayoutParams cardLp = new FrameLayout.LayoutParams(
                Math.min(Ui.dp(this, 340),
                        getResources().getDisplayMetrics().widthPixels - Ui.dp(this, 32)),
                FrameLayout.LayoutParams.WRAP_CONTENT);
        cardLp.gravity = Gravity.CENTER;
        root.addView(card, cardLp);
        setContentView(root);
    }

    private void answer(boolean confirmed) {
        if (answered) return;
        answered = true;
        Executor.onConfirmActivityResult(confirmed);
        finish();
    }

    @Override
    protected void onDestroy() {
        if (!answered) {
            answered = true;
            Executor.onConfirmActivityResult(false);
        }
        super.onDestroy();
    }
}
