package it.smg.hu.ui.settings;

import it.smg.hu.config.DriveTrace;

import android.content.Context;
import android.graphics.Typeface;
import android.os.Bundle;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.text.style.StyleSpan;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Spinner;
import android.widget.TextView;

import java.util.List;
import java.util.concurrent.Callable;

import it.smg.hu.R;
import it.smg.hu.config.Settings;
import it.smg.hu.config.TestGuide;
import it.smg.hu.config.TestProfiles;
import it.smg.hu.projection.MicCheck;
import it.smg.hu.ui.TestReport;
import it.smg.hu.ui.TestTexts;
import it.smg.hu.ui.Ui;
import it.smg.libs.common.Log;

/**
 * Prove: what a test in the car needs, in one place.
 *
 * At the top the profiles (TestProfiles): one tap sets every switch a test
 * depends on, so each test starts from a known state. Then the guided steps
 * (TestGuide), in the order they are done: each sets its profile with a
 * button, says what to do, and takes the answer with another; the answers go
 * to a file with the statistics of that moment (TestReport). The first step
 * tests the microphone by itself (MicCheck): it records, plays back and
 * says how loud it was, with the Honda's voice mode and the gain to compare
 * beside it. Below, the switches themselves, the logs and the statistics,
 * for whoever wants a combination of their own.
 *
 * The profiles and the steps are built in code after the base class has
 * styled the layout, so nothing here is restyled behind its back.
 */
public class TestFragment extends BaseSettingsFragment {

    private static final String TAG = "TestFragment";

    private TestProfiles.Store store_;
    private Ui.Palette palette_;
    private View root_;
    private LinearLayout profiles_;
    private LinearLayout steps_;
    private TextView note_;
    /** What the microphone test is doing (MicCheck.Listener) and what it found last. */
    private int micState_ = MicCheck.Listener.DONE;
    private MicCheck.Result micResult_;
    private boolean micRefused_;
    private final android.os.Handler main_ = new android.os.Handler(android.os.Looper.getMainLooper());
    /** The profile chosen last changed a switch that is read only when Android Auto starts. */
    private boolean restartPending_;
    /** The switches are being set from a profile: their listeners do not redraw one by one. */
    private boolean binding_;

    private final Callable<Void> changed_ = () -> {
        onSwitchChanged();
        return null;
    };

    @Override
    public View onCreateView(LayoutInflater inflater, ViewGroup container, Bundle savedInstanceState) {
        View view = inflater.inflate(R.layout.test_fragment, container, false);

        settings = Settings.instance();
        store_ = settings.testStore();
        root_ = view;
        profiles_ = view.findViewById(R.id.test_profiles);
        steps_ = view.findViewById(R.id.test_steps);
        note_ = view.findViewById(R.id.test_profile_note);

        bindSwitches(view);
        CheckBox recovery = view.findViewById(R.id.voice_recovery);
        initCheckBox(recovery, settings.advanced, Settings.Advanced.ROAD_VOICE_RECOVERY, true);
        CheckBox drive = view.findViewById(R.id.drive_log);
        initCheckBox(drive, settings.advanced, DriveTrace.KEY, true, () -> {
            DriveTrace.configure(drive.isChecked());
            return null;
        });

        view.findViewById(R.id.test_save).setOnClickListener(v -> TestReport.save(v.getContext(), true));
        view.findViewById(R.id.test_clear).setOnClickListener(v -> {
            TestGuide.clear(store_);
            if (Log.isInfo()) Log.i(TAG, "test answers cleared");
            renderSteps();
        });
        view.findViewById(R.id.systemExport).setOnClickListener(v -> startSystemExport());
        view.findViewById(R.id.test_unmute).setOnClickListener(v -> unmuteDriverSpeaker());

        return view;
    }

