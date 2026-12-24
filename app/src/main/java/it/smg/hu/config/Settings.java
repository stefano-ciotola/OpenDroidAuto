package it.smg.hu.config;

import android.content.Context;
import android.content.SharedPreferences;
import android.media.MediaRecorder;
import android.preference.PreferenceManager;

import androidx.annotation.Keep;

import it.smg.libs.common.ILog;
import it.smg.libs.aasdk.configuration.ICarConfiguration;
import it.smg.hu.manager.HondaPlatform;

public class Settings {

    private static final String TAG = "Settings";

    private SharedPreferences SP;
    /**
     * The mark of an open interruption (InterruptionMark), in a file of its
     * own: it is written at every voice, and must not rewrite all the
     * settings each time.
     */
    private SharedPreferences marks_;

    public Car car;
    public Keymap keymap;
    public Advanced advanced;
    public Video video;
    public Audio audio;
    public Connectivity connectivity;
    public Appearance appearance;

    private static Settings settings = null;

    public static Settings instance(){
        return settings;
    }

    public static void build(Context context){
        settings = new Settings(context);
    }

    private Settings(Context context) {
        SP = PreferenceManager.getDefaultSharedPreferences(context);
        marks_ = context.getSharedPreferences("interruption", Context.MODE_PRIVATE);

        car = new Car();
        keymap = new Keymap();
        connectivity = new Connectivity();
        appearance = new Appearance();
        advanced = new Advanced();
        video = new Video();
        audio = new Audio();
    }

    public class Car extends Base implements ICarConfiguration {
        public final static String CAR_SETTINGS_HU_NAME = "hu_name";
        public final static String CAR_SETTINGS_MODEL = "car_model";
        public final static String CAR_SETTINGS_YEAR = "car_year";
        public final static String CAR_SETTINGS_HU_MAKE = "hu_make";
        public final static String CAR_SETTINGS_HU_MODEL = "hu_model";
        public final static String CAR_SETTINGS_SW_VERSION = "sw_version";
        public final static String CAR_SETTINGS_SW_BUILD = "sw_build";
        public final static String CAR_SETTINGS_PLAY_MEDIA_DURING_VR = "play_media_during_vr";
        public final static String CAR_SETTINGS_HIDE_CLOCK = "hide_clock";
        public final static String CAR_SETTINGS_HIDE_HU_CLOCK = "hide_hu_clock";
        // Was "left_drive", whose value reached the phone inverted (see
        // AndroidAutoEntity.cpp): a new key, so whoever turned it off to get
        // the layout right starts again from the default, on = driver on the left.
        public final static String CAR_SETTINGS_LEFT_HAND_DRIVE = "driver_left";

        public final static String CAR_SETTINGS_HU_NAME_DEFAULT_VALUE = "Google";
        public final static String CAR_SETTINGS_MODEL_DEFAULT_VALUE = "Desktop Head Unit";
        public final static String CAR_SETTINGS_YEAR_DEFAULT_VALUE = "2025";
        public final static String CAR_SETTINGS_HU_MAKE_DEFAULT_VALUE = "Google";
        public final static String CAR_SETTINGS_HU_MODEL_DEFAULT_VALUE = "Desktop Head Unit";
        public final static String CAR_SETTINGS_SW_VERSION_DEFAULT_VALUE = "0.1.0";
        public final static String CAR_SETTINGS_SW_BUILD_DEFAULT_VALUE = "1";
        public final static boolean CAR_SETTINGS_PLAY_MEDIA_DURING_VR_DEFAULT_VALUE = false;
        public final static boolean CAR_SETTINGS_HIDE_CLOCK_DEFAULT_VALUE = false;
        // On in this fork: the Honda clock over the projection covered CarPlay (set up on 3 December).
        public final static boolean CAR_SETTINGS_HIDE_HU_CLOCK_DEFAULT_VALUE = true;
        public final static boolean CAR_SETTINGS_LEFT_HAND_DRIVE_DEFAULT_VALUE = true;

        @Keep
        public String huName() {
            return get(CAR_SETTINGS_HU_NAME, CAR_SETTINGS_HU_NAME_DEFAULT_VALUE);
        }

        public void huName(String value){
            set(CAR_SETTINGS_HU_NAME, value);
        }

        @Keep
        public String model() {
            return get(CAR_SETTINGS_MODEL, CAR_SETTINGS_MODEL_DEFAULT_VALUE);
        }

        public void model(String value){
            set(CAR_SETTINGS_MODEL, value);
        }

        @Keep
        public String year() {
            return get(CAR_SETTINGS_YEAR, CAR_SETTINGS_YEAR_DEFAULT_VALUE);
        }

        public void year(String value){
            set(CAR_SETTINGS_YEAR, value);
        }

        @Keep
        public String huMake() {
            return get(CAR_SETTINGS_HU_MAKE, CAR_SETTINGS_HU_MAKE_DEFAULT_VALUE);
        }

        public void huMake(String value){
            set(CAR_SETTINGS_HU_MAKE, value);
        }

        @Keep
        public String huModel() {
            return get(CAR_SETTINGS_HU_MODEL, CAR_SETTINGS_HU_MODEL_DEFAULT_VALUE);
        }

        public void huModel(String value){
            set(CAR_SETTINGS_HU_MODEL, value);
        }

        @Keep
        public String swVersion() {
            return get(CAR_SETTINGS_SW_VERSION, CAR_SETTINGS_SW_VERSION_DEFAULT_VALUE);
        }

        public void swVersion(String value){
            set(CAR_SETTINGS_SW_VERSION, value);
        }

        @Keep
        public String swBuild() {
            return get(CAR_SETTINGS_SW_BUILD, CAR_SETTINGS_SW_BUILD_DEFAULT_VALUE);
        }

        public void swBuild(String value){
            set(CAR_SETTINGS_SW_BUILD, value);
        }

        @Keep
        public boolean playMediaDuringVr() {
            return get(CAR_SETTINGS_PLAY_MEDIA_DURING_VR, CAR_SETTINGS_PLAY_MEDIA_DURING_VR_DEFAULT_VALUE);
        }

