package it.smg.hu.service;

import android.content.Context;
import android.view.SurfaceView;

import it.smg.hu.config.Settings;
import it.smg.hu.config.TestProfiles;
import it.smg.hu.projection.DeviceFactory;
import it.smg.hu.projection.InputDevice;
import it.smg.libs.aasdk.service.AndroidAutoEntity;
import it.smg.libs.aasdk.service.AndroidAutoEntityBuilder;
import it.smg.libs.aasdk.tcp.TCPEndpoint;
import it.smg.libs.aasdk.usb.LibUsbDevice;
import it.smg.libs.common.Log;

public class AndroidAutoEntityFactory {

    private static final String TAG = "AndroidAutoEntityFactory";

    /**
     * What the switches read only now are, for the guided tests: they tell
     * when a profile set over the projection needs Android Auto started again
     * (TestProfiles.restartNeeded).
     */
    private static void markSessionStart() {
        try {
            TestProfiles.sessionStarted(Settings.instance().testStore());
        } catch (RuntimeException e) {
            Log.e(TAG, "session values not marked", e);
        }
    }

    /**
     * Whether the head unit's sound server answers, found out before the
     * phone's first sound (AudioProbe). Never in the way of the session.
     */
    private static void probeSoundServer(ODAService service) {
        try {
            it.smg.hu.projection.AudioProbe.atSessionStart(service);
        } catch (RuntimeException e) {
            Log.e(TAG, "sound server not probed", e);
        }
    }

    public static AndroidAutoEntity create(ODAService service, TCPEndpoint tcpEndpoint, SurfaceView surfaceView, InputDevice.OnKeyHolder keyHolder){
        markSessionStart();
        probeSoundServer(service);
        AndroidAutoEntityBuilder builder = new AndroidAutoEntityBuilder(tcpEndpoint, service, Settings.instance().car);

        createServices(builder, service.getApplicationContext(), surfaceView, keyHolder);

        return builder.build();
    }

    public static AndroidAutoEntity create(ODAService service, LibUsbDevice device, SurfaceView surfaceView, InputDevice.OnKeyHolder keyHolder){
        markSessionStart();
        probeSoundServer(service);
        AndroidAutoEntityBuilder builder = new AndroidAutoEntityBuilder(device, service, Settings.instance().car);

        createServices(builder, service.getApplicationContext(), surfaceView, keyHolder);

        return builder.build();
    }

    private static void createServices(AndroidAutoEntityBuilder builder, Context ctx, SurfaceView surfaceView, InputDevice.OnKeyHolder keyHolder){
        builder.createMediaAudioService(DeviceFactory.createMediaAudioOutput());
        builder.createSpeechAudioService(DeviceFactory.createSpeechAudioOutput());
        builder.createSystemAudioService(DeviceFactory.createSystemAudioOutput());
        builder.createAudioInputService(DeviceFactory.createAudioInput());
        builder.createVideoService(DeviceFactory.createVideoOutput(surfaceView));
        builder.createSensorService(DeviceFactory.createSensor(ctx));
        builder.createBluetoothService(DeviceFactory.createBluetoothDevice());
        builder.createInputService(DeviceFactory.createInputDevice(ctx, surfaceView, keyHolder));

        if (Settings.instance().video.showNavigationNotification()) {
            builder.createNavigationStatusService(DeviceFactory.createNavigationStatusEvent());
        }

        if (Settings.instance().video.showMediaNotification()) {
            builder.createMediaStatusService(DeviceFactory.createMediaStatusEvent());
        }

        builder.setThreadNum(Settings.instance().advanced.threads());
    }
}
