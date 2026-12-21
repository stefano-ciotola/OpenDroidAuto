package it.smg.hu.manager;

import it.smg.hu.config.DriveTrace;

import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import it.smg.hu.config.Settings;
import android.hardware.usb.UsbConstants;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbDeviceConnection;
import android.hardware.usb.UsbManager;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import androidx.localbroadcastmanager.content.LocalBroadcastManager;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import it.smg.hu.R;
import it.smg.libs.common.Log;
import it.smg.libs.aasdk.usb.LibUsb;
import it.smg.libs.aasdk.usb.LibUsbDevice;


public class USBManager {

    private static final int ACC_REQ_GET_PROTOCOL = 51;
    private static final int ACC_REQ_SEND_STRING  = 52;
    private static final int ACC_REQ_START        = 53;
    private static final int AOAP_TRANSFER_TIMEOUT_MS = 3000;

    private static final String MANUFACTURER = "Android";
    private static final String MODEL = "Android Auto";
    private static final String DESC = "Android Auto";
    private static final String VERSION = "2.0.1";
    private static final String URI = "https://forum.xda-developers.com/t/honda-connect-android-system.3179549";
    private static final String SERIAL = "HU-AAAAAA001";

    public static final String ACTION_USB_PERMISSION =  "it.smg.hu.USB_PERMISSION";
    public static final String USB_DEVICE_ATTACHED =  "it.smg.hu.USB_DEVICE_ATTACHED";
    public static final String DETACH_AOAP_DEVICE = "it.smg.hu.DETACH_AOAP_DEVICE";
    public static final String ATTACH_AOAP_DEVICE = "it.smg.hu.ATTACH_AOAP_DEVICE";

    private static final String TAG = "USBManager";

    private final Context ctx_;
    private final UsbManager usbManager_;
    private final Object deviceLock_ = new Object();
    private final ExecutorService usbExecutor_;
    private final Handler mainHandler_;
    private volatile LibUsbDevice usbDevice_;
    private volatile UsbDevice lastDevice_;
    // Never close the transport underneath the native I/O workers.
    private LibUsbDevice owner_;
    private boolean ownerDetached_;
    private final UsbReconnect reconnect_ = new UsbReconnect();
    private int scanGeneration_;
    private long retryAt_ = -1;
    private long retryDeadline_ = -1;
    private int attachedDeviceId_ = -1;
    private int pendingPermissionDeviceId_ = -1;
    private int aoapSourceDeviceId_ = -1;
    private int aoapOperationId_;
    private boolean aoapSwitching_;
    private int recoveryOperationId_;
    private boolean recoveryInProgress_;
    private int recoveryDeviceId_ = -1;
    private final LocalBroadcastManager localBroadcastManager_;

    private static USBManager instance_;
    private LibUsb libUsb_;

    public static void init(Context ctx){
        instance_ = new USBManager(ctx);
    }

    public static USBManager instance(){
        return instance_;
    }

    private USBManager(Context ctx){
        ctx_ = ctx.getApplicationContext();
        usbManager_ = (UsbManager) ctx_.getSystemService(Context.USB_SERVICE);
        localBroadcastManager_ = LocalBroadcastManager.getInstance(ctx_);
        mainHandler_ = new Handler(Looper.getMainLooper());
        usbExecutor_ = Executors.newSingleThreadExecutor(runnable -> {
            Thread thread = new Thread(runnable, "ODA-USB-worker");
            thread.setDaemon(true);
            return thread;
        });
        LibUsb.init();
        libUsb_ = LibUsb.instance();
        ConnectionManager.init(ctx_);
        if (HondaPlatform.isAvailable()) {
            ctx_.registerReceiver(new UsbReceiver(), new IntentFilter(Intent.ACTION_SCREEN_ON));
        }
    }

    Context applicationContext() {
        return ctx_;
    }

    public LibUsbDevice claimSession() {
        synchronized (deviceLock_) {
            if (owner_ != null || usbDevice_ == null) return null;
            retryDeadline_ = -1;
            ownerDetached_ = false;
            owner_ = usbDevice_;
            return owner_;
        }
    }

    public boolean sessionDetached(LibUsbDevice device) {
        synchronized (deviceLock_) {
            return device != null && owner_ == device && ownerDetached_;
        }
    }

    // Main looper only. Passive scans never reset the bus or request permission.
    public long retryDelay(String error, int code) {
        if (!Settings.instance().connectivity.autoStart()
                || ConnectionManager.instance().state() == ConnectionState.EXITED
                || ConnectionManager.instance().state() == ConnectionState.DISCONNECTING) return -1;
        return reconnect_.delay(SystemClock.elapsedRealtime(), error, code);
    }

