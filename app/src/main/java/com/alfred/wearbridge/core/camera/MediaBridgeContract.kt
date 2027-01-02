package com.alfred.wearbridge.core.camera

import com.alfred.wearbridge.core.contract.PackageNames

/**
 * Shared IPC contract, config keys, and protocol constants between the hooked Galaxy Wearable
 * plugin processes and the WearBridge companion app for:
 * - Feature #6: Voice Recorder Wi-Fi Direct unlock + Xiaomi Sound Recorder auto-import
 * - Feature #7: Watch Camera Controller Tier A (shutter, timer, recording, zoom, thumbnail reply)
 */
object MediaBridgeContract {
    // ---- Remote preference keys (synced via SyncConfig -> HookRuntime.remotePreferences()) ----
    const val KEY_VOICE_RECORDER_ENHANCE_ENABLED = "voice_recorder_enhance_enabled"
    const val KEY_VOICE_RECORDER_MI_IMPORT = "voice_recorder_mi_import"
    const val KEY_VOICE_RECORDER_EXPORT_DIR = "voice_recorder_export_dir"
    const val KEY_CAMERA_CONTROLLER_ENABLED = "camera_controller_enabled"

    const val DEFAULT_VOICE_RECORDER_ENHANCE_ENABLED = true
    const val DEFAULT_VOICE_RECORDER_MI_IMPORT = true
    const val DEFAULT_CAMERA_CONTROLLER_ENABLED = false

    // ---- IPC Broadcast Actions ----
    const val ACTION_CAMERA_COMMAND = "com.alfred.wearbridge.action.CAMERA_COMMAND"
    const val ACTION_CAMERA_THUMBNAIL = "com.alfred.wearbridge.action.CAMERA_THUMBNAIL"
    const val ACTION_CAMERA_STATE_PUSH = "com.alfred.wearbridge.action.CAMERA_STATE_PUSH"
    const val ACTION_RECORDER_FILE_RECEIVED = "com.alfred.wearbridge.action.RECORDER_FILE_RECEIVED"

    // ---- Synchronous ContentProvider IPC (bypasses OEM cached-broadcast deferral / HyperOS Greezer) ----
    const val COMMAND_PROVIDER_AUTHORITY = "${PackageNames.MODULE}.bridge.command"
    const val COMMAND_PROVIDER_URI = "content://$COMMAND_PROVIDER_AUTHORITY"
    const val METHOD_CAMERA_COMMAND = "camera_command"
    const val METHOD_CAMERA_PREVIEW_STOPPED = "camera_preview_stopped"
    const val EXTRA_HANDLED = "handled"
    const val EXTRA_REPLY_COMMANDS = "reply_commands"
    const val EXTRA_REPLY_VALUES = "reply_values"
    const val EXTRA_REPLY_MESSENGER = "reply_messenger"
    const val EXTRA_SESSION_GEN = "session_gen"
    const val EXTRA_STOP_REASON = "stop_reason"

    // ---- Binder Messenger callback message codes (WearBridge -> Watch Plugin async push) ----
    const val MSG_CAMERA_STATE_PUSH = 1
    const val MSG_CAMERA_THUMBNAIL_PUSH = 2

    // ---- Camera preview background stop reasons ----
    const val REASON_CAMERA_BACKGROUNDED = "camera_backgrounded"
    const val REASON_SCREEN_OFF = "screen_off"
    const val REASON_CAMERA_LAUNCH_TIMEOUT = "camera_launch_timeout"

    // ---- IPC Extras ----
    const val EXTRA_COMMAND = "command"
    const val EXTRA_VALUE = "value"
    const val EXTRA_PLUGIN_PACKAGE = "plugin_package"
    const val EXTRA_WATCH_BT_MAC = "watch_bt_mac"
    const val EXTRA_WATCH_APP_VERSION = "watch_app_version"
    const val EXTRA_WATCH_MIRRORING_TYPE = "watch_mirroring_type"
    const val EXTRA_THUMBNAIL_BYTES = "thumbnail_bytes"
    const val EXTRA_MIME_TYPE = "mime_type"
    const val EXTRA_TIMESTAMP = "timestamp"
    const val EXTRA_SOURCE_PATH = "source_path"
    const val EXTRA_FILE_NAME = "file_name"

