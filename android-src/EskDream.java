package no.minitv.app;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
import android.service.dreams.DreamService;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;

/** Skjermsparer: Eskedals Univers med klokke (og norsk tid i utlandet). Flytter seg litt hvert minutt mot innbrenning. Ingen nettbruk. */
public class EskDream extends DreamService {
    private final Handler h = new Handler(Looper.getMainLooper());
    private TextView clock, date, no;
    private LinearLayout box;
    private int step = 0;
    private static final float[][] POS = {{.08f, .14f}, {.12f, .52f}, {.30f, .20f}, {.09f, .34f}, {.26f, .44f}};

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            Date d = new Date(); Locale nb = new Locale("nb", "NO");
            clock.setText(new SimpleDateFormat("HH:mm", nb).format(d));
            String s = new SimpleDateFormat("EEEE d. MMMM", nb).format(d);
            date.setText(s.substring(0, 1).toUpperCase(nb) + s.substring(1));
            TimeZone oslo = TimeZone.getTimeZone("Europe/Oslo");
            if (TimeZone.getDefault().getOffset(d.getTime()) != oslo.getOffset(d.getTime())) {
                SimpleDateFormat f = new SimpleDateFormat("HH:mm", nb); f.setTimeZone(oslo); no.setText("Norge " + f.format(d));
            } else no.setText("");
            float[] p = POS[(step++) % POS.length];
            box.setTranslationX(p[0] * getResources().getDisplayMetrics().widthPixels);
            box.setTranslationY(p[1] * getResources().getDisplayMetrics().heightPixels);
            h.postDelayed(this, 60000 - System.currentTimeMillis() % 60000 + 50);
        }
    };

    private TextView text(int sp, boolean bold, int color) {
        TextView t = new TextView(this);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp); t.setTextColor(color);
        t.setTypeface(Typeface.create("sans-serif" + (bold ? "-medium" : ""), Typeface.NORMAL)); t.setIncludeFontPadding(false);
        return t;
    }

    @Override public void onAttachedToWindow() {
        super.onAttachedToWindow();
        setInteractive(false); setFullscreen(true);
        FrameLayout root = new FrameLayout(this); root.setBackgroundColor(Color.BLACK);
        ImageView bg = new ImageView(this); bg.setScaleType(ImageView.ScaleType.CENTER_CROP);
        BitmapFactory.Options o = new BitmapFactory.Options(); o.inPreferredConfig = Bitmap.Config.RGB_565; o.inScaled = false;
        bg.setImageBitmap(BitmapFactory.decodeResource(getResources(), getResources().getIdentifier("esk_space", "drawable", getPackageName()), o));
        bg.setAlpha(.8f);
        root.addView(bg, new FrameLayout.LayoutParams(-1, -1));
        box = new LinearLayout(this); box.setOrientation(LinearLayout.VERTICAL);
        LinearLayout head = new LinearLayout(this); head.setGravity(Gravity.CENTER_VERTICAL);
        ImageView logo = new ImageView(this); logo.setImageResource(getResources().getIdentifier("esk_logo", "drawable", getPackageName()));
        int px = Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, 38, getResources().getDisplayMetrics()));
        head.addView(logo, new LinearLayout.LayoutParams(px, px));
        TextView nm = text(17, true, 0xFFE6E3FF); nm.setLetterSpacing(.16f); nm.setText("ESKEDALS UNIVERS"); nm.setPadding(px / 3, 0, 0, 0); head.addView(nm);
        box.addView(head);
        clock = text(96, true, 0xF2FFFFFF); clock.setPadding(0, px / 3, 0, 0); box.addView(clock);
        date = text(24, false, 0xE6DDE2F5); date.setPadding(0, px / 5, 0, 0); box.addView(date);
        no = text(20, false, 0xE6B9AFFF); no.setPadding(0, px / 5, 0, 0); box.addView(no);
        root.addView(box, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        setContentView(root);
        tick.run();
    }

    @Override public void onDetachedFromWindow() { h.removeCallbacksAndMessages(null); super.onDetachedFromWindow(); }
}