    public void retryAfterStop(long delay) {
        long now = SystemClock.elapsedRealtime();
        DriveTrace.event("USB retry delayMs=" + delay);
        AutoStart.app().allowRetry(now);
        retryAt_ = now + delay;
        final long deadline = retryDeadline_ = now + UsbReconnect.WINDOW_MS;
        // A missing box must not leave the dashboard saying "preparing".
        // A new session, permission request or device has its own status.
        mainHandler_.postDelayed(() -> {
            ConnectionManager cm = ConnectionManager.instance();
            if (deadline == retryDeadline_ && usbDevice_ == null
                    && cm.mode() == null && cm.state() == ConnectionState.IDLE) {
                cm.detached(ctx_.getString(R.string.connection_usb_disconnected));
            }
        }, UsbReconnect.WINDOW_MS);
        scheduleScan();
    }

    void onHeadUnitReady() {
        if (!HondaPlatform.isAvailable()) return;
        DriveTrace.event("startup check");
        AutoStart.recheck();
        if (Settings.instance().connectivity.autoStart()) scheduleScan();
    }

    private void scheduleScan() {
        final int generation = ++scanGeneration_;
        mainHandler_.postDelayed(() -> scan(generation, 0),
                Math.max(0L, retryAt_ - SystemClock.elapsedRealtime()));
    }

    private static final long[] SCAN_GAPS = {350, 650, 1000, 2000, 4000, 4000, 4000};

    private void scan(int generation, int attempt) {
        if (generation != scanGeneration_) return;
        retryAt_ = -1;
        ConnectionManager cm = ConnectionManager.instance();
        if (!cm.isManualStartAllowed() || !Settings.instance().connectivity.autoStart()
                || !AutoStart.app().eligible(AutoStart.Now.system())) return;
        synchronized (deviceLock_) {
            if (owner_ != null || recoveryInProgress_ || aoapSwitching_
                    || pendingPermissionDeviceId_ != -1) return;
        }
        LibUsbDevice prepared = usbDevice_;
        if (prepared != null) {
            UsbDevice live = findDeviceById(prepared.originalDevice().getDeviceId());
            if (live == null || !checkAOAPDevice(live) || !usbManager_.hasPermission(live)) {
                onUsbDetached(prepared.originalDevice());
            } else if (AutoStart.startIfReady()) {
                return;
            }
        }
        if (usbDevice_ == null) {
            UsbDevice target = null;
            for (UsbDevice d : usbManager_.getDeviceList().values()) {
                if (!UsbReconnect.candidate(d.getVendorId(), d.getProductId(),
                        UsbAccessoryIds.maybeSupportsAoap(d), usbManager_.hasPermission(d))) continue;
                if (target != null) return;
                target = d;
            }
            if (target != null) {
                onUsbDeviceDetected(target);
                return;
            }
        }
        if (attempt < SCAN_GAPS.length) {
            mainHandler_.postDelayed(() -> scan(generation, attempt + 1), SCAN_GAPS[attempt]);
        }
    }

    public boolean checkDevice(UsbDevice device){
        handleUsbAttached(device);
        return checkAOAPDevice(device);
    }

    /**
     * Records a newly attached device without opening Android's permission UI.
     * Permission is requested only after the user presses the USB action on the
     * dashboard, avoiding the legacy UsbConfirmActivity/UsbPermissionActivity
     * overlap that force-stops the selected package.
     */
    public void onUsbDeviceDetected(UsbDevice device) {
        if (device == null) {
            return;
        }
        synchronized (deviceLock_) {
            if (owner_ != null || recoveryInProgress_ || SystemClock.elapsedRealtime() < retryAt_
                    || (aoapSwitching_ && !checkAOAPDevice(device))) return;
            if (aoapSwitching_ && !usbManager_.hasPermission(device)) return;
        }
        if (isUsbErrorActive()) {
            // Preserve the visible error and RECUPERAR USB action until the user
            // explicitly triggers recovery or physically unplugs the cable.
            if (UsbAccessoryIds.isAoap(device.getVendorId(), device.getProductId())
                    || UsbAccessoryIds.maybeSupportsAoap(device)) {
                synchronized (deviceLock_) {
                    lastDevice_ = device;
                }
            }
            return;
        }
        if (!UsbAccessoryIds.isAoap(device.getVendorId(), device.getProductId())
                && !UsbAccessoryIds.maybeSupportsAoap(device)) return;
        if (usbManager_.hasPermission(device)) {
            handleUsbAttached(device);
            return;
        }
        synchronized (deviceLock_) {
            lastDevice_ = device;
        }
        ConnectionManager.instance().transportAvailable("modeUSB",
                ctx_.getString(R.string.connection_usb_detected));
    }