        public void playMediaDuringVr(boolean value){
            set(CAR_SETTINGS_PLAY_MEDIA_DURING_VR, value);
        }

        @Keep
        public boolean hideClock() {
            return get(CAR_SETTINGS_HIDE_CLOCK, CAR_SETTINGS_HIDE_CLOCK_DEFAULT_VALUE);
        }

        // Answer the phone's audio focus requests as a factory head unit
        // does: a moment's focus for a voice, not the focus for good that
        // openauto always gives (AndroidAutoEntity.cpp). A test, off by
        // default: the Carlinkit box may be waiting for that answer before
        // each voice. Read when Android Auto starts.
        public final static String CAR_SETTINGS_MATCH_AUDIO_FOCUS = "match_audio_focus";
        public final static boolean CAR_SETTINGS_MATCH_AUDIO_FOCUS_DEFAULT_VALUE = false;

        @Keep
        public boolean matchAudioFocus() {
            // The test APK replies with transient/guidance grants on Honda.
            // No persistent preference is changed when updating in either direction.
            if (it.smg.hu.BuildConfig.ROAD_AUDIO && it.smg.hu.manager.HondaPlatform.isAvailable()) return true;
            return get(CAR_SETTINGS_MATCH_AUDIO_FOCUS, CAR_SETTINGS_MATCH_AUDIO_FOCUS_DEFAULT_VALUE);
        }

        public void hideClock(boolean value){
            set(CAR_SETTINGS_HIDE_CLOCK, value);
        }

        /** Hide the clock the head unit draws over full-screen apps while projecting. */
        public boolean hideHeadUnitClock() {
            return get(CAR_SETTINGS_HIDE_HU_CLOCK, CAR_SETTINGS_HIDE_HU_CLOCK_DEFAULT_VALUE);
        }

        public void hideHeadUnitClock(boolean value){
            set(CAR_SETTINGS_HIDE_HU_CLOCK, value);
        }

        @Keep
        public boolean leftHandDrive() {
            return get(CAR_SETTINGS_LEFT_HAND_DRIVE, CAR_SETTINGS_LEFT_HAND_DRIVE_DEFAULT_VALUE);
        }

        public void leftHandDrive(boolean value){
            set(CAR_SETTINGS_LEFT_HAND_DRIVE, value);
        }
    }

    public class Keymap extends Base {

        public final static String KEYMAP_BTN_LEFT = "keymap_btn_left";
        public final static String KEYMAP_BTN_RIGHT = "keymap_btn_right";
        public final static String KEYMAP_BTN_SOURCE = "keymap_btn_source";
        public final static String KEYMAP_BTN_PLUS = "keymap_btn_plus";
        public final static String KEYMAP_BTN_MINUS = "keymap_btn_minus";
        public final static String KEYMAP_BTN_TALK = "keymap_btn_talk";

        public final static int KEYMAP_BTN_LEFT_DEFAULT_VALUE = 88; // PREV
        public final static int KEYMAP_BTN_RIGHT_DEFAULT_VALUE = 87; // NEXT
        public final static int KEYMAP_BTN_SOURCE_DEFAULT_VALUE = 127; // PAUSE
        public final static int KEYMAP_BTN_PLUS_DEFAULT_VALUE = 19; // UP
        public final static int KEYMAP_BTN_MINUS_DEFAULT_VALUE = 20; // DOWN
        public final static int KEYMAP_BTN_TALK_DEFAULT_VALUE = 84; // MICROPHONE_1

        private Keymap(){}

//        public void left(int code){
//            set(KEYMAP_BTN_LEFT, code);
//        }
//
//        public int left(){
//            return get(KEYMAP_BTN_LEFT, KEYMAP_BTN_LEFT_DEFAULT_VALUE);
//        }
//        public void right(int code){
//            set(KEYMAP_BTN_RIGHT, code);
//        }
//
//        public int right(String key){
//            return get(KEYMAP_BTN_RIGHT, KEYMAP_BTN_RIGHT_DEFAULT_VALUE);
//        }
//
//        public void source(int code){
//            set(KEYMAP_BTN_SOURCE, code);
//        }
//
//        public int source(String key){
//            return get(KEYMAP_BTN_SOURCE, KEYMAP_BTN_SOURCE_DEFAULT_VALUE);
//        }

//        public void plus(int code){
//            set(KEYMAP_BTN_PLUS, code);
//        }
//
//        public int plus(){
//            return get(KEYMAP_BTN_PLUS, KEYMAP_BTN_PLUS_DEFAULT_VALUE);
//        }
//
//        public void minus(int code){
//            set(KEYMAP_BTN_MINUS, code);
//        }
//
//        public int minus(){
//            return get(KEYMAP_BTN_MINUS, KEYMAP_BTN_MINUS_DEFAULT_VALUE);
//        }

        public void key(String key, int code){
            set(key, code);
        }

        public int key(String key){
            return get(key, 0);
        }

    }

