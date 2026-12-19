package it.smg.hu.ui;

import android.content.Context;

import it.smg.hu.R;
import it.smg.hu.config.Settings;
import it.smg.hu.config.TestGuide;
import it.smg.hu.config.TestProfiles;
import it.smg.hu.manager.HondaConnectManager;
import it.smg.hu.projection.MicCheck;
import it.smg.hu.projection.MicGain;
import it.smg.hu.projection.MicStats;
import it.smg.libs.common.Log;

/**
 * What the two places of the guided tests share (the Prove section of the
 * settings and the Prove tab over the projection): the texts of the profiles,
 * of the steps and of the answers, and what a step can do besides taking an
 * answer: set a profile, test the microphone, change what the microphone
 * test compares.
 */
public final class TestTexts {

    private static final String TAG = "TestTexts";

    private TestTexts() {
    }

    public static int profileName(String id) {
        if (TestProfiles.ECHO.equals(id)) return R.string.test_profile_echo;
        if (TestProfiles.NORMAL.equals(id)) return R.string.test_profile_normal;
        return R.string.test_profile_base;
    }

    public static int profileAbout(String id) {
        if (TestProfiles.ECHO.equals(id)) return R.string.test_profile_echo_about;
        if (TestProfiles.NORMAL.equals(id)) return R.string.test_profile_normal_about;
        return R.string.test_profile_base_about;
    }

    public static int stepTitle(String id) {
        if ("mic".equals(id)) return R.string.test_step_mic;
        if ("call".equals(id)) return R.string.test_step_call;
        if ("echo".equals(id)) return R.string.test_step_echo;
        if ("siribox".equals(id)) return R.string.test_step_siribox;
        if ("scroll".equals(id)) return R.string.test_step_scroll;
        return R.string.test_step_mictest;
    }

    public static int stepText(String id) {
        if ("mic".equals(id)) return R.string.test_step_mic_text;
        if ("call".equals(id)) return R.string.test_step_call_text;
        if ("echo".equals(id)) return R.string.test_step_echo_text;
        if ("siribox".equals(id)) return R.string.test_step_siribox_text;
        if ("scroll".equals(id)) return R.string.test_step_scroll_text;
        return R.string.test_step_mictest_text;
    }