    public void handleUsbAttached(UsbDevice device){
        if (device == null) {
            return;
        }
        if (Log.isInfo()) Log.i(TAG, "handleUsbAttached " + device);
        boolean aoapDevice = checkAOAPDevice(device);
        synchronized (deviceLock_) {
            if (owner_ != null || SystemClock.elapsedRealtime() < retryAt_) return;
            if (!aoapDevice && ((aoapSwitching_ && aoapSourceDeviceId_ != device.getDeviceId())
                    || (usbDevice_ != null && attachedDeviceId_ != device.getDeviceId()))) {
                if (Log.isInfo()) Log.i(TAG, "Ignoring unrelated USB device while Android Auto USB is active");
                return;
            }
            lastDevice_ = device;
        }

        boolean deviceHasPermission = usbManager_.hasPermission(device);
        if (Log.isInfo()) Log.i(TAG, "deviceHasPermission " + deviceHasPermission);
        if (!deviceHasPermission) {
            requestPermission(device);
            return;
        }

        if (aoapDevice) {
            attachAoapDevice(device);
            return;
        }

        synchronized (deviceLock_) {
            if (aoapSwitching_ && aoapSourceDeviceId_ == device.getDeviceId()) {
                return;
            }
        }

        if (!UsbAccessoryIds.maybeSupportsAoap(device)) {
            // Storage sticks, hubs and the like share this port. Negotiating AOAP
            // with them can only fail, and reporting that as a connection error
            // buried the real state of the Android Auto link.
            if (Log.isInfo()) Log.i(TAG, "Skipping AOAP switch for non-phone device " + device.getDeviceName());
            return;
        }

        ConnectionManager.instance().transportAvailable("modeUSB", ctx_.getString(R.string.connection_usb_detected));
        beginAoapSwitch(device);
    }

    public void onUsbPermissionResult(UsbDevice device, boolean granted) {
        synchronized (deviceLock_) {
            if (owner_ != null || pendingPermissionDeviceId_ == -1
                    || (device != null && pendingPermissionDeviceId_ != device.getDeviceId())) return;
            pendingPermissionDeviceId_ = -1;
        }
        if (device == null) {
            ConnectionManager.instance().failed("modeUSB", ctx_.getString(R.string.connection_usb_permission_device_error));
            return;
        }
        if (!granted) {
            ConnectionManager.instance().failed("modeUSB", ctx_.getString(R.string.connection_usb_permission_denied));
            return;
        }
        handleUsbAttached(device);
    }

    public void onUsbDetached(UsbDevice device) {
        if (device == null) {
            return;
        }
        DriveTrace.event("USB detach accessory=" + checkAOAPDevice(device));
        boolean expectedAoapReenumeration = false;
        boolean activeDeviceDetached = false;
        synchronized (deviceLock_) {
            int deviceId = device.getDeviceId();
            if (pendingPermissionDeviceId_ == deviceId) {
                pendingPermissionDeviceId_ = -1;
            }
            if (aoapSwitching_ && aoapSourceDeviceId_ == deviceId) {
                expectedAoapReenumeration = true;
                if (lastDevice_ != null && lastDevice_.getDeviceId() == deviceId) {
                    lastDevice_ = null;
                }
            } else if (recoveryInProgress_ && recoveryDeviceId_ == deviceId) {
                // Keep the in-progress recovery polling so a bus reset that causes
                // temporary re-enumeration does not abort recovery mid-flight.
                expectedAoapReenumeration = true;
                if (lastDevice_ != null && lastDevice_.getDeviceId() == deviceId) {
                    lastDevice_ = null;
                }
            } else if (attachedDeviceId_ == deviceId
                    || (lastDevice_ != null && lastDevice_.getDeviceId() == deviceId)) {
                AutoStart.app().onDetached(AutoStart.Now.system());
                if (owner_ != null) {
                    ownerDetached_ = true;
                    return;
                }
                invalidateAoapOperationLocked();
                invalidateRecoveryOperationLocked();
                closeUsbDeviceLocked();
                lastDevice_ = null;
                activeDeviceDetached = true;
            }
        }

        if (expectedAoapReenumeration) {
            if (Log.isInfo()) Log.i(TAG, "USB source detached while waiting for AOAP re-enumeration");
            return;
        }
        if (activeDeviceDetached) {
            ConnectionManager.instance().detached("modeUSB", ctx_.getString(R.string.connection_usb_disconnected));
            localBroadcastManager_.sendBroadcast(new Intent(DETACH_AOAP_DEVICE));
        }
    }

