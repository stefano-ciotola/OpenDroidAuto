package it.smg.hu.config;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;

/**
 * The guided tests of Impostazioni > Prove: the steps of a test session in the
 * car, in order, each with the profile it needs (TestProfiles) and the
 * answers to choose from. What was answered is kept with its time, the
 * profile that was active and the microphone's and the voice's settings of
 * that moment, so one file tells the whole session.
 *
 * The steps are what the car has not answered yet. The evening of 17
 * December 2026 answered the others, and they are gone: the beeps (the
 * Honda does not cut a sound's beginning), Siri with the two tests of the
 * protocol (cut either way), the navigator (whole) and the video (clean).
 * The first step is new and comes before all: the microphone tested by the
 * head unit alone, because that evening "Siri understands me" was answered
 * with a microphone that delivered silence.
 *
 * The answers have plain words here ("whole", "cut"): they go to the log and
 * to the results file, the screen has its own texts for them.
 *
 * No Android classes: the answers live behind TestProfiles.Store.
 */
public final class TestGuide {

    /** An ordinary step: do something in CarPlay, then say what happened. */
    public static final int PLAIN = 0;
    /** The microphone recorded and played back by the head unit itself (MicCheck). */
    public static final int MIC_CHECK = 1;

    static final String ANSWER = "test_answer_";
    static final String TIME = "test_time_";
    static final String WITH = "test_with_";
    /** The silence before the voice when the answer was given, ms. */
    static final String LEAD = "test_lead_";
    /** The Honda's voice mode for the microphone then, 1 or 0. */
    static final String VOICE_MODE = "test_vr_";
    /** The microphone's gain then, dB. */
    static final String GAIN = "test_gain_";
    /** No profile matched when the answer was given. */
    static final int CUSTOM = -1;

    public static final class Step {
        public final String id;
        /** The profile to set before it, or null when any will do. */
        public final String profile;
        public final int kind;
        private final String[] answers_;

        Step(String id, String profile, int kind, String... answers) {
            this.id = id;
            this.profile = profile;
            this.kind = kind;
            answers_ = answers;
        }

        public int answers() {
            return answers_.length;
        }

        /** The plain word of an answer, "-" for none. */
        public String word(int answer) {
            return answer >= 0 && answer < answers_.length ? answers_[answer] : "-";
        }
    }

    /** What an answer depends on besides the profile. */
    public static final class Conditions {
        final int leadInMs;
        final boolean voiceMode;
        final int gainDb;

        public Conditions(int leadInMs, boolean voiceMode, int gainDb) {
            this.leadInMs = Math.max(0, leadInMs);
            this.voiceMode = voiceMode;
            this.gainDb = gainDb;
        }

        /** As the settings are now. */
        public static Conditions of(TestProfiles.Store store) {
            return new Conditions(store.getInt(TestProfiles.LEAD_IN, 0), store.getBoolean(TestProfiles.VOICE_MODE, false),
                    store.getInt(TestProfiles.MIC_GAIN, 0));
        }

        /** "vr off, gain 0 dB, silence 0 ms". */
        public String describe() {
            return "vr " + (voiceMode ? "on" : "off") + ", gain " + gainDb + " dB, silence " + leadInMs + " ms";
        }
    }

    private static final List<Step> STEPS;

    static {
        final List<Step> steps = new ArrayList<>();
        // The head unit alone: records, plays back, measures. No phone, no box.
        steps.add(new Step("mictest", TestProfiles.BASE, MIC_CHECK, "ok", "bad", "none"));
        // By touch, not "Hey Siri": that one is heard by the iPhone's own microphone.
        steps.add(new Step("mic", TestProfiles.BASE, PLAIN, "ok", "fail"));
        steps.add(new Step("call", TestProfiles.BASE, PLAIN, "ok", "late", "fail"));
        // With the same person still on the phone; its switch counts at the next call.
        steps.add(new Step("echo", TestProfiles.ECHO, PLAIN, "none", "echo", "bad"));
        // After the box's own delay has been lowered in its settings.
        steps.add(new Step("siribox", null, PLAIN, "whole", "cut"));
        STEPS = Collections.unmodifiableList(steps);
    }

