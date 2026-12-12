package it.smg.hu.projection;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.media.AudioTrack;

import org.junit.Test;

import it.smg.hu.manager.HondaConnectManager.AudioStreamType;

public class VoiceRouteTest {

    private static final int OURS = 197;
    private static final int RADIO = 96;
    private static final int VOICE_COMMANDS = 133;

    @Test
    public void withTheOptionOnTheVoiceJoinsTheMusic() {
        assertEquals(AudioStreamType.ADA_NORMAL, VoiceRoute.streamType(true, true, true));
    }

    @Test
    public void whereTheMusicIsNotHeardItStaysOnTheInterruption() {
        assertEquals(AudioStreamType.ADA_INTERRUPT_NAVI, VoiceRoute.streamType(true, true, false));
    }

    @Test
    public void withTheOptionOffAsBefore() {
        assertEquals(AudioStreamType.ADA_INTERRUPT_NAVI, VoiceRoute.streamType(true, false, true));
        assertEquals(AudioStreamType.ADA_INTERRUPT_NAVI, VoiceRoute.streamType(true, false, false));
    }

    @Test
    public void withoutTheHondaStreamsNothingChanges() {
        assertEquals(AudioTrack.MODE_STREAM, VoiceRoute.streamType(false, true, true));
    }

    @Test
    public void theMusicIsHeardOnOurSource() {
        assertTrue(VoiceRoute.musicHeard(OURS, OURS, true, false));
        // The source moved on and the grant was not taken back.
        assertFalse(VoiceRoute.musicHeard(RADIO, OURS, true, false));
        assertFalse(VoiceRoute.musicHeard(VOICE_COMMANDS, OURS, true, false));
    }

    @Test
    public void ourAddressWithoutTheGrantIsTheHeadUnitsBluetoothAudio() {
        assertFalse(VoiceRoute.musicHeard(OURS, OURS, false, false));
    }

    @Test
    public void beforeTheHeadUnitSaysTheGrantDecides() {
        assertTrue(VoiceRoute.musicHeard(-1, OURS, true, false));
        assertFalse(VoiceRoute.musicHeard(-1, OURS, false, false));
    }

    @Test
    public void notDuringTheHeadUnitsOwnInterruptions() {
        assertFalse(VoiceRoute.musicHeard(OURS, OURS, true, true));
    }

    @Test
    public void ifTheMusicsChannelRefusesTheVoiceGoesBack() {
        assertEquals(AudioStreamType.ADA_INTERRUPT_NAVI, VoiceRoute.fallback(AudioStreamType.ADA_NORMAL));
        assertEquals(-1, VoiceRoute.fallback(AudioStreamType.ADA_INTERRUPT_NAVI));
        assertEquals(-1, VoiceRoute.fallback(AudioTrack.MODE_STREAM));
    }

    @Test
    public void onlyOnTheMusicChannelDoesTheMusicMakeRoom() {
        assertTrue(VoiceRoute.withMusic(AudioStreamType.ADA_NORMAL));
        assertFalse(VoiceRoute.withMusic(AudioStreamType.ADA_INTERRUPT_NAVI));
        assertFalse(VoiceRoute.withMusic(AudioTrack.MODE_STREAM));
    }
}
