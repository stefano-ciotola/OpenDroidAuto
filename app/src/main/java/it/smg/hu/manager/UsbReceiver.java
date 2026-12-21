package it.smg.hu.manager;

import it.smg.hu.config.DriveTrace;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbManager;

import it.smg.hu.ui.MainActivity;
import it.smg.hu.ui.notification.NotificationFactory;
import it.smg.libs.common.Log;

public class UsbReceiver extends BroadcastReceiver {

    private static final String TAG = "UsbReceiver";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null) return;
        if (Log.isDebug()) Log.d(TAG, "onReceive action= " + intent.getAction());
        USBManager manager = USBManager.instance();

        if (manager == null) {
            return;
        }

        String action = intent.getAction();
        // DISCLAMER is the spelling used by the Fujitsu Ten firmware.
        if (Intent.ACTION_BOOT_COMPLETED.equals(action) || Intent.ACTION_SCREEN_ON.equals(action)
                || "com.fujitsu_ten.android.action.DISCLAMER_END".equals(action)) {
            DriveTrace.event("wake " + action);
            manager.onHeadUnitReady();
        } else if (USBManager.ACTION_USB_PERMISSION.equals(action)) {
            UsbDevice device = intent.getParcelableExtra(UsbManager.EXTRA_DEVICE);
            boolean granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false);
            manager.onUsbPermissionResult(device, granted);
        } else if (USBManager.USB_DEVICE_ATTACHED.equals(action)) {
            UsbDevice device = intent.getParcelableExtra(UsbManager.EXTRA_DEVICE);
            if (Log.isDebug()) Log.d(TAG, "attached device " + device);
            manager.onUsbDeviceDetected(intent.getParcelableExtra(UsbManager.EXTRA_DEVICE));
        } else if (UsbManager.ACTION_USB_DEVICE_DETACHED.equals(action)) {
            manager.onUsbDetached(intent.getParcelableExtra(UsbManager.EXTRA_DEVICE));
        } else if (USBManager.ATTACH_AOAP_DEVICE.equals(action)) {
            // The box is ready: start Android Auto by itself (once per arrival
            // of the box), otherwise offer it as before.
            if (AutoStart.startIfReady()) {
                return;
            }
            if (!MainActivity.isActive()){
                if (Log.isDebug()) Log.d(TAG, "open popup activity");
                NotificationFactory.instance().notifyStartRequest();
            }
        }
    }
}
