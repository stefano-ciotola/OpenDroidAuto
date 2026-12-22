package it.smg.hu.manager;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;

import it.smg.libs.common.Log;

/**
 * The "Clock Location" setting in the head unit's settings provider: table
 * generalSettings (name, value) of da_settings.db, row
 * not_header_display_clock_setup, and the broadcast the Honda settings send
 * when it changes. Names from DaSettingsConst in the framework, spelled out so
 * a firmware without that class only fails the call.
 */
final class HondaSettingsClockStore implements HondaClockLocation.Store {
    private static final String TAG = "HondaClock";
    private static final Uri TABLE = Uri.parse("content://com.fujitsu_ten.displayaudio.settings/generalSettings");
    private static final String NAME = "not_header_display_clock_setup";
    private static final Uri ROW = Uri.withAppendedPath(TABLE, NAME);
    private static final String ACTION_CHANGED =
            "com.fujitsu_ten.displayaudio.settings.NOT_HEADER_DISPLAY_CLOCK_SETUP_CHANGED";
    private static final String PREFERENCES = "honda_clock";
    private static final String KEY_SAVED = "saved_clock_location";

    private final Context context_;
    private final Runnable notifyStatusBar_;

    HondaSettingsClockStore(Context context, Runnable notifyStatusBar) {
        context_ = context;
        notifyStatusBar_ = notifyStatusBar;
    }

    @Override
    public String read() throws Exception {
        final ContentResolver resolver = context_.getContentResolver();
        Exception failure = null;
        // The row's own address first, then the table with the name: which
        // of the two the provider answers is not documented.
        try {
            final String[] value = valueOf(resolver.query(ROW, null, null, null, null));
            if (value != null) {
                return value[0];
            }
        } catch (Exception e) {
            failure = e;
        }
        try {
            final String[] value = valueOf(resolver.query(TABLE, null, "name=?", new String[] {NAME}, null));
            if (value != null) {
                return value[0];
            }
            return null; // no row: the setting was never changed
        } catch (Exception e) {
            throw failure != null ? failure : e;
        }
    }

    @Override
    public void write(String value) throws Exception {
        final ContentResolver resolver = context_.getContentResolver();
        final ContentValues values = new ContentValues();
        values.put("value", value);
        Exception failure = null;
        try {
            if (resolver.update(ROW, values, null, null) > 0) {
                return;
            }
        } catch (Exception e) {
            failure = e;
        }
        try {
            if (resolver.update(TABLE, values, "name=?", new String[] {NAME}) > 0) {
                return;
            }
            final ContentValues row = new ContentValues();
            row.put("name", NAME);
            row.put("value", value);
            if (resolver.insert(TABLE, row) != null) {
                return;
            }
        } catch (Exception e) {
            throw failure != null ? failure : e;
        }
        throw failure != null ? failure : new IllegalStateException("not written");
    }

    @Override
    public void notifyChanged() {
        try {
            context_.sendBroadcast(new Intent(ACTION_CHANGED));
        } catch (RuntimeException e) {
            Log.w(TAG, "clock location broadcast failed", e);
        }
        notifyStatusBar_.run();
    }

    @Override
    public String savedValue() {
        return preferences().getString(KEY_SAVED, null);
    }

    @Override
    public void saveValue(String value) {
        // Persist the original clock position before touching the Honda setting.
        // putString(key, null) removes the key after restoration.
        if (!preferences().edit().putString(KEY_SAVED, value).commit()) {
            throw new IllegalStateException("Could not save Honda clock position");
        }
    }

    private SharedPreferences preferences() {
        return context_.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE);
    }

    /** {value} of the cursor's first row, or null without rows; closes the cursor. */
    private static String[] valueOf(Cursor cursor) {
        if (cursor == null) {
            return null;
        }
        try {
            if (!cursor.moveToFirst()) {
                return null;
            }
            int column = -1;
            final String[] names = cursor.getColumnNames();
            for (int i = 0; i < names.length; ++i) {
                if ("value".equalsIgnoreCase(names[i])) {
                    column = i;
                }
            }
            if (column < 0 && names.length == 1) {
                column = 0;
            }
            if (column < 0) {
                return null;
            }
            return new String[] {cursor.getString(column)};
        } finally {
            cursor.close();
        }
    }
}