    private void requestPermission(UsbDevice device) {
        int deviceId = device.getDeviceId();
        synchronized (deviceLock_) {
            if (pendingPermissionDeviceId_ == deviceId) {
                return;
            }
            pendingPermissionDeviceId_ = deviceId;
        }

        if (Log.isDebug()) Log.d(TAG, "Request permission for USB device " + deviceId);
        Intent permissionIntent = new Intent(ctx_, UsbReceiver.class);
        permissionIntent.setAction(ACTION_USB_PERMISSION);
        PendingIntent pendingIntent = PendingIntent.getBroadcast(ctx_, deviceId, permissionIntent,
                PendingIntent.FLAG_ONE_SHOT);
        ConnectionManager.instance().permissionPending(ctx_.getString(R.string.connection_usb_permission));
        try {
            usbManager_.requestPermission(device, pendingIntent);
        } catch (RuntimeException error) {
            synchronized (deviceLock_) {
                if (pendingPermissionDeviceId_ == deviceId) {
                    pendingPermissionDeviceId_ = -1;
                }
            }
            Log.e(TAG, "Unable to request USB permission", error);
            ConnectionManager.instance().failed("modeUSB", ctx_.getString(R.string.connection_usb_permission_device_error));
        }
    }

    private void beginAoapSwitch(UsbDevice device) {
        final int operationId;
        final int sourceDeviceId = device.getDeviceId();
        synchronized (deviceLock_) {
            if (aoapSwitching_ && aoapSourceDeviceId_ == sourceDeviceId) {
                return;
            }
            invalidateAoapOperationLocked();
            aoapSwitching_ = true;
            aoapSourceDeviceId_ = sourceDeviceId;
            operationId = aoapOperationId_;
        }

        ConnectionManager.instance().switchingToAoap(ctx_.getString(R.string.connection_usb_preparing));
        usbExecutor_.execute(() -> negotiateAoap(operationId, sourceDeviceId));
    }

    private void negotiateAoap(int operationId, int sourceDeviceId) {
        try {
            for (int attempt = 0; attempt < UsbRetryPolicy.NEGOTIATION_ATTEMPTS; attempt++) {
                if (!isAoapOperationCurrent(operationId)) {
                    return;
                }
                UsbDevice device = findDeviceById(sourceDeviceId);
                if (device == null) {
                    break;
                }
                if (checkAOAPDevice(device)) {
                    mainHandler_.post(() -> handleUsbAttached(device));
                    return;
                }
                if (requestAOAP(device)) {
                    break;
                }
                if (attempt + 1 < UsbRetryPolicy.NEGOTIATION_ATTEMPTS) {
                    SystemClock.sleep(UsbRetryPolicy.negotiationDelayMs(attempt));
                }
            }
        } catch (Throwable error) {
            Log.e(TAG, "AOAP negotiation failed", error);
            mainHandler_.post(() -> {
                synchronized (deviceLock_) {
                    if (!isAoapOperationCurrentLocked(operationId)) return;
                    invalidateAoapOperationLocked();
                }
                ConnectionManager.instance().failed("modeUSB", ctx_.getString(R.string.connection_usb_switch_error));
            });
            return;
        }
        scheduleAoapScan(operationId, 0);
    }

    private void scheduleAoapScan(int operationId, int scanAttempt) {
        if (!isAoapOperationCurrent(operationId)) {
            return;
        }
        mainHandler_.postDelayed(() -> scanForAoapDevice(operationId, scanAttempt),
                UsbRetryPolicy.reenumerationDelayMs(scanAttempt));
    }

    private void scanForAoapDevice(int operationId, int scanAttempt) {
        if (!isAoapOperationCurrent(operationId)) {
            return;
        }

        UsbDevice accessory = findAoapDevice();
        if (accessory != null) {
            synchronized (deviceLock_) {
                if (!isAoapOperationCurrentLocked(operationId)) {
                    return;
                }
                invalidateAoapOperationLocked();
            }
            // The PID change can invalidate the original Android permission.
            // Show the USB action instead of opening a dialog on a wake scan.
            if (!usbManager_.hasPermission(accessory)) {
                ConnectionManager.instance().detached("modeUSB", ctx_.getString(R.string.connection_usb_detected));
                onUsbDeviceDetected(accessory);
            } else {
                handleUsbAttached(accessory);
            }
            return;
        }

        if (scanAttempt + 1 < UsbRetryPolicy.REENUMERATION_ATTEMPTS) {
            scheduleAoapScan(operationId, scanAttempt + 1);
            return;
        }

        synchronized (deviceLock_) {
            if (!isAoapOperationCurrentLocked(operationId)) {
                return;
            }
            invalidateAoapOperationLocked();
        }
        ConnectionManager.instance().failed("modeUSB", ctx_.getString(R.string.connection_usb_switch_error));
    }