    public class Video extends Base {
        public final static String VIDEO_RESOLUTION = "video_resolution";
        public final static String VIDEO_FPS = "video_fps";
        public final static String VIDEO_DPI = "video_dpi";
        public final static String VIDEO_MARGIN = "video_margin";
        public final static String VIDEO_NIGHT_MODE = "video_night_mode";
        // The pop-ups drawn over the Honda screen while the projection is in
        // the background: the media card, the navigation card and the app
        // badge. Off by default in this fork: too invasive on the Jazz, and the
        // app icon or the automatic return bring the projection back anyway.
        // New keys (were video_show_media_notification,
        // video_show_navigation_notification and video_show_app_badge), so a
        // value saved under the old ones does not turn them back on; the
        // switches under Video > In background still do.
        public final static String VIDEO_SHOW_MEDIA_NOTIFICATION = "video_show_media_popup";
        public final static String VIDEO_SHOW_NAVIGATION_NOTIFICATION = "video_show_navigation_popup";
        public final static String VIDEO_SHOW_APP_BADGE = "video_show_badge";
        // The "Android Auto available, tap to connect" banner at the top when a
        // phone or box comes up in accessory mode with the app not in front.
        // Off by default too: the session starts from the app's home screen.
        public final static String VIDEO_SHOW_START_POPUP = "video_show_start_popup";
        public final static String VIDEO_STATS_OVERLAY = "video_stats_overlay";
        // Tells the Nvidia decoder to hand out each picture as soon as it is
        // decoded (its "no DPB" switch) on top of the fixed setup. Without it
        // the decoder keeps a picture until the next one arrives - "dec" in
        // the statistics equals the time between frames, 33 ms in motion and
        // 200 ms on a still screen. The switch had been tried alone on 8
        // December (preset G) with no gain, because there the picture then
        // waited in Android's own callback; the fixed setup removed that wait
        // (early release) but had not kept the switch. Together ("F+") they
        // were driven for fifty minutes on 17 December: 2 ms from arrival to
        // screen where it was 50, a clean picture, no frame dropped. On by
        // default since; the switch stays to go back.
        public final static String VIDEO_DECODER_SHOW_AT_ONCE = "video_decoder_show_at_once";
        public final static boolean VIDEO_DECODER_SHOW_AT_ONCE_DEFAULT_VALUE = true;
        // Statistics overlay: the section its card shows (video, honda or mic),
        // whether the card is open or only the status pill shows, and the
        // corner it sits in (0 top left, 1 top right, 2 bottom right, 3 bottom left).
        public final static String VIDEO_STATS_SECTION = "video_stats_section";
        public final static String VIDEO_STATS_SECTION_DEFAULT_VALUE = "video";
        public final static String VIDEO_STATS_EXPANDED = "video_stats_expanded";
        public final static boolean VIDEO_STATS_EXPANDED_DEFAULT_VALUE = false;
        public final static String VIDEO_STATS_CORNER = "video_stats_corner";
        public final static int VIDEO_STATS_CORNER_DEFAULT_VALUE = 0;

        public final static int VIDEO_RESOLUTION_DEFAULT_VALUE = 1; // 480p
        public final static int VIDEO_FPS_DEFAULT_VALUE = 1; // 30 fps
        public final static int VIDEO_DPI_DEFAULT_VALUE = 140;
        public final static String VIDEO_MARGIN_DEFAULT_VALUE = "0,0";
        public final static String VIDEO_NIGHT_MODE_DEFAULT_VALUE = "DEVICE";
        public final static boolean VIDEO_SHOW_MEDIA_NOTIFICATION_DEFAULT_VALUE = false;
        public final static boolean VIDEO_SHOW_NAVIGATION_NOTIFICATION_DEFAULT_VALUE = false;
        public final static boolean VIDEO_SHOW_APP_BADGE_DEFAULT_VALUE = false;
        public final static boolean VIDEO_SHOW_START_POPUP_DEFAULT_VALUE = false;
        // On while the fork is being tuned in the car: the small status pill, opened by a tap.
        public final static boolean VIDEO_STATS_OVERLAY_DEFAULT_VALUE = true;

        public int resolution(){
            return SP.getInt(VIDEO_RESOLUTION,VIDEO_RESOLUTION_DEFAULT_VALUE);
        }
        public void resolution(int res){
            SP.edit().putInt(VIDEO_RESOLUTION, res).apply();
        }

        // Fixed at 30 fps since 17 December: asked for 60 (the old F60 test),
        // the box went on sending 30. A 60 saved by that test is ignored.
        public int fps(){
            return VIDEO_FPS_DEFAULT_VALUE;
        }

        public int dpi() {
            return get(VIDEO_DPI, VIDEO_DPI_DEFAULT_VALUE);
        }
        public void dpi(int value){
            set(VIDEO_DPI, value);
        }

        public String margin(){
            return get(VIDEO_MARGIN,VIDEO_MARGIN_DEFAULT_VALUE);
        }
        public void margin(String value){
            set(VIDEO_MARGIN, value);
        }

        public String nightMode(){
            return get(VIDEO_NIGHT_MODE,VIDEO_NIGHT_MODE_DEFAULT_VALUE);
        }
        public void nightMode(String value){
            set(VIDEO_NIGHT_MODE, value);
        }

        public boolean showMediaNotification() {
            return get(VIDEO_SHOW_MEDIA_NOTIFICATION, VIDEO_SHOW_MEDIA_NOTIFICATION_DEFAULT_VALUE);
        }
        public void showMediaNotification(boolean value){
            set(VIDEO_SHOW_MEDIA_NOTIFICATION, value);
        }

        public boolean showNavigationNotification() {
            return get(VIDEO_SHOW_NAVIGATION_NOTIFICATION, VIDEO_SHOW_NAVIGATION_NOTIFICATION_DEFAULT_VALUE);
        }
        public void showNavigationNotification(boolean value){
            set(VIDEO_SHOW_NAVIGATION_NOTIFICATION, value);
        }

        public boolean showAppBadge() {
            return get(VIDEO_SHOW_APP_BADGE, VIDEO_SHOW_APP_BADGE_DEFAULT_VALUE);
        }
        public void showAppBadge(boolean value){
            set(VIDEO_SHOW_APP_BADGE, value);
        }

        public boolean showStartPopup() {
            return get(VIDEO_SHOW_START_POPUP, VIDEO_SHOW_START_POPUP_DEFAULT_VALUE);
        }

        public boolean statsOverlay() {
            return it.smg.hu.BuildConfig.DEBUG && get(VIDEO_STATS_OVERLAY, VIDEO_STATS_OVERLAY_DEFAULT_VALUE);
        }
        public void statsOverlay(boolean value){
            set(VIDEO_STATS_OVERLAY, value);
        }

        public String statsSection() {
            return get(VIDEO_STATS_SECTION, VIDEO_STATS_SECTION_DEFAULT_VALUE);
        }
        public void statsSection(String value){
            set(VIDEO_STATS_SECTION, value);
        }

        public boolean statsExpanded() {
            return get(VIDEO_STATS_EXPANDED, VIDEO_STATS_EXPANDED_DEFAULT_VALUE);
        }
        public void statsExpanded(boolean value){
            set(VIDEO_STATS_EXPANDED, value);
        }

        public int statsCorner() {
            return get(VIDEO_STATS_CORNER, VIDEO_STATS_CORNER_DEFAULT_VALUE);
        }
        public void statsCorner(int value){
            set(VIDEO_STATS_CORNER, value);
        }

