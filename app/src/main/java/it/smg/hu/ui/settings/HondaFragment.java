package it.smg.hu.ui.settings;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.Spinner;

import it.smg.hu.R;
import it.smg.hu.config.Settings;
import it.smg.hu.manager.HondaConnectManager;

/**
 * Honda Connect: the integration with the head unit (audio source, steering
 * wheel keys, the return to the projection, the i-MID) and the indexes it
 * uses, which only change for another model of head unit.
 */
public class HondaFragment extends BaseSettingsFragment {

    private static final String TAG = "HondaFragment";

    @Override
    public View onCreateView(LayoutInflater inflater, ViewGroup container, Bundle savedInstanceState) {
        View view = inflater.inflate(R.layout.honda_fragment, container, false);

        settings = Settings.instance();

        CheckBox enableHondaIntegration = view.findViewById(R.id.enable_hondaintegration);
        initCheckBox(enableHondaIntegration, settings.advanced, Settings.Advanced.ADVANCED_ENABLE_HONDA_INTEGRATION, Settings.Advanced.ADVANCED_ENABLE_HONDA_INTEGRATION_DEFAULT_VALUE, () -> {
            if (Settings.instance().advanced.hondaIntegrationEnabled()) {
                HondaConnectManager.init(getActivity().getApplicationContext());
            }
            return null;
        });

        CheckBox keepSource = view.findViewById(R.id.honda_keep_source);
        initCheckBox(keepSource, settings.advanced, Settings.Advanced.ADVANCED_HONDA_KEEP_SOURCE, Settings.Advanced.ADVANCED_HONDA_KEEP_SOURCE_DEFAULT_VALUE);

        CheckBox returnToProjection = view.findViewById(R.id.honda_return_to_projection);
        initCheckBox(returnToProjection, settings.advanced, Settings.Advanced.ADVANCED_HONDA_RETURN_TO_PROJECTION, Settings.Advanced.ADVANCED_HONDA_RETURN_TO_PROJECTION_DEFAULT_VALUE);

        CheckBox enableHondaiMid = view.findViewById(R.id.enable_hondaimid);
        initCheckBox(enableHondaiMid, settings.advanced, Settings.Advanced.ADVANCED_ENABLE_HONDA_IMID, Settings.Advanced.ADVANCED_ENABLE_HONDA_IMID_DEFAULT_VALUE);

        if (it.smg.hu.BuildConfig.DEBUG) {
            inflater.inflate(R.layout.honda_indexes, (ViewGroup) view, true);
            bindIndexes(view);
        }
        return view;
    }

    private void bindIndexes(View view) {
        CheckBox blockBtVoice = view.findViewById(R.id.honda_block_bt_voice);
        initCheckBox(blockBtVoice, settings.advanced, Settings.Advanced.ADVANCED_HONDA_BLOCK_BT_VOICE, Settings.Advanced.ADVANCED_HONDA_BLOCK_BT_VOICE_DEFAULT_VALUE);

        Spinner swMode = view.findViewById(R.id.sw_mode);
        initSpinner(swMode, R.array.swmode, R.array.swmode, settings.advanced, Settings.Advanced.ADVANCED_SW_MODE, Settings.Advanced.ADVANCED_SW_MODE_DEFAULT_VALUE, () -> {
            EditText swIdx =  view.findViewById(R.id.steeringwheel_idx);
            switch (settings.advanced.swMode()){
                case HondaConnectManager.SWMode.SW_SERVICE:
                    swIdx.setEnabled(true);
                    break;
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
    }

    @Override
    protected String tag() {
        return TAG;
    }
}