    /**
     * Sends the Honda the "voice over" that puts the music back on the
     * driver's speaker (Interruptions.unmuteNow), off the main thread: the
     * service is waited for. What came of it is written under the button.
     */
    private void unmuteDriverSpeaker() {
        final View root = root_;
        if (root == null) {
            return;
        }
        final Button button = root.findViewById(R.id.test_unmute);
        final TextView note = root.findViewById(R.id.test_unmute_note);
        button.setEnabled(false);
        note.setVisibility(View.VISIBLE);
        note.setText(R.string.test_unmute_sending);
        final Thread sending = new Thread(() -> {
            int result;
            try {
                result = it.smg.hu.manager.Interruptions.unmuteNow();
            } catch (Throwable e) {
                Log.e(TAG, "unmute failed", e);
                result = it.smg.hu.manager.HondaInterruptSound.FAILED;
            }
            final int text = result == it.smg.hu.manager.HondaInterruptSound.SENT ? R.string.test_unmute_sent
                    : result == it.smg.hu.manager.HondaInterruptSound.NO_SERVICE ? R.string.test_unmute_no_service
                    : R.string.test_unmute_failed;
            if (Log.isInfo()) Log.i(TAG, "driver speaker unmute asked by hand: result " + result);
            main_.post(() -> {
                if (root_ != root || !isAdded()) {
                    return;
                }
                note.setText(text);
                button.setEnabled(true);
            });
        }, "ODA-unmute");
        sending.setDaemon(true);
        sending.start();
        // A service that never answers must not leave the button dead.
        main_.postDelayed(() -> {
            if (root_ == root && isAdded() && !button.isEnabled()) {
                note.setText(R.string.test_unmute_failed);
                button.setEnabled(true);
            }
        }, 5000);
    }

    @Override
    public void onViewCreated(View view, Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        palette_ = Ui.palette(requireContext());
        styleQuiet((Button) view.findViewById(R.id.test_save));
        styleQuiet((Button) view.findViewById(R.id.test_clear));
        styleQuiet((Button) view.findViewById(R.id.systemExport));
        styleQuiet((Button) view.findViewById(R.id.test_unmute));
        renderProfiles();
        renderSteps();
    }

    private final Runnable driveStatus_ = new Runnable() {
        @Override public void run() {
            if (getView() == null) return;
            TextView status = getView().findViewById(R.id.drive_status);
            String file = DriveTrace.written();
            if (!DriveTrace.enabled()) status.setText(R.string.drive_disabled);
            else if (file == null) status.setText(R.string.drive_waiting);
            else status.setText(getString(R.string.drive_written, file));
            main_.postDelayed(this, 2000L);
        }
    };

    @Override public void onResume() {
        super.onResume();
        DriveTrace.event("test settings opened");
        driveStatus_.run();
    }

    @Override public void onPause() {
        main_.removeCallbacks(driveStatus_);
        super.onPause();
    }