        // The decoder setup is fixed since 8 December to preset F of the car
        // tests, the one that went best: the Tegra's hardware decoder (Nvidia
        // OMX) fed one frame at a time, the SPS patch with the declared level
        // raised to 3.1 (the box declares 1.0), the push while the screen is
        // still and the early release of decoded frames, at 30 fps (the box
        // sends 30 even when asked for 60, so that choice is gone too). The software
        // decoder, the RGBX surface, the other Nvidia options, the old dropping
        // of late frames and the stream recording stay in the code but are no
        // longer offered, and values saved by their old switches are ignored.
        // One test switch sits on top of it since 17 December: the decoder's
        // "no DPB" (VIDEO_DECODER_SHOW_AT_ONCE above).
        public boolean recordStream() {
            return false;
        }

        public boolean decoderOneInput() {
            return true;
        }

        public boolean decoderNvidiaLowBuffer() {
            return false;
        }

        public boolean decoderNvidiaNoDpb() {
            return get(VIDEO_DECODER_SHOW_AT_ONCE, VIDEO_DECODER_SHOW_AT_ONCE_DEFAULT_VALUE);
        }

        public boolean decoderNvidiaFullFrame() {
            return false;
        }

        public boolean decoderSpsLevel31() {
            return true;
        }

        public boolean decoderIdlePush() {
            return true;
        }

        public boolean decoderEarlyRelease() {
            return true;
        }

        public boolean decoderSoftware() {
            return false;
        }

        public boolean surfaceRgbx() {
            return false;
        }

        public boolean decoderLegacyDrop() {
            return false;
        }

        public boolean decoderSpsLowLatency() {
            return true;
        }
    }

    public class Connectivity extends Base {
        public final static String CONN_ENABLED_AD2P = "audio_enable_ad2p";
        public final static String CONN_ENABLED_HFP = "audio_enable_hfp";

        public final static boolean CONN_ENABLED_AD2P_DEFAULT_VALUE = true;
        public final static boolean CONN_ENABLED_HFP_DEFAULT_VALUE = true;

        // Start Android Auto by itself when the box is ready (AutoStart), and
        // the arrival of the box that a session last used: boot time, elapsed
        // time and time asleep so far, so that closing the app changes nothing.
        public final static String CONN_AUTO_START = "conn_auto_start";
        public final static boolean CONN_AUTO_START_DEFAULT_VALUE = true;
        private final static String CONN_AUTO_START_USED_BOOT = "conn_auto_start_used_boot";
        private final static String CONN_AUTO_START_USED_ELAPSED = "conn_auto_start_used_elapsed";
        private final static String CONN_AUTO_START_USED_SLEPT = "conn_auto_start_used_slept";

        public boolean autoStart() {
            return SP.getBoolean(CONN_AUTO_START, CONN_AUTO_START_DEFAULT_VALUE);
        }

        /** {boot time, elapsed time, time asleep} of the last session start, or null. */
        public long[] autoStartUsed() {
            if (!SP.contains(CONN_AUTO_START_USED_ELAPSED)) {
                return null;
            }
            return new long[]{SP.getLong(CONN_AUTO_START_USED_BOOT, 0L),
                    SP.getLong(CONN_AUTO_START_USED_ELAPSED, 0L), SP.getLong(CONN_AUTO_START_USED_SLEPT, 0L)};
        }

        public void autoStartUsed(long bootAt, long elapsed, long slept) {
            SP.edit().putLong(CONN_AUTO_START_USED_BOOT, bootAt).putLong(CONN_AUTO_START_USED_ELAPSED, elapsed)
                    .putLong(CONN_AUTO_START_USED_SLEPT, slept).apply();
        }


        public boolean enableA2dp(){
            return SP.getBoolean(CONN_ENABLED_AD2P, CONN_ENABLED_AD2P_DEFAULT_VALUE);
        }
        public void enableA2dp(boolean value){
            SP.edit().putBoolean(CONN_ENABLED_AD2P, value).apply();
        }

        public boolean enableHfp(){
            return SP.getBoolean(CONN_ENABLED_HFP, CONN_ENABLED_HFP_DEFAULT_VALUE);
        }
        public void enableHfp(boolean value){
            SP.edit().putBoolean(CONN_ENABLED_HFP, value).apply();
        }


    }
    public class Audio extends Base {
        public final static String MEDIA_ENABLE_CHANNEL = "media_enable_channel";
        public final static String MEDIA_SAMPLERATE = "media_samplerate";
        public final static String MEDIA_SAMPLESIZE = "media_samplesize";
        public final static String MEDIA_CHANNELCOUNT = "media_channelcount";

        public final static String SPEECH_ENABLE_CHANNEL = "speech_enable_channel";
        public final static String SPEECH_SAMPLERATE = "speech_samplerate";
        public final static String SPEECH_SAMPLESIZE = "speech_samplesize";
        public final static String SPEECH_CHANNELCOUNT = "speech_channelcount";

        public final static String SYSTEM_SAMPLERATE = "system_samplerate";
        public final static String SYSTEM_SAMPLESIZE = "system_samplesize";
        public final static String SYSTEM_CHANNELCOUNT = "system_channelcount";

        public final static String MIC_SAMPLERATE = "mic_samplerate";
        public final static String MIC_SAMPLESIZE = "mic_samplesize";
        public final static String MIC_CHANNELCOUNT = "mic_channelcount";
        public final static String MIC_SOURCE = "mic_source";

        public final static boolean MEDIA_ENABLE_CHANNEL_DEFAULT_VALUE = true;
        public final static int MEDIA_SAMPLERATE_DEFAULT_VALUE = 48000;
        public final static int MEDIA_SAMPLESIZE_DEFAULT_VALUE = 16; // 16bit
        public final static int MEDIA_CHANNELCOUNT_DEFAULT_VALUE = 2; //AudioFormat.CHANNEL_OUT_STEREO;

        public final static boolean SPEECH_ENABLE_CHANNEL_DEFAULT_VALUE = true;
        public final static int SPEECH_SAMPLERATE_DEFAULT_VALUE = 16000;
        public final static int SPEECH_SAMPLESIZE_DEFAULT_VALUE = 16; // 16bit
        public final static int SPEECH_CHANNELCOUNT_DEFAULT_VALUE = 1; //AudioFormat.CHANNEL_OUT_MONO;

