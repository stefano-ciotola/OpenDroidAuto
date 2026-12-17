package it.smg.hu.ui;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.util.AttributeSet;
import android.view.View;

import it.smg.hu.R;

/**
 * The voice's volume after a steering wheel key, over the projection: a slim
 * bar that shows at once, follows every press in place and fades out a moment
 * after the last one. A toast per press queued up and trailed behind the keys;
 * this draws itself, nothing to inflate or queue.
 */
public final class VoiceGainBar extends View {

    /** How long the bar stays after the last press, then how long it fades. */
    static final long SHOW_MS = 1400;
    static final long FADE_MS = 250;

    private static final int MIN_DB = -12;
    private static final int MAX_DB = 12;

    private final Paint background_ = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint track_ = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fill_ = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint tick_ = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint label_ = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint value_ = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect_ = new RectF();
    private final String labelText_;
    private int db_;
    /** Bumped at each press, so a fade that a new press interrupted does not hide the bar. */
    private int shown_;

    private final Runnable hide_ = new Runnable() {
        @Override
        public void run() {
            final int token = shown_;
            animate().alpha(0f).setDuration(FADE_MS).setListener(new AnimatorListenerAdapter() {
                @Override
                public void onAnimationEnd(Animator animation) {
                    if (token == shown_) {
                        setVisibility(GONE);
                    }
                }
            });
        }
    };

    public VoiceGainBar(Context context) {
        this(context, null);
    }

    public VoiceGainBar(Context context, AttributeSet attrs) {
        super(context, attrs);
        labelText_ = context.getString(R.string.voice_gain_label);
        background_.setColor(0xD9000000);
        track_.setColor(0x55FFFFFF);
        fill_.setColor(0xFFFFFFFF);
        tick_.setColor(0xAAFFFFFF);
        label_.setColor(0xFFFFFFFF);
        value_.setColor(0xFFFFFFFF);
        value_.setTypeface(Typeface.DEFAULT_BOLD);
    }

    /** Shows the voice's gain, in dB; called on the main thread. */
    public void show(int db) {
        db_ = Math.max(MIN_DB, Math.min(MAX_DB, db));
        shown_++;
        removeCallbacks(hide_);
        animate().cancel();
        setAlpha(1f);
        setVisibility(VISIBLE);
        invalidate();
        postDelayed(hide_, SHOW_MS);
    }

    static String text(int db) {
        // The same minus sign as the setting's labels.
        return (db > 0 ? "+" + db : db < 0 ? "\u2212" + (-db) : "0") + " dB";
    }

    @Override
    protected void onDraw(Canvas canvas) {
        final float w = getWidth();
        final float h = getHeight();
        if (w <= 0 || h <= 0) {
            return;
        }
        rect_.set(0, 0, w, h);
        canvas.drawRoundRect(rect_, h / 2f, h / 2f, background_);

        final float textSize = h * 0.38f;
        label_.setTextSize(textSize);
        value_.setTextSize(textSize);
        final float pad = h * 0.45f;
        final float baseline = h / 2f - (label_.descent() + label_.ascent()) / 2f;

        canvas.drawText(labelText_, pad, baseline, label_);
        final float labelRight = pad + label_.measureText(labelText_);

        // The value's room is set by the widest one, so the bar does not jump.
        final String value = text(db_);
        final float valueRoom = value_.measureText(text(MIN_DB));
        final float valueLeft = w - pad - valueRoom;
        canvas.drawText(value, w - pad - value_.measureText(value), baseline, value_);

        final float gap = h * 0.3f;
        final float left = labelRight + gap;
        final float right = valueLeft - gap;
        if (right <= left) {
            return;
        }
        final float thickness = Math.max(2f, h * 0.14f);
        final float top = (h - thickness) / 2f;
        rect_.set(left, top, right, top + thickness);
        canvas.drawRoundRect(rect_, thickness / 2f, thickness / 2f, track_);

        final float fraction = (db_ - MIN_DB) / (float) (MAX_DB - MIN_DB);
        rect_.set(left, top, left + (right - left) * fraction, top + thickness);
        canvas.drawRoundRect(rect_, thickness / 2f, thickness / 2f, fill_);

        // 0 dB, where the voice is as the phone sends it.
        final float zero = left + (right - left) * (-MIN_DB) / (float) (MAX_DB - MIN_DB);
        final float tickHalf = h * 0.22f;
        rect_.set(zero - 1f, h / 2f - tickHalf, zero + 1f, h / 2f + tickHalf);
        canvas.drawRect(rect_, tick_);
    }
}