    private void attachAoapDevice(UsbDevice device) {
        if (findDeviceById(device.getDeviceId()) == null) {
            ConnectionManager.instance().failed("modeUSB", ctx_.getString(R.string.connection_usb_unavailable));
            return;
        }
        LibUsbDevice attachedDevice;
        synchronized (deviceLock_) {
            if (attachedDeviceId_ == device.getDeviceId() && usbDevice_ != null) {
                return;
            }
            invalidateAoapOperationLocked();
            closeUsbDeviceLocked();
            lastDevice_ = device;
            pendingPermissionDeviceId_ = -1;
            attachedDevice = libUsb_.createDevice(device, usbManager_);
        }

        if (attachedDevice == null || !attachedDevice.verifyUsable()) {
            if (attachedDevice != null) {
                attachedDevice.close();
            }
            ConnectionManager.instance().failed("modeUSB", ctx_.getString(R.string.connection_usb_switch_error));
            return;
        }

        synchronized (deviceLock_) {
            usbDevice_ = attachedDevice;
            attachedDeviceId_ = device.getDeviceId();
        }
        ConnectionManager.instance().usbReady(ctx_.getString(R.string.connection_usb_ready));

        Intent aoapDeviceIntent = new Intent(ctx_, UsbReceiver.class);
        aoapDeviceIntent.setAction(ATTACH_AOAP_DEVICE);
        aoapDeviceIntent.putExtra(UsbManager.EXTRA_DEVICE, device);
        ctx_.sendBroadcast(aoapDeviceIntent);
        localBroadcastManager_.sendBroadcast(aoapDeviceIntent);
    }

    private UsbDevice findDeviceById(int deviceId) {
        for (UsbDevice device : usbManager_.getDeviceList().values()) {
            if (device.getDeviceId() == deviceId) {
                return device;
            }
        }
        return null;
    }

    private UsbDevice findAoapDevice() {
        for (UsbDevice device : usbManager_.getDeviceList().values()) {
            if (checkAOAPDevice(device)) {
                return device;
            }
        }
        return null;
    }

    private UsbDevice findPermittedAoapDevice() {
        for (UsbDevice device : usbManager_.getDeviceList().values()) {
            if (usbManager_.hasPermission(device) && checkAOAPDevice(device)) {
                return device;
            }
        }
        return null;
    }

    private boolean isAoapOperationCurrent(int operationId) {
        synchronized (deviceLock_) {
            return isAoapOperationCurrentLocked(operationId);
        }
    }

    private boolean isAoapOperationCurrentLocked(int operationId) {
        return aoapSwitching_ && aoapOperationId_ == operationId;
    }

    private void invalidateAoapOperationLocked() {
        aoapOperationId_++;
        aoapSwitching_ = false;
        aoapSourceDeviceId_ = -1;
    }

    private boolean isRecoveryOperationCurrent(int operationId) {
        synchronized (deviceLock_) {
            return recoveryInProgress_ && recoveryOperationId_ == operationId;
        }
    }

    private void invalidateRecoveryOperationLocked() {
        recoveryOperationId_++;
        recoveryInProgress_ = false;
        recoveryDeviceId_ = -1;
    }

    private void closeUsbDeviceLocked() {
        LibUsbDevice device = usbDevice_;
        usbDevice_ = null;
        attachedDeviceId_ = -1;
        if (device == null) {
            return;
        }
        try {
            device.close();
        } catch (Throwable error) {
            Log.e(TAG, "Error closing stale USB device", error);
        }
    }

    /** Resets a session after its transfers have stopped but before it is deleted. */
    public void resetSession(LibUsbDevice sessionDevice) {
        if (sessionDevice == null) {
            return;
        }
        synchronized (deviceLock_) {
            if (owner_ != sessionDevice || ownerDetached_) return;
        }
        try {
            sessionDevice.reset();
        } catch (Throwable error) {
            Log.e(TAG, "Error resetting completed USB session", error);
        }
    }

    /**
     * Discards a completed transport. Delayed scans create a fresh wrapper only
     * after Android has processed a possible reset-driven re-enumeration.
     */
    public void finishSession(LibUsbDevice sessionDevice) {
        finishSession(sessionDevice, false);
    }

    public void finishSession(LibUsbDevice sessionDevice, boolean keepErrorState) {
        if (sessionDevice == null) {
            return;
        }
        synchronized (deviceLock_) {
            if (usbDevice_ != sessionDevice) return;
            owner_ = null;
            closeUsbDeviceLocked();
            // Only a still-attached device can clear ERROR by unplugging later.
            lastDevice_ = keepErrorState && !ownerDetached_ ? sessionDevice.originalDevice() : null;
            pendingPermissionDeviceId_ = -1;
        }
        if (!keepErrorState) {
            mainHandler_.postDelayed(this::rescanAttachedDevices, 750L);
            mainHandler_.postDelayed(this::rescanAttachedDevices, 1500L);
        }
    }