        public final static int SYSTEM_SAMPLERATE_DEFAULT_VALUE = 16000;
        public final static int SYSTEM_SAMPLESIZE_DEFAULT_VALUE = 16; // 16bit
        public final static int SYSTEM_CHANNELCOUNT_DEFAULT_VALUE = 1; //AudioFormat.CHANNEL_OUT_MONO;

        public final static int MIC_SAMPLERATE_DEFAULT_VALUE = 16000;
        public final static int MIC_SAMPLESIZE_DEFAULT_VALUE = 16; // 16bit
        public final static int MIC_CHANNELCOUNT_DEFAULT_VALUE = 1; //AudioFormat.CHANNEL_IN_MONO;;
        public final static int MIC_SOURCE_DEFAULT_VALUE = MediaRecorder.AudioSource.DEFAULT;

        // Silence before the voice (Siri, the navigator) on a freshly opened
        // channel, ms: the Honda's fade ate the first words. Being tried in
        // the car at 0, 300, 600 and 900; 0 is the old behaviour. With a
        // lead-in the voice channels also stay open VOICE_HOLD_MS after each
        // sound, so one that follows soon needs neither fade nor lead-in.
        public final static String VOICE_LEAD_IN = "voice_lead_in_ms";
        public final static int VOICE_LEAD_IN_DEFAULT_VALUE = 0;
        public final static int VOICE_HOLD_MS = 2500;

        public int voiceLeadInMs() {
            return SP.getInt(VOICE_LEAD_IN, VOICE_LEAD_IN_DEFAULT_VALUE);
        }

        // Siri and the navigator on every speaker, at the music's volume, with
        // the music lowered meanwhile, whenever the head unit plays our
        // source; otherwise, and with this off, on the navigator interruption:
        // the driver's front speaker alone, at a level of its own (VoiceRoute).
        public final static String VOICE_ALL_SPEAKERS = "voice_all_speakers";
        public final static boolean VOICE_ALL_SPEAKERS_DEFAULT_VALUE = true;

        public boolean voiceAllSpeakers() {
            return SP.getBoolean(VOICE_ALL_SPEAKERS, VOICE_ALL_SPEAKERS_DEFAULT_VALUE);
        }

        // The gain of Siri and the navigator on the driver's speaker, dB
        // (VoiceVolume): the head unit's volume does not reach that channel.
        // Set here or with the steering wheel's volume keys while they speak.
        public final static String VOICE_GAIN_DB = "voice_gain_db";
        public final static int VOICE_GAIN_DB_DEFAULT_VALUE = 0;

        // Record the microphone at 48 kHz and bring it down to Android Auto's
        // rate in the app (AudioInput, Decimator). A test, off by default: it
        // helps only if the kernel's minimum capture period is counted in
        // frames; the statistics (hw, mic-hw) show the real block.
        public final static String MIC_FAST_CAPTURE = "mic_fast_capture";
        public final static boolean MIC_FAST_CAPTURE_DEFAULT_VALUE = false;

        public boolean micFastCapture() {
            return SP.getBoolean(MIC_FAST_CAPTURE, MIC_FAST_CAPTURE_DEFAULT_VALUE);
        }

        // The Honda captures the microphone in two channels (hw:0,1, 16 kHz
        // stereo); asked for mono, ALSA averages them. A test: record both,
        // show each one's level in the statistics, and send their average or
        // one of them (AudioInput.MIC_*). 0 = mono as before.
        public final static String MIC_CHANNEL = "mic_channel";
        public final static int MIC_CHANNEL_DEFAULT_VALUE = 0;

        public int micChannel() {
            return SP.getInt(MIC_CHANNEL, MIC_CHANNEL_DEFAULT_VALUE);
        }

        // Answer the phone's requests to open and close the microphone at
        // once, and open or close it afterwards (AudioInputService). A test,
        // off by default: the Carlinkit box seems to hold its voice back
        // until that answer arrives, which would cut the first words of what
        // Siri says as the microphone opens. Read at each request.
        public final static String MIC_ANSWER_FIRST = "mic_answer_first";
        public final static boolean MIC_ANSWER_FIRST_DEFAULT_VALUE = false;

        public boolean micAnswerFirst() {
            return SP.getBoolean(MIC_ANSWER_FIRST, MIC_ANSWER_FIRST_DEFAULT_VALUE);
        }

        // The echo canceller for calls (EchoCanceller): takes what JazzPlay
        // plays out of the microphone before it goes to the phone. Enabled
        // on Honda by TestProfiles.prepareHonda.
        // Read at each opening of the microphone.
        public final static String MIC_ECHO_CANCEL = "mic_echo_cancel";
        public final static boolean MIC_ECHO_CANCEL_DEFAULT_VALUE = false;

        public boolean micEchoCancel() {
            return SP.getBoolean(MIC_ECHO_CANCEL, MIC_ECHO_CANCEL_DEFAULT_VALUE);
        }

        // A plain gain on the microphone, dB (MicGain: 0 to 24 in steps of
        // 6), for a capture that comes in low. Read at each opening.
        public final static String MIC_GAIN_DB = "mic_gain_db";
        public final static int MIC_GAIN_DB_DEFAULT_VALUE = 0;

        public int micGainDb() {
            return SP.getInt(MIC_GAIN_DB, MIC_GAIN_DB_DEFAULT_VALUE);
        }

        // The delay it found in the last call, ms (-1: none yet): the next
        // one starts from it instead of searching from scratch.
        public final static String MIC_ECHO_DELAY_MS = "mic_echo_delay_ms";

        public int micEchoDelayMs() {
            return SP.getInt(MIC_ECHO_DELAY_MS, -1);
        }

        public void micEchoDelayMs(int delayMs) {
            SP.edit().putInt(MIC_ECHO_DELAY_MS, delayMs).apply();
        }

        public int voiceGainDb() {
            return SP.getInt(VOICE_GAIN_DB, VOICE_GAIN_DB_DEFAULT_VALUE);
        }

