package it.smg.hu.config;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

public class VideoPresetsTest {

    private static final class MapStore implements VideoPresets.Store {
        final Map<String, Boolean> values = new HashMap<>();
        int fps = VideoPresets.FPS_30;

        @Override
        public boolean get(String key, boolean defaultValue) {
            final Boolean value = values.get(key);
            return value != null ? value : defaultValue;
        }

        @Override
        public void set(String key, boolean value) {
            values.put(key, value);
        }

        @Override
        public int fps() {
            return fps;
        }

        @Override
        public void fps(int fps) {
            this.fps = fps;
        }
    }

    @Test
    public void theDefaultsAreA() {
        assertSame(VideoPresets.ALL.get(0), VideoPresets.current(new MapStore(), VideoPresets.defaults()));
        assertEquals("A", VideoPresets.ALL.get(0).id);
    }

    @Test
    public void everyPresetIsFoundAgainAfterApplying() {
        for (VideoPresets.Preset preset : VideoPresets.ALL) {
            final MapStore store = new MapStore();
            store.set(Settings.Video.VIDEO_DECODER_LEGACY_DROP, true);
            store.fps(VideoPresets.FPS_60);
            VideoPresets.apply(store, preset);
            assertEquals(VideoPresets.KEYS.length, store.values.size());
            assertSame(preset.id, preset, VideoPresets.current(store, VideoPresets.defaults()));
        }
    }

    @Test
    public void presetsDifferAndLettersRunInOrder() {
        final Set<String> seen = new HashSet<>();
        char letter = 'A';
        for (VideoPresets.Preset preset : VideoPresets.ALL) {
            assertEquals(String.valueOf(letter++), preset.id);
            final StringBuilder key = new StringBuilder().append(preset.fps);
            for (boolean value : preset.values) {
                key.append(value ? '1' : '0');
            }
            assertTrue("duplicate " + preset.id, seen.add(key.toString()));
        }
        assertEquals(13, VideoPresets.ALL.size());
    }

    @Test
    public void whatEachGroupMeans() {
        for (VideoPresets.Preset preset : VideoPresets.ALL) {
            final boolean software = preset.value(Settings.Video.VIDEO_DECODER_SOFTWARE);
            final boolean original = preset.id.equals("M");
            final boolean level = preset.id.compareTo("C") >= 0 && preset.id.compareTo("K") <= 0;
            // A-B software, C-K Nvidia with both latency patches and level 3.1, L Nvidia without
            // the level, M the original app.
            assertEquals(preset.id, preset.id.compareTo("C") < 0, software);
            assertEquals(preset.id, !original, preset.value(Settings.Video.VIDEO_DECODER_ONE_INPUT));
            assertEquals(preset.id, !original, preset.value(Settings.Video.VIDEO_DECODER_SPS_LOW_LATENCY));
            assertEquals(preset.id, level, preset.value(Settings.Video.VIDEO_DECODER_SPS_LEVEL_31));
            assertEquals(preset.id, original, preset.value(Settings.Video.VIDEO_DECODER_LEGACY_DROP));
            assertEquals(preset.id, preset.id.equals("K") ? VideoPresets.FPS_60 : VideoPresets.FPS_30, preset.fps);
        }
    }

    @Test
    public void cIsTheSetupOfSixDecember() {
        // From the defaults: software decoder off, level 3.1 on (the first three switches on screen on).
        final MapStore store = new MapStore();
        store.set(Settings.Video.VIDEO_DECODER_SOFTWARE, false);
        store.set(Settings.Video.VIDEO_DECODER_SPS_LEVEL_31, true);
        assertEquals("C", VideoPresets.current(store, VideoPresets.defaults()).id);
    }

    @Test
    public void aSwitchChangedByHandMatchesNoPreset() {
        final MapStore store = new MapStore();
        VideoPresets.apply(store, VideoPresets.ALL.get(2));
        store.set(Settings.Video.VIDEO_SURFACE_RGBX, true);
        assertNull(VideoPresets.current(store, VideoPresets.defaults()));
        assertFalse(VideoPresets.ALL.get(2).value(Settings.Video.VIDEO_SURFACE_RGBX));
    }
}