    // ---- Thumbnail constraints ----
    const val THUMBNAIL_MAX_EDGE_PX = 320
    const val THUMBNAIL_JPEG_QUALITY = 75
    const val THUMBNAIL_MAX_BYTES = 180 * 1024
    const val MIME_IMAGE_JPEG = "image/jpeg"
    const val THUMBNAIL_TYPE_PHOTO = 0
    const val THUMBNAIL_TYPE_VIDEO = 1

    // ---- Camera Controller DataLayer paths & OOBE enable payload ----
    const val PATH_CAMERA_CONTROLLER = "/camera_controller"
    const val PATH_CAMERA_CONTROLLER_OOBE = "/camera_controller_oobe"
    const val PATH_CAMERA_CONTROLLER_IMAGE = "/camera_controller_image"
    const val ONE_UI_VERSION_BT_MIRRORING_MIN = 50101
    const val ONE_UI_VERSION_ASSIST_PANEL_MIN = 90000
    const val OOBE_ENABLE_ONE_UI_VERSION = 70000
    const val OOBE_ENABLE_ONE_UI_VERSION_STR = "70000"
    const val OOBE_APP_DISABLE = "app_disable"

    // ---- Camera Controller Watch -> Phone command IDs (verified against ProviderConstant.java & v5.0.00.33) ----
    const val CMD_NOTIFY_APP_VERSION = "notify-app-version"
    const val CMD_NOTIFY_MIRRORING_TYPE = "notify-camera-controller-mirroring-type"
    const val CMD_REQUEST_CAMERA_START = "request-camera-start"
    const val CMD_NOTIFY_APP_LAUNCHED = "notify-camera-controller-app-launched"
    const val CMD_NOTIFY_APP_PAUSED = "notify-camera-controller-app-paused"
    const val CMD_NOTIFY_APP_RESUMED = "notify-camera-controller-app-resumed"
    const val CMD_REQUEST_CAMERA_TERMINATE = "request-camera-terminate"
    const val CMD_NOTIFY_APP_TERMINATED = "notify-camera-controller-app-terminated"
    const val CMD_REQUEST_TAKE_PICTURE = "request-take-picture"
    const val CMD_REQUEST_START_BURST = "request-start-burst"
    const val CMD_REQUEST_STOP_BURST = "request-stop-burst"
    const val CMD_REQUEST_STOP_SINGLE_TAKE = "request-stop-single-take-capture"
    const val CMD_REQUEST_START_RECORDING = "request-start-recording"
    const val CMD_REQUEST_STOP_RECORDING = "request-stop-recording"
    const val CMD_CANCEL_PHONE_RECORDING = "cancel-phone-recording"
    const val CMD_REQUEST_PAUSE_RECORDING = "request-pause-recording"
    const val CMD_REQUEST_RESUME_RECORDING = "request-resume-recording"
    const val CMD_REQUEST_SWITCH_TO_PHOTO = "request-switch-to-photo"
    const val CMD_REQUEST_SWITCH_TO_VIDEO = "request-switch-to-video"
    const val CMD_REQUEST_CURRENT_STATES = "request-current-states"
    const val CMD_REQUEST_CANCEL_TIMER = "request-cancel-timer"
    const val CMD_SET_TIMER_STATE = "set-timer-state"
    const val CMD_SET_ZOOM_LEVEL = "set-zoom-level"
    const val CMD_INCREASE_ZOOM_VALUE = "increase-zoom-value"
    const val CMD_DECREASE_ZOOM_VALUE = "decrease-zoom-value"
    const val CMD_SET_LENS_STATE = "set-lens-state"
    const val CMD_SET_FLASH_STATE = "set-flash-state"
    const val CMD_REQUEST_MOTION_PHOTO = "request-motion-photo"
    const val CMD_SET_TOUCH_FOCUS = "set-touch-focus"
    const val CMD_REQUEST_WFD_ON = "request-wfd-on"
    const val CMD_REQUEST_WFD_DISCONNECT = "request-wfd-disconnect"
    const val CMD_NOTIFY_IS_WATCH_MEMORY_FULL = "notify-is-watch-memory-full"