        public void setVoiceGainDb(int db) {
            SP.edit().putInt(VOICE_GAIN_DB, db).apply();
        }

        public boolean musicChannelEnabled(){
            return SP.getBoolean(MEDIA_ENABLE_CHANNEL, MEDIA_ENABLE_CHANNEL_DEFAULT_VALUE);
        }

        public void musicChannelEnabled(boolean value){
            SP.edit().putBoolean(MEDIA_ENABLE_CHANNEL, value).apply();
        }

        public int mediaSampleRate(){
            return SP.getInt(MEDIA_SAMPLERATE, MEDIA_SAMPLERATE_DEFAULT_VALUE);
        }

        public void mediaSampleRate(int value){
            SP.edit().putInt(MEDIA_SAMPLERATE, value).apply();
        }

        public int mediaSampleSize(){
            return SP.getInt(MEDIA_SAMPLESIZE, MEDIA_SAMPLESIZE_DEFAULT_VALUE);
        }

        public void mediaSampleSize(int value){
            SP.edit().putInt(MEDIA_SAMPLESIZE, value).apply();
        }

        public int mediaChannelCount(){
            return SP.getInt(MEDIA_CHANNELCOUNT, MEDIA_CHANNELCOUNT_DEFAULT_VALUE);
        }

        public void mediaChannelCount(int value){
            SP.edit().putInt(MEDIA_CHANNELCOUNT, value).apply();
        }

        public boolean speechAudioChannelEnabled(){
            return SP.getBoolean(SPEECH_ENABLE_CHANNEL, SPEECH_ENABLE_CHANNEL_DEFAULT_VALUE);
        }

        public void speechAudioChannelEnabled(boolean value){
            SP.edit().putBoolean(SPEECH_ENABLE_CHANNEL, value).apply();
        }

        public int speechSampleRate(){
            return SP.getInt(SPEECH_SAMPLERATE, SPEECH_SAMPLERATE_DEFAULT_VALUE);
        }

        public void speechSampleRate(int value){
            SP.edit().putInt(SPEECH_SAMPLERATE, value).apply();
        }

        public int speechSampleSize(){
            return SP.getInt(SPEECH_SAMPLESIZE, SPEECH_SAMPLESIZE_DEFAULT_VALUE);
        }

        public void speechSampleSize(int value){
            SP.edit().putInt(SPEECH_SAMPLESIZE, value).apply();
        }

        public int speechChannelCount(){
            return SP.getInt(SPEECH_CHANNELCOUNT, SPEECH_CHANNELCOUNT_DEFAULT_VALUE);
        }

        public void speechChannelCount(int value){
            SP.edit().putInt(SPEECH_CHANNELCOUNT, value).apply();
        }

        public int systemSampleRate(){
            return SP.getInt(SYSTEM_SAMPLERATE, SYSTEM_SAMPLERATE_DEFAULT_VALUE);
        }

        public void systemSampleRate(int value){
            SP.edit().putInt(SYSTEM_SAMPLERATE, value).apply();
        }

        public int systemSampleSize(){
            return SP.getInt(SYSTEM_SAMPLESIZE, SYSTEM_SAMPLESIZE_DEFAULT_VALUE);
        }

        public void systemSampleSize(int value){
            SP.edit().putInt(SYSTEM_SAMPLESIZE, value).apply();
        }

        public int systemChannelCount(){
            return SP.getInt(SYSTEM_CHANNELCOUNT, SYSTEM_CHANNELCOUNT_DEFAULT_VALUE);
        }

        public void systemChannelCount(int value){
            SP.edit().putInt(SYSTEM_CHANNELCOUNT, value).apply();
        }

        public int micSampleRate(){
            return SP.getInt(MIC_SAMPLERATE, MIC_SAMPLERATE_DEFAULT_VALUE);
        }

        public void micSampleRate(int value){
            SP.edit().putInt(MIC_SAMPLERATE, value).apply();
        }

        public int micSampleSize(){
            return SP.getInt(MIC_SAMPLESIZE, MIC_SAMPLESIZE_DEFAULT_VALUE);
        }

        public void micSampleSize(int value){
            SP.edit().putInt(MIC_SAMPLESIZE, value).apply();
        }

        public int micChannelCount(){
            return SP.getInt(MIC_CHANNELCOUNT, MIC_CHANNELCOUNT_DEFAULT_VALUE);
        }

        public void micChannelCount(int value){
            SP.edit().putInt(MIC_CHANNELCOUNT, value).apply();
        }

        public int micSource(){
            return SP.getInt(MIC_SOURCE, MIC_SOURCE_DEFAULT_VALUE);
        }

        public void micSource(int value){
            SP.edit().putInt(MIC_SOURCE, value).apply();
        }
    }

    public class Advanced extends Base{

        public static final String ROAD_VOICE_RECOVERY = "road_voice_recovery";
        public final static String ADVANCED_ENABLED_DEBUG = "enabledebug";
        public final static String ADVANCED_LOG_DIR = "logDir";
        public final static String ADVANCED_ENABLE_WIFI = "enableWiFi";
        public final static String ADVANCED_LOG_LEVEL = "logLevel";
        public final static String ADVANCED_LOG_PROTOCOL = "logProtocol";
        public final static String ADVANCED_THREADS_NUM = "threads";
        public final static String ADVANCED_ENABLE_HONDA_INTEGRATION = "enablehondaintegration";
        // Was "enablehondamicvr", on by default: renamed so that every install
        // starts with it off (hirneagabriel fork, 2.6.9).
        public final static String ADVANCED_ENABLE_HONDA_MIC_VR = "carvoicemode";
        public final static String ADVANCED_USE_BT_MIC_VR = "usebtmicvr";
        public final static String ADVANCED_ENABLE_HONDA_IMID = "enablehondaimid";
        public final static String ADVANCED_SW_MODE = "swmode";
        public final static String ADVANCED_MODEMGRAUDIOVIDEO_IDX = "modemgraudiovideoidx";
        public final static String ADVANCED_MODEMGRVIDEO_IDX = "modemgrvideoidx";
        public final static String ADVANCED_SW_IDX = "steeringwheelidx";
        public final static String ADVANCED_HONDA_KEEP_SOURCE = "hondakeepsourceonscreen";
        public final static String ADVANCED_HONDA_RETURN_TO_PROJECTION = "hondareturntoprojection";
        public final static String ADVANCED_HONDA_BLOCK_BT_VOICE = "hondablockbtvoice";

