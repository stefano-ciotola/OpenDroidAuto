package it.smg.hu.ui;

import android.app.Activity;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.View;
import android.widget.TextView;

import java.util.List;

import it.smg.hu.R;
import it.smg.hu.config.Settings;
import it.smg.hu.config.TestGuide;
import it.smg.hu.config.TestProfiles;
import it.smg.hu.projection.VoiceChannelTest;
import it.smg.libs.common.Log;

/**
 * The guided tests over the projection: the Prove tab of the statistics card.
 * One step at a time (TestGuide): what to do, the button that sets its
 * profile, the beeps where the step has them, and the answers. The test is
 * done in CarPlay and answered here, without leaving the projection; an
 * answer is kept, saved with the statistics of that moment (TestReport), and
 * the next step comes up.
 *
 * A profile set here may change a switch that is read only when Android Auto
 * starts. Until it is started again what is on the screen is not what the
 * switches say, so the answers give way to a note that says how to start it
 * again; the step is among the preferences and is here again afterwards.
 *
 * The panel takes every touch that falls on it (activity_player.xml), not
 * only those on its buttons: the card hides what CarPlay has underneath.
 *
 * The same steps, answers and profiles as the Prove section of the settings:
 * both read and write the preferences, nothing is kept here but the views.
 *
 * Everything that can fail is caught: this sits on the projection's screen,
 * which must go on whatever happens to a test.
 */
final class TestOverlay {

    private static final String TAG = "TestOverlay";

    /** The layout its views are in (PlayerActivity inflates it), named so tools/ui_ids_check.py checks them. */
    static final int LAYOUT = R.layout.activity_player;
    /** The step shown, among the preferences: the projection is closed and opened again during a test session. */
    static final String STEP = "test_step";
    /** An answer stays lit this long before the next step comes up; taps on the answers are ignored meanwhile. */
    private static final long SHOW_ANSWER_MS = 700;
    /** Every low beep heard: the answer that ends the search for the silence. */
    private static final int ALL_BEEPS = 4;

    private static final int FILL = 0x33FFFFFF;
    private static final int FILL_CHOSEN = 0xFF26C6DA;
    private static final int TEXT = 0xFFFFFFFF;
    private static final int TEXT_CHOSEN = 0xFF00363D;
    private static final int TEXT_ON = 0xFF80DEEA;
    private static final int TEXT_OFF = 0x66FFFFFF;
    private static final int TEXT_WAIT = 0xFFFFCC80;

    private final Activity activity_;
    private final View panel_;
    private final TextView title_;
    private final TextView text_;
    private final TextView note_;
    private final TextView prev_;
    private final TextView next_;
    private final TextView set_;
    private final TextView beep_;
    private final TextView lead_;
    private final TextView[] answers_ = new TextView[5];
    private final Handler handler_ = new Handler(Looper.getMainLooper());
    private long lockedUntil_;
    private boolean shown_;
    private boolean released_;
    /** What the beeps are doing (VoiceChannelTest.Listener), DONE when none are playing. */
    private int beepState_ = VoiceChannelTest.Listener.DONE;

    TestOverlay(Activity activity) {
        activity_ = activity;
        panel_ = activity.findViewById(R.id.statsTest);
        title_ = activity.findViewById(R.id.statsTestTitle);
        text_ = activity.findViewById(R.id.statsTestText);
        note_ = activity.findViewById(R.id.statsTestNote);
        prev_ = activity.findViewById(R.id.statsTestPrev);
        next_ = activity.findViewById(R.id.statsTestNext);
        set_ = activity.findViewById(R.id.statsTestSet);
        beep_ = activity.findViewById(R.id.statsTestBeep);
        lead_ = activity.findViewById(R.id.statsTestLead);
        answers_[0] = activity.findViewById(R.id.statsTestAnswer0);
        answers_[1] = activity.findViewById(R.id.statsTestAnswer1);
        answers_[2] = activity.findViewById(R.id.statsTestAnswer2);
        answers_[3] = activity.findViewById(R.id.statsTestAnswer3);
        answers_[4] = activity.findViewById(R.id.statsTestAnswer4);

        prev_.setText("<");
        next_.setText(">");
        prev_.setOnClickListener(v -> guarded(() -> move(-1)));
        next_.setOnClickListener(v -> guarded(() -> move(1)));
        set_.setOnClickListener(v -> guarded(this::setProfile));
        beep_.setOnClickListener(v -> guarded(this::beep));
        lead_.setOnClickListener(v -> guarded(this::nextLeadIn));
        for (int i = 0; i < answers_.length; i++) {
            final int answer = i;
            answers_[i].setOnClickListener(v -> guarded(() -> answer(answer)));
        }
    }