    /** The switches the profiles set, each bound to its preference; a change redraws the profiles. */
    private void bindSwitches(View view) {
        // The Honda's own voice mode for the microphone (also in Audio), read at each opening.
        CheckBox enableHondaMicVr = view.findViewById(R.id.enable_hondamicvr);
        initCheckBox(enableHondaMicVr, settings.advanced, Settings.Advanced.ADVANCED_ENABLE_HONDA_MIC_VR, Settings.Advanced.ADVANCED_ENABLE_HONDA_MIC_VR_DEFAULT_VALUE, changed_);

        // Read when the decoder starts: from the next Android Auto start.
        CheckBox showAtOnce = view.findViewById(R.id.videoShowAtOnce);
        initCheckBox(showAtOnce, settings.video, Settings.Video.VIDEO_DECODER_SHOW_AT_ONCE, Settings.Video.VIDEO_DECODER_SHOW_AT_ONCE_DEFAULT_VALUE, changed_);

        // Read at each opening of the microphone: from the next Siri or call.
        CheckBox micEchoCancel = view.findViewById(R.id.mic_echo_cancel);
        initCheckBox(micEchoCancel, settings.audio, Settings.Audio.MIC_ECHO_CANCEL, Settings.Audio.MIC_ECHO_CANCEL_DEFAULT_VALUE, changed_);

        CheckBox micFastCapture = view.findViewById(R.id.mic_fast_capture);
        initCheckBox(micFastCapture, settings.audio, Settings.Audio.MIC_FAST_CAPTURE, Settings.Audio.MIC_FAST_CAPTURE_DEFAULT_VALUE, changed_);

        Spinner micChannel = view.findViewById(R.id.mic_channel);
        initSpinner(micChannel, R.array.mic_channel_labels, R.array.mic_channel_values, settings.audio, Settings.Audio.MIC_CHANNEL, Settings.Audio.MIC_CHANNEL_DEFAULT_VALUE, changed_);

        // The statistics, read when a session starts.
        CheckBox statsOverlay = view.findViewById(R.id.videoStatsOverlay);
        initCheckBox(statsOverlay, settings.video, Settings.Video.VIDEO_STATS_OVERLAY, Settings.Video.VIDEO_STATS_OVERLAY_DEFAULT_VALUE, changed_);

        CheckBox enableDebug = view.findViewById(R.id.enable_debug);
        initCheckBox(enableDebug, settings.advanced, Settings.Advanced.ADVANCED_ENABLED_DEBUG, Settings.Advanced.ADVANCED_ENABLED_DEBUG_DEFAULT_VALUE, () -> {
            Log.reload();
            onSwitchChanged();
            return null;
        });

        EditText logDir = view.findViewById(R.id.log_dir);
        initEditText(logDir, settings.advanced, Settings.Advanced.ADVANCED_LOG_DIR, Settings.Advanced.ADVANCED_LOG_DIR_DEFAULT_VALUE, () -> {
            Log.reload();
            return null;
        });

        Spinner logLevel = view.findViewById(R.id.loglevel);
        initSpinner(logLevel, R.array.loglevel_labels, R.array.loglevel_values, settings.advanced, Settings.Advanced.ADVANCED_LOG_LEVEL, Settings.Advanced.ADVANCED_LOG_LEVEL_DEFAULT_VALUE, () -> {
            Log.setLogLevel(settings.advanced.logLevel());
            onSwitchChanged();
            return null;
        });

        CheckBox logProtocol = view.findViewById(R.id.logProtocol);
        initCheckBox(logProtocol, settings.advanced, Settings.Advanced.ADVANCED_LOG_PROTOCOL, Settings.Advanced.ADVANCED_LOG_PROTOCOL_DEFAULT_VALUE, () -> {
            Log.setLogProtocol(settings.advanced.logProtocol());
            onSwitchChanged();
            return null;
        });
    }

    /** A switch moved by hand: another profile may be the active one now, or none. */
    private void onSwitchChanged() {
        if (binding_ || palette_ == null) {
            return;
        }
        renderProfiles();
        renderSteps();
    }

    /** One tap: every switch of the profile, then the screen as it is now. */
    private void choose(TestProfiles.Profile profile) {
        if (profile == null) {
            return;
        }
        restartPending_ = TestTexts.applyProfile(settings, profile);
        redraw();
    }

    /** The switches read again from the preferences, then the profiles and the steps as they are now. */
    private void redraw() {
        if (root_ == null || palette_ == null) {
            return;
        }
        binding_ = true;
        try {
            bindSwitches(root_);
        } finally {
            binding_ = false;
        }
        renderProfiles();
        renderSteps();
    }

    /** Four seconds recorded and played back; the step's button and its line follow the test. */
    private void testMicrophone() {
        if (micState_ != MicCheck.Listener.DONE) {
            return;
        }
        micRefused_ = !TestTexts.runMicCheck((state, result) -> main_.post(() -> {
            // From the test's thread.
            micState_ = state;
            if (state == MicCheck.Listener.DONE) {
                micResult_ = result;
            }
            try {
                if (isAdded()) {
                    renderSteps();
                }
            } catch (RuntimeException e) {
                Log.e(TAG, "microphone test", e);
            }
        }));
        micResult_ = null;
        if (!micRefused_) {
            // The listener says the rest; it cannot have said DONE yet, that comes through the handler.
            micState_ = TestTexts.MIC_OPENING;
        }
        renderSteps();
    }

