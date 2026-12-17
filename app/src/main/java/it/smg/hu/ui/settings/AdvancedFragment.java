package it.smg.hu.ui.settings;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.Spinner;

import java.util.Scanner;

import it.smg.hu.R;
import it.smg.hu.config.Settings;
import it.smg.hu.manager.HondaConnectManager;
import it.smg.hu.projection.VoiceChannelTest;
import it.smg.libs.common.Log;

public class AdvancedFragment extends BaseSettingsFragment {

    private static final String TAG = "AdvancedFragment";

    @Override
    public View onCreateView(LayoutInflater inflater, ViewGroup container, Bundle savedInstanceState) {
        View view = inflater.inflate(R.layout.advanced_fragment, container, false);

        settings = Settings.instance();

        CheckBox enableDebug = view.findViewById(R.id.enable_debug);
        initCheckBox(enableDebug, settings.advanced, Settings.Advanced.ADVANCED_ENABLED_DEBUG, Settings.Advanced.ADVANCED_ENABLED_DEBUG_DEFAULT_VALUE, () -> {
            Log.reload();
            return null;
        });

        EditText logDir = view.findViewById(R.id.log_dir);
        initEditText(logDir, settings.advanced, Settings.Advanced.ADVANCED_LOG_DIR, Settings.Advanced.ADVANCED_LOG_DIR_DEFAULT_VALUE, () -> {
            Log.reload();
            return null;
        });

        CheckBox enableWifi = view.findViewById(R.id.enable_wifi);
        initCheckBox(enableWifi, settings.advanced, Settings.Advanced.ADVANCED_ENABLE_WIFI, Settings.Advanced.ADVANCED_ENABLE_WIFI_DEFAULT_VALUE);

        Spinner logLevel = view.findViewById(R.id.loglevel);
        initSpinner(logLevel, R.array.loglevel_labels, R.array.loglevel_values, settings.advanced, Settings.Advanced.ADVANCED_LOG_LEVEL, Settings.Advanced.ADVANCED_LOG_LEVEL_DEFAULT_VALUE, () -> {
            Log.setLogLevel(settings.advanced.logLevel());
            return null;
        });

        CheckBox logProtocol = view.findViewById(R.id.logProtocol);
        initCheckBox(logProtocol, settings.advanced, Settings.Advanced.ADVANCED_LOG_PROTOCOL, Settings.Advanced.ADVANCED_LOG_PROTOCOL_DEFAULT_VALUE, () -> {
            Log.setLogProtocol(settings.advanced.logProtocol());
            return null;
        });

        CheckBox enableHondaIntegration = view.findViewById(R.id.enable_hondaintegration);
        initCheckBox(enableHondaIntegration, settings.advanced, Settings.Advanced.ADVANCED_ENABLE_HONDA_INTEGRATION, Settings.Advanced.ADVANCED_ENABLE_HONDA_INTEGRATION_DEFAULT_VALUE, () -> {
            if (Settings.instance().advanced.hondaIntegrationEnabled()) {
                HondaConnectManager.init(getActivity().getApplicationContext());
            }
            return null;
        });

        CheckBox enableHondaMicVr = view.findViewById(R.id.enable_hondamicvr);
        initCheckBox(enableHondaMicVr, settings.advanced, Settings.Advanced.ADVANCED_ENABLE_HONDA_MIC_VR, Settings.Advanced.ADVANCED_ENABLE_HONDA_MIC_VR_DEFAULT_VALUE);

        CheckBox useBtMicVr = view.findViewById(R.id.enable_usebtmicvr);
        initCheckBox(useBtMicVr, settings.advanced, Settings.Advanced.ADVANCED_USE_BT_MIC_VR, Settings.Advanced.ADVANCED_USE_BT_MIC_VR_DEFAULT_VALUE);

        // Read at each opening of the microphone: a change counts from the next Siri or call.
        Spinner micSource = view.findViewById(R.id.mic_source);
        initSpinner(micSource, R.array.mic_source_labels, R.array.mic_source_values, settings.audio, Settings.Audio.MIC_SOURCE, Settings.Audio.MIC_SOURCE_DEFAULT_VALUE);

        // Read at each opening of the microphone too.
        CheckBox micFastCapture = view.findViewById(R.id.mic_fast_capture);
        initCheckBox(micFastCapture, settings.audio, Settings.Audio.MIC_FAST_CAPTURE, Settings.Audio.MIC_FAST_CAPTURE_DEFAULT_VALUE);

        Spinner micChannel = view.findViewById(R.id.mic_channel);
        initSpinner(micChannel, R.array.mic_channel_labels, R.array.mic_channel_values, settings.audio, Settings.Audio.MIC_CHANNEL, Settings.Audio.MIC_CHANNEL_DEFAULT_VALUE);

        CheckBox micEchoCancel = view.findViewById(R.id.mic_echo_cancel);
        initCheckBox(micEchoCancel, settings.audio, Settings.Audio.MIC_ECHO_CANCEL, Settings.Audio.MIC_ECHO_CANCEL_DEFAULT_VALUE);

        // Read at each request to open or close the microphone.
        CheckBox micAnswerFirst = view.findViewById(R.id.mic_answer_first);
        initCheckBox(micAnswerFirst, settings.audio, Settings.Audio.MIC_ANSWER_FIRST, Settings.Audio.MIC_ANSWER_FIRST_DEFAULT_VALUE);

        // Read when Android Auto starts.
        CheckBox matchAudioFocus = view.findViewById(R.id.match_audio_focus);
        initCheckBox(matchAudioFocus, settings.car, Settings.Car.CAR_SETTINGS_MATCH_AUDIO_FOCUS, Settings.Car.CAR_SETTINGS_MATCH_AUDIO_FOCUS_DEFAULT_VALUE);

        // Read at each sound: a change counts from the next one, no restart needed.
        Spinner voiceLeadIn = view.findViewById(R.id.voice_lead_in);
        initSpinner(voiceLeadIn, R.array.voice_lead_in_labels, R.array.voice_lead_in_values, settings.audio, Settings.Audio.VOICE_LEAD_IN, Settings.Audio.VOICE_LEAD_IN_DEFAULT_VALUE);

        // The beeps that tell how much of a sound's beginning the Honda loses
        // (VoiceChannelTest), on the stream the voice plays on: without any
        // silence before them, and with the one chosen above.
        view.findViewById(R.id.voice_test_plain).setOnClickListener(v -> playVoiceTest(0));
        view.findViewById(R.id.voice_test_lead).setOnClickListener(v -> playVoiceTest(settings.audio.voiceLeadInMs()));

        // Read at each sound; the steering wheel changes it too, while the voice speaks.
        Spinner voiceGain = view.findViewById(R.id.voice_gain);
        initSpinner(voiceGain, R.array.voice_gain_labels, R.array.voice_gain_values, settings.audio, Settings.Audio.VOICE_GAIN_DB, Settings.Audio.VOICE_GAIN_DB_DEFAULT_VALUE);

        // Read at each sound too.

        CheckBox enableHondaiMid = view.findViewById(R.id.enable_hondaimid);
        initCheckBox(enableHondaiMid, settings.advanced, Settings.Advanced.ADVANCED_ENABLE_HONDA_IMID, Settings.Advanced.ADVANCED_ENABLE_HONDA_IMID_DEFAULT_VALUE);

        CheckBox keepSource = view.findViewById(R.id.honda_keep_source);
        initCheckBox(keepSource, settings.advanced, Settings.Advanced.ADVANCED_HONDA_KEEP_SOURCE, Settings.Advanced.ADVANCED_HONDA_KEEP_SOURCE_DEFAULT_VALUE);

        CheckBox returnToProjection = view.findViewById(R.id.honda_return_to_projection);
        initCheckBox(returnToProjection, settings.advanced, Settings.Advanced.ADVANCED_HONDA_RETURN_TO_PROJECTION, Settings.Advanced.ADVANCED_HONDA_RETURN_TO_PROJECTION_DEFAULT_VALUE);

        CheckBox blockBtVoice = view.findViewById(R.id.honda_block_bt_voice);
        initCheckBox(blockBtVoice, settings.advanced, Settings.Advanced.ADVANCED_HONDA_BLOCK_BT_VOICE, Settings.Advanced.ADVANCED_HONDA_BLOCK_BT_VOICE_DEFAULT_VALUE);

        Spinner swMode = view.findViewById(R.id.sw_mode);
        initSpinner(swMode, R.array.swmode, R.array.swmode, settings.advanced, Settings.Advanced.ADVANCED_SW_MODE, Settings.Advanced.ADVANCED_SW_MODE_DEFAULT_VALUE, () -> {
            EditText swIdx =  view.findViewById(R.id.steeringwheel_idx);
            switch (settings.advanced.swMode()){
                case HondaConnectManager.SWMode.SW_SERVICE:
                    swIdx.setEnabled(true);
                    break;
//                case HondaConnectManager.SWMode.MODEMGR_KEY_CALLBACK:
//                    swIdx.setEnabled(false);
//                    break;
                default:
                    break;
            }

            return null;
        });

        EditText modeMgrAudioVideoIdx = view.findViewById(R.id.modemgraudiovideo_idx);
        initEditText(modeMgrAudioVideoIdx, settings.advanced, Settings.Advanced.ADVANCED_MODEMGRAUDIOVIDEO_IDX, Settings.Advanced.ADVANCED_MODEMGRAUDIOVIDEO_IDX_DEFAULT_VALUE);

        EditText modeMgrVideoIdx = view.findViewById(R.id.modemgrvideo_idx);
        initEditText(modeMgrVideoIdx, settings.advanced, Settings.Advanced.ADVANCED_MODEMGRVIDEO_IDX, Settings.Advanced.ADVANCED_MODEMGRVIDEO_IDX_DEFAULT_VALUE);

        EditText steeringWheelIdx = view.findViewById(R.id.steeringwheel_idx);
        initEditText(steeringWheelIdx, settings.advanced, Settings.Advanced.ADVANCED_SW_IDX, Settings.Advanced.ADVANCED_SW_IDX_DEFAULT_VALUE);

        return view;
    }

    private void playVoiceTest(int leadInMs) {
        boolean hondaStreams = false;
        try {
            hondaStreams = Settings.instance().advanced.hondaIntegrationEnabled()
                    && HondaConnectManager.instance() != null && HondaConnectManager.instance().usesHondaStreams();
        } catch (RuntimeException e) {
            // Not on a Honda: the ordinary stream.
        }
        VoiceChannelTest.play(hondaStreams ? HondaConnectManager.AudioStreamType.ADA_INTERRUPT_NAVI
                : android.media.AudioManager.STREAM_MUSIC, leadInMs);
    }

    @Override
    protected String tag() {
        return TAG;
    }
}