    // ---- Camera Controller Phone -> Watch state/event IDs (verified against ProviderConstant.java & v5.0.00.33) ----
    const val EVT_ON_CAMERA_STARTED = "on-camera-started"
    const val EVT_ON_CAMERA_TERMINATED = "on-camera-terminated"
    const val EVT_ON_PICTURE_TAKEN = "on-picture-taken"
    const val EVT_ON_START_CAPTURE = "on-start-capture"
    const val EVT_ON_STOP_CAPTURE = "on-stop-capture"
    const val EVT_ON_STOP_BURST = "on-stop-burst"
    const val EVT_ON_START_RECORDING = "on-start-recording"
    const val EVT_ON_STOP_RECORDING = "on-stop-recording"
    const val EVT_ON_PAUSE_RECORDING = "on-pause-recording"
    const val EVT_ON_RESUME_RECORDING = "on-resume-recording"
    const val EVT_ON_SET_CURRENT_STATES = "on-set-current-states"
    const val EVT_ON_SET_CAMERA_STATE = "on-set-camera-state"
    const val EVT_ON_SET_SPECIAL_STATES = "on-set-special-states"
    const val EVT_ON_PRESENTATION_INITIALIZED = "on-presentation-initialized"
    const val EVT_ON_SET_TIMER_STATE = "on-set-timer-state"
    const val EVT_ON_TIMER_START = "on_timer_start"
    const val EVT_ON_CANCEL_TIMER = "on-cancel-timer"
    const val EVT_ON_SET_ZOOM_LEVEL = "on-set-zoom-level"
    const val EVT_ON_SET_ZOOM_RANGE = "on-set-zoom-range"
    const val EVT_ON_SET_LENS_STATE = "on-set-lens-state"
    const val EVT_ON_SET_FLASH_STATE = "on-set-flash-state"
    const val EVT_ON_SET_MOTION_PHOTO = "on-set-motion-photo"
    const val EVT_ON_SET_SUPPORTED = "on-set-supported"
    const val EVT_ON_SUPPORT_PHOTO_VIDEO_MODE_CHANGE = "on-support-photo-video-mode-change"
    const val EVT_ON_UPDATE_THUMBNAIL = "on-update-thumbnail"
    const val EVT_ON_UPDATE_THUMBNAIL2 = "on-update-thumbnail2"
    const val EVT_REQUEST_IS_WATCH_MEMORY_FULL = "request-is-watch-memory-full"
    const val EVT_SCREEN_UNLOCKED = "screen-unlocked"
    const val EVT_SCREEN_LOCKED = "screen-locked"
    const val EVT_ENABLE_WATCH_APP = "wearbridge-enable-watch-app"

    // ---- LiteMirroringAgent Bluetooth RFCOMM H.264 live preview constants ----
    const val BT_SPP_MEDIA_UUID = "bbe255c0-200a-11e0-ac64-0800200c9a66"
    const val BT_SPP_CONTROL_UUID = "79910020-a8ec-11ed-afa1-0242ac120002"
    const val PREVIEW_STREAM_WIDTH = 640
    const val PREVIEW_STREAM_HEIGHT = 640
    const val PREVIEW_STREAM_FPS = 20
    const val PREVIEW_STREAM_BITRATE = 400_000
    const val PREVIEW_PROCESS_NICE_NAME = "wearbridge_cam_preview"
    const val PREVIEW_CTL_SOCKET_NAME = "wearbridge_cam_preview_ctl"

    // ---- Voice Recorder paths ----
    const val DEFAULT_MI_SOUND_RECORDER_DIR = "/sdcard/MIUI/sound_recorder"
    const val DEFAULT_COLOROS_SOUND_RECORDER_DIR = "/sdcard/Music/Recordings/Standard Recordings"
    const val DEFAULT_COLOROS_WATCH_RECORDER_DIR = "/sdcard/Music/Recordings/Watch Recordings"
    const val DEFAULT_FLYME_SOUND_RECORDER_DIR = "/sdcard/Recorder"
    const val DEFAULT_VIVO_SOUND_RECORDER_DIR = "/sdcard/Record/Recordings"
    const val DEFAULT_GENERIC_SOUND_RECORDER_DIR = "/sdcard/Recordings/WearBridge"
    const val XIAOMI_CAMERA_PACKAGE = "com.android.camera"
    const val XIAOMI_CAMERA_ACTIVITY = "com.android.camera/.Camera"
    const val COLOROS_CAMERA_PACKAGE = "com.oplus.camera"
    const val GOOGLE_CAMERA_PACKAGE = "com.google.android.GoogleCamera"
}
