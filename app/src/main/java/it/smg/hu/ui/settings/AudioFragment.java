package it.smg.hu.ui.settings;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CheckBox;
import android.widget.Spinner;

import it.smg.hu.R;
import it.smg.hu.config.Settings;

/** Everyday voice levels and call echo cancellation. Raw input tuning is debug-only. */
public class AudioFragment extends BaseSettingsFragment {

    private static final String TAG = "AudioFragment";

    @Override
    public View onCreateView(LayoutInflater inflater, ViewGroup container, Bundle savedInstanceState) {
        View view = inflater.inflate(R.layout.audio_fragment, container, false);

        settings = Settings.instance();

        // Read at each sound; the steering wheel changes it too, while the voice speaks.
        Spinner voiceGain = view.findViewById(R.id.voice_gain);
        initSpinner(voiceGain, R.array.voice_gain_labels, R.array.voice_gain_values, settings.audio, Settings.Audio.VOICE_GAIN_DB, Settings.Audio.VOICE_GAIN_DB_DEFAULT_VALUE);

        CheckBox echo = view.findViewById(R.id.call_echo);
        initCheckBox(echo, settings.audio, Settings.Audio.MIC_ECHO_CANCEL, Settings.Audio.MIC_ECHO_CANCEL_DEFAULT_VALUE);

        Spinner micGain = view.findViewById(R.id.mic_gain);
        initSpinner(micGain, R.array.mic_gain_labels, R.array.mic_gain_values, settings.audio, Settings.Audio.MIC_GAIN_DB, Settings.Audio.MIC_GAIN_DB_DEFAULT_VALUE);

        if (it.smg.hu.BuildConfig.DEBUG) {
            inflater.inflate(R.layout.audio_tuning, (ViewGroup) view, true);
            bindTuning(view);
        }
        return view;
    }

    private void bindTuning(View view) {
        // Read at each sound: a change counts from the next one, no restart needed.
        Spinner voiceLeadIn = view.findViewById(R.id.voice_lead_in);
        initSpinner(voiceLeadIn, R.array.voice_lead_in_labels, R.array.voice_lead_in_values, settings.audio, Settings.Audio.VOICE_LEAD_IN, Settings.Audio.VOICE_LEAD_IN_DEFAULT_VALUE);

        CheckBox enableHondaMicVr = view.findViewById(R.id.enable_hondamicvr);
        initCheckBox(enableHondaMicVr, settings.advanced, Settings.Advanced.ADVANCED_ENABLE_HONDA_MIC_VR, Settings.Advanced.ADVANCED_ENABLE_HONDA_MIC_VR_DEFAULT_VALUE);

        CheckBox useBtMicVr = view.findViewById(R.id.enable_usebtmicvr);
        initCheckBox(useBtMicVr, settings.advanced, Settings.Advanced.ADVANCED_USE_BT_MIC_VR, Settings.Advanced.ADVANCED_USE_BT_MIC_VR_DEFAULT_VALUE);

        // Read at each opening of the microphone: a change counts from the next Siri or call.
        Spinner micSource = view.findViewById(R.id.mic_source);
        initSpinner(micSource, R.array.mic_source_labels, R.array.mic_source_values, settings.audio, Settings.Audio.MIC_SOURCE, Settings.Audio.MIC_SOURCE_DEFAULT_VALUE);
    }

    @Override
    protected String tag() {
        return TAG;
    }
}