    /** What an answer's button says. */
    public static String answerText(Context context, TestGuide.Step step, int answer) {
        final String id = step.id;
        final int text;
        if ("mictest".equals(id)) {
            text = answer == 0 ? R.string.test_answer_self_ok
                    : answer == 1 ? R.string.test_answer_self_bad : R.string.test_answer_self_none;
        } else if ("mic".equals(id)) {
            text = answer == 0 ? R.string.test_answer_understood : R.string.test_answer_not_understood;
        } else if ("call".equals(id)) {
            text = answer == 0 ? R.string.test_answer_heard
                    : answer == 1 ? R.string.test_answer_heard_late : R.string.test_answer_not_heard;
        } else if ("echo".equals(id)) {
            text = answer == 0 ? R.string.test_answer_no_echo
                    : answer == 1 ? R.string.test_answer_echo : R.string.test_answer_bad;
        } else if ("scroll".equals(id)) {
            text = answer == 0 ? R.string.test_answer_smooth : R.string.test_answer_stutter;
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
     * The microphone test (MicCheck): records for four seconds as Siri and
     * the calls do, then plays the recording on the stream the voice plays
     * on. False when it cannot start now: one is running, or the phone has
     * the microphone.
     */
    public static boolean runMicCheck(MicCheck.Listener listener) {
        boolean hondaStreams = false;
        try {
            hondaStreams = Settings.instance().advanced.hondaIntegrationEnabled()
                    && HondaConnectManager.instance() != null && HondaConnectManager.instance().usesHondaStreams();
        } catch (RuntimeException | LinkageError e) {
            // Not on a Honda: the ordinary stream.
        }
        if (Log.isInfo()) Log.i(TAG, "microphone test asked for");
        return MicCheck.run(hondaStreams ? HondaConnectManager.AudioStreamType.ADA_INTERRUPT_NAVI
                : android.media.AudioManager.STREAM_MUSIC, listener);
    }

    /** "Modalità voce: accesa" / "spenta": the Honda's voice mode for the microphone, from the next opening. */
    public static String voiceModeText(Context context, Settings settings) {
        return context.getString(settings.advanced.hondaMicVrEnabled() ? R.string.test_voice_mode_on
                : R.string.test_voice_mode_off);
    }

    public static void toggleVoiceMode(Settings settings) {
        final boolean on = !settings.advanced.hondaMicVrEnabled();
        settings.advanced.hondaMicVrEnabled(on);
        if (Log.isInfo()) Log.i(TAG, "microphone voice mode " + (on ? "on" : "off"));
    }

    /** "Guadagno: 6 dB". */
    public static String gainText(Context context, Settings settings) {
        return context.getString(R.string.test_mic_gain, MicGain.valid(settings.audio.micGainDb()));
    }

    public static void nextGain(Settings settings) {
        final int next = MicGain.next(settings.audio.micGainDb());
        settings.audio.set(Settings.Audio.MIC_GAIN_DB, next);
        if (Log.isInfo()) Log.i(TAG, "microphone gain " + next + " dB");
    }

    /**
     * Between the tap and the microphone being open: a state of the screens'
     * own, beside MicCheck.Listener's, so the button answers the tap at once
     * and a second tap does not ask for a second test.
     */
    public static final int MIC_OPENING = -1;

    /** What the microphone test's button says: what to do, or what the test is doing. */
    public static int micCheckLabel(int state) {
        return state == MIC_OPENING ? R.string.test_mic_check_opening
                : state == MicCheck.Listener.RECORDING ? R.string.test_mic_check_recording
                : state == MicCheck.Listener.PLAYING ? R.string.test_mic_check_playing : R.string.test_mic_check;
    }

    /** A voice that peaks below this is quiet for the phone, dB below full scale (MicGain aims at -12). */
    static final int QUIET_PEAK_DB = -24;
    /** One that peaks above this is at the limit, and may be clipped. */
    static final int LOUD_PEAK_DB = -3;

    /** How a level reads: -1 quiet, 0 good, 1 too loud. */
    static int levelOf(int peakDb) {
        return peakDb < QUIET_PEAK_DB ? -1 : peakDb > LOUD_PEAK_DB ? 1 : 0;
    }

    /** True when the Honda's voice mode was asked for and did not start. */
    static boolean voiceModeMissed(MicCheck.Result result) {
        final String mode = result.voiceMode == null ? "" : result.voiceMode;
        return mode.contains("failed") || mode.contains("timeout") || mode.contains("interrupted");
    }

    /**
     * What a microphone test found, in words to act on: it did not open,
     * it brought silence, or how loud it was and what to do about it; and
     * when the voice mode was on but did not start, that too.
     */
    public static String micCheckResult(Context context, MicCheck.Result result) {
        if (result == null) {
            return "";
        }
        if (!result.recorded) {
            return context.getString(R.string.test_mic_result_failed, result.failure);
        }
        final String level;
        if (result.silent()) {
            level = context.getString(R.string.test_mic_result_silent);
        } else {
            final int advice = advice(result);
            final int peak = result.peakDb();
            final int average = result.rmsDb();
            final int suggested = MicGain.suggest(peak, result.gainDb);
            if (advice == ADVICE_RAISE) {
                level = context.getString(R.string.test_mic_result_low, peak, average, suggested);
            } else if (advice == ADVICE_LOWER) {
                level = context.getString(R.string.test_mic_result_high, peak, average, suggested);
            } else if (advice == ADVICE_NO_MORE) {
                level = context.getString(R.string.test_mic_result_low_max, peak, average);
            } else {
                level = context.getString(R.string.test_mic_result, peak, average);
            }
        }
        return voiceModeMissed(result) ? level + " " + context.getString(R.string.test_mic_result_no_voice_mode) : level;
    }

    static final int ADVICE_NONE = 0;
    /** Quiet, and a larger gain would bring it up. */
    static final int ADVICE_RAISE = 1;
    /** Quiet with the largest gain on. */
    static final int ADVICE_NO_MORE = 2;
    /** At the limit with a gain on: a smaller one. */
    static final int ADVICE_LOWER = 3;

    /** What to do about the level a test measured. */
    static int advice(MicCheck.Result result) {
        final int level = levelOf(result.peakDb());
        final int gain = MicGain.valid(result.gainDb);
        final int suggested = MicGain.suggest(result.peakDb(), gain);
        if (level < 0) {
            return suggested > gain ? ADVICE_RAISE : gain >= MicGain.max() ? ADVICE_NO_MORE : ADVICE_NONE;
        }
        // Loud with no gain on is just a loud voice: nothing to take off.
        return level > 0 && suggested < gain ? ADVICE_LOWER : ADVICE_NONE;
    }

    /** True when what the test found asks for attention: not opened, silence, a level to correct, a voice mode that did not start. */
    public static boolean micCheckBad(MicCheck.Result result) {
        return result != null && (!result.recorded || result.silent() || advice(result) != ADVICE_NONE
                || voiceModeMissed(result));
    }

    /**
     * One line on the microphone's last opening by the phone, for the steps
     * that depend on it: how long it was open and how loud what came in was.
     * Empty before any opening.
     */
    public static String lastOpening(Context context) {
        final int peak = MicStats.lastSessionPeak();
        if (peak < 0) {
            return "";
        }
        final long seconds = Math.max(1, Math.round(MicStats.lastSessionMs() / 1000.0));
        if (peak < MicCheck.SILENT_PEAK) {
            return context.getString(R.string.test_mic_last_silent, seconds);
        }
        return context.getString(R.string.test_mic_last, seconds, MicCheck.decibels(peak));
    }

    /** True when that opening brought nothing but silence, or a voice too quiet for the phone. */
    public static boolean lastOpeningPoor() {
        final int peak = MicStats.lastSessionPeak();
        return peak >= 0 && (peak < MicCheck.SILENT_PEAK || levelOf(MicCheck.decibels(peak)) < 0);
    }
}