    /** How many profiles go in the first row of buttons; more would go in a second. */
    private static final int PROFILES_FIRST_ROW = 5;

    /**
     * The profiles as a row of buttons, the one that is on filled with the
     * accent; under them what it sets and, when part of it waits for the
     * next start of Android Auto, the reminder to start it again.
     */
    private void renderProfiles() {
        final Context context = getContext();
        if (context == null || palette_ == null) {
            return;
        }
        final Ui.Palette p = palette_;
        final TestProfiles.Profile active = TestProfiles.active(store_);
        profiles_.removeAllViews();
        profiles_.setPadding(dp(14), dp(4), dp(6), dp(14));
        final List<TestProfiles.Profile> all = TestProfiles.all();
        LinearLayout line = null;
        for (int i = 0; i < all.size(); i++) {
            final TestProfiles.Profile profile = all.get(i);
            if (i == 0 || i == PROFILES_FIRST_ROW) {
                line = row(context);
                profiles_.addView(line);
            }
            final Button choice = button(context, getString(TestTexts.profileName(profile.id)), profile == active);
            choice.setOnClickListener(v -> choose(profile));
            line.addView(choice);
        }

        if (active == null) {
            note_.setText(R.string.test_profile_custom);
            note_.setTextColor(p.muted);
            return;
        }
        final SpannableStringBuilder text = new SpannableStringBuilder(getString(R.string.test_profile_active,
                getString(TestTexts.profileName(active.id)), getString(TestTexts.profileAbout(active.id))));
        if (restartPending_) {
            text.append('\n');
            final int from = text.length();
            text.append(getString(R.string.test_profile_restart));
            text.setSpan(new ForegroundColorSpan(p.waiting), from, text.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            text.setSpan(new StyleSpan(Typeface.BOLD), from, text.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        note_.setText(text);
        note_.setTextColor(p.body);
    }

    @SuppressWarnings("deprecation")
    private void renderSteps() {
        final Context context = getContext();
        if (context == null || palette_ == null) {
            return;
        }
        final Ui.Palette p = palette_;
        final TestProfiles.Profile active = TestProfiles.active(store_);
        steps_.removeAllViews();
        int number = 0;
        for (final TestGuide.Step step : TestGuide.steps()) {
            number++;
            final LinearLayout card = new LinearLayout(context);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setBackgroundDrawable(Ui.rounded(context, p.surface, 14, p.hairline));
            card.setPadding(dp(16), dp(12), dp(16), dp(14));
            final LinearLayout.LayoutParams cardParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            cardParams.bottomMargin = dp(8);

            card.addView(label(context, number + " \u00B7 " + getString(TestTexts.stepTitle(step.id)), 17, p.text, true, 0));
            card.addView(label(context, getString(TestTexts.stepText(step.id)), 15, p.body, false, 4));

            final LinearLayout actions = row(context);
            if (step.profile != null) {
                final TestProfiles.Profile needed = TestProfiles.byId(step.profile);
                final String name = getString(TestTexts.profileName(step.profile));
                if (needed != null && needed == active) {
                    final TextView on = label(context, getString(R.string.test_prepared, name), 15, p.accent, true, 0);
                    final LinearLayout.LayoutParams onParams = new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT, dp(42));
                    onParams.rightMargin = dp(14);
                    on.setLayoutParams(onParams);
                    on.setGravity(Gravity.CENTER_VERTICAL);
                    actions.addView(on);
                } else {
                    final Button set = button(context, getString(R.string.test_prepare, name), false);
                    set.setOnClickListener(v -> choose(needed));
                    actions.addView(set);
                }
            }
            if (actions.getChildCount() > 0) {
                card.addView(actions);
            }
            if (step.kind == TestGuide.MIC_CHECK) {
                // What the test found, or why it cannot be had.
                String found = "";
                boolean bad = false;
                if (MicCheck.microphoneBlocked()) {
                    found = getString(R.string.test_mic_blocked);
                    bad = true;
                } else if (micRefused_) {
                    found = getString(R.string.test_mic_in_use);
                    bad = true;
                } else if (micResult_ != null && micState_ == MicCheck.Listener.DONE) {
                    found = TestTexts.micCheckResult(context, micResult_);
                    bad = TestTexts.micCheckBad(micResult_);
                }
                if (!found.isEmpty()) {
                    card.addView(label(context, found, 15, bad ? p.waiting : p.accent, true, 8));
                }
                final LinearLayout test = row(context);
                final Button run = button(context, getString(TestTexts.micCheckLabel(micState_)), false);
                run.setOnClickListener(v -> testMicrophone());
                test.addView(run);
                card.addView(test);
                // What the test compares, on a row of its own: the three do not fit side by side here.
                final LinearLayout options = row(context);
                final Button voiceMode = button(context, TestTexts.voiceModeText(context, settings), false);
                voiceMode.setOnClickListener(v -> {
                    TestTexts.toggleVoiceMode(settings);
                    // What was measured was measured with the other setting.
                    micResult_ = null;
                    redraw();
                });
                options.addView(voiceMode);
                final Button gain = button(context, TestTexts.gainText(context, settings), false);
                gain.setOnClickListener(v -> {
                    TestTexts.nextGain(settings);
                    micResult_ = null;
                    renderSteps();
                });
                options.addView(gain);
                card.addView(options);
            } else if (!"siribox".equals(step.id) && !"scroll".equals(step.id)) {
                // How the microphone's last opening by the phone went.
                final String last = TestTexts.lastOpening(context);
                if (!last.isEmpty()) {
                    card.addView(label(context, last, 15, TestTexts.lastOpeningPoor() ? p.waiting : p.accent, true, 8));
                }
            }

            final int given = TestGuide.answer(store_, step);
            final LinearLayout answers = row(context);
            for (int i = 0; i < step.answers(); i++) {
                final int answer = i;
                final Button choice = button(context, TestTexts.answerText(context, step, i), i == given);
                choice.setOnClickListener(v -> answer(step, answer));
                answers.addView(choice);
            }
            card.addView(answers);

            steps_.addView(card, cardParams);
        }
    }

    /** An answer tapped: kept with its time and profile, or taken back when it was the one already given. */
    private void answer(TestGuide.Step step, int answer) {
        final TestProfiles.Profile active = TestProfiles.active(store_);
        final TestGuide.Conditions conditions = TestGuide.Conditions.of(store_);
        if (TestGuide.answer(store_, step) == answer) {
            TestGuide.forget(store_, step);
        } else {
            TestGuide.answer(store_, step, answer, System.currentTimeMillis(), active, conditions);
        }
        if (Log.isInfo()) {
            Log.i(TAG, "test " + TestGuide.word(store_, step) + ", profile " + (active != null ? active.id : "custom")
                    + ", " + conditions.describe());
        }
        final Context context = getContext();
        if (context != null) {
            // With the statistics of this moment: how the last voices began, the microphone, the decoder.
            TestReport.save(context, false);
        }
        renderSteps();
    }

    private TextView label(Context context, String text, int sp, int color, boolean bold, int topMarginDp) {
        final TextView label = new TextView(context);
        label.setText(text);
        label.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        label.setTextColor(color);
        if (bold) {
            label.setTypeface(Typeface.DEFAULT_BOLD);
        }
        label.setLineSpacing(dp(2), 1f);
        final LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.topMargin = dp(topMarginDp);
        label.setLayoutParams(params);
        return label;
    }

    private LinearLayout row(Context context) {
        final LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        final LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.topMargin = dp(10);
        row.setLayoutParams(params);
        return row;
    }

    /** A button inside a step: inset like a field, or filled with the accent when it is the answer given. */
    @SuppressWarnings("deprecation")
    private Button button(Context context, String text, boolean selected) {
        final Ui.Palette p = palette_;
        final Button button = new Button(context);
        button.setText(text);
        button.setAllCaps(false);
        button.setSingleLine(true);
        button.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        button.setMinWidth(dp(60));
        button.setMinimumWidth(dp(60));
        button.setMinHeight(0);
        button.setMinimumHeight(0);
        button.setPadding(dp(16), 0, dp(16), 0);
        if (selected) {
            button.setBackgroundDrawable(Ui.rounded(context, p.accent, 10, 0));
            button.setTextColor(p.onAccent);
            button.setTypeface(Typeface.DEFAULT_BOLD);
        } else {
            final int inset = p.dark ? p.bg : p.rail;
            button.setBackgroundDrawable(Ui.pressable(Ui.rounded(context, inset, 10, p.hairline),
                    Ui.rounded(context, p.selected, 10, p.hairline)));
            button.setTextColor(p.text);
        }
        final LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(42));
        params.rightMargin = dp(8);
        button.setLayoutParams(params);
        return button;
    }

    /** A button of the layout, on the page itself. */
    @SuppressWarnings("deprecation")
    private void styleQuiet(Button button) {
        button.setAllCaps(false);
        button.setBackgroundDrawable(Ui.quietButton(requireContext(), palette_, 10));
        button.setTextColor(palette_.text);
    }

    // Copies the head unit's readable system files to the USB stick
    // (SystemExport) behind a progress dialog with a Stop button; the result
    // in a dialog.
    private void startSystemExport() {
        final android.app.Activity activity = getActivity();
        if (activity == null) {
            return;
        }
        if (it.smg.hu.ui.SystemExport.stickFolder() == null) {
            android.widget.Toast.makeText(activity, R.string.system_export_no_stick, android.widget.Toast.LENGTH_LONG).show();
            return;
        }
        final java.util.concurrent.atomic.AtomicBoolean stop = new java.util.concurrent.atomic.AtomicBoolean();
        final android.app.ProgressDialog progress = new android.app.ProgressDialog(activity);
        progress.setCancelable(false);
        progress.setIndeterminate(true);
        progress.setMessage(getString(R.string.system_export_progress, 0, 0));
        progress.setButton(android.content.DialogInterface.BUTTON_NEGATIVE, getString(R.string.system_export_stop),
                (dialog, which) -> stop.set(true));
        progress.show();
        final android.os.Handler main = new android.os.Handler(android.os.Looper.getMainLooper());
        new Thread(() -> it.smg.hu.ui.SystemExport.run(new it.smg.hu.ui.SystemExport.Listener() {
            @Override
            public void onProgress(int files, long bytes) {
                main.post(() -> progress.setMessage(activity.getString(R.string.system_export_progress,
                        files, (int) (bytes >> 20))));
            }

            @Override
            public void onDone(java.io.File folder, int files, long bytes, int skipped, String error) {
                main.post(() -> {
                    try {
                        progress.dismiss();
                    } catch (RuntimeException ignored) {
                    }
                    if (activity.isFinishing()) {
                        return;
                    }
                    final String message;
                    if (error == null) {
                        message = activity.getString(R.string.system_export_done, files, (int) (bytes >> 20),
                                folder.getAbsolutePath(), skipped);
                    } else if (it.smg.hu.ui.SystemExport.STOPPED.equals(error) && folder != null) {
                        message = activity.getString(R.string.system_export_stopped, files, (int) (bytes >> 20),
                                folder.getAbsolutePath());
                    } else {
                        message = activity.getString(R.string.system_export_failed, error);
                    }
                    new android.app.AlertDialog.Builder(activity)
                            .setMessage(message)
                            .setPositiveButton(android.R.string.ok, null)
                            .show();
                });
            }
        }, stop), "ODA-system-export").start();
    }

    @Override
    protected String tag() {
        return TAG;
    }
}
