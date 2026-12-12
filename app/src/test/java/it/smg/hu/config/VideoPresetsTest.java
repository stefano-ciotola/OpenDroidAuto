package it.smg.hu.config;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;

import org.junit.Test;

public class VideoPresetsTest {

    private static final class FpsStore implements VideoPresets.Store {
        int fps = Settings.Video.VIDEO_FPS_DEFAULT_VALUE;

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
    public void theDefaultIsFAt30Fps() {
        assertEquals(VideoPresets.FPS_30, Settings.Video.VIDEO_FPS_DEFAULT_VALUE);
        assertEquals("F", VideoPresets.current(new FpsStore()).id);
    }

    @Test
    public void fAndF60DifferOnlyInTheFrameRate() {
        assertEquals(2, VideoPresets.ALL.size());
        assertEquals("F", VideoPresets.ALL.get(0).id);
        assertEquals(VideoPresets.FPS_30, VideoPresets.ALL.get(0).fps);
        assertEquals("F60", VideoPresets.ALL.get(1).id);
        assertEquals(VideoPresets.FPS_60, VideoPresets.ALL.get(1).fps);
    }

    @Test
    public void everyPresetIsFoundAgainAfterApplying() {
        for (VideoPresets.Preset preset : VideoPresets.ALL) {
            final FpsStore store = new FpsStore();
            VideoPresets.apply(store, preset);
            assertSame(preset.id, preset, VideoPresets.current(store));
        }
    }

    @Test
    public void anotherFrameRateMatchesNone() {
        final FpsStore store = new FpsStore();
        store.fps = 3;
        assertNull(VideoPresets.current(store));
    }
}
