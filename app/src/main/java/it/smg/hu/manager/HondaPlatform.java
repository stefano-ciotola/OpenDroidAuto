package it.smg.hu.manager;

import android.app.Application;

/** Keeps proprietary Honda APIs out of the generic-device startup path. */
public final class HondaPlatform {
    private static Application context_;
    private static Boolean available_;

    private HondaPlatform() {}

    public static void init(Application context) {
        context_ = context;
        available_ = null;
    }

    // Honda Connect registers this vendor service outside the Android SDK list.
    @android.annotation.SuppressLint("WrongConstant")
    public static boolean isAvailable() {
        if (available_ != null) {
            return available_;
        }
        boolean available = false;
        try {
            Class.forName("com.fujitsu_ten.displayaudio.whitelist.common.IWhiteList");
            available = context_ != null && context_.getSystemService("ModeMgrService") != null;
        } catch (Throwable ignored) {
            available = false;
        }
        available_ = available;
        return available;
    }
}