        // On while the fork is being tuned: each drive leaves its log on the USB stick (ODALog keeps the
        // last few, and logs only to a USB stick, never to the head unit's own storage).
        public final static boolean ADVANCED_ENABLED_DEBUG_DEFAULT_VALUE = true;
        public final static String ADVANCED_LOG_DIR_DEFAULT_VALUE = "/mnt/sdcard/usbdrive2/ODA-fork/";
        public final static boolean ADVANCED_ENABLE_WIFI_DEFAULT_VALUE = false;
        public final static int ADVANCED_LOG_LEVEL_DEFAULT_VALUE = ILog.DEFAULT_LOG_LEVEL;
        public final static boolean ADVANCED_LOG_PROTOCOL_DEFAULT_VALUE = false;
        public final static int ADVANCED_THREADS_NUM_DEFAULT_VALUE = 4;
        public final static boolean ADVANCED_ENABLE_HONDA_INTEGRATION_DEFAULT_VALUE = true;
        // Off: the head unit's voice mode takes the microphone and Android Auto
        // hears silence (measured on a Civic with the same unit by the
        // hirneagabriel fork); it also requests channel 133 (VoiceTag), which
        // the vieiraEverton fork found to block the microphone driver.
        public final static boolean ADVANCED_ENABLE_HONDA_MIC_VR_DEFAULT_VALUE = false;
        public final static boolean ADVANCED_USE_BT_MIC_VR_DEFAULT_VALUE = false;
        public final static boolean ADVANCED_ENABLE_HONDA_IMID_DEFAULT_VALUE = false;
        public final static boolean ADVANCED_HONDA_KEEP_SOURCE_DEFAULT_VALUE = true;
        public final static boolean ADVANCED_HONDA_RETURN_TO_PROJECTION_DEFAULT_VALUE = true;
        public final static boolean ADVANCED_HONDA_BLOCK_BT_VOICE_DEFAULT_VALUE = false;
        public final static String ADVANCED_SW_MODE_DEFAULT_VALUE = "SW SERVICE";
        public final static int ADVANCED_MODEMGRAUDIOVIDEO_IDX_DEFAULT_VALUE = 197; // 223 appmode, 220 appmodepic, 213 3rd party, 214 3rd party pic, 197 bt, 92 cam, 98 cd, 196 dab, 216 hdmi, 201 ipod, 222 mirrolink, 221 mirrorlink pic, 255 off, 87 phone, 198 tel rcv, 199 usb audio, 133 voicetag, 136 siri, 96 radio
        public final static int ADVANCED_MODEMGRVIDEO_IDX_DEFAULT_VALUE = 133; // 223 appmode, 220 appmodepic, 213 3rd party, 214 3rd party pic, 197 bt, 92 cam, 98 cd, 196 dab, 216 hdmi, 201 ipod, 222 mirrolink, 221 mirrorlink pic, 255 off, 87 phone, 198 tel rcv, 199 usb audio, 133 voicetag, 136 siri, 96 radio
        public final static int ADVANCED_SW_IDX_DEFAULT_VALUE = 260; // 258 source, 263 source header, 259 disp, 260 menu, 265 launcher, 266 imid

        public void logDir(String logDir){
            SP.edit().putString(ADVANCED_LOG_DIR, logDir).apply();
        }

        public String logDir(){
            return SP.getString(ADVANCED_LOG_DIR, ADVANCED_LOG_DIR_DEFAULT_VALUE);
        }

        public void enabledDebug(boolean enabled){
            SP.edit().putBoolean(ADVANCED_ENABLED_DEBUG, enabled).apply();
        }

        public boolean enabledDebug(){
            return it.smg.hu.BuildConfig.DEBUG && SP.getBoolean(ADVANCED_ENABLED_DEBUG, ADVANCED_ENABLED_DEBUG_DEFAULT_VALUE);
        }

        public void enableWiFi(boolean enabled){
            SP.edit().putBoolean(ADVANCED_ENABLE_WIFI, enabled).apply();
        }

        public boolean enableWiFi(){
            return SP.getBoolean(ADVANCED_ENABLE_WIFI, ADVANCED_ENABLE_WIFI_DEFAULT_VALUE);
        }


        public int logLevel(){
            return it.smg.hu.BuildConfig.DEBUG
                    ? SP.getInt(ADVANCED_LOG_LEVEL, ADVANCED_LOG_LEVEL_DEFAULT_VALUE) : android.util.Log.ERROR;
        }

        public void logLevel(int logLevel){
            SP.edit().putInt(ADVANCED_LOG_LEVEL, logLevel).apply();
        }

        public boolean logProtocol(){
            return it.smg.hu.BuildConfig.DEBUG && SP.getBoolean(ADVANCED_LOG_PROTOCOL, ADVANCED_LOG_PROTOCOL_DEFAULT_VALUE);
        }

        public void logProtocol(boolean logProtocol){
            SP.edit().putBoolean(ADVANCED_LOG_PROTOCOL, logProtocol).apply();
        }

        public int threads(){
            return SP.getInt(ADVANCED_THREADS_NUM, ADVANCED_THREADS_NUM_DEFAULT_VALUE);
        }

        public void threads(int threads){
            SP.edit().putInt(ADVANCED_THREADS_NUM, threads).apply();
        }

        public boolean hondaIntegrationEnabled(){
            return SP.getBoolean(ADVANCED_ENABLE_HONDA_INTEGRATION, ADVANCED_ENABLE_HONDA_INTEGRATION_DEFAULT_VALUE)
                    && HondaPlatform.isAvailable();
        }

        public void hondaIntegrationEnabled(boolean integration){
            SP.edit().putBoolean(ADVANCED_ENABLE_HONDA_INTEGRATION, integration).apply();
        }

        public boolean hondaMicVrEnabled() {
            return SP.getBoolean(ADVANCED_ENABLE_HONDA_MIC_VR, ADVANCED_ENABLE_HONDA_MIC_VR_DEFAULT_VALUE);
        }

