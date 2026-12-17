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
 * answers to choose from. What was answered is kept with its time and the
 * profile that was active, so one file tells the whole session.
 *
 * The answers have plain words here ("whole", "cut"): they go to the log and
 * to the results file, the screen has its own texts for them.
 *
 * No Android classes: the answers live behind TestProfiles.Store.
 */
public final class TestGuide {

    /** An ordinary step: do something in CarPlay, then say what happened. */
    public static final int PLAIN = 0;
    /** The beeps on the voice's channel with no silence before them. */
    public static final int BEEP_PLAIN = 1;
    /** The same beeps after the silence chosen in the settings. */
    public static final int BEEP_LEAD = 2;

    static final String ANSWER = "test_answer_";
    static final String TIME = "test_time_";
    static final String WITH = "test_with_";
    /** The silence before the voice when the answer was given, ms. */
    static final String LEAD = "test_lead_";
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

    private static final List<Step> STEPS;

    static {
        final List<Step> steps = new ArrayList<>();
        steps.add(new Step("mic", TestProfiles.BASE, PLAIN, "ok", "fail"));
        steps.add(new Step("call", TestProfiles.BASE, PLAIN, "ok", "fail"));
        // With the same person still on the phone, and before the steps that
        // need Android Auto started again: its switch counts at once.
        steps.add(new Step("echo", TestProfiles.ECHO, PLAIN, "none", "echo", "bad"));
        steps.add(new Step("beep0", null, BEEP_PLAIN, "0", "1", "2", "3", "4"));
        steps.add(new Step("beep1", null, BEEP_LEAD, "0", "1", "2", "3", "4"));
        steps.add(new Step("siri0", TestProfiles.BASE, PLAIN, "whole", "cut"));
        steps.add(new Step("siriA", TestProfiles.ANSWER, PLAIN, "whole", "cut"));
        steps.add(new Step("siriB", TestProfiles.FOCUS, PLAIN, "whole", "cut"));
        steps.add(new Step("siriAB", TestProfiles.BOTH, PLAIN, "whole", "cut"));
        steps.add(new Step("nav", null, PLAIN, "whole", "cut"));
        steps.add(new Step("video", TestProfiles.VIDEO, PLAIN, "clean", "broken"));
        STEPS = Collections.unmodifiableList(steps);
    }

    private TestGuide() {
    }

    /** The steps, in the order they are done. */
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
     * it was given (null for none) and the silence before the voice then:
     * what was heard depends on all three.
     */
    public static void answer(TestProfiles.Store store, Step step, int answer, long nowMs,
                              TestProfiles.Profile active, int leadInMs) {
        if (answer < 0 || answer >= step.answers()) {
            return;
        }
        store.putInt(ANSWER + step.id, answer);
        store.putInt(TIME + step.id, (int) (nowMs / 60000L));
        final int with = TestProfiles.indexOf(active);
        store.putInt(WITH + step.id, with < 0 ? CUSTOM : with);
        store.putInt(LEAD + step.id, leadInMs(step, leadInMs));
    }

    /** The silence a step is heard with: none for the plain beeps, the chosen one for the rest. */
    public static int leadInMs(Step step, int chosenMs) {
        return step.kind == BEEP_PLAIN ? 0 : Math.max(0, chosenMs);
    }

    /** Takes one answer back. */
    public static void forget(TestProfiles.Store store, Step step) {
        store.putInt(ANSWER + step.id, -1);
    }

    /** Forgets every answer. */
    public static void clear(TestProfiles.Store store) {
        for (Step step : STEPS) {
            store.putInt(ANSWER + step.id, -1);
        }
    }

    /** How many steps have an answer. */
    public static int answered(TestProfiles.Store store) {
        int count = 0;
        for (Step step : STEPS) {
            if (answer(store, step) >= 0) {
                count++;
            }
        }
        return count;
    }

    /** One step as it goes in the log: "siriA=cut". */
    public static String word(TestProfiles.Store store, Step step) {
        return step.id + "=" + step.word(answer(store, step));
    }

    /**
     * The whole session, one step per line: "siriA=cut (answer, 600 ms,
     * 19:52)", the profile the answer was given with, the silence before the
     * voice then and its time; "siriB=-" for a step not done.
     */
    public static String summary(TestProfiles.Store store, TimeZone zone) {
        final SimpleDateFormat clock = new SimpleDateFormat("HH:mm", Locale.US);
        clock.setTimeZone(zone != null ? zone : TimeZone.getDefault());
        final StringBuilder text = new StringBuilder();
        for (Step step : STEPS) {
            if (text.length() > 0) {
                text.append('\n');
            }
            text.append(word(store, step));
            if (answer(store, step) < 0) {
                continue;
            }
            final int with = store.getInt(WITH + step.id, CUSTOM);
            final List<TestProfiles.Profile> profiles = TestProfiles.all();
            final String profile = with >= 0 && with < profiles.size() ? profiles.get(with).id : "custom";
            final long minutes = store.getInt(TIME + step.id, 0);
            text.append(" (").append(profile).append(", ").append(store.getInt(LEAD + step.id, 0)).append(" ms, ")
                    .append(clock.format(new Date(minutes * 60000L))).append(')');
        }
        return text.toString();
    }
}
