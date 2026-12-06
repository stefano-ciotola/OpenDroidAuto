package it.smg.hu.config;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * Video presets for the tests in the car: each one sets the decoder and all
 * its options (and the frame rate), so a configuration can be tried with one
 * tap and named in a report ("K was the best"). The order and the letters
 * match the string arrays video_preset_names and video_preset_descriptions.
 *
 * A-B use the software decoder (OpenH264), C-K the Tegra's hardware decoder
 * (Nvidia OMX) with the two latency patches (one frame at a time, SPS with
 * no reordering) plus one option or combination each, L is the original app
 * (no patches, late frames dropped) for comparison.
 */
public final class VideoPresets {

    /** Where the values live: Settings.Video in the app, a map in the tests. */
    public interface Store {
        boolean get(String key, boolean defaultValue);

        void set(String key, boolean value);

        int fps();

        void fps(int fps);
    }

    /** The switches a preset sets, every one of them every time. */
    static final String[] KEYS = {
            Settings.Video.VIDEO_DECODER_SOFTWARE,
            Settings.Video.VIDEO_DECODER_ONE_INPUT,
            Settings.Video.VIDEO_DECODER_SPS_LOW_LATENCY,
            Settings.Video.VIDEO_DECODER_SPS_LEVEL_31,
            Settings.Video.VIDEO_SURFACE_RGBX,
            Settings.Video.VIDEO_DECODER_EARLY_RELEASE,
            Settings.Video.VIDEO_DECODER_IDLE_PUSH,
            Settings.Video.VIDEO_DECODER_NVIDIA_LOW_BUFFER,
            Settings.Video.VIDEO_DECODER_NVIDIA_NO_DPB,
            Settings.Video.VIDEO_DECODER_NVIDIA_FULL_FRAME,
            Settings.Video.VIDEO_DECODER_LEGACY_DROP,
    };

    /** VIDEO_FPS values. */
    static final int FPS_30 = 1;
    static final int FPS_60 = 2;

    public static final class Preset {
        public final String id;
        final int fps;
        final boolean[] values;

        Preset(String id, int fps, String values) {
            if (values.length() != KEYS.length) {
                throw new IllegalArgumentException(id + ": " + values.length() + " values for " + KEYS.length + " keys");
            }
            this.id = id;
            this.fps = fps;
            this.values = new boolean[KEYS.length];
            for (int i = 0; i < KEYS.length; i++) {
                this.values[i] = values.charAt(i) == '1';
            }
        }

        boolean value(String key) {
            return values[Arrays.asList(KEYS).indexOf(key)];
        }
    }

    // Values in KEYS order: software, one input, SPS no reordering, SPS level 3.1,
    // RGBX surface, early release, idle push, Nvidia low buffer, Nvidia no DPB,
    // Nvidia full frame, legacy drop.
    public static final List<Preset> ALL = Collections.unmodifiableList(Arrays.asList(
            new Preset("A", FPS_30, "11100000000"),   // software, the default
            new Preset("B", FPS_30, "11101000000"),   // software, RGBX surface
            new Preset("C", FPS_30, "01100000000"),   // Nvidia with the two patches
            new Preset("D", FPS_30, "01100010000"),   // C + idle push
            new Preset("E", FPS_30, "01100100000"),   // C + early release
            new Preset("F", FPS_30, "01100110000"),   // C + both
            new Preset("G", FPS_30, "01100000100"),   // C + no DPB
            new Preset("H", FPS_30, "01100000010"),   // C + full frame
            new Preset("I", FPS_30, "01100001000"),   // C + low buffer
            new Preset("J", FPS_30, "01100001110"),   // C + the three Nvidia options
            new Preset("K", FPS_60, "01100110000"),   // F at 60 fps
            new Preset("L", FPS_30, "00000000001")    // the original app
    ));

    private VideoPresets() {
    }

    /** Sets every switch of the preset and its frame rate. */
    public static void apply(Store store, Preset preset) {
        for (int i = 0; i < KEYS.length; i++) {
            store.set(KEYS[i], preset.values[i]);
        }
        store.fps(preset.fps);
    }

    /** The preset the current settings match exactly, or null. */
    public static Preset current(Store store, boolean[] defaults) {
        for (Preset preset : ALL) {
            if (store.fps() != preset.fps) {
                continue;
            }
            boolean same = true;
            for (int i = 0; i < KEYS.length && same; i++) {
                same = store.get(KEYS[i], defaults[i]) == preset.values[i];
            }
            if (same) {
                return preset;
            }
        }
        return null;
    }

    /** Settings.Video as a Store. */
    public static Store store(final Settings settings) {
        return new Store() {
            @Override
            public boolean get(String key, boolean defaultValue) {
                return settings.video.get(key, defaultValue);
            }

            @Override
            public void set(String key, boolean value) {
                settings.video.set(key, value);
            }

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

    /** The letter of the preset in use, "-" when the switches match none. */
    public static String currentId(Settings settings) {
        final Preset preset = current(store(settings), defaults());
        return preset != null ? preset.id : "-";
    }

    /** The default of each switch, in KEYS order, for current(). */
    public static boolean[] defaults() {
        return new boolean[]{
                Settings.Video.VIDEO_DECODER_SOFTWARE_DEFAULT_VALUE,
                Settings.Video.VIDEO_DECODER_ONE_INPUT_DEFAULT_VALUE,
                Settings.Video.VIDEO_DECODER_SPS_LOW_LATENCY_DEFAULT_VALUE,
                Settings.Video.VIDEO_DECODER_SPS_LEVEL_31_DEFAULT_VALUE,
                Settings.Video.VIDEO_SURFACE_RGBX_DEFAULT_VALUE,
                Settings.Video.VIDEO_DECODER_EARLY_RELEASE_DEFAULT_VALUE,
                Settings.Video.VIDEO_DECODER_IDLE_PUSH_DEFAULT_VALUE,
                Settings.Video.VIDEO_DECODER_NVIDIA_LOW_BUFFER_DEFAULT_VALUE,
                Settings.Video.VIDEO_DECODER_NVIDIA_NO_DPB_DEFAULT_VALUE,
                Settings.Video.VIDEO_DECODER_NVIDIA_FULL_FRAME_DEFAULT_VALUE,
                Settings.Video.VIDEO_DECODER_LEGACY_DROP_DEFAULT_VALUE,
        };
    }
}