    private TestGuide() {
    }

    public static List<Step> steps() {
        return STEPS;
    }

    /** The step with this id, or null. */
    public static Step step(String id) {
        for (Step step : STEPS) {
            if (step.id.equals(id)) {
                return step;
            }
        }
        return null;
    }

    /** The answer given to a step, -1 for none yet. */
    public static int answer(TestProfiles.Store store, Step step) {
        final int answer = store.getInt(ANSWER + step.id, -1);
        return answer >= 0 && answer < step.answers() ? answer : -1;
    }

    /**
     * Keeps an answer, with the time (ms since 1970), the profile active when
     * it was given (null for none) and the settings of that moment: what was
     * heard depends on all of them.
     */
    public static void answer(TestProfiles.Store store, Step step, int answer, long nowMs,
                              TestProfiles.Profile active, Conditions conditions) {
        if (answer < 0 || answer >= step.answers()) {
            return;
        }
        store.putInt(ANSWER + step.id, answer);
        store.putInt(TIME + step.id, (int) (nowMs / 60000L));
        final int with = TestProfiles.indexOf(active);
        store.putInt(WITH + step.id, with < 0 ? CUSTOM : with);
        store.putInt(LEAD + step.id, conditions.leadInMs);
        store.putInt(VOICE_MODE + step.id, conditions.voiceMode ? 1 : 0);
        store.putInt(GAIN + step.id, conditions.gainDb);
    }

    /** Takes a step's answer back. */
    public static void forget(TestProfiles.Store store, Step step) {
        store.putInt(ANSWER + step.id, -1);
    }

    /** Takes every answer back. */
    public static void clear(TestProfiles.Store store) {
        for (Step step : STEPS) {
            forget(store, step);
        }
    }

    /** How many steps have an answer. */
    public static int answered(TestProfiles.Store store) {
        int answered = 0;
        for (Step step : STEPS) {
            if (answer(store, step) >= 0) {
                answered++;
            }
        }
        return answered;
    }

    /** "mic=ok", "call=-": for the log. */
    public static String word(TestProfiles.Store store, Step step) {
        return step.id + "=" + step.word(answer(store, step));
    }

    /**
     * The whole session, one step per line: "mic=ok (base, vr off, gain 0 dB,
     * silence 0 ms, 19:52)", the profile the answer was given with, the
     * settings then and its time; "call=-" for a step not done.
     */
    public static String summary(TestProfiles.Store store, TimeZone zone) {
        final SimpleDateFormat clock = new SimpleDateFormat("HH:mm", Locale.US);
        clock.setTimeZone(zone != null ? zone : TimeZone.getDefault());
        final StringBuilder text = new StringBuilder();
        for (Step step : STEPS) {
            if (text.length() > 0) {
                text.append('\n');
            }
            final int answer = answer(store, step);
            text.append(step.id).append('=').append(step.word(answer));
            if (answer < 0) {
                continue;
            }
            final int with = store.getInt(WITH + step.id, CUSTOM);
            final List<TestProfiles.Profile> profiles = TestProfiles.all();
            final String profile = with >= 0 && with < profiles.size() ? profiles.get(with).id : "custom";
            final Conditions conditions = new Conditions(store.getInt(LEAD + step.id, 0),
                    store.getInt(VOICE_MODE + step.id, 0) != 0, store.getInt(GAIN + step.id, 0));
            final long minutes = store.getInt(TIME + step.id, 0);
            text.append(" (").append(profile).append(", ").append(conditions.describe()).append(", ")
                    .append(clock.format(new Date(minutes * 60000L))).append(')');
        }
        return text.toString();
    }
}
