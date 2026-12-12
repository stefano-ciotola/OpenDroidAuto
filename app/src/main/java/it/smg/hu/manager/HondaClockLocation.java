package it.smg.hu.manager;

/**
 * The Honda setting "Clock Location" ("Posizione orologio"): where the head
 * unit draws its clock over screens without a header, as the projection.
 * While the projection is in front it is turned Off, then put back as it was.
 *
 * The value to put back is kept by the store before the setting changes, so
 * that if the app dies in between, the next start restores it.
 */
public final class HondaClockLocation {
    /** Values of not_header_display_clock_setup (DaSettingsConst.CLOCK_SETUP_*). */
    static final String OFF = "0";
    /** Right upper, the factory value: what a setting never changed stands for. */
    static final String FACTORY = "1";

    /** The Honda setting and the copy of the value to put back. */
    public interface Store {
        /** The current value, null when the setting was never changed; throws when it cannot be read. */
        String read() throws Exception;

        /** Writes the value; throws when it cannot. */
        void write(String value) throws Exception;

        /** Tells the status bar the setting changed. */
        void notifyChanged();

        /** The value to put back, null when none is pending. */
        String savedValue();

        /** Keeps the value to put back; null clears it. */
        void saveValue(String value);
    }

    private final Store store_;
    private String status_;

    public HondaClockLocation(Store store) {
        store_ = store;
    }

    /** Turns the clock Off, keeping the value to put back. Safe to call again. */
    public synchronized void hide() {
        try {
            final String current = store_.read();
            if (OFF.equals(current)) {
                final String saved = store_.savedValue();
                status_ = saved != null ? "off, was " + saved : "already off";
                return;
            }
            final String previous = current != null ? current : FACTORY;
            store_.saveValue(previous);
            store_.write(OFF);
            store_.notifyChanged();
            status_ = previous + ">0 ok";
        } catch (Exception e) {
            status_ = "hide " + e.getClass().getSimpleName();
        }
    }

    /** Puts back the value hide() replaced; does nothing when none is pending. */
    public synchronized void restore() {
        final String saved = store_.savedValue();
        if (saved == null) {
            return;
        }
        try {
            store_.write(saved);
            store_.notifyChanged();
            store_.saveValue(null);
            status_ = "0>" + saved + " ok";
        } catch (Exception e) {
            status_ = "restore " + e.getClass().getSimpleName();
        }
    }

    /** Outcome of the last change, for the statistics overlay; null before any. */
    public synchronized String status() {
        return status_;
    }
}