    public synchronized boolean recoverConnection() {
        if (Log.isInfo()) Log.i(TAG, "recoverConnection");
        synchronized (deviceLock_) {
            if (owner_ != null) return false;
        }
        scanGeneration_++;
        retryDeadline_ = -1;
        retryAt_ = -1;
        AutoStart.cancelPending();
        // Publish the busy state before touching the device.  The dashboard
        // keeps its action disabled until a fresh AOAP accessory is attached.
        ConnectionManager.instance().switchingToAoap(ctx_.getString(R.string.connection_usb_preparing));
        final int operationId;
        synchronized (deviceLock_) {
            invalidateAoapOperationLocked();
            invalidateRecoveryOperationLocked();
            closeUsbDeviceLocked();
            pendingPermissionDeviceId_ = -1;
            recoveryInProgress_ = true;
            operationId = recoveryOperationId_;
        }

        usbExecutor_.execute(() -> runRecovery(operationId));
        return true;
    }

    private void postIfRecoveryCurrent(final int operationId, Runnable action) {
        mainHandler_.post(() -> {
            synchronized (deviceLock_) {
                if (!recoveryInProgress_ || recoveryOperationId_ != operationId) {
                    return;
                }
                invalidateRecoveryOperationLocked();
            }
            action.run();
        });
    }

    private void runRecovery(final int operationId) {
        try {
            if (!isRecoveryOperationCurrent(operationId)) {
                return;
            }

            UsbDevice permittedAoap = null;
            UsbDevice permittedCandidate = null;
            UsbDevice unpermittedCandidate = null;

            for (UsbDevice device : usbManager_.getDeviceList().values()) {
                boolean isAoap = checkAOAPDevice(device);
                boolean isCandidate = isAoap || UsbAccessoryIds.maybeSupportsAoap(device);
                if (!isCandidate) {
                    continue;
                }
                if (usbManager_.hasPermission(device)) {
                    if (isAoap && permittedAoap == null) {
                        permittedAoap = device;
                    } else if (permittedCandidate == null) {
                        permittedCandidate = device;
                    }
                } else if (unpermittedCandidate == null) {
                    unpermittedCandidate = device;
                }
            }

            if (permittedAoap != null) {
                synchronized (deviceLock_) {
                    if (!recoveryInProgress_ || recoveryOperationId_ != operationId) {
                        return;
                    }
                    recoveryDeviceId_ = permittedAoap.getDeviceId();
                    lastDevice_ = permittedAoap;
                }
                // Reset the USB bus with no claimed interface so the phone drops any wedged
                // accessory state without forcing the user to physically unplug the cable.
                LibUsbDevice resetDevice = libUsb_.createDevice(permittedAoap, usbManager_);
                if (resetDevice != null) {
                    try {
                        if (resetDevice.open()) {
                            resetDevice.reset();
                        }
                    } catch (Throwable error) {
                        Log.w(TAG, "USB recovery reset failed: " + error);
                    } finally {
                        try {
                            resetDevice.close();
                        } catch (Throwable ignored) {
                        }
                    }
                }

                for (int poll = 0; poll < UsbRetryPolicy.REENUMERATION_ATTEMPTS; poll++) {
                    SystemClock.sleep(UsbRetryPolicy.reenumerationDelayMs(poll));
                    if (!isRecoveryOperationCurrent(operationId)) {
                        return;
                    }

                    UsbDevice postResetAoap = findPermittedAoapDevice();
                    if (postResetAoap != null) {
                        postIfRecoveryCurrent(operationId, () -> attachAoapDevice(postResetAoap));
                        return;
                    }
                    for (UsbDevice device : usbManager_.getDeviceList().values()) {
                        if (UsbAccessoryIds.isAoap(device.getVendorId(), device.getProductId())
                                || UsbAccessoryIds.maybeSupportsAoap(device)) {
                            UsbDevice target = device;
                            postIfRecoveryCurrent(operationId, usbManager_.hasPermission(target)
                                    ? () -> handleUsbAttached(target)
                                    : () -> requestPermission(target));
                            return;
                        }
                    }
                }
            } else if (permittedCandidate != null) {
                UsbDevice target = permittedCandidate;
                postIfRecoveryCurrent(operationId, () -> handleUsbAttached(target));
                return;
            } else if (unpermittedCandidate != null) {
                UsbDevice target = unpermittedCandidate;
                postIfRecoveryCurrent(operationId, () -> requestPermission(target));
                return;
            }

            postIfRecoveryCurrent(operationId, () -> ConnectionManager.instance().failed("modeUSB",
                    ctx_.getString(R.string.connection_usb_unavailable)));
        } catch (Throwable error) {
            Log.e(TAG, "USB recovery failed", error);
            postIfRecoveryCurrent(operationId, () -> ConnectionManager.instance().failed("modeUSB",
                    ctx_.getString(R.string.connection_usb_unavailable)));
        }
    }

