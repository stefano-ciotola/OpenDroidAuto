package it.smg.hu.ui.settings;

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
import it.smg.hu.manager.HondaConnectManager;
import it.smg.hu.projection.VoiceChannelTest;
import it.smg.hu.ui.TestReport;
import it.smg.hu.ui.Ui;
import it.smg.libs.common.Log;

/**
 * Prove: what a test in the car needs, in one place.
 *
 * At the top the profiles (TestProfiles): one tap sets every switch a test
 * depends on, so each test starts from a known state. Then the guided steps
 * (TestGuide), in the order they are done: each sets its profile with a
 * button, says what to do, and takes the answer with another; the answers go
 * to a file with the statistics of that moment (TestReport). Below, the
 * switches themselves, the logs and the statistics, for whoever wants a
 * combination of their own.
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
    private View leadInRow_;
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

        // The silence before the voice goes under the beeps that tell its
        // value. In the layout from now, so it is styled with the rest;
        // renderSteps() puts it in its place.
        leadInRow_ = inflater.inflate(R.layout.test_leadin_row, steps_, false);
        steps_.addView(leadInRow_);
        Spinner voiceLeadIn = leadInRow_.findViewById(R.id.voice_lead_in);
        initSpinner(voiceLeadIn, R.array.voice_lead_in_labels, R.array.voice_lead_in_values, settings.audio, Settings.Audio.VOICE_LEAD_IN, Settings.Audio.VOICE_LEAD_IN_DEFAULT_VALUE);

        bindSwitches(view);

        view.findViewById(R.id.test_save).setOnClickListener(v -> TestReport.save(v.getContext(), true));
        view.findViewById(R.id.test_clear).setOnClickListener(v -> {
            TestGuide.clear(store_);
            if (Log.isInfo()) Log.i(TAG, "test answers cleared");
            renderSteps();
        });
        view.findViewById(R.id.systemExport).setOnClickListener(v -> startSystemExport());

        return view;
    }

    @Override
    public void onViewCreated(View view, Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        palette_ = Ui.palette(requireContext());
        styleQuiet((Button) view.findViewById(R.id.test_save));
        styleQuiet((Button) view.findViewById(R.id.test_clear));
        styleQuiet((Button) view.findViewById(R.id.systemExport));
        renderProfiles();
        renderSteps();
    }

    /** The switches the profiles set, each bound to its preference; a change redraws the profiles. */
    private void bindSwitches(View view) {
        // The Honda's own voice mode for the microphone (also in Audio), read at each opening.
        CheckBox enableHondaMicVr = view.findViewById(R.id.enable_hondamicvr);
        initCheckBox(enableHondaMicVr, settings.advanced, Settings.Advanced.ADVANCED_ENABLE_HONDA_MIC_VR, Settings.Advanced.ADVANCED_ENABLE_HONDA_MIC_VR_DEFAULT_VALUE, changed_);

        // Read at each request to open or close the microphone.
        CheckBox micAnswerFirst = view.findViewById(R.id.mic_answer_first);
        initCheckBox(micAnswerFirst, settings.audio, Settings.Audio.MIC_ANSWER_FIRST, Settings.Audio.MIC_ANSWER_FIRST_DEFAULT_VALUE, changed_);

        // Read when Android Auto starts.
        CheckBox matchAudioFocus = view.findViewById(R.id.match_audio_focus);
        initCheckBox(matchAudioFocus, settings.car, Settings.Car.CAR_SETTINGS_MATCH_AUDIO_FOCUS, Settings.Car.CAR_SETTINGS_MATCH_AUDIO_FOCUS_DEFAULT_VALUE, changed_);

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
        // Before the switches change: "Uso normale" turns the log off.
        if (Log.isInfo()) Log.i(TAG, "test profile " + profile.id);
        restartPending_ = TestProfiles.apply(store_, profile);
        Log.reload();
        Log.setLogLevel(settings.advanced.logLevel());
        Log.setLogProtocol(settings.advanced.logProtocol());
        binding_ = true;
        try {
            bindSwitches(root_);
        } finally {
            binding_ = false;
        }
        renderProfiles();
        renderSteps();
    }

    /** How many profiles go in the first row of buttons; the others in the second. */
    private static final int PROFILES_FIRST_ROW = 5;

    /**
     * The profiles as two rows of buttons, the one that is on filled with the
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
            final Button choice = button(context, getString(profileName(profile.id)), profile == active);
            choice.setOnClickListener(v -> choose(profile));
            line.addView(choice);
        }

        if (active == null) {
            note_.setText(R.string.test_profile_custom);
            note_.setTextColor(p.muted);
            return;
        }
        final SpannableStringBuilder text = new SpannableStringBuilder(getString(R.string.test_profile_active,
                getString(profileName(active.id)), getString(profileAbout(active.id))));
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

            card.addView(label(context, number + " \u00B7 " + getString(stepTitle(step.id)), 17, p.text, true, 0));
            card.addView(label(context, getString(stepText(step.id)), 15, p.body, false, 4));

            final LinearLayout actions = row(context);
            if (step.profile != null) {
                final TestProfiles.Profile needed = TestProfiles.byId(step.profile);
                final String name = getString(profileName(step.profile));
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
            if (step.kind != TestGuide.PLAIN) {
                final Button beep = button(context, getString(R.string.test_beep), false);
                beep.setOnClickListener(v -> playVoiceTest(
                        step.kind == TestGuide.BEEP_LEAD ? settings.audio.voiceLeadInMs() : 0));
                actions.addView(beep);
            }
            if (actions.getChildCount() > 0) {
                card.addView(actions);
            }

            final int given = TestGuide.answer(store_, step);
            final LinearLayout answers = row(context);
            for (int i = 0; i < step.answers(); i++) {
                final int answer = i;
                final Button choice = button(context, answerText(step, i), i == given);
                choice.setOnClickListener(v -> answer(step, answer));
                answers.addView(choice);
            }
            card.addView(answers);

            steps_.addView(card, cardParams);
            if (step.kind == TestGuide.BEEP_LEAD) {
                steps_.addView(leadInRow_);
            }
        }
    }

    /** An answer tapped: kept with its time and profile, or taken back when it was the one already given. */
    private void answer(TestGuide.Step step, int answer) {
        final TestProfiles.Profile active = TestProfiles.active(store_);
        if (TestGuide.answer(store_, step) == answer) {
            TestGuide.forget(store_, step);
        } else {
            TestGuide.answer(store_, step, answer, System.currentTimeMillis(), active);
        }
        if (Log.isInfo()) {
            Log.i(TAG, "test " + TestGuide.word(store_, step) + ", profile " + (active != null ? active.id : "custom"));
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

    private static int profileName(String id) {
        if (TestProfiles.ANSWER.equals(id)) return R.string.test_profile_answer;
        if (TestProfiles.FOCUS.equals(id)) return R.string.test_profile_focus;
        if (TestProfiles.BOTH.equals(id)) return R.string.test_profile_both;
        if (TestProfiles.VIDEO.equals(id)) return R.string.test_profile_video;
        if (TestProfiles.ECHO.equals(id)) return R.string.test_profile_echo;
        if (TestProfiles.NORMAL.equals(id)) return R.string.test_profile_normal;
        return R.string.test_profile_base;
    }

    private static int profileAbout(String id) {
        if (TestProfiles.ANSWER.equals(id)) return R.string.test_profile_answer_about;
        if (TestProfiles.FOCUS.equals(id)) return R.string.test_profile_focus_about;
        if (TestProfiles.BOTH.equals(id)) return R.string.test_profile_both_about;
        if (TestProfiles.VIDEO.equals(id)) return R.string.test_profile_video_about;
        if (TestProfiles.ECHO.equals(id)) return R.string.test_profile_echo_about;
        if (TestProfiles.NORMAL.equals(id)) return R.string.test_profile_normal_about;
        return R.string.test_profile_base_about;
    }

    private static int stepTitle(String id) {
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

    private static int stepText(String id) {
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
    private String answerText(TestGuide.Step step, int answer) {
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
        return getString(text);
    }

    // The beeps that tell how much of a sound's beginning the Honda loses
    // (VoiceChannelTest), on the stream the voice plays on.
    private void playVoiceTest(int leadInMs) {
        boolean hondaStreams = false;
        try {
            hondaStreams = Settings.instance().advanced.hondaIntegrationEnabled()
                    && HondaConnectManager.instance() != null && HondaConnectManager.instance().usesHondaStreams();
        } catch (RuntimeException e) {
            // Not on a Honda: the ordinary stream.
        }
        if (Log.isInfo()) Log.i(TAG, "beeps with " + leadInMs + " ms of silence");
        VoiceChannelTest.play(hondaStreams ? HondaConnectManager.AudioStreamType.ADA_INTERRUPT_NAVI
                : android.media.AudioManager.STREAM_MUSIC, leadInMs);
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
