package it.smg.hu.config;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * The video setups left after the car tests. Of the thirteen presets tried in
 * the car, F went best and is now the fixed decoder setup (Settings.Video):
 * the Nvidia decoder fed one frame at a time, the SPS patch with level 3.1,
 * the push while the screen is still and the early release. What is left to
 * try is the frame rate the box is asked for: F at 30 fps or F60 at 60 fps,
 * to see whether 60 is smoother. The statistics name the one in use
 * ("preset F60"), so a saved file says what it measured.
 */
public final class VideoPresets {

    /** Where the frame rate lives: Settings.Video in the app, a field in the tests. */
    public interface Store {
        int fps();

        void fps(int fps);
    }

    /** VIDEO_FPS values. */
    static final int FPS_30 = 1;
    static final int FPS_60 = 2;

    public static final class Preset {
        public final String id;
        final int fps;

        Preset(String id, int fps) {
            this.id = id;
            this.fps = fps;
        }
    }

    public static final List<Preset> ALL = Collections.unmodifiableList(Arrays.asList(
            new Preset("F", FPS_30),
            new Preset("F60", FPS_60)
    ));

    private VideoPresets() {
    }

    /** Sets the preset's frame rate. */
    public static void apply(Store store, Preset preset) {
        store.fps(preset.fps);
    }

    /** The preset of the current frame rate, or null for another one. */
    public static Preset current(Store store) {
        for (Preset preset : ALL) {
            if (store.fps() == preset.fps) {
                return preset;
            }
        }
        return null;
    }

    /** Settings.Video as a Store. */
    public static Store store(final Settings settings) {
        return new Store() {
            @Override
            public int fps() {
                return settings.video.fps();
            }

            @Override
            public void fps(int fps) {
                settings.video.fps(fps);
            }
        };
    }

    /** The name of the preset in use, "-" for another frame rate. */
    public static String currentId(Settings settings) {
        final Preset preset = current(store(settings));
        return preset != null ? preset.id : "-";
    }
}