    public LibUsbDevice aoapDevice(){
        return usbDevice_;
    }

    private static boolean isUsbErrorActive() {
        ConnectionManager cm = ConnectionManager.instance();
        return cm != null && cm.state() == ConnectionState.ERROR && "modeUSB".equals(cm.mode());
    }

    /** Recovers a missed attach broadcast without starting the Android Auto session. */
    public boolean rescanAttachedDevices() {
        UsbDevice recordedLastDevice;
        synchronized (deviceLock_) {
            if (owner_ != null || recoveryInProgress_ || aoapSwitching_
                    || SystemClock.elapsedRealtime() < retryAt_) {
                return false;
            }
            recordedLastDevice = lastDevice_;
        }
        if (isUsbErrorActive()) {
            return false;
        }
        UsbDevice accessory = findPermittedAoapDevice();
        if (accessory != null) {
            handleUsbAttached(accessory);
            return true;
        }

        UsbDevice previous = recordedLastDevice == null ? null : findDeviceById(recordedLastDevice.getDeviceId());
        if (previous != null && usbManager_.hasPermission(previous)) {
            handleUsbAttached(previous);
            return true;
        }

        UsbDevice onlyDevice = null;
        for (UsbDevice device : usbManager_.getDeviceList().values()) {
            if (!UsbAccessoryIds.isAoap(device.getVendorId(), device.getProductId())
                    && !UsbAccessoryIds.maybeSupportsAoap(device)) {
                continue;
            }
            if (onlyDevice != null) {
                return false;
            }
            onlyDevice = device;
        }
        if (onlyDevice != null) {
            onUsbDeviceDetected(onlyDevice);
            return true;
        }
        return false;
    }

    /** Opens the current accessory with bounded recovery; call only from a worker thread. */
    public LibUsbDevice openAoapDeviceWithRetry() {
        for (int attempt = 0; attempt < UsbRetryPolicy.NEGOTIATION_ATTEMPTS; attempt++) {
            LibUsbDevice device = aoapDevice();
            if (device != null) {
                try {
                    if (device.open()) {
                        return device;
                    }
                } catch (Throwable error) {
                    Log.e(TAG, "Error opening AOAP device", error);
                }
            }
            if (attempt + 1 < UsbRetryPolicy.NEGOTIATION_ATTEMPTS) {
                recoverConnection();
                SystemClock.sleep(UsbRetryPolicy.negotiationDelayMs(attempt));
            }
        }
        return null;
    }

    private boolean checkAOAPDevice(UsbDevice device){
        if (device != null && UsbAccessoryIds.isAoap(device.getVendorId(), device.getProductId())) {
            if (Log.isInfo()) Log.i(TAG, "Found aop device");
            return true;
        }
        if (Log.isInfo()) Log.i(TAG, "Device no aop");
        return false;
    }

    public List<LibUsbDevice> connectedDevices(){
        if (usbManager_.getDeviceList() != null) {
            List<LibUsbDevice> attachedDevices = new ArrayList<>();
            for(UsbDevice dev : usbManager_.getDeviceList().values()){
                LibUsbDevice usbDevice = libUsb_.createDevice(dev, usbManager_);
                attachedDevices.add(usbDevice);
            }
            return attachedDevices;
        }
        return Collections.EMPTY_LIST;
    }

    public void searchForAoapDevice(){
        if (usbManager_.getDeviceList() != null) {
            for(UsbDevice dev : usbManager_.getDeviceList().values()){
                if (checkAOAPDevice(dev)){
                    handleUsbAttached(dev);
                    return;
                }
            }
        }
    }