        public void hondaMicVrEnabled(boolean enabled) {
            SP.edit().putBoolean(ADVANCED_ENABLE_HONDA_MIC_VR, enabled).apply();
        }

        public boolean useBtMicVr() {
            return SP.getBoolean(ADVANCED_USE_BT_MIC_VR, ADVANCED_USE_BT_MIC_VR_DEFAULT_VALUE);
        }

        /**
         * While the projection is on screen it is the head unit's audio
         * source, even with the media paused or the radio on before, so the
         * steering wheel keys reach it: the head unit delivers them to the
         * current source. Off: the projection takes the source only while its
         * media plays.
         */
        public boolean keepSourceOnScreen() {
            return SP.getBoolean(ADVANCED_HONDA_KEEP_SOURCE, ADVANCED_HONDA_KEEP_SOURCE_DEFAULT_VALUE);
        }

        /** Bring the projection back after a call, the reverse camera, Siri or the Honda voice commands. */
        public boolean returnToProjection() {
            return SP.getBoolean(ADVANCED_HONDA_RETURN_TO_PROJECTION, ADVANCED_HONDA_RETURN_TO_PROJECTION_DEFAULT_VALUE);
        }

        /** Experimental: hold the Bluetooth voice control rights while the projection is on screen. */
        public boolean blockHondaBtVoice() {
            return SP.getBoolean(ADVANCED_HONDA_BLOCK_BT_VOICE, ADVANCED_HONDA_BLOCK_BT_VOICE_DEFAULT_VALUE);
        }

        public void useBtMicVr(boolean enabled) {
            SP.edit().putBoolean(ADVANCED_USE_BT_MIC_VR, enabled).apply();
        }

        public boolean hondaImidEnabled() {
            return SP.getBoolean(ADVANCED_ENABLE_HONDA_IMID, ADVANCED_ENABLE_HONDA_IMID_DEFAULT_VALUE);
        }

        public void hondaImidEnabled(boolean enabled) {
            SP.edit().putBoolean(ADVANCED_ENABLE_HONDA_IMID, enabled).apply();
        }


        public String swMode(){
            return SP.getString(ADVANCED_SW_MODE, ADVANCED_SW_MODE_DEFAULT_VALUE);
        }

        public void swMode(String mode){
            SP.edit().putString(ADVANCED_SW_MODE, mode).apply();
        }

        public int modeMgrAudioVideoIdx(){
            return SP.getInt(ADVANCED_MODEMGRAUDIOVIDEO_IDX, ADVANCED_MODEMGRAUDIOVIDEO_IDX_DEFAULT_VALUE);
        }

        public void modeMgrAudioVideoIdx(int idx){
            SP.edit().putInt(ADVANCED_MODEMGRAUDIOVIDEO_IDX, idx).apply();
        }

        public int modeMgrVideoIdx(){
            return SP.getInt(ADVANCED_MODEMGRVIDEO_IDX, ADVANCED_MODEMGRVIDEO_IDX_DEFAULT_VALUE);
        }

        public void modeMgrVideoIdx(int idx){
            SP.edit().putInt(ADVANCED_MODEMGRVIDEO_IDX, idx).apply();
        }

        public int steeringWheelIdx(){
            return SP.getInt(ADVANCED_SW_IDX, ADVANCED_SW_IDX_DEFAULT_VALUE);
        }

        public void steeringWheelIdx(int idx){
            SP.edit().putInt(ADVANCED_SW_IDX, idx).apply();
        }
    }

    public class Appearance extends Base {
        public static final String DARK_THEME = "darkTheme";
        public static final boolean DARK_THEME_DEFAULT_VALUE = true;
        /** App language: "it", "en", "pt" or AppLocale.SYSTEM. */
        public static final String LANGUAGE = "language";
        public static final String LANGUAGE_DEFAULT_VALUE = "it";

        public String language() {
            return get(LANGUAGE, LANGUAGE_DEFAULT_VALUE);
        }

        public void language(String value) {
            set(LANGUAGE, value);
        }

        public boolean darkTheme() {
            return get(DARK_THEME, DARK_THEME_DEFAULT_VALUE);
        }

        public void darkTheme(boolean enabled) {
            set(DARK_THEME, enabled);
        }
    }

    /** The preferences as the test profiles and the guided tests see them (TestProfiles, TestGuide). */
    /** Where InterruptionMark keeps its two marks. */
    public it.smg.hu.projection.InterruptionMark.Store interruptionStore() {
        return new it.smg.hu.projection.InterruptionMark.Store() {
            @Override
            public boolean open() {
                return marks_.getBoolean("open", false);
            }

            @Override
            public void open(boolean open) {
                marks_.edit().putBoolean("open", open).apply();
            }

            @Override
            public boolean owed() {
                return marks_.getBoolean("owed", false);
            }

            @Override
            public void owed(boolean owed) {
                marks_.edit().putBoolean("owed", owed).apply();
            }
        };
    }

    public TestProfiles.Store testStore() {
        return new TestProfiles.Store() {
            @Override
            public boolean getBoolean(String key, boolean fallback) {
                return SP.getBoolean(key, fallback);
            }

            @Override
            public int getInt(String key, int fallback) {
                return SP.getInt(key, fallback);
            }

            @Override
            public void putBoolean(String key, boolean value) {
                SP.edit().putBoolean(key, value).apply();
            }

            @Override
            public void putInt(String key, int value) {
                SP.edit().putInt(key, value).apply();
            }
        };
    }

    public class Base {
        private Base(){}

        public String get(String key, String defaultValue){
            return SP.getString(key, defaultValue);
        }

        public void set(String key, String value){
            SP.edit().putString(key, value).apply();
        }

        public boolean get(String key, boolean defaultValue) {
            return SP.getBoolean(key, defaultValue);
        }

        public void set(String key, boolean value) {
            SP.edit().putBoolean(key, value).apply();
        }

        public int get(String key, int defaultValue){
            return SP.getInt(key, defaultValue);
        }

        public void set(String key, int value){
            SP.edit().putInt(key, value).apply();
        }
    }
}
