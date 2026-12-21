package it.smg.libs.aasdk.projection;

import androidx.annotation.Keep;

public abstract class InputDevice implements IInputDevice {
    private static final String TAG = "InputDevice";

    public InputDevice(){
        handle_ = nativeSetup();
    }

    static {
        nativeInit();
    }

    // synchronized with the send methods: touches and car buttons come from the main thread while the session is
    // deleted on the stop thread, and sending through a deleted native object is a use-after-free
    @Override
    public synchronized void delete() {
        if (handle_ != 0) {
            nativeDelete();
            handle_ = 0;
        }
    }

    /** Retain the object-based interface for other SDK clients. */
    protected void sendTouchEvent(int action, int index, TouchAction[] actions) {
        if (actions.length == 0 || actions.length > 32) return;
        int[] points = new int[3 * actions.length];
        for (int i = 0; i < actions.length; i++) {
            points[3 * i] = actions[i].x;
            points[3 * i + 1] = actions[i].y;
            points[3 * i + 2] = actions[i].pointerId;
        }
        sendTouchPoints(action, index, points, actions.length);
    }

    protected synchronized void sendTouchPoints(int action, int index, int[] points, int count) {
        if (handle_ != 0) nativeSendTouchPoints(action, index, points, count);
    }

    protected synchronized void sendButtonEvent(int action, int code) {
        if (handle_ != 0) nativeSendButtonEvent(action, code);
    }

    private native void nativeSendTouchPoints(int action, int index, int[] points, int count);
    private native void nativeSendButtonEvent(int action, int code);
    private native long nativeSetup();
    private native void nativeDelete();
    private static native void nativeInit();

    @Keep
    private long handle_;
}
