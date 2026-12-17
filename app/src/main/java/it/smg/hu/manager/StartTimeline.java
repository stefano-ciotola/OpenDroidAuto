package it.smg.hu.manager;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * How long a start takes and where the time goes: from the moment the box is
 * noticed to the first video frame, with the connection's steps in between,
 * e.g. "start: aoap 0 > connecting +0.4 > active +2.1 > decoder +2.3 > frame +2.9 s".
 * Shown with the video statistics, so a saved file says how the last start
 * went. Nothing is measured before the app sees the box (the head unit's own
 * boot, the box's): only what the app could shorten.
 */
public final class StartTimeline {

    /** The video decoder is ready (OMXVideoOutput.init). */
    public static final String DECODER = "decoder";
    /** The first video frame arrived from the phone: the run is complete. */
    public static final String FRAME = "frame";

    private static final StartTimeline APP = new StartTimeline();
    private static final int MAX_MARKS = 12;

    private final List<String> names_ = new ArrayList<>();
    private final List<Long> times_ = new ArrayList<>();
    private boolean running_;
    private boolean complete_;
    private String text_ = "";

    public static StartTimeline app() {
        return APP;
    }

    /** A connection state, by its ConnectionState name, as ConnectionManager publishes it. */
    public synchronized void state(String state, long nowMs) {
        if (state == null) {
            return;
        }
        final String name;
        switch (state) {
            case "PERMISSION_PENDING":
                name = "permission";
                break;
            case "AOAP_SWITCHING":
                name = "aoap";
                break;
            case "CONNECTING":
                name = "connecting";
                break;
            case "ACTIVE":
                name = "active";
                break;
            default:
                // IDLE, DISCONNECTING, EXITED, ERROR: this session is over,
                // the next step that comes begins a new start.
                if (running_ && !complete_ && !names_.isEmpty()) {
                    text_ = describe() + " (stopped: " + state.toLowerCase(Locale.ROOT) + ")";
                }
                running_ = false;
                return;
        }
        if (!running_) {
            running_ = true;
            complete_ = false;
            names_.clear();
            times_.clear();
        }
        add(name, nowMs);
    }

    /** A step of the video's start (DECODER, FRAME); ignored outside a start, and the second time. */
    public synchronized void mark(String name, long nowMs) {
        if (!running_ || complete_ || name == null) {
            return;
        }
        add(name, nowMs);
        if (FRAME.equals(name)) {
            complete_ = true;
        }
    }

    private void add(String name, long nowMs) {
        if (complete_ || names_.contains(name) || names_.size() >= MAX_MARKS) {
            return;
        }
        names_.add(name);
        times_.add(nowMs);
        text_ = describe();
    }

    private String describe() {
        final StringBuilder text = new StringBuilder("start: ");
        final long start = times_.get(0);
        for (int i = 0; i < names_.size(); i++) {
            if (i > 0) {
                text.append(" > ");
            }
            text.append(names_.get(i)).append(' ');
            if (i == 0) {
                text.append('0');
            } else {
                final long tenths = Math.max(0, (times_.get(i) - start + 50) / 100);
                text.append('+').append(tenths / 10).append('.').append(tenths % 10);
            }
        }
        return text.append(" s").toString();
    }

    /** The start in progress or the last one; "start: -" before any. */
    public synchronized String report() {
        return text_.isEmpty() ? "start: -" : text_;
    }

    synchronized void resetForTest() {
        names_.clear();
        times_.clear();
        running_ = false;
        complete_ = false;
        text_ = "";
    }
}