    /** Shows or hides the panel; drawn when it comes up, and after each tap. */
    void show(boolean visible) {
        if (visible == shown_) {
            return;
        }
        shown_ = visible;
        panel_.setVisibility(visible ? View.VISIBLE : View.GONE);
        if (visible) {
            guarded(this::render);
        }
    }

    /** With the projection's screen: nothing of a pending step is left behind. */
    void release() {
        released_ = true;
        handler_.removeCallbacksAndMessages(null);
    }

    /** Nothing a test does may take the projection down with it. */
    private void guarded(Runnable action) {
        try {
            action.run();
        } catch (RuntimeException e) {
            Log.e(TAG, "guided test", e);
        }
    }

    private static TestProfiles.Store store() {
        return Settings.instance().testStore();
    }

    private static int index(TestProfiles.Store store) {
        final int last = TestGuide.steps().size() - 1;
        return Math.max(0, Math.min(last, store.getInt(STEP, 0)));
    }

    private static TestGuide.Step step(TestProfiles.Store store) {
        return TestGuide.steps().get(index(store));
    }

    private static int leadInMs() {
        return Settings.instance().audio.voiceLeadInMs();
    }

    @SuppressWarnings("deprecation")
    private void render() {
        final TestProfiles.Store store = store();
        final List<TestGuide.Step> steps = TestGuide.steps();
        final int index = index(store);
        final TestGuide.Step step = steps.get(index);
        final TestProfiles.Profile active = TestProfiles.active(store);
        // A profile set here that Android Auto has not started with yet.
        final boolean restart = TestProfiles.restartNeeded(store);

        title_.setText((index + 1) + "/" + steps.size() + " \u00B7 " + activity_.getString(TestTexts.stepTitle(step.id)));
        text_.setText(TestTexts.stepText(step.id));

        button(prev_, false);
        button(next_, false);
        prev_.setTextColor(index > 0 ? TEXT : TEXT_OFF);
        next_.setTextColor(index < steps.size() - 1 ? TEXT : TEXT_OFF);

        if (step.profile == null) {
            set_.setVisibility(View.GONE);
        } else {
            final String name = activity_.getString(TestTexts.profileName(step.profile));
            final boolean on = TestProfiles.byId(step.profile) == active;
            set_.setText(activity_.getString(on ? R.string.test_prepared : R.string.test_prepare, name));
            if (on) {
                // Already set: a note, not a button.
                set_.setBackgroundDrawable(rounded(0x00000000));
                set_.setTextColor(TEXT_ON);
            } else {
                button(set_, false);
            }
            set_.setClickable(!on);
            set_.setVisibility(View.VISIBLE);
        }

        final boolean beeps = step.kind != TestGuide.PLAIN;
        beep_.setVisibility(beeps ? View.VISIBLE : View.GONE);
        if (beeps) {
            final boolean idle = beepState_ == VoiceChannelTest.Listener.DONE;
            beep_.setText(beepState_ == VoiceChannelTest.Listener.WAITING ? R.string.test_beep_waiting
                    : beepState_ == VoiceChannelTest.Listener.PLAYING ? R.string.test_beep_playing : R.string.test_beep);
            button(beep_, false);
            beep_.setTextColor(idle ? TEXT : TEXT_ON);
        }
        if (step.kind == TestGuide.BEEP_LEAD) {
            lead_.setText(activity_.getString(R.string.test_lead_value, leadInMs()));
            button(lead_, false);
            lead_.setVisibility(View.VISIBLE);
        } else {
            lead_.setVisibility(View.GONE);
        }

        final int given = TestGuide.answer(store, step);
        if (restart) {
            note_.setText(R.string.test_restart_now);
            note_.setTextColor(TEXT_WAIT);
            note_.setVisibility(View.VISIBLE);
        } else if (index == steps.size() - 1 && given >= 0) {
            // The last step answered: what is left to do is to save and send.
            note_.setText(activity_.getString(R.string.test_all_done, TestGuide.answered(store), steps.size()));
            note_.setTextColor(TEXT_ON);
            note_.setVisibility(View.VISIBLE);
        } else {
            note_.setVisibility(View.GONE);
        }
        for (int i = 0; i < answers_.length; i++) {
            if (!restart && i < step.answers()) {
                answers_[i].setText(TestTexts.answerText(activity_, step, i));
                button(answers_[i], i == given);
                answers_[i].setVisibility(View.VISIBLE);
            } else {
                answers_[i].setVisibility(View.GONE);
            }
        }
    }

