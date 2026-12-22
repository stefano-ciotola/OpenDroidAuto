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
import it.smg.hu.projection.MicCheck;
import it.smg.libs.common.Log;

/**
 * The guided tests over the projection: the Prove tab of the statistics card.
 * One step at a time (TestGuide): what to do, the button that sets its
 * profile, what the step can run or change (the microphone test, the
 * Honda's voice mode, the microphone's gain), and the answers. The test is
 * done in CarPlay and answered here, without leaving the projection; an
 * answer is kept, saved with the statistics of that moment (TestReport), and
 * the next step comes up.
 *
 * One line under the step's text says what the driver cannot know
 * otherwise: that the Honda's microphone is blocked until the head unit
 * restarts, what the microphone test measured, how loud the microphone's
 * last opening by the phone was. On 17 December 2026 a whole evening of
 * tests was answered with a microphone that delivered silence and nothing
 * on the screen to say so.
 *
 * A profile set here may change a switch that is read only when Android Auto
 * starts. Until it is started again what is on the screen is not what the
 * switches say, so the answers give way to a note that says how to start it
 * again; the step is among the preferences and is here again afterwards.
 *
 * The panel takes every touch that falls on it (player_stats.xml), not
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
    static final int LAYOUT = R.layout.player_stats;
    /** The step shown, among the preferences: the projection is closed and opened again during a test session. */
    static final String STEP = "test_step";
    /** An answer stays lit this long before the next step comes up; taps on the answers are ignored meanwhile. */
    private static final long SHOW_ANSWER_MS = 700;
    /** How long "the microphone is in use" stays after a test that could not start. */
    private static final long REFUSED_MS = 4000;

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
    private final View actions_;
    private final TextView action_;
    private final TextView option1_;
    private final TextView option2_;
    private final TextView[] answers_ = new TextView[3];
    private final Handler handler_ = new Handler(Looper.getMainLooper());
    private long lockedUntil_;
    private boolean shown_;
    private boolean released_;
    /** What the microphone test is doing (MicCheck.Listener), DONE when none runs. */
    private int micState_ = MicCheck.Listener.DONE;
    /** What the microphone test of this screen found last; null before any, and once what it tested was changed. */
    private MicCheck.Result micResult_;
    /** Until when (uptime ms) the note says a test could not start; 0 when it could. */
    private long micRefusedUntil_;
    /** The note as drawn last: redrawn each second only when it changed. */
    private String noteShown_ = "";
    private int noteColorShown_;

    TestOverlay(Activity activity) {
        activity_ = activity;
        panel_ = activity.findViewById(R.id.statsTest);
        title_ = activity.findViewById(R.id.statsTestTitle);
        text_ = activity.findViewById(R.id.statsTestText);
        note_ = activity.findViewById(R.id.statsTestNote);
        prev_ = activity.findViewById(R.id.statsTestPrev);
        next_ = activity.findViewById(R.id.statsTestNext);
        set_ = activity.findViewById(R.id.statsTestSet);
        actions_ = activity.findViewById(R.id.statsTestActions);
        action_ = activity.findViewById(R.id.statsTestAction);
        option1_ = activity.findViewById(R.id.statsTestOption1);
        option2_ = activity.findViewById(R.id.statsTestOption2);
        answers_[0] = activity.findViewById(R.id.statsTestAnswer0);
        answers_[1] = activity.findViewById(R.id.statsTestAnswer1);
        answers_[2] = activity.findViewById(R.id.statsTestAnswer2);

        prev_.setText("<");
        next_.setText(">");
        prev_.setOnClickListener(v -> guarded(() -> move(-1)));
        next_.setOnClickListener(v -> guarded(() -> move(1)));
        set_.setOnClickListener(v -> guarded(this::setProfile));
        action_.setOnClickListener(v -> guarded(this::testMicrophone));
        option1_.setOnClickListener(v -> guarded(() -> {
            TestTexts.toggleVoiceMode(Settings.instance());
            // What was measured was measured with the other setting.
            micResult_ = null;
            render();
        }));
        option2_.setOnClickListener(v -> guarded(() -> {
            TestTexts.nextGain(Settings.instance());
            micResult_ = null;
            render();
        }));
        for (int i = 0; i < answers_.length; i++) {
            final int answer = i;
            answers_[i].setOnClickListener(v -> guarded(() -> answer(answer)));
        }
    }

    /**
     * Shows or hides the panel; drawn when it comes up and after each tap.
     * Called once a second while the card is open: what the microphone did
     * meanwhile shows without a tap.
     */
    void show(boolean visible) {
        if (visible == shown_) {
            if (visible) {
                guarded(this::renderNote);
            }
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

    @SuppressWarnings("deprecation")
    private void render() {
        final TestProfiles.Store store = store();
        final List<TestGuide.Step> steps = TestGuide.steps();
        final int index = index(store);
        final TestGuide.Step step = steps.get(index);
        final TestProfiles.Profile active = TestProfiles.active(store);
        // A profile set here that Android Auto has not started with yet.
        final boolean restart = TestProfiles.restartNeeded(store);

        title_.setText(activity_.getString(R.string.test_step_number, index + 1, steps.size(),
                activity_.getString(TestTexts.stepTitle(step.id))));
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

        if (step.kind == TestGuide.MIC_CHECK) {
            final boolean idle = micState_ == MicCheck.Listener.DONE;
            action_.setText(TestTexts.micCheckLabel(micState_));
            button(action_, false);
            action_.setTextColor(idle ? TEXT : TEXT_ON);
            option1_.setText(TestTexts.voiceModeText(activity_, Settings.instance()));
            button(option1_, false);
            option2_.setText(TestTexts.gainText(activity_, Settings.instance()));
            button(option2_, false);
            actions_.setVisibility(View.VISIBLE);
        } else {
            actions_.setVisibility(View.GONE);
        }

        renderNote();
        final int given = TestGuide.answer(store, step);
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

    /**
     * The line under the step's text, the first of these that applies:
     * Android Auto has to be started again; the microphone is blocked; what
     * the microphone test found; how the microphone's last opening went,
     * on the steps that ask about it; the tests are done.
     */
    private void renderNote() {
        final TestProfiles.Store store = store();
        final List<TestGuide.Step> steps = TestGuide.steps();
        final int index = index(store);
        final TestGuide.Step step = steps.get(index);
        String text = "";
        int color = TEXT_WAIT;
        if (it.smg.hu.projection.AudioGate.app().stuck()) {
            text = activity_.getString(R.string.test_audio_stuck);
        } else if (TestProfiles.restartNeeded(store)) {
            text = activity_.getString(R.string.test_restart_now);
        } else if (MicCheck.microphoneBlocked()) {
            text = activity_.getString(R.string.test_mic_blocked);
        } else if (step.kind == TestGuide.MIC_CHECK) {
            if (SystemClock.uptimeMillis() < micRefusedUntil_) {
                text = activity_.getString(R.string.test_mic_in_use);
            } else if (micResult_ != null && micState_ == MicCheck.Listener.DONE) {
                text = TestTexts.micCheckResult(activity_, micResult_);
                color = TestTexts.micCheckBad(micResult_) ? TEXT_WAIT : TEXT_ON;
            }
        } else if (!"siribox".equals(step.id) && !"scroll".equals(step.id)) {
            text = TestTexts.lastOpening(activity_);
            color = TestTexts.lastOpeningPoor() ? TEXT_WAIT : TEXT_ON;
        }
        if (text.isEmpty() && index == steps.size() - 1 && TestGuide.answer(store, step) >= 0) {
            // The last step answered: what is left to do is to save and send.
            text = activity_.getString(R.string.test_all_done, TestGuide.answered(store), steps.size());
            color = TEXT_ON;
        }
        if (text.equals(noteShown_) && color == noteColorShown_) {
            return;
        }
        noteShown_ = text;
        noteColorShown_ = color;
        if (text.isEmpty()) {
            note_.setVisibility(View.GONE);
        } else {
            note_.setText(text);
            note_.setTextColor(color);
            note_.setVisibility(View.VISIBLE);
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

    /** Records four seconds and plays them back; the button and the note follow it. */
    private void testMicrophone() {
        if (step(store()).kind != TestGuide.MIC_CHECK || micState_ != MicCheck.Listener.DONE) {
            return;
        }
        final boolean started = TestTexts.runMicCheck((state, result) -> handler_.post(() -> guarded(() -> {
            // From the test's thread.
            micState_ = state;
            if (state == MicCheck.Listener.DONE) {
                micResult_ = result;
            }
            if (shown_ && !released_) {
                render();
            }
        })));
        if (started) {
            micRefusedUntil_ = 0;
            micResult_ = null;
            // The listener says the rest; it cannot have said DONE yet, that comes through the handler.
            micState_ = TestTexts.MIC_OPENING;
        } else {
            // The phone has the microphone, or a test runs already: said for a while.
            micRefusedUntil_ = SystemClock.uptimeMillis() + REFUSED_MS;
        }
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
        final TestGuide.Conditions conditions = TestGuide.Conditions.of(store);
        TestGuide.answer(store, step, answer, System.currentTimeMillis(), active, conditions);
        if (Log.isInfo()) {
            Log.i(TAG, "test " + TestGuide.word(store, step) + ", profile " + (active != null ? active.id : "custom")
                    + ", " + conditions.describe());
        }
        // With the statistics of this moment: the microphone, how the last voices began, the decoder.
        TestReport.save(activity_, false);
        render();

        // The microphone test not passed: the step stays, to try the other voice mode or a gain.
        final boolean again = step.kind == TestGuide.MIC_CHECK && answer != 0;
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
