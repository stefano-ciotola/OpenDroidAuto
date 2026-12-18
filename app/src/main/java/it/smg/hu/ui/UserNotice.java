package it.smg.hu.ui;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.widget.Toast;

import it.smg.libs.common.Log;

/**
 * A line said on screen from wherever the app notices something the driver
 * has to know and nothing else would tell (the microphone blocked by the
 * head unit, for one). From any thread; the same text at most once a minute,
 * so a phone that keeps asking does not fill the screen.
 */
public final class UserNotice {

    private static final long SAME_TEXT_EVERY_MS = 60000;

    private static Context context_;
    private static Handler mainHandler_;
    private static int lastText_;
    private static long lastAtMs_;

    private UserNotice() {
    }

    public static synchronized void init(Context context) {
        context_ = context.getApplicationContext() != null ? context.getApplicationContext() : context;
        mainHandler_ = new Handler(Looper.getMainLooper());
    }

    public static void show(final int textId) {
        show(textId, (Object[]) null);
    }

    /** The same for a text with values in it ("%1$d"). The once-a-minute rule goes by the text, whatever the values. */
    public static void show(final int textId, final Object... values) {
        show(false, textId, values);
    }

    /** The answer to something the driver has just done (a tap): said every time, however lately it was said before. */
    public static void answer(final int textId, final Object... values) {
        show(true, textId, values);
    }

    private static void show(final boolean always, final int textId, final Object... values) {
        final Context context;
        final Handler handler;
        synchronized (UserNotice.class) {
            context = context_;
            handler = mainHandler_;
            final long now = SystemClock.uptimeMillis();
            if (context == null || handler == null
                    || (!always && textId == lastText_ && lastAtMs_ != 0 && now - lastAtMs_ < SAME_TEXT_EVERY_MS)) {
                return;
            }
            lastText_ = textId;
            lastAtMs_ = now;
        }
        handler.post(() -> {
            try {
                final CharSequence text = values == null || values.length == 0
                        ? context.getText(textId) : context.getString(textId, values);
                Toast.makeText(context, text, Toast.LENGTH_LONG).show();
            } catch (Throwable e) {
                Log.e("UserNotice", "could not show the notice", e);
            }
        });
    }
}