    @SuppressWarnings("deprecation")
    private void button(TextView view, boolean chosen) {
        view.setBackgroundDrawable(rounded(chosen ? FILL_CHOSEN : FILL));
        view.setTextColor(chosen ? TEXT_CHOSEN : TEXT);
    }

    private GradientDrawable rounded(int color) {
        final GradientDrawable shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(10 * activity_.getResources().getDisplayMetrics().density);
        return shape;
    }

    private void move(int by) {
        final TestProfiles.Store store = store();
        final int last = TestGuide.steps().size() - 1;
        store.putInt(STEP, Math.max(0, Math.min(last, index(store) + by)));
        lockedUntil_ = 0;
        render();
    }

    private void setProfile() {
        final TestGuide.Step step = step(store());
        final TestProfiles.Profile profile = step.profile != null ? TestProfiles.byId(step.profile) : null;
        if (profile == null) {
            return;
        }
        // What has to be started again for it is told by the note (render).
        TestTexts.applyProfile(Settings.instance(), profile);
        render();
    }

    private void beep() {
        final TestGuide.Step step = step(store());
        if (step.kind == TestGuide.PLAIN) {
            return;
        }
        TestTexts.playBeeps(TestGuide.leadInMs(step, leadInMs()), state -> handler_.post(() -> guarded(() -> {
            // From the test's thread: the button says what the beeps are doing.
            beepState_ = state;
            if (shown_ && !released_) {
                render();
            }
        })));
    }

    /** The silence before the voice, one value on at each tap: it counts from the next sound. */
    private void nextLeadIn() {
        final int[] values = activity_.getResources().getIntArray(R.array.voice_lead_in_values);
        if (values.length == 0) {
            return;
        }
        final int now = leadInMs();
        int next = values[0];
        for (int i = 0; i < values.length; i++) {
            if (values[i] == now) {
                next = values[(i + 1) % values.length];
                break;
            }
        }
        Settings.instance().audio.set(Settings.Audio.VOICE_LEAD_IN, next);
        if (Log.isInfo()) Log.i(TAG, "silence before the voice " + next + " ms");
        render();
    }

    private void answer(int answer) {
        final long now = SystemClock.uptimeMillis();
        if (now < lockedUntil_) {
            return;
        }
        final TestProfiles.Store store = store();
        final int index = index(store);
        final TestGuide.Step step = TestGuide.steps().get(index);
        if (answer >= step.answers() || TestProfiles.restartNeeded(store)) {
            return;
        }
        if (TestGuide.answer(store, step) == answer) {
            // Tapped again: taken back, and the step stays.
            TestGuide.forget(store, step);
            if (Log.isInfo()) Log.i(TAG, "test " + step.id + " taken back");
            render();
            return;
        }
        final TestProfiles.Profile active = TestProfiles.active(store);
        final int leadInMs = leadInMs();
        TestGuide.answer(store, step, answer, System.currentTimeMillis(), active, leadInMs);
        if (Log.isInfo()) {
            Log.i(TAG, "test " + TestGuide.word(store, step) + ", profile " + (active != null ? active.id : "custom")
                    + ", silence " + TestGuide.leadInMs(step, leadInMs) + " ms");
        }
        // With the statistics of this moment: how the last voices began, the microphone, the decoder.
        TestReport.save(activity_, false);
        render();

        // The beeps after the silence, with one still missing: the step stays, for a longer silence.
        final boolean again = step.kind == TestGuide.BEEP_LEAD && answer < ALL_BEEPS;
        if (again || index >= TestGuide.steps().size() - 1) {
            return;
        }
        // The answer stays lit for a moment, then the next step comes up.
        lockedUntil_ = now + SHOW_ANSWER_MS;
        handler_.postDelayed(() -> guarded(() -> {
            final TestProfiles.Store later = store();
            if (!released_ && index(later) == index) {
                later.putInt(STEP, index + 1);
                if (shown_) {
                    render();
                }
            }
        }), SHOW_ANSWER_MS);
    }
}
