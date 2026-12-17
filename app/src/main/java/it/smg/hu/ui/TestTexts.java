package it.smg.hu.ui;

import android.content.Context;

import it.smg.hu.R;
import it.smg.hu.config.Settings;
import it.smg.hu.config.TestGuide;
import it.smg.hu.config.TestProfiles;
import it.smg.hu.manager.HondaConnectManager;
import it.smg.hu.projection.VoiceChannelTest;
import it.smg.libs.common.Log;

/**
 * What the two places of the guided tests share (the Prove section of the
 * settings and the Prove tab over the projection): the texts of the profiles,
 * of the steps and of the answers, and the two things a step can do besides
 * taking an answer: set a profile, play the beeps.
 */
public final class TestTexts {

    private static final String TAG = "TestTexts";

    private TestTexts() {
    }

    public static int profileName(String id) {
        if (TestProfiles.ANSWER.equals(id)) return R.string.test_profile_answer;
        if (TestProfiles.FOCUS.equals(id)) return R.string.test_profile_focus;
        if (TestProfiles.BOTH.equals(id)) return R.string.test_profile_both;
        if (TestProfiles.VIDEO.equals(id)) return R.string.test_profile_video;
        if (TestProfiles.ECHO.equals(id)) return R.string.test_profile_echo;
        if (TestProfiles.NORMAL.equals(id)) return R.string.test_profile_normal;
        return R.string.test_profile_base;
    }

    public static int profileAbout(String id) {
        if (TestProfiles.ANSWER.equals(id)) return R.string.test_profile_answer_about;
        if (TestProfiles.FOCUS.equals(id)) return R.string.test_profile_focus_about;
        if (TestProfiles.BOTH.equals(id)) return R.string.test_profile_both_about;
        if (TestProfiles.VIDEO.equals(id)) return R.string.test_profile_video_about;
        if (TestProfiles.ECHO.equals(id)) return R.string.test_profile_echo_about;
        if (TestProfiles.NORMAL.equals(id)) return R.string.test_profile_normal_about;
        return R.string.test_profile_base_about;
    }

    public static int stepTitle(String id) {
        if ("call".equals(id)) return R.string.test_step_call;
        if ("beep0".equals(id)) return R.string.test_step_beep0;
        if ("beep1".equals(id)) return R.string.test_step_beep1;
        if ("siri0".equals(id)) return R.string.test_step_siri0;
        if ("siriA".equals(id)) return R.string.test_step_siri_a;
        if ("siriB".equals(id)) return R.string.test_step_siri_b;
        if ("siriAB".equals(id)) return R.string.test_step_siri_ab;
        if ("nav".equals(id)) return R.string.test_step_nav;
        if ("video".equals(id)) return R.string.test_step_video;
        if ("echo".equals(id)) return R.string.test_step_echo;
        return R.string.test_step_mic;
    }

    public static int stepText(String id) {
        if ("call".equals(id)) return R.string.test_step_call_text;
        if ("beep0".equals(id)) return R.string.test_step_beep0_text;
        if ("beep1".equals(id)) return R.string.test_step_beep1_text;
        if ("siri0".equals(id)) return R.string.test_step_siri0_text;
        if ("siriA".equals(id)) return R.string.test_step_siri_a_text;
        if ("siriB".equals(id)) return R.string.test_step_siri_b_text;
        if ("siriAB".equals(id)) return R.string.test_step_siri_ab_text;
        if ("nav".equals(id)) return R.string.test_step_nav_text;
        if ("video".equals(id)) return R.string.test_step_video_text;
        if ("echo".equals(id)) return R.string.test_step_echo_text;
        return R.string.test_step_mic_text;
    }

    /** What an answer's button says: the count for the beeps, a word for the rest. */
    public static String answerText(Context context, TestGuide.Step step, int answer) {
        if (step.kind != TestGuide.PLAIN) {
            return Integer.toString(answer);
        }
        final String id = step.id;
        final int text;
        if ("mic".equals(id)) {
            text = answer == 0 ? R.string.test_answer_understood : R.string.test_answer_not_understood;
        } else if ("call".equals(id)) {
            text = answer == 0 ? R.string.test_answer_heard : R.string.test_answer_not_heard;
        } else if ("video".equals(id)) {
            text = answer == 0 ? R.string.test_answer_clean : R.string.test_answer_broken;
        } else if ("echo".equals(id)) {
            text = answer == 0 ? R.string.test_answer_no_echo
                    : answer == 1 ? R.string.test_answer_echo : R.string.test_answer_bad;
        } else {
            text = answer == 0 ? R.string.test_answer_whole : R.string.test_answer_cut;
        }
        return context.getString(text);
    }

    /**
     * One tap on a profile: every switch it decides, and the log told of its
     * own. True when a switch that is read only at the start of Android Auto
     * changed.
     */
    public static boolean applyProfile(Settings settings, TestProfiles.Profile profile) {
        // Before the switches change: "Uso normale" turns the log off.
        if (Log.isInfo()) Log.i(TAG, "test profile " + profile.id);
        final boolean restart = TestProfiles.apply(settings.testStore(), profile);
        Log.reload();
        Log.setLogLevel(settings.advanced.logLevel());
        Log.setLogProtocol(settings.advanced.logProtocol());
        return restart;
    }

    /**
     * The beeps that tell how much of a sound's beginning the Honda loses
     * (VoiceChannelTest), on the stream the voice plays on, after leadInMs of
     * silence. False when the beeps before these have not ended yet.
     */
    public static boolean playBeeps(int leadInMs, VoiceChannelTest.Listener listener) {
        boolean hondaStreams = false;
        try {
            hondaStreams = Settings.instance().advanced.hondaIntegrationEnabled()
                    && HondaConnectManager.instance() != null && HondaConnectManager.instance().usesHondaStreams();
        } catch (RuntimeException e) {
            // Not on a Honda: the ordinary stream.
        }
        if (Log.isInfo()) Log.i(TAG, "beeps with " + leadInMs + " ms of silence");
        return VoiceChannelTest.play(hondaStreams ? HondaConnectManager.AudioStreamType.ADA_INTERRUPT_NAVI
                : android.media.AudioManager.STREAM_MUSIC, leadInMs, listener);
    }
}