    public boolean requestAOAP(UsbDevice device){
        UsbDeviceConnection usbConnection = usbManager_.openDevice(device);
        if (usbConnection != null){
            try {
                if (Log.isDebug()) Log.d(TAG, "switch to OAP");

                byte[] buffer = new byte[2];
                int len = usbConnection.controlTransfer(UsbConstants.USB_DIR_IN | UsbConstants.USB_TYPE_VENDOR, ACC_REQ_GET_PROTOCOL, 0, 0, buffer, 2, AOAP_TRANSFER_TIMEOUT_MS);
                if (len != 2) {
                    Log.e(TAG, "Error controlTransfer GET_PROTOCOL len: " + len);
                    return false;
                }
                int accVer = (buffer[1] << 8) | buffer[0];
                if (Log.isDebug()) Log.d(TAG, "accessory version: " + accVer);
                if (accVer < 1) {                                                  // If error or version too low...
                    Log.e(TAG, "No supported accessory");
                    return false;
                }

                if (Log.isDebug()) Log.d(TAG, "Send Manufacter " + MANUFACTURER);
                buffer = (MANUFACTURER + "\0").getBytes();
                len = usbConnection.controlTransfer(UsbConstants.USB_DIR_OUT | UsbConstants.USB_TYPE_VENDOR, ACC_REQ_SEND_STRING, 0, 0, buffer, buffer.length, AOAP_TRANSFER_TIMEOUT_MS);
                if (len != buffer.length) {
                    Log.e(TAG, "Error sending Manufacter, len= " + len + " expected= " + buffer.length);
                    return false;
                }

                if (Log.isDebug()) Log.d(TAG, "Send Model " + MODEL);
                buffer = (MODEL + "\0").getBytes();
                len = usbConnection.controlTransfer(UsbConstants.USB_DIR_OUT | UsbConstants.USB_TYPE_VENDOR, ACC_REQ_SEND_STRING, 0, 1, buffer, buffer.length, AOAP_TRANSFER_TIMEOUT_MS);
                if (len != buffer.length) {
                    Log.e(TAG, "Error sending Model, len= " + len + " expected= " + buffer.length);
                    return false;
                }

                if (Log.isDebug()) Log.d(TAG, "Send Desc " + DESC);
                buffer = (DESC + "\0").getBytes();
                len = usbConnection.controlTransfer(UsbConstants.USB_DIR_OUT | UsbConstants.USB_TYPE_VENDOR, ACC_REQ_SEND_STRING, 0, 2, buffer, buffer.length, AOAP_TRANSFER_TIMEOUT_MS);
                if (len != buffer.length) {
                    Log.e(TAG, "Error sending Desc, len= " + len + " expected= " + buffer.length);
                    return false;
                }

                if (Log.isDebug()) Log.d(TAG, "Send Version " + VERSION);
                buffer = (VERSION + "\0").getBytes();
                len = usbConnection.controlTransfer(UsbConstants.USB_DIR_OUT | UsbConstants.USB_TYPE_VENDOR, ACC_REQ_SEND_STRING, 0, 3, buffer, buffer.length, AOAP_TRANSFER_TIMEOUT_MS);
                if (len != buffer.length) {
                    Log.e(TAG, "Error sending Version, len= " + len + " expected= " + buffer.length);
                    return false;
                }

                if (Log.isDebug()) Log.d(TAG, "Send URI " + URI);
                buffer = (URI + "\0").getBytes();
                len = usbConnection.controlTransfer(UsbConstants.USB_DIR_OUT | UsbConstants.USB_TYPE_VENDOR, ACC_REQ_SEND_STRING, 0, 4, buffer, buffer.length, AOAP_TRANSFER_TIMEOUT_MS);
                if (len != buffer.length) {
                    Log.e(TAG, "Error sending Manufacter, len= " + len + " expected= " + buffer.length);
                    return false;
                }

                if (Log.isDebug()) Log.d(TAG, "Send Serial " + SERIAL);
                buffer = (SERIAL + "\0").getBytes();
                len = usbConnection.controlTransfer(UsbConstants.USB_DIR_OUT | UsbConstants.USB_TYPE_VENDOR, ACC_REQ_SEND_STRING, 0, 5, buffer, buffer.length, AOAP_TRANSFER_TIMEOUT_MS);
                if (len != buffer.length) {
                    Log.e(TAG, "Error sending Serial, len= " + len + " expected= " + buffer.length);
                    return false;
                }

                if (Log.isDebug()) Log.d(TAG, "Sending acc start");           // Send accessory start request. Device should re-enumerate as an accessory.
                len = usbConnection.controlTransfer(UsbConstants.USB_DIR_OUT | UsbConstants.USB_TYPE_VENDOR, ACC_REQ_START, 0, 0, null, 0, AOAP_TRANSFER_TIMEOUT_MS);
                if (len != 0) {
                    Log.e(TAG, "Error in accessory start request");
                    return false;
                }

                if (Log.isDebug()) Log.d(TAG, "switchOAP everything OK");
                return true;
            } catch (Exception error) {
                Log.e(TAG, "controlTransfer failed during AOAP negotiation", error);
                return false;
            } finally {
                if (Log.isDebug()) Log.d(TAG, "Closing connection");
                usbConnection.close();
            }
        }
        return false;
    }

}
