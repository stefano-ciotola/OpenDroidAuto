package it.smg.hu.ui.settings;

import android.content.Context;
import android.hardware.Sensor;
import android.hardware.SensorManager;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.Spinner;
import android.widget.Toast;

import java.util.concurrent.Callable;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import it.smg.hu.R;
import it.smg.hu.config.Settings;
import it.smg.libs.aasdk.projection.ISensor;

public class VideoFragment extends BaseSettingsFragment {

    private static final String TAG = "VideoFragment";

    @Override
    public View onCreateView(LayoutInflater inflater, ViewGroup container, Bundle savedInstanceState) {
        View view = inflater.inflate(R.layout.video_fragment, container, false);

        settings = Settings.instance();

        Spinner resolution = view.findViewById(R.id.video_resolution);
        initSpinner(resolution, R.array.video_resolution_labels, R.array.video_resolution_values, settings.video, Settings.Video.VIDEO_RESOLUTION, Settings.Video.VIDEO_RESOLUTION_DEFAULT_VALUE);

        Spinner fps = view.findViewById(R.id.video_fps);
        initSpinner(fps, R.array.video_fps_labels, R.array.video_fps_values, settings.video, Settings.Video.VIDEO_FPS, Settings.Video.VIDEO_FPS_DEFAULT_VALUE);

        EditText dpi = view.findViewById(R.id.video_dpi);
        initEditText(dpi, settings.video, Settings.Video.VIDEO_DPI, Settings.Video.VIDEO_DPI_DEFAULT_VALUE);

        EditText margin = view.findViewById(R.id.video_margin);
        initEditText(margin, settings.video, Settings.Video.VIDEO_MARGIN, Settings.Video.VIDEO_MARGIN_DEFAULT_VALUE, new Callable<Void>() {
            @Override
            public Void call() {
                String value = settings.video.margin();
                if (value == null || value.trim().isEmpty()) {
                    settings.video.margin(Settings.Video.VIDEO_MARGIN_DEFAULT_VALUE);
                    margin.setText(Settings.Video.VIDEO_MARGIN_DEFAULT_VALUE);
                } else {
                    Pattern pattern = Pattern.compile("\\d+,\\d+",  Pattern.CASE_INSENSITIVE);
                    Matcher m = pattern.matcher(value);
                    if (!m.matches()){
                        Toast.makeText(getContext(), R.string.video_settings_margin_error, Toast.LENGTH_SHORT).show();
                        settings.video.margin(Settings.Video.VIDEO_MARGIN_DEFAULT_VALUE);
                        margin.setText(Settings.Video.VIDEO_MARGIN_DEFAULT_VALUE);
                    }
                }
                return null;
            }
        });

        Spinner nightMode = view.findViewById(R.id.video_night_mode);
        initSpinner(nightMode, R.array.video_nightmode_labels, R.array.video_nightmode, settings.video, Settings.Video.VIDEO_NIGHT_MODE, Settings.Video.VIDEO_NIGHT_MODE_DEFAULT_VALUE, new Callable<Void>() {
            @Override
            public Void call() {
                String value = settings.video.nightMode();
                if (value.equalsIgnoreCase(ISensor.DEVICE)) {
                    if (!settings.advanced.hondaIntegrationEnabled()) {
                        SensorManager sensorManager = (SensorManager) getContext().getSystemService(Context.SENSOR_SERVICE);
                        Sensor lightSensor = sensorManager.getDefaultSensor(Sensor.TYPE_LIGHT);
                        if (lightSensor == null) {
                            Toast.makeText(getContext(), R.string.video_settings_light_sensor_missing, Toast.LENGTH_LONG).show();
                            settings.video.nightMode(ISensor.TIME_GPS);

                            String[] elements = getContext().getResources().getStringArray(R.array.video_nightmode);
                            for (int i = 0; i < elements.length; i++) {
                                String e = elements[i];
                                if (ISensor.TIME_GPS.equalsIgnoreCase(e)) {
                                    nightMode.setSelection(i);
                                    break;
                                }
                            }

                        }
                    }
                }
                return null;
            }
        });

//        Spinner source = view.findViewById(R.id.audio_micSource);
//        initSpinner(source, R.array.mic_source_labels, R.array.mic_source_values, settings.audio, Settings.Audio.MIC_SOURCE, Settings.Audio.MIC_SOURCE_DEFAULT_VALUE);

        CheckBox showMediaNotification = view.findViewById(R.id.showMediaNotification);
        initCheckBox(showMediaNotification, settings.video, Settings.Video.VIDEO_SHOW_MEDIA_NOTIFICATION, Settings.Video.VIDEO_SHOW_MEDIA_NOTIFICATION_DEFAULT_VALUE);

        CheckBox showNavigationNotification = view.findViewById(R.id.showNavigationNotification);
        initCheckBox(showNavigationNotification, settings.video, Settings.Video.VIDEO_SHOW_NAVIGATION_NOTIFICATION, Settings.Video.VIDEO_SHOW_NAVIGATION_NOTIFICATION_DEFAULT_VALUE);

        CheckBox showAppBadge = view.findViewById(R.id.showAppBadge);
        initCheckBox(showAppBadge, settings.video, Settings.Video.VIDEO_SHOW_APP_BADGE, Settings.Video.VIDEO_SHOW_APP_BADGE_DEFAULT_VALUE);

        CheckBox showStartPopup = view.findViewById(R.id.showStartPopup);
        initCheckBox(showStartPopup, settings.video, Settings.Video.VIDEO_SHOW_START_POPUP, Settings.Video.VIDEO_SHOW_START_POPUP_DEFAULT_VALUE);

        // Diagnostics and experimental decoder options, read when a session starts.
        CheckBox statsOverlay = view.findViewById(R.id.videoStatsOverlay);
        initCheckBox(statsOverlay, settings.video, Settings.Video.VIDEO_STATS_OVERLAY, Settings.Video.VIDEO_STATS_OVERLAY_DEFAULT_VALUE);
        CheckBox recordStream = view.findViewById(R.id.videoRecordStream);
        initCheckBox(recordStream, settings.video, Settings.Video.VIDEO_RECORD_STREAM, Settings.Video.VIDEO_RECORD_STREAM_DEFAULT_VALUE);
        view.findViewById(R.id.videoBenchStart).setOnClickListener(v -> startBench(it.smg.hu.ui.BenchActivity.SOURCE_RECORDING));
        view.findViewById(R.id.videoBenchClips).setOnClickListener(v -> startBench(it.smg.hu.ui.BenchActivity.SOURCE_CLIPS));
        view.findViewById(R.id.videoBenchCompare).setOnClickListener(v -> startBench(it.smg.hu.ui.BenchActivity.SOURCE_COMPARE));
        view.findViewById(R.id.systemExport).setOnClickListener(v -> startSystemExport());

        CheckBox decoderOneInput = view.findViewById(R.id.videoDecoderOneInput);
        initCheckBox(decoderOneInput, settings.video, Settings.Video.VIDEO_DECODER_ONE_INPUT, Settings.Video.VIDEO_DECODER_ONE_INPUT_DEFAULT_VALUE);

        CheckBox decoderSpsLowLatency = view.findViewById(R.id.videoDecoderSpsLowLatency);
        initCheckBox(decoderSpsLowLatency, settings.video, Settings.Video.VIDEO_DECODER_SPS_LOW_LATENCY, Settings.Video.VIDEO_DECODER_SPS_LOW_LATENCY_DEFAULT_VALUE);

        CheckBox decoderSpsLevel = view.findViewById(R.id.videoDecoderSpsLevel31);
        initCheckBox(decoderSpsLevel, settings.video, Settings.Video.VIDEO_DECODER_SPS_LEVEL_31, Settings.Video.VIDEO_DECODER_SPS_LEVEL_31_DEFAULT_VALUE);

        CheckBox decoderIdlePush = view.findViewById(R.id.videoDecoderIdlePush);
        initCheckBox(decoderIdlePush, settings.video, Settings.Video.VIDEO_DECODER_IDLE_PUSH, Settings.Video.VIDEO_DECODER_IDLE_PUSH_DEFAULT_VALUE);
        CheckBox decoderSoftware = view.findViewById(R.id.videoDecoderSoftware);
        initCheckBox(decoderSoftware, settings.video, Settings.Video.VIDEO_DECODER_SOFTWARE, Settings.Video.VIDEO_DECODER_SOFTWARE_DEFAULT_VALUE);
        CheckBox surfaceRgbx = view.findViewById(R.id.videoSurfaceRgbx);
        initCheckBox(surfaceRgbx, settings.video, Settings.Video.VIDEO_SURFACE_RGBX, Settings.Video.VIDEO_SURFACE_RGBX_DEFAULT_VALUE);
        CheckBox decoderEarlyRelease = view.findViewById(R.id.videoDecoderEarlyRelease);
        initCheckBox(decoderEarlyRelease, settings.video, Settings.Video.VIDEO_DECODER_EARLY_RELEASE, Settings.Video.VIDEO_DECODER_EARLY_RELEASE_DEFAULT_VALUE);

        CheckBox nvidiaLowBuffer = view.findViewById(R.id.videoDecoderNvidiaLowBuffer);
        initCheckBox(nvidiaLowBuffer, settings.video, Settings.Video.VIDEO_DECODER_NVIDIA_LOW_BUFFER, Settings.Video.VIDEO_DECODER_NVIDIA_LOW_BUFFER_DEFAULT_VALUE);

        CheckBox nvidiaNoDpb = view.findViewById(R.id.videoDecoderNvidiaNoDpb);
        initCheckBox(nvidiaNoDpb, settings.video, Settings.Video.VIDEO_DECODER_NVIDIA_NO_DPB, Settings.Video.VIDEO_DECODER_NVIDIA_NO_DPB_DEFAULT_VALUE);

        CheckBox nvidiaFullFrame = view.findViewById(R.id.videoDecoderNvidiaFullFrame);
        initCheckBox(nvidiaFullFrame, settings.video, Settings.Video.VIDEO_DECODER_NVIDIA_FULL_FRAME, Settings.Video.VIDEO_DECODER_NVIDIA_FULL_FRAME_DEFAULT_VALUE);

        CheckBox decoderLegacyDrop = view.findViewById(R.id.videoDecoderLegacyDrop);
        initCheckBox(decoderLegacyDrop, settings.video, Settings.Video.VIDEO_DECODER_LEGACY_DROP, Settings.Video.VIDEO_DECODER_LEGACY_DROP_DEFAULT_VALUE);

        return view;

    }

    @Override
    protected String tag() {
        return TAG;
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

    private void startBench(String source) {
        startActivity(new android.content.Intent(getActivity(), it.smg.hu.ui.BenchActivity.class)
                .putExtra(it.smg.hu.ui.BenchActivity.EXTRA_SOURCE, source));
    }
}
