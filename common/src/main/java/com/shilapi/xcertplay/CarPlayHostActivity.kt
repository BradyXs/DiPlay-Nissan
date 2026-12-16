package com.shilapi.xcertplay

import com.shilapi.xcertplay.settings.SettingsCategory
import com.shilapi.xcertplay.connection.DiPlayPreferences
import com.shilapi.xcertplay.ui.components.DiPlayCardUi

import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.animation.ValueAnimator
import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.content.res.ColorStateList
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.MediaCodecList
import android.media.MediaFormat
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.provider.Settings
import android.text.Editable
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.util.Log
import android.view.Gravity
import android.view.MotionEvent
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.TextureView
import android.view.ViewTreeObserver
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.LinearInterpolator
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import androidx.core.content.ContextCompat
import androidx.core.widget.CompoundButtonCompat
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.shilapi.xcertplay.airplay.CarPlayMediaButton
import com.shilapi.xcertplay.airplay.AirPlayConfig
import com.shilapi.xcertplay.airplay.AirPlayDisplaySettings
import com.shilapi.xcertplay.airplay.AirPlayPhysicalSizeBasis
import com.shilapi.xcertplay.airplay.AirPlayPhysicalSizeMm
import com.shilapi.xcertplay.airplay.CarPlayDisplayScale
import com.shilapi.xcertplay.airplay.CarPlayUiScale
import com.shilapi.xcertplay.airplay.AirPlayDisplayConfig
import com.shilapi.xcertplay.airplay.AirPlayIdentity
import com.shilapi.xcertplay.airplay.AirPlayIcon
import com.shilapi.xcertplay.airplay.AirPlaySafeArea
import com.shilapi.xcertplay.airplay.AirPlaySession
import com.shilapi.xcertplay.airplay.AirPlaySessionListener
import com.shilapi.xcertplay.airplay.CarPlayMediaEngine
import com.shilapi.xcertplay.airplay.SafeAreaRect
import com.shilapi.xcertplay.host.R
import com.shilapi.xcertplay.location.AndroidCarPlayLocationProvider
import com.shilapi.xcertplay.media.AndroidMediaSink
import com.shilapi.xcertplay.media.CarPlayTouchMapper
import com.shilapi.xcertplay.media.CarPlayVideoLayout
import com.shilapi.xcertplay.network.CarPlayVpnService
import com.shilapi.xcertplay.orchestration.CarPlayController
import com.shilapi.xcertplay.orchestration.CarPlayRecoveryAction
import com.shilapi.xcertplay.orchestration.CarPlayRuntimeConfig
import com.shilapi.xcertplay.network.WirelessStartupFailure
import com.shilapi.xcertplay.network.WirelessStartupPolicy
import com.shilapi.xcertplay.orchestration.CarPlayStatus
import com.shilapi.xcertplay.orchestration.CarPlayTransport
import com.shilapi.xcertplay.orchestration.ManualHotspotBand
import com.shilapi.xcertplay.orchestration.ManualHotspotSecurity
import com.shilapi.xcertplay.orchestration.MfiTarget
import com.shilapi.xcertplay.orchestration.WirelessHotspotMode
import com.shilapi.xcertplay.orchestration.isManualHotspotChannelCompatible
import com.shilapi.xcertplay.settings.ConnectionSettingsSection
import com.shilapi.xcertplay.settings.DisplaySettingsSection
import com.shilapi.xcertplay.settings.SettingsTheme
import com.shilapi.xcertplay.settings.SettingsWidgets
import com.shilapi.xcertplay.transport.Iap2IdentificationConfig
import com.shilapi.xcertplay.transport.Iap2LocationProvider
import com.shilapi.xcertplay.transport.IphoneUsbMatcher
import com.shilapi.xcertplay.transport.UsbDeviceId
import java.io.File
import java.text.SimpleDateFormat
import java.util.ArrayDeque
import java.util.Date
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.roundToInt

/**
 * Full-screen CarPlay host. It renders decoded video through a [TextureView], forwards touch to
 * the active AirPlay session, and drives the complete wired or wireless bring-up through
 * [CarPlayController].
 *
 * Apple devices are discovered by vendor ID; CH341 uses the configured VID/PID below.
 */
class CarPlayHostActivity : ComponentActivity() {
    private var connectionPanel: View? = null
    private var projectionRestorePending = false
    private val projectionRestoreTimeout = Runnable {
        if (!projectionRestorePending) return@Runnable
        projectionRestorePending = false
        appendLog("Projection restore grace period expired before a fresh video frame")
        updateDebugOverlays()
    }
    private var wifiRecoveryButton: View? = null
    private var reconnectAttempts = 0
    private val callKeyPresses = WheelKeyPresses()
    private val legacySiriPresses = mutableSetOf<Triple<Int, Int, Int>>()
    private val startupRetryBudget = WirelessStartupRetryBudget()
    private var startupRetryStopped = false
    private var startupRetryButton: View? = null
    private var startupFailureGeneration = -1
    private lateinit var airPlayIdentity: AirPlayIdentity
    private var languagePreferenceAtCreate = AppLocale.SYSTEM

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLocale.wrap(newBase))
    }

    // CH341 USB\VID_1A86&PID_5512&REV_0304 is the deployment-supplied bridge identity.
    private fun createRuntimeConfig(): CarPlayRuntimeConfig = CarPlayRuntimeConfig(
        mfiTarget = mfiTarget,
        ch341Devices = if (mfiTarget == MfiTarget.USB_CH341) {
            listOf(UsbDeviceId(0x1a86, 0x5512))
        } else {
            emptyList()
        },
        // The CP latches its I2C address from the RST level at its own power-up, so the host must
        // not pulse RST before discovery. Driving D0 re-latches the part onto the alternate
        // address (0x10), where the accessory certificate is not readable. Leave RST at its
        // hardware pull (VCC -> 0x11) and let the scanner find the part with its certificate.
        // Set this back to 0 to restore the D0 pulse.
        ch341MfiResetGpio = null,
        linuxI2cPath = if (mfiTarget == MfiTarget.I2C) mfiI2cPath.trim() else null,
        remoteMfiServer = remoteMfiServer.trim().takeIf { it.isNotEmpty() },
        remoteMfiToken = remoteMfiToken.takeIf { it.isNotEmpty() },
        identification = Iap2IdentificationConfig(
            name = "DiPlay",
            modelIdentifier = normalizedModel(),
            manufacturer = normalizedManufacturer(),
            serialNumber = "DIPLAY-" + DiPlayBootstrap.deviceId(airPlayIdentity).replace(":", ""),
            firmwareVersion = "0.1.0",
            hardwareVersion = "1.0",
            carPlayUsbInterfaceNumber = 3,
            locationInformationEnabled = locationReportingEnabled,
            laneGuidanceEnabled = com.shilapi.xcertplay.host.BuildConfig.NISSAN_ANDROID_44_PROFILE,
        ),
        label = "DiPlay",
        hostName = "diplay-" + DiPlayBootstrap.deviceId(airPlayIdentity).replace(":", "").lowercase(),
        hostMac = DiPlayBootstrap.deviceId(airPlayIdentity).split(":").map { it.toInt(16).toByte() }.toByteArray(),
        wirelessBluetoothDeviceAddress = DiPlayPreferences.phoneAddress(this),
        transport = if (wirelessEnabled) CarPlayTransport.WIRELESS else CarPlayTransport.WIRED,
        wirelessHotspotMode = wirelessHotspotMode,
        wifiP2pPreferredChannel = AirPlayPersistence.loadWifiP2pPreferredChannel(this),
        manualHotspotSsid = manualHotspotSsid,
        manualHotspotPassphrase = manualHotspotPassphrase,
        manualHotspotBand = manualHotspotBand,
        manualHotspotChannel = manualHotspotChannel,
        manualHotspotSecurity = manualHotspotSecurity,
        existingWifiSsid = existingWifiSsid,
        existingWifiPassphrase = existingWifiPassphrase,
        locationReportingEnabled = locationReportingEnabled,
    )

    private val vpnConsent =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            onVpnConsentResult(result.resultCode == RESULT_OK)
        }
    private val wirelessPermissions =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            awaitingWirelessPermissions = false
            wirelessPermissionsReady = hasRequiredWirelessPermissions()
            appendLog(
                if (wirelessPermissionsReady) {
                    "Wireless startup permissions granted"
                } else {
                    "Wireless startup permissions denied"
                },
            )
            maybeStartCarPlay()
        }
    private val microphonePermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            microphoneAvailable = granted
            microphonePermissionResolved = true
            appendLog(if (granted) "Microphone permission granted" else "Microphone permission denied")
            requestStartupPrerequisites()
        }
    private val locationPermission =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { grants ->
            awaitingLocationPermission = false
            locationPermissionAvailable = hasFineLocationPermission()
            if (locationPermissionAvailable) {
                appendLog("Location permission granted")
            } else if (locationReportingEnabled) {
                locationReportingEnabled = false
                AirPlayPersistence.saveLocationReportingEnabled(this@CarPlayHostActivity, false)
                val approximateOnly =
                    grants[Manifest.permission.ACCESS_COARSE_LOCATION] == true
                appendLog(
                    if (approximateOnly) {
                        "Precise location permission denied; location reporting disabled"
                    } else {
                        "Location permission denied; location reporting disabled"
                    },
                )
            }
            requestStartupPrerequisites()
        }

    // The full-window viewport stays independent of the letterboxed SurfaceView dimensions.
    private var videoView: View? = null
    private var fallbackVideoView: SurfaceView? = null
    private var fallbackVideoBounds: CarPlaySurfaceBounds? = null
    // Smooth video (a setting): SurfaceView output with frames released at the iPhone's frame time.
    private var smoothVideo = false
    // Direct SurfaceView output: hardware overlay without TextureView composition overhead.
    private var directSurfaceView = false
    private var visibleVideoFrameReleased = false
    @Volatile private var firstVideoInputAtElapsedMs = 0L
    @Volatile private var firstVideoInputGeneration = -1
    private val firstVideoInputPending = AtomicBoolean(false)
    private var firstFrameRecoveryAttempts = 0
    private var firstFrameRecoveryExhausted = false
    private var preserveVideoRecoveryOnNextStart = false
    private var videoCompatibilityProfileKey: String? = null
    private var videoCompatibilityResolutionPercent = 100
    private val firstFrameRecoveryWatchdog = Runnable { checkFirstFrameRecovery() }
    @Volatile private var detailedDiagnosticsEnabled = false
    // Sinks whose sessions are being torn down; their decoders may still render to the current surface
    // until they have released their codecs, so a destroyed surface is detached from them too. A restart
    // and a shutdown can overlap, so this is a set.
    private val retiringSinks = java.util.concurrent.CopyOnWriteArraySet<AndroidMediaSink>()
    internal var sinkReleaseWaitMillis = SINK_RELEASE_WAIT_MILLIS
    private var videoSurfaceProbe: ViewTreeObserver.OnPreDrawListener? = null
    private var gestureOverlay: View? = null
    private var hostRoot: FrameLayout? = null
    private var statusView: TextView? = null
    private var statusScrollView: ScrollView? = null
    private var stageStatusView: TextView? = null
    private var stageDiagnosticView: TextView? = null
    private var stageWatchdogGeneration = 0
    private var safeAreaEditor: View? = null
    private var safeAreaEditorView: SafeAreaEditorView? = null
    private var safeAreaEditSize: DisplaySize? = null
    private var safeAreaEditorActive = false
    private var pendingSafeAreaEditor = false
    private var sink: AndroidMediaSink? = null
    private var controller: CarPlayController? = null
    private val videoSurfaceOwner = CarPlayVideoSurfaceOwner<Surface>(
        detach = { surface ->
            sink?.clearSurface(SCREEN_TYPE_MAIN, surface)
            sink?.clearSurface(SCREEN_TYPE_ALT, surface)
        },
        release = { it.release() },
    )
    private val currentSurface: Surface? get() = videoSurfaceOwner.current
    private var currentSurfaceTexture: SurfaceTexture? = null
    private var activeDisplaySize: DisplaySize? = null
    private var pendingDisplaySize: DisplaySize? = null
    private var sessionDisplay: CarPlaySessionDisplay? = null
    private var touchOutsideContent = false
    private var displayScalePercent = 100
    private var displayScaleTenths = CarPlayDisplayScale.DEFAULT_TENTHS
    private var uiScalePercent = CarPlayUiScale.DEFAULT
    private var displayDiagnosticAttempt: String? = null
    private var hevcEnabled = true
    private var hevcSoftwareDecoderEnabled = false
    private var advancedAudioChannelMappingSupported = false
    private var advancedAudioChannelMapping = false
    private var navigationStreamType = android.media.AudioManager.STREAM_MUSIC
    private var manufacturer = AirPlayPersistence.DEFAULT_MANUFACTURER
    private var model = AirPlayPersistence.DEFAULT_MODEL
    private var oemLabel = AirPlayPersistence.DEFAULT_OEM_LABEL
    private var fps = AirPlayDisplaySettings.DEFAULT_FPS
    private var widthPhysicalMm = AirPlayDisplaySettings.DEFAULT_WIDTH_PHYSICAL_MM
    private var physicalSizeBasis = AirPlayDisplaySettings.DEFAULT_PHYSICAL_SIZE_BASIS
    private var maximumDetectedWidthPixels = 0
    private var maximumDetectedHeightPixels = 0
    private var rightHandDrive = false
    private var carPlayDock = CarPlayDock.AUTOMATIC
    /** The view areas the next session declares (see createAirPlayConfig). */
    private var pendingViewAreas: CarPlayViewAreas? = null
    /** The dock the running session declared; null before the first connection. */
    private var sessionDock: CarPlayDock? = null
    private var hideTopBar = true
    private var hideBottomBar = true
    private var safeAreaDrawOutside = true
    private var locationReportingEnabled = false
    private var locationPermissionAvailable = false
    private var microphoneAvailable = false
    private var microphonePermissionResolved = false
    private var wirelessEnabled = false
    private var mfiTarget = MfiTarget.LOCAL
    private var mfiI2cPath = AirPlayPersistence.DEFAULT_MFI_I2C_PATH
    private var remoteMfiServer = ""
    private var remoteMfiToken = ""
    private var wirelessPermissionsReady = false
    private var authenticationBootstrapReady = false
    private var authenticationBootstrapStarted = false
    private var wirelessHotspotMode = WirelessHotspotMode.WIFI_P2P
    private var manualHotspotSsid = ""
    private var existingWifiSsid = ""
    private var existingWifiPassphrase = ""
    private var manualHotspotPassphrase = ""
    private var manualHotspotBand = ManualHotspotBand.AUTO
    private var manualHotspotChannel = 0
    private var manualHotspotSecurity = ManualHotspotSecurity.OPEN
    private var awaitingVpnConsent = false
    private var vpnRecoveryPending = false
    private var coldUsbVpnDeadline: Long? = null
    private var recheckExistingVpnGrantOnly = false
    private val retryColdUsbVpn = Runnable {
        if (!wirelessEnabled && controller == null && !vpnReady && !awaitingVpnConsent &&
            !isFinishing && !isDestroyed && !shuttingDown.get() &&
            !CarPlayBackgroundSession.hasSession()) {
            if (!recheckExistingVpnGrantOnly) {
                requestVpnConsent()
            } else if (runCatching { CarPlayVpnService.prepare(this) == null }.getOrDefault(false)) {
                appendLog("USB startup: existing VPN grant became available")
                completeVpnPreparation()
            } else {
                scheduleColdUsbVpnCheck(existingGrantOnly = true)
            }
        }
    }
    private var vpnAutomaticRecoveries = 0
    private var awaitingWirelessPermissions = false
    private var awaitingLocationPermission = false
    private var vpnReady = false
    private var latestStage = "Preparing CarPlay"
    private var connectionProgress: CarPlayConnectionProgress? = null
    private var paintConnectionProgress: () -> Unit = {}
    private var connectionProgressFailed = false
    private var waitingGlow: View? = null
    private var waitingGlowAnimator: ObjectAnimator? = null
    private var projectionRestoreOverlay: View? = null
    private var darkMode = false
    private var paintWaitingScreen: () -> Unit = {}
    private var carPlayNightMode = CarPlayNightMode.SYSTEM
    private var nightSchedule = CarPlayNightSchedule()
    private var ambientLightThreshold = AmbientLightThreshold()
    private var ambientDelaySeconds = 2
    private var nightModeDiagnosticSource = ThemeModeDiagnostics.Source.CARPLAY_MODE
    private val nightModeController by lazy {
        CarPlayNightModeController(
            light = AndroidAmbientLight(this),
            scheduler = MainThreadNightModeScheduler(),
            initialNight = darkMode,
            headlights = if (com.shilapi.xcertplay.host.BuildConfig.NISSAN_ANDROID_44_PROFILE)
                NissanHeadlightSource(applicationContext, ::appendLog) else null,
            onNightChanged = { night ->
                darkMode = night
                paintWaitingScreen()
                appendLog("CarPlay switched to ${if (night) "night" else "day"} mode")
                logThemeState(nightModeDiagnosticSource, resources.configuration)
                syncAirPlayDarkMode(nightModeDiagnosticSource)
            },
        )
    }
    private val themeDiagnostics = ThemeModeDiagnostics()
    private var lastConfiguration: Configuration? = null
    private var activeAirPlaySession: AirPlaySession? = null
    private val activeScreenStreamTypes = mutableSetOf<Int>()
    private var handshakeResetInProgress = false
    private var startAfterHandshakeReset = false
    private var restartGeneration = 0
    private var reconnectScheduled = false
    private var forceWiredUsbReenumerationOnNextStart = false
    private var sessionLog: SessionLogFile? = null
    private var uiPageProbe: UiPageDrawProbe? = null
    private var uiActivityResumed = false
    private var activityCreateStartedAtNs = 0L
    private data class ConnectionStart(val atNanos: Long, val source: String)
    private var pendingConnectionStart: ConnectionStart? = null
    private var gestureFingerCount = 3
    private var settingsGestureHint: TextView? = null
    private var gestureSequenceActive = false
    private var gestureTracking = false
    private var gestureStartX = 0f
    private var gestureStartY = 0f
    private val shuttingDown = AtomicBoolean(false)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val authenticationBootstrapFallback = Runnable { startAuthenticationBootstrap() }
    private val teardownExecutor: ExecutorService = Executors.newSingleThreadExecutor()
    private val airPlayCommandExecutor: ExecutorService = Executors.newSingleThreadExecutor()
    private val authenticationBootstrapExecutor: ExecutorService = Executors.newSingleThreadExecutor()
    private val logLines = ArrayDeque<LogEntry>()
    private val expireOldLogLines = Runnable { refreshLogView(System.currentTimeMillis()) }
    // Some head units update resources.configuration for day/night without delivering
    // onConfigurationChanged, so poll while the activity is visible.
    private val pollConfiguration = object : Runnable {
        override fun run() {
            refreshConfiguration(source = ThemeModeDiagnostics.Source.POLL)
            mainHandler.postDelayed(this, CONFIGURATION_POLL_INTERVAL_MILLIS)
        }
    }
    private val applyDisplaySize = Runnable {
        val size = pendingDisplaySize ?: return@Runnable
        pendingDisplaySize = null
        applyDisplaySize(size)
    }

    private val textureListener = object : TextureView.SurfaceTextureListener {
        override fun onSurfaceTextureAvailable(texture: SurfaceTexture, width: Int, height: Int) {
            visibleVideoFrameReleased = false
            updateDebugOverlays()
            val existing = currentSurface
            val surface = if (
                existing != null &&
                currentSurfaceTexture === texture &&
                existing.isValid
            ) {
                existing
            } else {
                Surface(texture).also {
                    videoSurfaceOwner.replace(it, releaseOnDetach = true)
                    currentSurfaceTexture = texture
                }
            }
            appendLog(if (existing === surface) "Texture surface reused" else "Texture surface created")
            attachSurface(surface)
            if (CarPlayBackgroundSession.active && CarPlayBackgroundSession.hasRenderedVideoFrame) {
                appendLog("Restored CarPlay display surface; requesting a fresh main-screen frame")
                sink?.refreshPicture(SCREEN_TYPE_MAIN)
            }
            updateVideoLayout(width, height)
            scheduleDisplaySize(width, height)
        }

        override fun onSurfaceTextureSizeChanged(texture: SurfaceTexture, width: Int, height: Int) {
            updateVideoLayout(width, height)
            scheduleDisplaySize(width, height)
        }

        override fun onSurfaceTextureDestroyed(texture: SurfaceTexture): Boolean {
            if (currentSurfaceTexture !== texture) return true
            visibleVideoFrameReleased = false
            updateDebugOverlays()
            currentSurface?.let(videoSurfaceOwner::clear)
            currentSurfaceTexture = null
            appendLog("Texture surface destroyed")
            return true
        }

        override fun onSurfaceTextureUpdated(texture: SurfaceTexture) = Unit
    }

    private val fallbackSurfaceCallback = object : SurfaceHolder.Callback {
        override fun surfaceCreated(holder: SurfaceHolder) {
            if (isDestroyed || holder !== fallbackVideoView?.holder) return
            visibleVideoFrameReleased = false
            updateDebugOverlays()
            val surface = holder.surface
            videoSurfaceOwner.replace(surface, releaseOnDetach = false)
            appendLog("SurfaceView video surface created valid=${surface.isValid}")
            attachSurface(surface)
            // A still CarPlay screen sends no frames. Refresh after a surface restore so the
            // existing projection reappears without showing the connection progress panel.
            if (smoothVideo ||
                (CarPlayBackgroundSession.active && CarPlayBackgroundSession.hasRenderedVideoFrame)
            ) sink?.refreshPicture(SCREEN_TYPE_MAIN)
            videoView?.let { updateVideoLayout(it.width, it.height) }
        }

        override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
            if (holder !== fallbackVideoView?.holder) return
            // Holder dimensions describe the fitted video, not the host window/CarPlay canvas.
            videoView?.let { updateVideoLayout(it.width, it.height) }
        }

        override fun surfaceDestroyed(holder: SurfaceHolder) {
            visibleVideoFrameReleased = false
            updateDebugOverlays()
            val surface = holder.surface
            // The SurfaceHolder contract: nothing may render to the surface once this returns. Every decoder
            // is asked at once, then waited for against one deadline; each confirms once it has moved,
            // parked or released its codec, and closing decoders count once their workers exit. With
            // smooth video the live session's main decoder parks off screen and keeps its state.
            val live = sink
            val detaches = (listOfNotNull(live) + retiringSinks).distinct()
                .map { owner -> owner.beginSurfaceDetach(surface, parkMain = smoothVideo && owner === live) }
            val confirmed = detaches.map { it.await() }.all { it }
            videoSurfaceOwner.clear(surface)
            appendLog("SurfaceView video surface destroyed detachConfirmed=$confirmed")
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        NissanPhoneKeyProbe.ensureEnabled(this)
        pendingSafeAreaEditor = intent.getBooleanExtra(OPEN_SAFE_AREA_EDITOR_EXTRA, false)
        intent.removeExtra(OPEN_SAFE_AREA_EDITOR_EXTRA)
        activityCreateStartedAtNs = SystemClock.elapsedRealtimeNanos()
        if (savedInstanceState?.getInt("connectionTimingPid", -1) == Process.myPid()) {
            val start = savedInstanceState.getLong(CONNECTION_REQUESTED_AT_EXTRA, 0L)
            val source = savedInstanceState.getString("connectionTimingSource")
            if (start in 1..activityCreateStartedAtNs && source != null) {
                pendingConnectionStart = ConnectionStart(start, source)
            }
        } else {
            captureConnectionStart(intent, activityCreateStartedAtNs)
        }
        UiPageDiagnostics.initialize(applicationContext)
        UiPageDiagnostics.activityEvent("create", javaClass.simpleName, "carplay-host")
        uiPageProbe = UiPageDiagnostics.beginPage(
            this,
            from = "previous-activity",
            to = "carplay-host",
            reason = "activity-create",
        )
        val defaultsStartedAtNs = SystemClock.elapsedRealtimeNanos()
        AirPlayPersistence.applyNissanAndroid44DefaultsOnce(
            this,
            com.shilapi.xcertplay.host.BuildConfig.NISSAN_ANDROID_44_PROFILE,
        )
        logStartupStage("nissan-defaults", defaultsStartedAtNs)
        languagePreferenceAtCreate = AppLocale.preference(this)
        if (isIphoneUsbAttachment(intent)) {
            AirPlayPersistence.saveWirelessEnabled(this, false)
        }
        initializeSessionLog()
        beginProjectionRestore()
        lastConfiguration = Configuration(resources.configuration)
        darkMode = savedInstanceState?.getBoolean("carplay_night_active")
            ?: nightModeOrNull(resources.configuration.uiMode) ?: false
        logThemeState(ThemeModeDiagnostics.Source.CREATE, resources.configuration)
        advancedAudioChannelMappingSupported =
            resources.getBoolean(R.bool.config_advanced_audio_channel_mapping)
        val identityStartedAtNs = SystemClock.elapsedRealtimeNanos()
        airPlayIdentity = AirPlayPersistence.loadIdentity(this)
        logStartupStage("airplay-identity", identityStartedAtNs)
        val settingsStartedAtNs = SystemClock.elapsedRealtimeNanos()
        loadPersistedSettings()
        logStartupStage("carplay-preferences", settingsStartedAtNs)
        locationPermissionAvailable = hasFineLocationPermission()
        val viewBuildStartedAtNs = SystemClock.elapsedRealtimeNanos()
        val root = buildContentView()
        val viewPreparedAtNs = SystemClock.elapsedRealtimeNanos()
        setContentView(root)
        val contentSetAtNs = SystemClock.elapsedRealtimeNanos()
        uiPageProbe?.contentReady(
            root,
            viewBuildMs = (viewPreparedAtNs - viewBuildStartedAtNs).coerceAtLeast(0L) / 1_000_000L,
            setContentViewMs = (contentSetAtNs - viewPreparedAtNs).coerceAtLeast(0L) / 1_000_000L,
        )
        if (wirelessEnabled) {
            DiPlayBluetooth.prefetchLocalAddress(applicationContext, UiPageDiagnostics::log)
        }
        if (uiActivityResumed) uiPageProbe?.onForeground()
        applyFullscreenMode()
        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    when {
                        safeAreaEditorActive -> closeSafeAreaEditor()
                        CarPlayBackgroundSession.active -> returnToHeadUnitHome()
                        else -> cancelConnectionAndShowDiPlay()
                    }
                }
            },
        )

        appendLog(
            "Host started; MFI target=${mfiTargetLabel(mfiTarget)}; " +
                "transport=${if (wirelessEnabled) "wireless" else "wired"}",
        )
        val reusedBackgroundSession = adoptBackgroundSession()
        authenticationBootstrapReady = reusedBackgroundSession
        if (reusedBackgroundSession && CarPlayBackgroundSession.active) {
            connectionProgress?.onSessionActive()
            paintConnectionProgress()
        }
        if (!reusedBackgroundSession) scheduleAuthenticationBootstrapAfterFirstDraw(root)
        microphoneAvailable =
            ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        microphonePermissionResolved = microphoneAvailable
        if (reusedBackgroundSession) {
            updateDebugOverlays()
            if (projectionRestorePending) sink?.refreshPicture(SCREEN_TYPE_MAIN)
        } else if (microphonePermissionResolved) {
            requestStartupPrerequisites()
        } else {
            microphonePermission.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    private fun loadPersistedSettings() {
        detailedDiagnosticsEnabled = AirPlayPersistence.loadDetailedDiagnosticsEnabled(this)
        carPlayDock = CarPlayDock.load(this)
        carPlayNightMode = AirPlayPersistence.loadCarPlayNightMode(this)
        ambientLightThreshold = AirPlayPersistence.loadAmbientLightThreshold(this)
        ambientDelaySeconds = AirPlayPersistence.loadAmbientDelaySeconds(this)
        nightSchedule = AirPlayPersistence.loadCarPlayNightSchedule(this)
        nightModeController.configure(
            carPlayNightMode,
            nightModeOrNull(resources.configuration.uiMode) ?: false,
            ambientLightThreshold,
            ambientDelaySeconds,
            nightSchedule,
        )
        darkMode = nightModeController.night
        gestureFingerCount = AirPlayPersistence.loadSettingsGestureFingers(this)
        displayScalePercent = AirPlayPersistence.loadDisplayScalePercent(this)
        displayScaleTenths = CarPlayDisplayScale.sanitize((displayScalePercent + 5) / 10)
        // Size is now chosen only through CarPlaySize; ignore the canvas scale older builds stored.
        uiScalePercent = CarPlayUiScale.DEFAULT
        hevcEnabled = AirPlayPersistence.loadHevcEnabled(this)
        hevcSoftwareDecoderEnabled =
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
                AirPlayPersistence.loadHevcSoftwareDecoderEnabled(this)
        advancedAudioChannelMapping =
            advancedAudioChannelMappingSupported &&
                AirPlayPersistence.loadAdvancedAudioChannelMapping(this)
        navigationStreamType = AirPlayPersistence.loadNavigationStreamType(this)
        manufacturer = AirPlayPersistence.loadManufacturer(this)
        model = AirPlayPersistence.loadModel(this)
        oemLabel = AirPlayPersistence.loadOemLabel(this)
        fps = AirPlayPersistence.loadFps(this)
        widthPhysicalMm = AirPlayPersistence.loadWidthPhysicalMm(this)
        physicalSizeBasis = AirPlayPersistence.loadPhysicalSizeBasis(this)
        AirPlayPersistence.loadMaximumDetectedDisplay(this).let { (width, height) ->
            maximumDetectedWidthPixels = width
            maximumDetectedHeightPixels = height
        }
        rightHandDrive = AirPlayPersistence.loadRightHandDrive(this)
        hideTopBar = AirPlayPersistence.loadHideTopBar(this)
        hideBottomBar = AirPlayPersistence.loadHideBottomBar(this)
        safeAreaDrawOutside = AirPlayPersistence.loadSafeAreaDrawOutside(this)
        locationPermissionAvailable = hasFineLocationPermission()
        loadConnectionSettings()
        wirelessPermissionsReady = !wirelessEnabled || hasRequiredWirelessPermissions()
    }

    /**
     * Connection settings owned by the settings screen ([DiPlayActivity]). It saves them in this
     * process while this screen keeps running, so they are re-read on every resume instead of
     * relying on the snapshot [onCreate] took: otherwise the next handshake would keep using the
     * mode, hotspot and MFI settings that were current when this screen was first opened.
     */
    private fun loadConnectionSettings() {
        wirelessEnabled = AirPlayPersistence.loadWirelessEnabled(this)
        mfiTarget = AirPlayPersistence.loadMfiTarget(this)
        mfiI2cPath = AirPlayPersistence.loadMfiI2cPath(this)
        remoteMfiServer = AirPlayPersistence.loadRemoteMfiServer(this)
        remoteMfiToken = AirPlayPersistence.loadRemoteMfiToken(this)
        locationReportingEnabled = AirPlayPersistence.loadLocationReportingEnabled(this)
        wirelessHotspotMode = AirPlayPersistence.loadWirelessHotspotMode(this)
        existingWifiSsid = AirPlayPersistence.loadExistingWifiSsid(this)
        existingWifiPassphrase = AirPlayPersistence.loadExistingWifiPassphrase(this)
        manualHotspotSsid = AirPlayPersistence.loadManualHotspotSsid(this)
        manualHotspotPassphrase = AirPlayPersistence.loadManualHotspotPassphrase(this)
        manualHotspotBand = AirPlayPersistence.loadManualHotspotBand(this)
        manualHotspotChannel = AirPlayPersistence.loadManualHotspotChannel(this)
        manualHotspotSecurity = AirPlayPersistence.loadManualHotspotSecurity(this)
    }

    private fun requestStartupPrerequisites() {
        if (locationReportingEnabled && !locationPermissionAvailable) {
            requestLocationPermission()
            return
        }
        if (wirelessEnabled) {
            requestWirelessPermissions()
        } else {
            requestVpnConsent()
        }
    }

    private fun requestLocationPermission() {
        if (locationPermissionAvailable || awaitingLocationPermission) return
        awaitingLocationPermission = true
        locationPermission.launch(
            arrayOf(
                Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.ACCESS_COARSE_LOCATION,
            ),
        )
    }

    private fun hasFineLocationPermission(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED

    private fun onVpnConsentResult(granted: Boolean) {
        awaitingVpnConsent = false
        mainHandler.removeCallbacks(retryColdUsbVpn)
        if (!granted) {
            vpnReady = false
            vpnRecoveryPending = false
            startupRetryStopped = true
            startupRetryButton?.visibility = View.VISIBLE
            showVpnStatus(R.string.vpn_consent_was_denied)
            scheduleColdUsbVpnCheck(existingGrantOnly = true)
            return
        }
        val prepared = try {
            CarPlayVpnService.prepare(this) == null
        } catch (error: Exception) {
            appendLog("VPN preparation after consent failed class=${error.javaClass.simpleName}")
            false
        }
        if (prepared) completeVpnPreparation() else showVpnUnavailable()
    }

    private fun requestVpnConsent() {
        if (awaitingVpnConsent) return
        mainHandler.removeCallbacks(retryColdUsbVpn)
        val consent = try {
            CarPlayVpnService.prepare(this)
        } catch (e: Exception) {
            Log.w(TAG, "CarPlayVpnService.prepare failed", e)
            appendLog("VPN preparation failed class=${e.javaClass.simpleName}")
            showVpnUnavailable()
            return
        }
        if (consent == null) {
            appendLog("VPN preparation state=ready")
            completeVpnPreparation()
        } else {
            vpnReady = false
            awaitingVpnConsent = true
            startupRetryButton?.visibility = View.GONE
            showVpnStatus(R.string.allow_the_connection_permission_to_continue)
            appendLog("VPN preparation state=consent-required")
            try {
                vpnConsent.launch(consent)
            } catch (e: ActivityNotFoundException) {
                Log.w(TAG, "VPN confirmation dialog not found on device (com.android.vpndialogs missing)", e)
                appendLog("VPN dialog unavailable (com.android.vpndialogs missing)")
                awaitingVpnConsent = false
                showVpnUnavailable()
            } catch (e: SecurityException) {
                Log.w(TAG, "VPN confirmation dialog launch permission denied", e)
                appendLog("VPN dialog launch denied")
                awaitingVpnConsent = false
                showVpnUnavailable()
            }
        }
    }

    private fun completeVpnPreparation() {
        mainHandler.removeCallbacks(retryColdUsbVpn)
        coldUsbVpnDeadline = null
        val restart = vpnRecoveryPending && controller != null
        vpnRecoveryPending = false
        vpnReady = true
        startupRetryStopped = false
        startupRetryButton?.visibility = View.GONE
        if (!restart && controller == null) setConnectionStage(getString(R.string.getting_carplay_ready))
        if (restart) restartCarPlay(getString(R.string.connecting_to_your_iphone)) else maybeStartCarPlay()
    }

    private fun showVpnUnavailable() {
        vpnReady = false
        vpnRecoveryPending = false
        startupRetryStopped = true
        if (scheduleColdUsbVpnCheck(existingGrantOnly = false)) {
            showVpnStatus(R.string.waiting_for_head_unit_vpn)
        } else {
            startupRetryButton?.visibility = View.VISIBLE
            showVpnStatus(R.string.vpn_unavailable_retry)
        }
    }

    private fun scheduleColdUsbVpnCheck(existingGrantOnly: Boolean): Boolean {
        // With an iPhone already plugged in, Android can launch the host before VPN is usable.
        if (controller != null || wirelessEnabled || !isIphoneUsbAttachment(intent) ||
            isFinishing || isDestroyed || shuttingDown.get() || CarPlayBackgroundSession.hasSession()
        ) return false
        val now = SystemClock.elapsedRealtime()
        val deadline = coldUsbVpnDeadline ?: (now + USB_STARTUP_VPN_WAIT_MILLIS).also { coldUsbVpnDeadline = it }
        val remainingMs = deadline - now
        if (remainingMs <= 0L) {
            appendLog("USB startup: VPN readiness deadline reached existingGrantOnly=$existingGrantOnly")
            return false
        }
        val delayMs = minOf(USB_STARTUP_VPN_RECHECK_MILLIS, remainingMs)
        recheckExistingVpnGrantOnly = existingGrantOnly
        appendLog("USB startup: VPN recheck delayMs=$delayMs remainingMs=$remainingMs existingGrantOnly=$existingGrantOnly")
        mainHandler.removeCallbacks(retryColdUsbVpn)
        mainHandler.postDelayed(retryColdUsbVpn, delayMs)
        return true
    }

    private fun recoverVpnPreparation() {
        if (awaitingVpnConsent || vpnRecoveryPending) return
        vpnReady = false
        startupRetryStopped = true
        val failedController = controller
        if (failedController != null) teardownExecutor.execute { failedController.close() }
        if (vpnAutomaticRecoveries >= 1) {
            appendLog("VPN preparation recovery stopped after one automatic retry")
            showVpnUnavailable()
            return
        }
        vpnAutomaticRecoveries++
        vpnRecoveryPending = controller != null
        appendLog("VPN establish returned null; rechecking preparation")
        requestVpnConsent()
    }

    private fun requestWirelessPermissions() {
        val permissions = requiredWirelessPermissions()
        if (permissions.all { ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED }) {
            wirelessPermissionsReady = true
            maybeStartCarPlay()
            return
        }
        wirelessPermissionsReady = false
        awaitingWirelessPermissions = true
        wirelessPermissions.launch(permissions.toTypedArray())
    }

    private fun hasRequiredWirelessPermissions(): Boolean =
        requiredWirelessPermissions().all {
            ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED
        }

    private fun requiredWirelessPermissions(): List<String> {
        val needsWifiRuntimePermission = wirelessHotspotMode != WirelessHotspotMode.MANUAL &&
            wirelessHotspotMode != WirelessHotspotMode.EXISTING_WIFI
        return when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU -> buildList {
                add(Manifest.permission.BLUETOOTH_CONNECT)
                if (needsWifiRuntimePermission) add(Manifest.permission.NEARBY_WIFI_DEVICES)
            }
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> buildList {
                add(Manifest.permission.BLUETOOTH_CONNECT)
                if (needsWifiRuntimePermission) {
                    add(Manifest.permission.ACCESS_COARSE_LOCATION)
                    add(Manifest.permission.ACCESS_FINE_LOCATION)
                }
            }
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && needsWifiRuntimePermission -> listOf(
                Manifest.permission.ACCESS_COARSE_LOCATION,
                Manifest.permission.ACCESS_FINE_LOCATION,
            )
            else -> emptyList()
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        captureConnectionStart(intent, SystemClock.elapsedRealtimeNanos(), switchingToUsb = wirelessEnabled)
        setIntent(intent)
        if (beginProjectionRestore()) {
            updateDebugOverlays()
            sink?.refreshPicture(SCREEN_TYPE_MAIN)
        }
        if (intent.getBooleanExtra(OPEN_SAFE_AREA_EDITOR_EXTRA, false)) {
            pendingSafeAreaEditor = true
            intent.removeExtra(OPEN_SAFE_AREA_EDITOR_EXTRA)
            if (uiActivityResumed) scheduleSafeAreaEditor()
        }
        if (isIphoneUsbAttachment(intent)) {
            if (wirelessEnabled) {
                AirPlayPersistence.saveWirelessEnabled(this, false)
                wirelessEnabled = false
                wirelessPermissionsReady = true
                if (controller != null) {
                    restartCarPlay("switching to USB")
                }
                requestStartupPrerequisites()
            } else if (controller == null) {
                requestStartupPrerequisites()
            }
        }
    }

    private fun captureConnectionStart(request: Intent, atNanos: Long, switchingToUsb: Boolean = false) {
        if (isIphoneUsbAttachment(request)) {
            if (switchingToUsb) {
                pendingConnectionStart = ConnectionStart(atNanos, "usb-switch")
            } else if (pendingConnectionStart == null && !CarPlayBackgroundSession.active) {
                pendingConnectionStart = ConnectionStart(atNanos, "usb-attach")
            }
            // Re-enumeration can deliver a second USB intent before the first frame.
            return
        }
        val requestedAt = request.getLongExtra(CONNECTION_REQUESTED_AT_EXTRA, 0L)
        if (requestedAt in 1..atNanos) {
            val source = if (request.getBooleanExtra(AUTOMATIC_CONNECTION_EXTRA, false)) "automatic" else "manual"
            pendingConnectionStart = ConnectionStart(requestedAt, source)
            request.removeExtra(CONNECTION_REQUESTED_AT_EXTRA)
        }
    }

    private fun isIphoneUsbAttachment(intent: Intent): Boolean {
        if (intent.action != UsbManager.ACTION_USB_DEVICE_ATTACHED) return false
        val device = androidx.core.content.IntentCompat.getParcelableExtra(intent, UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
        return device?.vendorId == IphoneUsbMatcher.APPLE_VENDOR_ID
    }

    override fun onStart() {
        super.onStart()
        logThemeState(ThemeModeDiagnostics.Source.START, resources.configuration)
        mainHandler.removeCallbacks(pollConfiguration)
        mainHandler.post(pollConfiguration)
    }

    override fun onResume() {
        super.onResume()
        detailedDiagnosticsEnabled = AirPlayPersistence.loadDetailedDiagnosticsEnabled(this)
        gestureFingerCount = AirPlayPersistence.loadSettingsGestureFingers(this)
        settingsGestureHint?.text = getString(R.string.open_diplay_settings_hint, gestureFingerCount)
        fps = AirPlayPersistence.loadFps(this)
        widthPhysicalMm = AirPlayPersistence.loadWidthPhysicalMm(this)
        physicalSizeBasis = AirPlayPersistence.loadPhysicalSizeBasis(this)
        safeAreaDrawOutside = AirPlayPersistence.loadSafeAreaDrawOutside(this)
        rightHandDrive = AirPlayPersistence.loadRightHandDrive(this)
        manufacturer = AirPlayPersistence.loadManufacturer(this)
        model = AirPlayPersistence.loadModel(this)
        updateDebugOverlays()
        uiActivityResumed = true
        if (com.shilapi.xcertplay.host.BuildConfig.NISSAN_ANDROID_44_PROFILE) {
            window.decorView.findViewById<FrameLayout>(android.R.id.content)?.let(
                NissanCarPlayVolumeOverlay::attachHost,
            )
        }
        uiPageProbe?.onForeground()
        UiPageDiagnostics.activityEvent("resume", javaClass.simpleName, "carplay-host")
        val savedNightMode = AirPlayPersistence.loadCarPlayNightMode(this)
        val savedThreshold = AirPlayPersistence.loadAmbientLightThreshold(this)
        val savedDelay = AirPlayPersistence.loadAmbientDelaySeconds(this)
        val savedSchedule = AirPlayPersistence.loadCarPlayNightSchedule(this)
        val systemNight = nightModeOrNull(resources.configuration.uiMode) ?: false
        if (savedNightMode != carPlayNightMode || savedThreshold != ambientLightThreshold ||
            savedDelay != ambientDelaySeconds || savedSchedule != nightSchedule) {
            carPlayNightMode = savedNightMode
            ambientLightThreshold = savedThreshold
            ambientDelaySeconds = savedDelay
            nightSchedule = savedSchedule
            nightModeController.configure(carPlayNightMode, systemNight, ambientLightThreshold, ambientDelaySeconds,
                nightSchedule)
        }
        nightModeController.resume(systemNight)
        darkMode = nightModeController.night
        if (activeAirPlaySession != null) {
            syncAirPlayDarkMode(ThemeModeDiagnostics.Source.RESUME)
        }
        displayScalePercent = AirPlayPersistence.loadDisplayScalePercent(this)
        displayScaleTenths = CarPlayDisplayScale.sanitize((displayScalePercent + 5) / 10)
        val languagePreference = AppLocale.preference(this)
        if (Build.VERSION.SDK_INT < 33 && languagePreference != languagePreferenceAtCreate) {
            languagePreferenceAtCreate = languagePreference
            recreate()
            return
        }
        // The settings screen returns here with FLAG_ACTIVITY_REORDER_TO_FRONT, so this screen is
        // resumed, not recreated: refresh what that screen can change before it is used again.
        loadConnectionSettings()
        locationPermissionAvailable = hasFineLocationPermission()
        if (locationReportingEnabled && !locationPermissionAvailable) {
            requestLocationPermission()
        }
        wirelessPermissionsReady = !wirelessEnabled || hasRequiredWirelessPermissions()
        advancedAudioChannelMapping =
            advancedAudioChannelMappingSupported &&
                AirPlayPersistence.loadAdvancedAudioChannelMapping(this)
        var systemBarsChanged = false
        val savedHideTopBar = AirPlayPersistence.loadHideTopBar(this)
        val savedHideBottomBar = AirPlayPersistence.loadHideBottomBar(this)
        systemBarsChanged = hideTopBar != savedHideTopBar || hideBottomBar != savedHideBottomBar
        hideTopBar = savedHideTopBar
        hideBottomBar = savedHideBottomBar
        maybeStartCarPlay()
        applyFullscreenMode()
        if (systemBarsChanged) refreshDisplaySizeAfterLayout()
        videoView?.post {
            val view = videoView ?: return@post
            if (view.width > 0 && view.height > 0) {
                scheduleDisplaySize(view.width, view.height)
            }
        }
        scheduleSafeAreaEditor()
        updateWaitingGlowAnimation()
    }

    private fun scheduleSafeAreaEditor() {
        if (!pendingSafeAreaEditor) return
        val view = videoView ?: return
        view.post {
            if (pendingSafeAreaEditor && uiActivityResumed) {
                pendingSafeAreaEditor = false
                openSafeAreaEditor()
            }
        }
    }


    // Hardware navigation belongs to the iPhone-rendered CarPlay UI, not Android View focus.
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val physicalKey = Triple(event.deviceId, event.keyCode, event.scanCode)
        val downOrUp = event.action == KeyEvent.ACTION_DOWN || event.action == KeyEvent.ACTION_UP
        if (com.shilapi.xcertplay.host.BuildConfig.NISSAN_ANDROID_44_PROFILE &&
            downOrUp && event.repeatCount == 0 && activeAirPlaySession != null) {
            appendLog("Hardware key: window action=${event.action} code=${KeyEvent.keyCodeToString(event.keyCode)} " +
                "scan=${event.scanCode} device=${event.deviceId} source=${event.source}")
        }
        val callAction = CarPlayCallAction.forKeyCode(event.keyCode)
        if (downOrUp && callAction != null) {
            val disposition = callKeyPresses.filter(
                physicalKey, event.action == KeyEvent.ACTION_DOWN, event.repeatCount == 0,
            ) {
                if (!com.shilapi.xcertplay.host.BuildConfig.NISSAN_ANDROID_44_PROFILE ||
                    !AirPlayPersistence.loadCarPlayAudioOutputEnabled(this) || activeAirPlaySession == null) {
                    WheelKeyPresses.Action.PASS
                } else {
                    val sent = callAction.send(controller)
                    appendLog("Call key: window action=$callAction " +
                        "code=${KeyEvent.keyCodeToString(event.keyCode)} sent=$sent")
                    WheelKeyPresses.Action.CONSUME
                }
            }
            if (disposition == WheelKeyPresses.Action.CONSUME) return true
        }
        if (com.shilapi.xcertplay.host.BuildConfig.NISSAN_ANDROID_44_PROFILE && downOrUp &&
            activeAirPlaySession != null && !inCall(this)) {
            val mediaButton = CarPlayMediaButton.forKeyCode(event.keyCode)
            if (mediaButton != null) {
                if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                    val sent = controller?.sendMediaButton(mediaButton, userInitiated = true) == true
                    appendLog("Media key: window ${KeyEvent.keyCodeToString(event.keyCode)} sent=$sent")
                }
                return true
            }
        }
        if (downOrUp && physicalKey in legacySiriPresses) {
            if (event.action == KeyEvent.ACTION_UP) {
                legacySiriPresses.remove(physicalKey)
                requestLegacySiri(event.keyCode)
            }
            return true
        }
        val nissanBackReturnsToHeadUnit =
            com.shilapi.xcertplay.host.BuildConfig.NISSAN_ANDROID_44_PROFILE &&
                event.keyCode == KeyEvent.KEYCODE_BACK && CarPlayBackgroundSession.active
        if (!nissanBackReturnsToHeadUnit && !safeAreaEditorActive &&
            AndroidTvInputMode.shouldUseKnobAsPrimaryInput(this) &&
            CarPlayRemoteKeys.dispatch(event, controller)) {
            if (event.repeatCount == 0) {
                Log.d(
                    TAG,
                    "remote key ${KeyEvent.keyCodeToString(event.keyCode)} action=${event.action}",
                )
            }
            return true
        }

        // Keep DiPlay's existing steering-wheel/voice-key Siri handling intact.
        if (!CarPlayMediaButton.opensSiri(event.keyCode)) return super.dispatchKeyEvent(event)
        if (event.action == KeyEvent.ACTION_DOWN) legacySiriPresses.add(physicalKey)
        if (event.action == KeyEvent.ACTION_UP) {
            requestLegacySiri(event.keyCode)
        }
        return true
    }

    private fun requestLegacySiri(keyCode: Int) {
        val sent = controller?.requestSiri() == true
        appendLog("Siri: voice key $keyCode sent=$sent")
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        updateWaitingGlowAnimation()
        if (hasFocus) {
            refreshConfiguration(source = ThemeModeDiagnostics.Source.WINDOW_FOCUS)
            applyFullscreenMode()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean("carplay_night_active", darkMode)
        outState.putInt("connectionTimingPid", Process.myPid())
        pendingConnectionStart?.let {
            outState.putLong(CONNECTION_REQUESTED_AT_EXTRA, it.atNanos)
            outState.putString("connectionTimingSource", it.source)
        }
        super.onSaveInstanceState(outState)
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level == android.content.ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) return
        appendLog("memory pressure callback level=$level sessionActive=${CarPlayBackgroundSession.active}")
    }

    override fun onLowMemory() {
        super.onLowMemory()
        appendLog("memory pressure callback lowMemory=true sessionActive=${CarPlayBackgroundSession.active}")
    }

    override fun onPause() {
        uiActivityResumed = false
        updateWaitingGlowAnimation()
        if (com.shilapi.xcertplay.host.BuildConfig.NISSAN_ANDROID_44_PROFILE) {
            window.decorView.findViewById<FrameLayout>(android.R.id.content)?.let(
                NissanCarPlayVolumeOverlay::detachHost,
            )
        }
        uiPageProbe?.onBackground()
        UiPageDiagnostics.activityEvent("pause", javaClass.simpleName, "carplay-host")
        nightModeController.pause()
        super.onPause()
    }

    override fun onStop() {
        // The controller, USB/iAP2 link, and VPN attachment intentionally outlive the UI.
        logThemeState(ThemeModeDiagnostics.Source.STOP, resources.configuration)
        mainHandler.removeCallbacks(pollConfiguration)
        super.onStop()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        refreshConfiguration(newConfig, ThemeModeDiagnostics.Source.CALLBACK)
        applyFullscreenMode()
        stageStatusView?.maxWidth = (resources.displayMetrics.widthPixels * 0.78f).toInt()
        scrollLogsToBottom()
        videoView?.post {
            val view = videoView ?: return@post
            scheduleDisplaySize(view.width, view.height)
        }
    }

    override fun onMultiWindowModeChanged(isInMultiWindowMode: Boolean, newConfig: Configuration) {
        super.onMultiWindowModeChanged(isInMultiWindowMode, newConfig)
        applyFullscreenMode()
        videoView?.post {
            val view = videoView ?: return@post
            scheduleDisplaySize(view.width, view.height)
        }
    }

    override fun onDestroy() {
        stageWatchdogGeneration++
        mainHandler.removeCallbacks(retryColdUsbVpn)
        uiPageProbe?.cancel("activity-destroyed")
        uiPageProbe = null
        clearFirstFrameRecoveryWatchdog()
        nightModeController.pause()
        removeVideoSurfaceProbe()
        fallbackVideoView?.holder?.removeCallback(fallbackSurfaceCallback)
        mainHandler.removeCallbacks(applyDisplaySize)
        mainHandler.removeCallbacks(expireOldLogLines)
        mainHandler.removeCallbacks(pollConfiguration)
        mainHandler.removeCallbacks(projectionRestoreTimeout)
        videoSurfaceOwner.clear()
        hostRoot = null
        currentSurfaceTexture = null
        fallbackVideoView = null
        fallbackVideoBounds = null
        AsyncDiagnosticLog.append(sessionLog, "Activity destroyed")
        AsyncDiagnosticLog.close(sessionLog)
        sessionLog = null
        mainHandler.removeCallbacks(authenticationBootstrapFallback)
        authenticationBootstrapExecutor.shutdownNow()
        super.onDestroy()
    }

    private fun buildContentView(): View {
        val root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        hostRoot = root
        smoothVideo = AirPlayPersistence.loadSmoothVideo(this)
        directSurfaceView = AirPlayPersistence.loadDirectSurfaceView(this)
        val useDirectSurface = com.shilapi.xcertplay.host.BuildConfig.NISSAN_ANDROID_44_PROFILE &&
            (directSurfaceView || smoothVideo)
        val video: View = if (useDirectSurface) {
            FrameLayout(this).apply {
                clipChildren = true
                val surfaceView = SurfaceView(this@CarPlayHostActivity)
                fallbackVideoView = surfaceView
                surfaceView.holder.addCallback(fallbackSurfaceCallback)
                addView(surfaceView, FrameLayout.LayoutParams(-1, -1))
                addOnLayoutChangeListener { _, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
                    val width = right - left
                    val height = bottom - top
                    updateVideoLayout(width, height)
                    if (width != oldRight - oldLeft || height != oldBottom - oldTop) {
                        scheduleDisplaySize(width, height)
                    }
                }
            }
        } else {
            TextureView(this).apply {
                isOpaque = false
                surfaceTextureListener = textureListener
            }
        }
        val gestureLayer = View(this).apply {
            isClickable = true
            setOnTouchListener { view, event -> onHostTouch(view, event) }
        }
        root.addView(video, FrameLayout.LayoutParams(-1, -1))
        root.addView(gestureLayer, FrameLayout.LayoutParams(-1, -1))
        // Measure the preparation content naturally, then fit it inside the safe viewport.
        val viewport = object : FrameLayout(this) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                super.onMeasure(widthMeasureSpec, heightMeasureSpec)
                getChildAt(0)?.measure(
                    View.MeasureSpec.makeMeasureSpec((measuredWidth - paddingLeft - paddingRight).coerceAtLeast(0), View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
                )
            }
        }.apply {
            isClickable = true
        }
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            clipChildren = false
        }
        val glowBackground = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(
            Color.argb(150, 12, 180, 161), Color.argb(75, 40, 151, 245), Color.TRANSPARENT,
        )).apply {
            gradientType = GradientDrawable.RADIAL_GRADIENT
            gradientRadius = dp(82).toFloat()
        }
        val glow = View(this).apply {
            background = glowBackground
            alpha = 0.55f
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        waitingGlow = glow
        val icon = ImageView(this).apply {
            setImageResource(R.drawable.ic_carplay)
            contentDescription = getString(R.string.carplay)
        }
        val iconStack = FrameLayout(this).apply {
            clipChildren = false
            clipToPadding = false
            addView(glow, FrameLayout.LayoutParams(dp(164), dp(164), Gravity.CENTER))
            addView(icon, FrameLayout.LayoutParams(-1, -1))
        }
        panel.addView(iconStack, LinearLayout.LayoutParams(dp(88), dp(88)))
        val stage = TextView(this).apply {
            text = getString(R.string.getting_carplay_ready)
            gravity = Gravity.CENTER
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }
        panel.addView(stage)
        val diagnostic = TextView(this).apply {
            textSize = 13f
            gravity = Gravity.CENTER
            setPadding(0, dp(8), 0, 0)
            maxLines = 4
            visibility = View.GONE
        }
        panel.addView(diagnostic)
        stageDiagnosticView = diagnostic
        val progress = CarPlayConnectionProgress(wirelessEnabled).also { connectionProgress = it }
        val progressSummary = TextView(this).apply {
            textSize = 14f
            gravity = Gravity.CENTER
            visibility = View.GONE
        }
        panel.addView(progressSummary)
        val progressBars = ArrayList<View>(progress.totalSteps)
        val progressLabels = ArrayList<TextView>(progress.totalSteps)
        val progressStrip = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        repeat(progress.totalSteps) {
            val cell = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
            }
            val bar = View(this)
            cell.addView(bar, LinearLayout.LayoutParams(-1, dp(5)).apply {
                leftMargin = dp(2)
                rightMargin = dp(2)
            })
            val label = TextView(this).apply {
                textSize = 14f
                gravity = Gravity.CENTER
                isSingleLine = true
                ellipsize = TextUtils.TruncateAt.END
            }
            cell.addView(label, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
            progressStrip.addView(cell, LinearLayout.LayoutParams(0, -2, 1f))
            progressBars.add(bar)
            progressLabels.add(label)
        }
        panel.addView(progressStrip, LinearLayout.LayoutParams(dp(560), -2).apply { topMargin = dp(22) })
        paintConnectionProgress = {
            val completed = progress.completedSteps
            progressSummary.text = getString(R.string.connection_steps_complete, completed, progress.totalSteps)
            progressStrip.contentDescription = progressSummary.text
            val secondary = Color.rgb(146, 166, 185)
            val names = intArrayOf(R.string.connection_step_auth,
                if (progress.wireless) R.string.connection_step_hotspot else R.string.connection_step_usb,
                R.string.connection_step_phone, R.string.connection_step_session, R.string.connection_step_video)
            for (index in progressBars.indices) {
                val done = index < completed
                val current = index == completed
                val color = when {
                    done -> Color.rgb(70, 203, 143)
                    current && connectionProgressFailed -> DiPlayCardUi.WARNING
                    current -> DiPlayCardUi.ACCENT
                    else -> Color.rgb(36, 55, 67)
                }
                progressBars[index].background = GradientDrawable().apply {
                    setColor(color)
                    cornerRadius = dp(3).toFloat()
                }
                progressLabels[index].text = if (done) "✓ ${getString(names[index])}" else getString(names[index])
                progressLabels[index].setTextColor(if (done || current) Color.rgb(230, 245, 241) else secondary)
            }
            updateWaitingGlowAnimation()
        }
        val waitingUi = DiPlayCardUi(this)
        fun styleWaitingButton(button: Button, primary: Boolean) {
            button.setTextColor(Color.WHITE)
            val fill = if (primary) Color.rgb(27, 47, 70) else DiPlayCardUi.BUTTON
            button.background = compatibleRipple(ColorStateList.valueOf(DiPlayCardUi.RIPPLE),
                waitingUi.rounded(fill, if (primary) fill else DiPlayCardUi.BORDER), null)
            button.minHeight = dp(48)
        }
        val recovery = Button(this).apply {
            text = getString(R.string.reset_carplay_wi_fi)
            isAllCaps = false
            styleWaitingButton(this, false)
            visibility = View.GONE
            setOnClickListener { cancelConnectionAndShowDiPlay("wireless-recovery") }
            wifiRecoveryButton = this
        }
        panel.addView(recovery, LinearLayout.LayoutParams(dp(240), dp(48)).apply { topMargin = dp(16) })
        val retry = Button(this).apply {
            text = getString(R.string.retry_carplay_connection)
            isAllCaps = false
            styleWaitingButton(this, false)
            visibility = View.GONE
            setOnClickListener {
                if ((CarPlayBackgroundSession.hasSession() && !CarPlayBackgroundSession.isOwner(this@CarPlayHostActivity)) ||
                    shuttingDown.get() || handshakeResetInProgress) return@setOnClickListener
                startupRetryBudget.manualRetry()
                reconnectAttempts = 0
                if (!wirelessEnabled && !vpnReady) {
                    coldUsbVpnDeadline = null
                    vpnAutomaticRecoveries = 0
                    vpnRecoveryPending = controller != null
                    requestVpnConsent()
                    return@setOnClickListener
                }
                startupRetryStopped = false
                visibility = View.GONE
                restartCarPlay(getString(R.string.connecting_to_your_iphone))
            }
            startupRetryButton = this
        }
        panel.addView(retry, LinearLayout.LayoutParams(dp(240), dp(48)).apply { topMargin = dp(12) })
        val back = Button(this).apply {
            text = getString(R.string.back_to_diplay)
            isAllCaps = false
            styleWaitingButton(this, true)
            setOnClickListener { cancelConnectionAndShowDiPlay() }
        }
        panel.addView(back, LinearLayout.LayoutParams(dp(200), dp(48)).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            topMargin = dp(38)
        })
        val gestureHint = TextView(this).apply {
            text = getString(R.string.open_diplay_settings_hint, gestureFingerCount)
            gravity = Gravity.CENTER
        }
        gestureHint.visibility = View.GONE
        panel.addView(gestureHint)
        paintWaitingScreen = {
            val colors = WaitingScreenColors.of(darkMode)
            viewport.background = GradientDrawable(GradientDrawable.Orientation.TL_BR,
                intArrayOf(colors.background, Color.rgb(6, 28, 46), colors.background))
            glowBackground.colors = intArrayOf(
                Color.argb(160, 12, 180, 120), Color.argb(80, 40, 151, 180), Color.TRANSPARENT,
            )
            stage.setTextColor(colors.text)
            diagnostic.setTextColor(colors.secondary)
            paintConnectionProgress()
        }
        paintWaitingScreen()
        viewport.addView(panel, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER))
        root.addView(viewport, FrameLayout.LayoutParams(-1, -1))
        projectionRestoreOverlay = FrameLayout(this).apply {
            setBackgroundColor(Color.rgb(0x12, 0x15, 0x1B))
            visibility = View.GONE
            isClickable = true
            val content = LinearLayout(this@CarPlayHostActivity).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                addView(ImageView(this@CarPlayHostActivity).apply {
                    setImageResource(R.drawable.ic_carplay)
                    contentDescription = getString(R.string.carplay)
                }, LinearLayout.LayoutParams(dp(88), dp(88)))
                addView(TextView(this@CarPlayHostActivity).apply {
                    text = getString(R.string.getting_carplay_ready)
                    textSize = 20f
                    setTextColor(Color.WHITE)
                    gravity = Gravity.CENTER
                    setPadding(0, dp(20), 0, 0)
                })
            }
            addView(content, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
        }
        root.addView(projectionRestoreOverlay, FrameLayout.LayoutParams(-1, -1))
        // The waiting panel sits above video; the restore overlay is only shown while a reused
        // CarPlay session is waiting for the first frame on a newly created surface.
        var preparationHeight = -1
        fun updatePreparationLayout() {
            val height = viewport.height - viewport.paddingTop - viewport.paddingBottom
            if (height <= 0) return
            // Interpolate within the short viewport range; keep regular screens at their existing size.
            val fraction = ((height.toFloat() / resources.displayMetrics.density - 240f) / 240f).coerceIn(0f, 1f)
            fun size(short: Float, regular: Float) = short + (regular - short) * fraction
            fun spacing(short: Float, regular: Float) = dp(size(short, regular).toInt())
            val availableWidth = viewport.width - viewport.paddingLeft - viewport.paddingRight - dp(48)
            val buttonWidth = minOf(dp(240), availableWidth.coerceAtLeast(dp(48)))
            val stripWidth = minOf(dp(560), availableWidth.coerceAtLeast(dp(48)))
            if (progressStrip.layoutParams.width != stripWidth) {
                progressStrip.layoutParams = progressStrip.layoutParams.apply { width = stripWidth }
            }
            for (button in listOf(back, recovery, retry)) {
                if (button.layoutParams.width != buttonWidth) {
                    button.layoutParams = button.layoutParams.apply { width = buttonWidth }
                }
            }
            if (preparationHeight == height) return
            preparationHeight = height
            panel.setPadding(dp(24), spacing(16f, 32f), dp(24), spacing(16f, 32f))
            val iconSize = spacing(54f, 88f)
            iconStack.layoutParams = LinearLayout.LayoutParams(iconSize, iconSize)
            val glowSize = spacing(116f, 164f)
            glow.layoutParams = FrameLayout.LayoutParams(glowSize, glowSize, Gravity.CENTER)
            glowBackground.gradientRadius = glowSize / 2f
            stage.textSize = size(22f, 29f)
            stage.setPadding(0, spacing(14f, 22f), 0, spacing(4f, 8f))
            progressSummary.textSize = size(12f, 14f)
            for (label in progressLabels) label.textSize = size(11f, 14f)
            progressStrip.layoutParams = progressStrip.layoutParams.apply { this.height = spacing(42f, 52f) }
            for (button in listOf(back, recovery, retry)) {
                button.textSize = size(15f, 17f)
                button.layoutParams = button.layoutParams.apply { this.height = spacing(42f, 48f) }
            }
            gestureHint.textSize = size(12.5f, 13f)
            gestureHint.setPadding(0, spacing(10f, 20f), 0, 0)
        }
        fun fitPreparationContent() {
            val availableHeight = viewport.height - viewport.paddingTop - viewport.paddingBottom
            if (panel.height <= 0 || availableHeight <= 0) return
            val landscape = viewport.width - viewport.paddingLeft - viewport.paddingRight > availableHeight
            val scale = if (landscape) minOf(1f, availableHeight.toFloat() / panel.height) else 1f
            panel.scaleX = scale
            panel.scaleY = scale
        }
        panel.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> fitPreparationContent() }
        viewport.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            updatePreparationLayout()
            fitPreparationContent()
        }
        ViewCompat.setOnApplyWindowInsetsListener(viewport) { _, insets ->
            val safe = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            viewport.setPadding(safe.left, safe.top, safe.right, safe.bottom)
            viewport.post { updatePreparationLayout() }
            insets
        }
        ViewCompat.requestApplyInsets(viewport)
        // These large control trees are only needed if the driver opens them. Building them
        // during the initial connection delayed the visible waiting screen on KitKat.
        videoView = video
        if (video is TextureView) observeVideoWindow(video)
        else appendLog("Video output mode=direct-surface initialView=SurfaceView")
        gestureOverlay = gestureLayer
        settingsGestureHint = gestureHint
        stageStatusView = stage
        connectionPanel = viewport
        updateDebugOverlays()
        return root
    }

    private fun mfiTargetLabel(target: MfiTarget): String = when (target) {
        MfiTarget.LOCAL -> getString(R.string.local_offline)
        MfiTarget.USB_CH341 -> getString(R.string.usb_ch341)
        MfiTarget.I2C -> getString(R.string.i2c)
        MfiTarget.REMOTE -> getString(R.string.remote)
    }

    private fun buildSafeAreaEditor(): View {
        val overlay = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            isClickable = true
        }
        val editor = SafeAreaEditorView(this)
        overlay.addView(
            editor,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
            ),
        )
        overlay.addView(
            menuText(getString(R.string.safe_area), 24f, Color.WHITE, bold = true).apply {
                setPadding(dp(16), dp(12), dp(16), dp(8))
            },
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.START,
            ),
        )
        val controls = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(dp(16), dp(10), dp(16), dp(16))
        }
        controls.addView(
            Button(this).apply {
                text = getString(R.string.cancel)
                isAllCaps = false
                setOnClickListener { closeSafeAreaEditor() }
            },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
        )
        controls.addView(
            Button(this).apply {
                text = getString(R.string.reset)
                isAllCaps = false
                setOnClickListener {
                    safeAreaEditSize?.let { size ->
                        safeAreaEditorView?.setRect(AirPlaySafeArea.default(size.width, size.height), size.width, size.height)
                    }
                }
            },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(12) },
        )
        controls.addView(
            Button(this).apply {
                text = getString(R.string.save)
                isAllCaps = false
                setOnClickListener { saveSafeAreaEditor() }
            },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(12)
            },
        )
        overlay.addView(
            controls,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM,
            ),
        )
        safeAreaEditorView = editor
        return overlay
    }

    private fun manualHotspotSettingsError(): String? {
        if (wirelessHotspotMode == WirelessHotspotMode.EXISTING_WIFI) {
            val error = com.shilapi.xcertplay.orchestration.ManualHotspotValidation.error(existingWifiSsid, existingWifiPassphrase)
            return error?.let { getString(it.messageResource()) }
        }
        if (wirelessHotspotMode != WirelessHotspotMode.MANUAL) return null
        return when {
            manualHotspotSsid.isBlank() -> getString(R.string.hotspot_ssid_is_required)
            manualHotspotSsid.encodeToByteArray().size > 32 ->
                getString(R.string.hotspot_ssid_must_be_at_most_32_utf_8_bytes)
            '\u0000' in manualHotspotSsid -> getString(R.string.hotspot_ssid_contains_u_0000)
            manualHotspotChannel !in 0..196 -> getString(R.string.channel_must_be_0_or_1_196)
            manualHotspotChannel != 0 &&
                !isManualHotspotChannelCompatible(manualHotspotBand, manualHotspotChannel) ->
                getString(R.string.channel_is_not_valid_for_the_selected_band)
            '\u0000' in manualHotspotPassphrase -> getString(R.string.hotspot_password_contains_u_0000)
            manualHotspotSecurity == ManualHotspotSecurity.OPEN &&
                manualHotspotPassphrase.isNotEmpty() ->
                getString(R.string.password_must_be_empty_when_security_is_open)
            manualHotspotSecurity != ManualHotspotSecurity.OPEN &&
                manualHotspotPassphrase.length !in 8..63 ->
                getString(R.string.wpa2_wpa3_password_must_be_8_63_characters)
            else -> null
        }
    }

    private fun menuText(
        text: String,
        sizeSp: Float,
        color: Int,
        bold: Boolean = false,
    ): TextView = TextView(this).apply {
        this.text = text
        textSize = sizeSp
        setTextColor(color)
        typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        includeFontPadding = false
    }

    private data class CanvasSupport(val supported: Boolean, val reason: String, val details: String)

    private fun largerCanvasSupport(display: AirPlayDisplayConfig): CanvasSupport =
        if (maxOf(display.widthPixels, display.heightPixels) > 3840 || minOf(display.widthPixels, display.heightPixels) > 2160) {
            CanvasSupport(false, "canvas_4k_limit", "Decoder capability check skipped: canvas exceeds enlargement limit")
        } else decoderCanvasSupport(display)

    private fun decoderCanvasSupport(display: AirPlayDisplayConfig): CanvasSupport = try {
        if (Build.VERSION.SDK_INT < 21) {
            CanvasSupport(false, "legacy_decoder_capabilities", "Keep the native screen canvas on Android 4.4")
        } else {
        val mime = if (hevcEnabled) MediaFormat.MIMETYPE_VIDEO_HEVC else MediaFormat.MIMETYPE_VIDEO_AVC
        // Match MediaCodec.createDecoderByType's first suitable decoder; do not silently force
        // an enlarged stream through a software decoder on a slower head unit.
        val decoder = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.firstOrNull {
            !it.isEncoder && it.supportedTypes.any { type -> type.equals(mime, ignoreCase = true) }
        }
        if (decoder == null) {
            CanvasSupport(false, "no_decoder", "Decoder capability mime=$mime result=no_decoder")
        } else {
            val hardware = if (Build.VERSION.SDK_INT >= 29) decoder.isHardwareAccelerated
                else !decoder.name.startsWith("OMX.google.") && !decoder.name.startsWith("c2.android.")
            val video = decoder.getCapabilitiesForType(mime).videoCapabilities
            val sizeSupported = video?.isSizeSupported(display.widthPixels, display.heightPixels) == true
            val rateSupported = sizeSupported && video?.areSizeAndRateSupported(
                display.widthPixels, display.heightPixels, display.fps.toDouble()) == true
            val reason = when {
                !hardware -> "software_decoder"
                hevcEnabled && hevcSoftwareDecoderEnabled -> "software_hevc_selected"
                video == null -> "no_video_capabilities"
                !sizeSupported -> "canvas_dimensions_unsupported"
                !rateSupported -> "frame_rate_unsupported"
                else -> "supported"
            }
            CanvasSupport(reason == "supported", reason,
                "Decoder capability codec=${decoder.name} mime=$mime hardware=$hardware " +
                    "sizeSupported=$sizeSupported rateSupported=$rateSupported " +
                    "widths=${video?.supportedWidths} heights=${video?.supportedHeights} " +
                    "alignment=${video?.widthAlignment}x${video?.heightAlignment} " +
                    "fpsRange=${video?.supportedFrameRates} result=$reason")
        }
        }
    } catch (error: Exception) {
        CanvasSupport(false, "capability_query_${error.javaClass.simpleName}",
            "Decoder capability query failed error=${error.javaClass.simpleName}")
    }

    private fun createAirPlayConfig(size: DisplaySize): AirPlayConfig {
        // The home settings page can change the name while this host stays alive.
        oemLabel = AirPlayPersistence.loadOemLabel(this)
        val safeWidth = (size.width / 2 * 2).coerceAtLeast(2)
        val safeHeight = (size.height / 2 * 2).coerceAtLeast(2)
        val alignedSize = DisplaySize(safeWidth, safeHeight)
        val physical = resolvePhysicalSize(alignedSize)
        val knobPrimary = AndroidTvInputMode.shouldUseKnobAsPrimaryInput(this)
        val baseDisplay = AirPlayDisplayConfig(
            widthPixels = alignedSize.width,
            heightPixels = alignedSize.height,
            widthPhysicalMm = physical.widthMm,
            heightPhysicalMm = physical.heightMm,
            fps = fps,
            // Tell CarPlay to use its native knob/focus model on Android TV and other non-touch
            // hosts. Touch-capable head units remain touchscreen-primary.
            primaryInputDevice = if (knobPrimary) 3 else 1,
        )
        appendLog(
            "CarPlay primary input=${if (knobPrimary) "knob" else "touch"} " +
                "tv=${AndroidTvInputMode.isTelevision(this)} " +
                "touchscreen=${resources.configuration.touchscreen}",
        )
        val requestedResolutionPercent = displayScalePercent
        val compatibilityKey = if (com.shilapi.xcertplay.host.BuildConfig.NISSAN_ANDROID_44_PROFILE) {
            videoCompatibilityKey(size, requestedResolutionPercent)
        } else null
        val rememberedCompatibilityPercent = compatibilityKey?.let {
            videoCompatibilityPreferences().getInt(it, requestedResolutionPercent)
                .coerceIn(CarPlayDisplayScale.MIN_PERCENT, requestedResolutionPercent)
        } ?: requestedResolutionPercent
        videoCompatibilityProfileKey = compatibilityKey
        videoCompatibilityResolutionPercent = rememberedCompatibilityPercent
        val requestedResolutionDisplay =
            CarPlayDisplayScale.applyPercent(baseDisplay, rememberedCompatibilityPercent)
        var resolutionDisplay = requestedResolutionDisplay
        val requestedPercent = uiScalePercent
        var scaledDisplay = CarPlayUiScale.apply(resolutionDisplay, uiScalePercent)
        val candidate = scaledDisplay
        var support = when {
            uiScalePercent < CarPlayUiScale.DEFAULT && scaledDisplay === resolutionDisplay ->
                CanvasSupport(false, "canvas_4k_limit", "Decoder capability check skipped: canvas exceeds enlargement limit")
            uiScalePercent < CarPlayUiScale.DEFAULT || scaledDisplay.widthPixels > baseDisplay.widthPixels ||
                scaledDisplay.heightPixels > baseDisplay.heightPixels -> largerCanvasSupport(scaledDisplay)
            else -> CanvasSupport(true, "not_enlarging", "Decoder capability enlargement check not required")
        }
        var smallerUiFallback = false
        var resolutionFallback = false
        if (!support.supported && uiScalePercent < CarPlayUiScale.DEFAULT) {
            val failedCanvas = support
            smallerUiFallback = true
            uiScalePercent = CarPlayUiScale.DEFAULT
            AirPlayPersistence.saveUiScalePercent(this, uiScalePercent)
            scaledDisplay = resolutionDisplay
            appendLog("Larger CarPlay canvas unavailable reason=${failedCanvas.reason}; using Default icon and text size")
            // Removing the smaller-controls enlargement may leave a separately enlarged resolution.
            if (displayScalePercent > 100) {
                val resolutionSupport = largerCanvasSupport(scaledDisplay)
                support = resolutionSupport.copy(
                    reason = if (resolutionSupport.supported) failedCanvas.reason else resolutionSupport.reason,
                    details = "${failedCanvas.details}\n${resolutionSupport.details}",
                )
            }
        }
        if (!support.supported && rememberedCompatibilityPercent > 100) {
            resolutionFallback = true
            if (rememberedCompatibilityPercent == requestedResolutionPercent) {
                displayScalePercent = 100
                displayScaleTenths = CarPlayDisplayScale.DEFAULT_TENTHS
                videoCompatibilityResolutionPercent = 100
                AirPlayPersistence.saveDisplayScalePercent(this, displayScalePercent)
                AirPlayPersistence.saveDisplayScaleTenths(this, displayScaleTenths)
            } else {
                compatibilityKey?.let { videoCompatibilityPreferences().edit().remove(it).apply() }
                videoCompatibilityResolutionPercent = 100
            }
            resolutionDisplay = baseDisplay
            scaledDisplay = CarPlayUiScale.apply(resolutionDisplay, uiScalePercent)
            appendLog("Enlarged CarPlay resolution unavailable reason=${support.reason}; using 100%")
        }
        if (smallerUiFallback || resolutionFallback) {
            runOnUiThread {
                android.widget.Toast.makeText(this,
                    getString(if (resolutionFallback) R.string.resolution_canvas_unsupported
                        else R.string.this_head_unit_cannot_use_the_smaller_size_at_this_resolut),
                    android.widget.Toast.LENGTH_LONG).show()
            }
        }
        appendLog("CarPlay size=${CarPlayUiScale.label(uiScalePercent)} canvas=${scaledDisplay.widthPixels}x${scaledDisplay.heightPixels}")
        val display = scaledDisplay.copy(
            safeArea = AirPlaySafeArea.toInsets(
                mapping = AirPlayPersistence.loadSafeAreaRect(this, size.width, size.height),
                activityWidthPixels = size.width,
                activityHeightPixels = size.height,
                displayWidthPixels = scaledDisplay.widthPixels,
                displayHeightPixels = scaledDisplay.heightPixels,
            ),
            safeAreaDrawOutside = safeAreaDrawOutside,
        )
        val dock = CarPlayDock.load(this).also { sessionDock = it }
        val viewAreas = CarPlayViewAreas.build(display.widthPixels, display.heightPixels, dock)
        pendingViewAreas = viewAreas
        val declared = if (viewAreas == null) display else
            display.copy(viewAreas = viewAreas.areas, initialViewArea = viewAreas.current)
        val requestSummary = "Display request selected=${CarPlayUiScale.label(requestedPercent)} percent=$requestedPercent " +
            "surface=${size.width}x${size.height} resolutionRequested=${requestedResolutionPercent}% " +
            "compatibilityResolution=${videoCompatibilityResolutionPercent}% " +
            "base=${requestedResolutionDisplay.widthPixels}x${requestedResolutionDisplay.heightPixels} " +
            "candidate=${candidate.widthPixels}x${candidate.heightPixels} fps=$fps " +
            "codec=${if (hevcEnabled) "HEVC" else "H.264"} softwareHevc=$hevcSoftwareDecoderEnabled"
        val effectiveSummary = "Display effective percent=$uiScalePercent resolution=${displayScalePercent}% " +
            "compatibilityResolution=${videoCompatibilityResolutionPercent}% " +
            "canvas=${display.widthPixels}x${display.heightPixels} decision=${support.reason} " +
            "physical=${physical.widthMm}x${physical.heightMm}mm safeArea=${display.safeArea} " +
            "drawOutside=${display.safeAreaDrawOutside}"
        displayDiagnosticAttempt = DisplayDiagnosticSnapshot.begin(this, requestSummary, support.details, effectiveSummary)
        appendLog(requestSummary)
        appendLog(support.details)
        appendLog(effectiveSummary)
        val carPlayAudioOutputEnabled = AirPlayPersistence.loadCarPlayAudioOutputEnabled(this)
        appendLog("CarPlay audio output=${if (carPlayAudioOutputEnabled) "enabled" else "disabled; video only"}")
        if (com.shilapi.xcertplay.host.BuildConfig.NISSAN_ANDROID_44_PROFILE) {
            appendLog("Nissan audio mode=${if (carPlayAudioOutputEnabled) "CarPlay" else "car Bluetooth"}; " +
                "legacyDefaultAudioNegotiation=$carPlayAudioOutputEnabled")
        }
        val addressStartedAtNs = SystemClock.elapsedRealtimeNanos()
        val cachedBtMac = DiPlayBluetooth.localAddress(this)
        UiPageDiagnostics.log(
            "UI_STARTUP stage=carplay-config-bt-address " +
                "elapsedMs=${(SystemClock.elapsedRealtimeNanos() - addressStartedAtNs) / 1_000_000L} " +
                "source=${if (cachedBtMac == null) "identity-fallback" else "saved-or-cached"} thread=main",
        )
        val iconStartedAtNs = SystemClock.elapsedRealtimeNanos()
        val airPlayIcon = loadAirPlayIcon()
        UiPageDiagnostics.log(
            "UI_STARTUP stage=carplay-config-icon " +
                "elapsedMs=${(SystemClock.elapsedRealtimeNanos() - iconStartedAtNs) / 1_000_000L} thread=main",
        )
        return AirPlayConfig(
            deviceName = "DiPlay",
            deviceId = DiPlayBootstrap.deviceId(airPlayIdentity),
            btMac = cachedBtMac ?: DiPlayBootstrap.deviceId(airPlayIdentity),
            manualBluetoothMac = com.shilapi.xcertplay.bluetooth.BluetoothAddressResolver.normalize(
                AirPlayPersistence.loadCustomBluetoothMac(this)),
            sourceVersion = "950.7.1",
            main = declared,
            cluster = null,
            rightHandDrive = rightHandDrive,
            hevc = hevcEnabled,
            disableAudioOutput = !carPlayAudioOutputEnabled,
            microphone = microphoneAvailable,
            microphoneOpus = com.shilapi.xcertplay.media.OpusEncoderSupport.isAvailable(),
            opusAudioOutput = com.shilapi.xcertplay.media.OpusDecoderSupport.isAvailable(),
            legacyDefaultAudioNegotiation = com.shilapi.xcertplay.host.BuildConfig.NISSAN_ANDROID_44_PROFILE &&
                carPlayAudioOutputEnabled,
            manufacturer = normalizedManufacturer(),
            model = normalizedModel(),
            oemLabel = oemLabel,
            icons = listOf(airPlayIcon),
            mainBufferedAudio = AirPlayPersistence.loadMainBufferedAudio(this),
        )
    }

    private fun loadAirPlayIcon(): AirPlayIcon {
        val customBytes = AirPlayPersistence.loadCustomAirPlayIconBytes(this)
        if (customBytes != null) {
            decodeAirPlayIcon(customBytes)?.let { return it }
            Log.w(TAG, "Custom AirPlay icon could not be decoded, falling back to default")
        }
        return decodeAirPlayIcon(defaultAirPlayIconBytes())
            ?: throw IllegalStateException("Packaged AirPlay icon is invalid")
    }

    private fun decodeAirPlayIcon(encoded: ByteArray): AirPlayIcon? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(encoded, 0, encoded.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0 ||
            bounds.outWidth != bounds.outHeight
        ) {
            return null
        }
        return AirPlayIcon(bounds.outWidth, bounds.outHeight, encoded)
    }

    private fun defaultAirPlayIconBytes(): ByteArray =
        // Shown in CarPlay's app list as the "back to the car" button.
        AirPlayPersistence.defaultAirPlayIconBytes(this)

    private fun currentActivitySize(): DisplaySize? {
        val view = videoView
        if (view != null && view.width > 0 && view.height > 0) {
            return DisplaySize(view.width, view.height)
        }
        return activeDisplaySize
    }

    private fun openSafeAreaEditor() {
        val size = currentActivitySize()
        val parent = hostRoot
        if (size == null || parent == null || !CarPlayBackgroundSession.hasSession()) {
            android.widget.Toast.makeText(this, R.string.settings_safe_area_connect_first, android.widget.Toast.LENGTH_LONG).show()
            showDiPlayHome("settings", SettingsCategory.DISPLAY)
            return
        }
        if (safeAreaEditor == null) {
            safeAreaEditor = buildSafeAreaEditor().apply { visibility = View.GONE }
            parent.addView(safeAreaEditor, FrameLayout.LayoutParams(-1, -1))
        }
        safeAreaEditSize = size
        safeAreaEditorActive = true
        gestureOverlay?.visibility = View.GONE
        safeAreaEditor?.visibility = View.VISIBLE
        safeAreaEditorView?.setRect(
            AirPlayPersistence.loadSafeAreaRect(this, size.width, size.height)
                ?: AirPlaySafeArea.default(size.width, size.height), size.width, size.height,
        )
        appendLog("Safe area editor opened size=${size.width}x${size.height}")
    }

    private fun closeSafeAreaEditor() {
        if (!safeAreaEditorActive) return
        safeAreaEditorActive = false
        safeAreaEditSize = null
        safeAreaEditor?.visibility = View.GONE
        gestureOverlay?.visibility = View.VISIBLE
        showDiPlayHome("settings", SettingsCategory.DISPLAY)
    }

    private fun saveSafeAreaEditor() {
        val size = safeAreaEditSize ?: return
        val rect = safeAreaEditorView?.currentRectForSource() ?: return
        val previous = AirPlayPersistence.loadSafeAreaRect(this, size.width, size.height)
        val next = rect.takeUnless { it == AirPlaySafeArea.default(size.width, size.height) }
        if (previous != next) {
            if (next == null) AirPlayPersistence.clearSafeAreaRect(this, size.width, size.height)
            else AirPlayPersistence.saveSafeAreaRect(this, size.width, size.height, next)
            CarPlayBackgroundSession.snapshot()?.controller?.let(PendingReconnect::mark)
            appendLog("Safe area saved size=${size.width}x${size.height} reconnect=pending")
        }
        closeSafeAreaEditor()
    }

    private fun resolvePhysicalSize(size: DisplaySize): AirPlayPhysicalSizeMm =
        AirPlayDisplaySettings.resolvePhysicalSizeMm(
            currentWidthPixels = size.width,
            currentHeightPixels = size.height,
            maximumWidthPixels = maxOf(maximumDetectedWidthPixels, size.width),
            maximumHeightPixels = maxOf(maximumDetectedHeightPixels, size.height),
            referenceMillimeters = widthPhysicalMm,
            basis = physicalSizeBasis,
        )

    private fun refreshDisplaySizeAfterLayout() {
        videoView?.post {
            val view = videoView ?: return@post
            scheduleDisplaySize(view.width, view.height)
        }
    }

    private fun normalizedManufacturer(): String =
        manufacturer.trim().ifBlank { AirPlayPersistence.DEFAULT_MANUFACTURER }

    private fun normalizedModel(): String =
        model.trim().ifBlank { AirPlayPersistence.DEFAULT_MODEL }

    private fun createMediaSink(
        videoWidth: Int,
        videoHeight: Int,
        videoFps: Int,
        controllerGeneration: Int,
    ): AndroidMediaSink {
        // Capture this session's log: late decoder shutdown must not write into a new session.
        val diagnosticLog = sessionLog
        return AndroidMediaSink(
            surface = null,
            videoWidth = videoWidth,
            videoHeight = videoHeight,
            preferSoftwareHevcDecoder = hevcSoftwareDecoderEnabled,
            advancedAudioChannelMapping = advancedAudioChannelMapping,
            audioFocusEnabled = AirPlayPersistence.loadAudioFocusEnabled(this),
            audioFocusAutoYield = AirPlayPersistence.loadAudioFocusAutoYield(this),
            mediaChannel = AirPlayPersistence.loadMediaAudioChannel(this),
            navigationChannel = AirPlayPersistence.loadNavigationAudioChannel(this),
            mediaVolumePercent = if (com.shilapi.xcertplay.host.BuildConfig.NISSAN_ANDROID_44_PROFILE)
                AirPlayPersistence.loadMediaVolumePercent(this) else 100,
            navigationVolumePercent = if (com.shilapi.xcertplay.host.BuildConfig.NISSAN_ANDROID_44_PROFILE)
                AirPlayPersistence.loadNavigationVolumePercent(this) else 100,
            callVolumePercent = if (com.shilapi.xcertplay.host.BuildConfig.NISSAN_ANDROID_44_PROFILE)
                AirPlayPersistence.loadCallVolumePercent(this) else 100,
            duckMediaDuringNavigation = com.shilapi.xcertplay.host.BuildConfig.NISSAN_ANDROID_44_PROFILE &&
                AirPlayPersistence.loadCarPlayAudioOutputEnabled(this),
            context = this,
            navigationStreamType = navigationStreamType,
            nissanCallStreamMode = if (com.shilapi.xcertplay.host.BuildConfig.NISSAN_ANDROID_44_PROFILE &&
                AirPlayPersistence.loadCarPlayAudioOutputEnabled(this))
                com.shilapi.xcertplay.media.NissanCallStreamMode.VOICE_CALL
                else com.shilapi.xcertplay.media.NissanCallStreamMode.MEDIA,
            onScreenStreamActiveChanged = { type, active ->
                onScreenStreamStateChanged(controllerGeneration, type, active)
            },
            mediaBufferMillis = AirPlayPersistence.loadMediaBufferMillis(this),
            onAudioDiagnostic = { message ->
                if (detailedDiagnosticsEnabled || !message.startsWith("Audio: decoder stats ")) {
                    AsyncDiagnosticLog.append(diagnosticLog, message)
                }
            },
            onMediaAudioChanged = CarPlayMediaKeys::onMediaAudioChanged,
            onCarPlayAudioChannelChanged = { channel ->
                if (controllerGeneration == restartGeneration && !shuttingDown.get()) {
                    NissanVolumeSessionClient.onAudioChannelChanged(channel)
                }
            },
            onTelephonyAudioStarted = {
                if (com.shilapi.xcertplay.host.BuildConfig.NISSAN_ANDROID_44_PROFILE &&
                    controllerGeneration == restartGeneration && !shuttingDown.get() &&
                    AirPlayPersistence.loadCarPlayAudioOutputEnabled(this)) {
                    val queued = controller?.sendMediaButton(
                        com.shilapi.xcertplay.airplay.CarPlayMediaButton.PAUSE,
                    ) == true
                    AsyncDiagnosticLog.append(diagnosticLog, "Audio: call media pause queued=$queued")
                }
            },
            callEchoCancellation = AirPlayPersistence.loadCallEchoCancellation(this),
            callVoiceFilter = AirPlayPersistence.loadCallVoiceFilter(this),
            keepLegacyNissanAudioMode = com.shilapi.xcertplay.host.BuildConfig.NISSAN_ANDROID_44_PROFILE &&
                AirPlayPersistence.loadCarPlayAudioOutputEnabled(this),
            nissanMicrophoneCoordination = com.shilapi.xcertplay.host.BuildConfig.NISSAN_ANDROID_44_PROFILE &&
                AirPlayPersistence.loadCarPlayAudioOutputEnabled(this),
            preferNativeOpusDecoder = com.shilapi.xcertplay.host.BuildConfig.NISSAN_ANDROID_44_PROFILE,
            pauseVideoWhenSurfaceAbsent = com.shilapi.xcertplay.host.BuildConfig.NISSAN_ANDROID_44_PROFILE,
            // Only a SurfaceView honours release timestamps; smooth video always selects one.
            videoPacingDelayMillis = if (smoothVideo) smoothVideoDelayMillis(videoFps) else 0,
            onMainVideoFrameInput = { onMainVideoFrameInput(controllerGeneration) },
            allowFirstFrameGrace = com.shilapi.xcertplay.host.BuildConfig.NISSAN_ANDROID_44_PROFILE && wirelessEnabled,
        )
    }

    private fun createMediaEngine(sink: AndroidMediaSink): CarPlayMediaEngine =
        CarPlayMediaEngine(
            sink = sink,
            microphoneEnabled = microphoneAvailable,
            audioCaptureDirectory = audioCaptureDirectory(),
            smallWiredLpcmMicrophonePackets =
                com.shilapi.xcertplay.host.BuildConfig.NISSAN_ANDROID_44_PROFILE && !wirelessEnabled,
        )

    private fun createSessionListener(controllerGeneration: Int): AirPlaySessionListener =
        object : AirPlaySessionListener {
            private val diagnosticLog = sessionLog

            override fun onSessionActive(session: AirPlaySession) {
                runOnUiThread {
                    if (controllerGeneration != restartGeneration) {
                        return@runOnUiThread
                    }
                    activeAirPlaySession = session
                    CarPlayBackgroundSession.markSessionActive()
                    connectionProgress?.onSessionActive()
                    paintConnectionProgress()
                    reconnectAttempts = 0
                    vpnAutomaticRecoveries = 0
                    logThemeState(ThemeModeDiagnostics.Source.SESSION_ACTIVE, resources.configuration)
                    syncAirPlayDarkMode(ThemeModeDiagnostics.Source.SESSION_ACTIVE)
                    appendLog("AirPlay session active")
                }
            }

            override fun onVideoFrameRendered(session: AirPlaySession) {
                val releasedAtNanos = SystemClock.elapsedRealtimeNanos()
                runOnUiThread {
                    if (controllerGeneration != restartGeneration || activeAirPlaySession !== session || shuttingDown.get()) return@runOnUiThread
                    CarPlayBackgroundSession.markVideoFrameRendered()
                    visibleVideoFrameReleased = true
                    recordFirstFrameRendered(controllerGeneration, session)
                    completeProjectionRestore("video-frame-rendered")
                    connectionProgress?.onFirstFrame()
                    paintConnectionProgress()
                    updateDebugOverlays()
                    uiPageProbe?.onVideoFrameReleased()
                    if (!startupRetryBudget.firstFrame(session, android.os.SystemClock.elapsedRealtime())) return@runOnUiThread
                    val hostElapsedMs = if (activityCreateStartedAtNs > 0L) {
                        (releasedAtNanos - activityCreateStartedAtNs).coerceAtLeast(0L) / 1_000_000L
                    } else {
                        -1L
                    }
                    val requestTiming = pendingConnectionStart?.let {
                        pendingConnectionStart = null
                        val elapsedMs = (releasedAtNanos - it.atNanos).coerceAtLeast(0L) / 1_000_000L
                        " requestToFrameMs=$elapsedMs source=${it.source}"
                    }.orEmpty()
                    appendLog("First CarPlay frame rendered hostCreateToFrameMs=$hostElapsedMs$requestTiming")
                    UiPageDiagnostics.log("UI_VIDEO first_frame hostCreateToFrameMs=$hostElapsedMs$requestTiming")
                    mainHandler.postDelayed({
                        if (controllerGeneration == restartGeneration && activeAirPlaySession === session &&
                            !shuttingDown.get() && CarPlayBackgroundSession.isOwner(this@CarPlayHostActivity) &&
                            startupRetryBudget.resetIfStable(session, android.os.SystemClock.elapsedRealtime())) {
                            appendLog("wireless startup retry budget reset after stable video session")
                        }
                    }, WirelessStartupPolicy.STABLE_SESSION_MILLIS)
                }
            }

            override fun onSessionEnded(session: AirPlaySession) {
                runOnUiThread {
                    val active = activeAirPlaySession
                    if (active != null && active !== session) {
                        // 探针或非活动握手结束时，保留当前播放会话。
                        appendLog("Non-active AirPlay connection ended; keeping the live session")
                        return@runOnUiThread
                    }
                    if (controllerGeneration != restartGeneration || startupRetryStopped) return@runOnUiThread
                    startupRetryBudget.disconnected()
                    activeAirPlaySession = null
                    CarPlayBackgroundSession.markSessionInactive()
                    completeProjectionRestore("session-ended")
                    activeScreenStreamTypes.clear()
                    visibleVideoFrameReleased = false
                    resetConnectionProgress()
                    setConnectionStage(getString(R.string.carplay_session_ended_reconnecting))
                    appendLog("AirPlay session ended; reconnecting from scratch")
                    reconnectAfterLoss("AirPlay session ended")
                }
            }

            override fun onUsbDeviceDisconnected(reason: String) {
                runOnUiThread {
                    if (controllerGeneration != restartGeneration || shuttingDown.get()) return@runOnUiThread
                    startupRetryStopped = true
                    activeAirPlaySession = null
                    CarPlayBackgroundSession.markSessionInactive()
                    completeProjectionRestore("wired-disconnected")
                    activeScreenStreamTypes.clear()
                    visibleVideoFrameReleased = false
                    appendLog("Wired CarPlay disconnected: $reason")
                    shutdown(terminateProcess = false, reason = "Wired iPhone disconnected") {
                        finish()
                    }
                }
            }

            override fun onTransportError(message: String) {
                runOnUiThread {
                    if (controllerGeneration != restartGeneration || startupRetryStopped) return@runOnUiThread
                    startupRetryBudget.disconnected()
                    CarPlayBackgroundSession.markSessionInactive()
                    completeProjectionRestore("transport-error")
                    activeScreenStreamTypes.clear()
                    visibleVideoFrameReleased = false
                    resetConnectionProgress()
                    setConnectionStage(getString(R.string.transport_error_reconnecting))
                    appendLog("CarPlay transport error: $message; reconnecting from scratch")
                    reconnectAfterLoss("CarPlay transport error: $message")
                }
            }

            override fun onDebugLog(message: String) {
                if (DiagnosticRedactor.redact(message) == null) return
                if (message.startsWith(CarPlayController.CONNECTION_DIAGNOSTIC_PREFIX + " ")) {
                    // Retain old-controller teardown evidence without accepting its UI/session state.
                    AsyncDiagnosticLog.append(diagnosticLog, message)
                    return
                }
                if (message.startsWith("wireless input_stall_link_snapshot ")) {
                    AsyncDiagnosticLog.append(diagnosticLog, message)
                    return
                }
                val videoPipelineDiagnostic = message.startsWith("Video: ") ||
                    message.startsWith("Receive: video ") ||
                    message.startsWith("Video ingress queue ") ||
                    message.startsWith("Video decrypt provider=") ||
                    message.startsWith("Video decrypt fallback ") ||
                    message.startsWith("Video thread priority label=screen-")
                if (message.startsWith("Video: surface_first_release stream=$SCREEN_TYPE_MAIN ")) {
                    runOnUiThread {
                        if (controllerGeneration == restartGeneration && !shuttingDown.get()) {
                            visibleVideoFrameReleased = true
                            updateDebugOverlays()
                        }
                    }
                }
                if (videoPipelineDiagnostic &&
                    (detailedDiagnosticsEnabled ||
                        message.contains("input_stall") || message.contains("surface_first_release") ||
                        message.contains("keyframe_") || message.contains("recovery:") ||
                        message.contains("startup_frame_grace"))) {
                    // Keep timing evidence in the exported session log even when the settings menu hides UI logs.
                    AsyncDiagnosticLog.append(diagnosticLog, message)
                }
                if (videoPipelineDiagnostic &&
                    !message.startsWith("Video: decoder=") &&
                    !message.startsWith("Video: decoder configuration failed") &&
                    !message.startsWith("Video: output format ")) return
                runOnUiThread {
                    if (controllerGeneration != restartGeneration) {
                        return@runOnUiThread
                    }
                    DisplayDiagnosticSnapshot.record(this@CarPlayHostActivity, displayDiagnosticAttempt, message)
                    if (!videoPipelineDiagnostic) {
                        appendLog(message)
                    }
                }
            }
        }

    private fun createStatusReporter(
        controllerGeneration: Int,
    ): (CarPlayStatus) -> Unit = report@{ status ->
        if (controllerGeneration != restartGeneration) return@report
        val description = status.describe()
        if (status !is CarPlayStatus.Failed) {
            connectionProgressFailed = false
            connectionProgress?.onStatus(status)
            paintConnectionProgress()
        }
        if (status is CarPlayStatus.Failed) setFailedConnectionStage(status.message)
        else setConnectionStage(description)
        when (status) {
            is CarPlayStatus.Failed -> if (status.wifiResetRequired) {
                wifiRecoveryButton?.visibility = View.VISIBLE
            } else {
                wifiRecoveryButton?.visibility = View.GONE
                if (status.recoveryAction == CarPlayRecoveryAction.RECHECK_WIRED_VPN_PREPARATION && !wirelessEnabled) {
                    recoverVpnPreparation()
                    return@report
                }
                if (status.recoveryAction == CarPlayRecoveryAction.FORCE_WIRED_USB_REENUMERATION &&
                    com.shilapi.xcertplay.host.BuildConfig.NISSAN_ANDROID_44_PROFILE
                ) {
                    forceWiredUsbReenumerationOnNextStart = true
                    appendLog("Wired recovery queued: force one USB re-enumeration before reopening iAP2")
                }
                if (status.startupFailure != null) {
                    if (startupFailureGeneration == controllerGeneration) return@report
                    startupFailureGeneration = controllerGeneration
                }
                reconnectAfterLoss(description, status.startupFailure)
            }
            else -> Unit
        }
    }

    private fun adoptBackgroundSession(): Boolean {
        val snapshot = CarPlayBackgroundSession.snapshot() ?: return false
        if (snapshot.controller.isClosed()) {
            CarPlayBackgroundSession.clear(snapshot.controller)
            return false
        }
        // The sink's pacing is fixed when it is built; a session from before a Smooth video change (for
        // example one whose reconnect stopped at a prerequisite) is stopped instead of adopted. Callers
        // retry, and the next start matches this view.
        if (!backgroundSessionMatchesView(snapshot.sink.videoPacingEnabled, smoothVideo)) {
            appendLog("Background session smooth video=${snapshot.sink.videoPacingEnabled} differs from this view; " +
                "stopping it instead of adopting it")
            CarPlayBackgroundSession.stop { mainHandler.post { if (!isDestroyed) maybeStartCarPlay() } }
            return false
        }
        displayDiagnosticAttempt = DisplayDiagnosticSnapshot.currentAttempt(this)
        controller = snapshot.controller
        sink = snapshot.sink
        sessionDisplay = snapshot.display
        CarPlayBackgroundSession.store(snapshot.controller, snapshot.sink, snapshot.width, snapshot.height,
            this, snapshot.display) { completion ->
            runOnUiThread {
                shutdown(false, "DiPlay disconnect", completion)
                finish()
            }
        }
        if (snapshot.width > 0 && snapshot.height > 0) {
            activeDisplaySize = DisplaySize(snapshot.width, snapshot.height)
        }
        videoView?.let { updateVideoLayout(it.width, it.height) }
        videoView?.post {
            val view = videoView ?: return@post
            if (view.width > 0 && view.height > 0) {
                scheduleDisplaySize(view.width, view.height)
            }
        }

        val generation = restartGeneration
        snapshot.controller.attachUi(
            createSessionListener(generation),
            createStatusReporter(generation),
        )
        snapshot.sink.setScreenStreamActiveChangedListener { type, active ->
            onScreenStreamStateChanged(restartGeneration, type, active)
        }
        currentSurface?.let(::attachSurface)
        val serviceReused = snapshot.controller.hasActiveAirPlayAttachment()
        appendLog(
            if (serviceReused) {
                "Reusing existing background CarPlay service"
            } else {
                "Reusing existing background CarPlay session"
            },
        )
        setConnectionStage(
            if (serviceReused) {
                getString(R.string.carplay_service_already_running)
            } else {
                getString(R.string.carplay_session_already_running)
            },
        )
        updateDebugOverlays()
        return true
    }

    private fun startCarPlay(size: DisplaySize) {
        if (CarPlayBackgroundSession.hasSession() && !CarPlayBackgroundSession.isOwner(this)) return
        if (shuttingDown.get() || handshakeResetInProgress || controller != null) return
        clearFirstFrameRecoveryWatchdog()
        if (!preserveVideoRecoveryOnNextStart) {
            firstFrameRecoveryAttempts = 0
            firstFrameRecoveryExhausted = false
        }
        preserveVideoRecoveryOnNextStart = false
        if (wirelessEnabled) {
            val hotspotError = manualHotspotSettingsError()
            if (hotspotError != null) {
                appendLog("Wireless CarPlay configuration incomplete: $hotspotError")
                setConnectionStage(hotspotError)
                return
            }
        }
        val controllerGeneration = restartGeneration
        val config = createRuntimeConfig()
        val forceUsbReenumeration = !wirelessEnabled && forceWiredUsbReenumerationOnNextStart &&
            com.shilapi.xcertplay.host.BuildConfig.NISSAN_ANDROID_44_PROFILE
        if (forceUsbReenumeration) {
            forceWiredUsbReenumerationOnNextStart = false
            appendLog("Starting wired recovery with one forced USB re-enumeration")
        }
        val configStartedAtNs = SystemClock.elapsedRealtimeNanos()
        val effectiveSize = size
        val initialAirPlayConfig = createAirPlayConfig(effectiveSize)
        val airPlayConfig = initialAirPlayConfig
        UiPageDiagnostics.log(
            "UI_STARTUP stage=carplay-config-total " +
                "elapsedMs=${(SystemClock.elapsedRealtimeNanos() - configStartedAtNs) / 1_000_000L} thread=main",
        )
        val locationProvider: Iap2LocationProvider? =
            if (config.locationReportingEnabled) AndroidCarPlayLocationProvider(this) else null
        appendLog(
            "Starting CarPlay controller at ${size.width}x${size.height} -> " +
                "${airPlayConfig.main.widthPixels}x${airPlayConfig.main.heightPixels} " +
                "(${displayScalePercent}%) " +
                "physical=${airPlayConfig.main.widthPhysicalMm}x" +
                "${airPlayConfig.main.heightPhysicalMm}mm " +
                "video=${if (airPlayConfig.hevc) "HEVC" else "H.264"} " +
                "decoder=${if (airPlayConfig.hevc && hevcSoftwareDecoderEnabled) "software" else "hardware"} " +
                "microphone=${airPlayConfig.microphone} " +
                "location=${if (config.locationReportingEnabled) "enabled" else "disabled"} " +
                "mfi=${mfiTargetLabel(config.mfiTarget)}",
        )
        Log.i(
            TAG,
            "starting controller display=${size.width}x${size.height} " +
                "negotiated=${airPlayConfig.main.widthPixels}x${airPlayConfig.main.heightPixels} " +
                "scale=${displayScalePercent}% " +
                "hevc=${airPlayConfig.hevc} " +
                "softwareHevc=${airPlayConfig.hevc && hevcSoftwareDecoderEnabled} " +
                "microphone=${airPlayConfig.microphone} " +
                "location=${config.locationReportingEnabled} " +
                "mfi=${config.mfiTarget}",
        )
        val renderer = createMediaSink(
            videoWidth = airPlayConfig.main.widthPixels,
            videoHeight = airPlayConfig.main.heightPixels,
            videoFps = airPlayConfig.main.fps,
            controllerGeneration = controllerGeneration,
        )
        CarPlayBackgroundSession.markSessionInactive()
        sink = renderer
        currentSurface?.let(::attachSurface)
        val media = createMediaEngine(renderer)
        val pairings = AirPlayPersistence.loadPairings(this) { id, key ->
            AirPlayPersistence.savePairing(this, id, key)
        }
        val next = CarPlayController(
            context = this,
            config = config,
            airPlayConfig = airPlayConfig,
            identity = airPlayIdentity,
            pairings = pairings,
            listener = createSessionListener(controllerGeneration),
            media = media,
            reportStatus = createStatusReporter(controllerGeneration),
            loadPairRecord = { AirPlayPersistence.loadLockdownRecord(this) },
            savePairRecord = { record -> AirPlayPersistence.saveLockdownRecord(this, record) },
            clearPairRecord = { AirPlayPersistence.clearLockdownRecord(this) },
            locationProvider = locationProvider,
            nissanAndroid44Profile = com.shilapi.xcertplay.host.BuildConfig.NISSAN_ANDROID_44_PROFILE,
            nissanCarPlayAudioMode = com.shilapi.xcertplay.host.BuildConfig.NISSAN_ANDROID_44_PROFILE &&
                !airPlayConfig.disableAudioOutput,
            onCallMediaActiveChanged = renderer::setMediaSuppressedForCall,
            onNavigationUpdate = renderer::noteNavigationUpdate,
            onAirPlayDucking = renderer::noteAirPlayDucking,
            onAirPlayDuckSessionReset = renderer::resetAirPlayDuckSession,
            forceWiredUsbReenumerationAtStart = forceUsbReenumeration,
            preparedLocalMfi = DiPlayBootstrap.localIdentity(),
            automaticWirelessLaunch = wirelessEnabled && intent.getBooleanExtra(AUTOMATIC_CONNECTION_EXTRA, false),
        )
        controller = next
        CarPlayMediaKeys.attach(this, next)
        val display = CarPlaySessionDisplay(
            airPlayConfig.main.widthPixels, airPlayConfig.main.heightPixels,
            displayRotation(), hideTopBar, hideBottomBar, effectiveSize.width, effectiveSize.height,
            viewAreas = pendingViewAreas,
        )
        sessionDisplay = display
        videoView?.let { updateVideoLayout(it.width, it.height) }
        CarPlayBackgroundSession.store(next, renderer, size.width, size.height, this, display) { completion ->
            runOnUiThread {
                shutdown(terminateProcess = false, reason = "DiPlay disconnect", completion = completion)
                finish()
            }
        }
        try {
            val service = Intent(this, DiPlaySessionService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(service)
            else startService(service)
            next.start()
        } catch (error: RuntimeException) {
            appendLog("Connection could not start: ${error.javaClass.simpleName}")
            shutdown(false, "foreground service could not start")
            setConnectionStage(getString(R.string.could_not_start_carplay_return_to_diplay_and_check_app_per))
        }
    }

    private fun refreshConfiguration(
        newConfig: Configuration = resources.configuration,
        source: ThemeModeDiagnostics.Source,
    ) {
        if (lastConfiguration == newConfig) {
            logThemeState(source, newConfig)
            return
        }
        // resources.configuration is mutated in place, so keep a copy to compare against.
        lastConfiguration = Configuration(newConfig)
        nightModeDiagnosticSource = source
        try {
            nightModeOrNull(newConfig.uiMode)?.let { nightModeController.systemChanged(it) }
        } finally {
            nightModeDiagnosticSource = ThemeModeDiagnostics.Source.CARPLAY_MODE
        }
        logThemeState(source, newConfig)
    }

    private fun logThemeState(source: ThemeModeDiagnostics.Source, configuration: Configuration) {
        themeDiagnostics.observe(
            source, configuration.uiMode, darkMode, activeAirPlaySession != null, SystemClock.elapsedRealtime(),
        )?.let(::appendLog)
    }

    private fun syncAirPlayDarkMode(source: ThemeModeDiagnostics.Source) {
        val session = activeAirPlaySession
        val night = nightModeController.night
        darkMode = night
        if (session == null) {
            appendLog("THEME_DIAGNOSTIC request source=${source.label} applied=${if (night) "dark" else "light"} sessionActive=false")
            return
        }
        airPlayCommandExecutor.execute {
            try {
                val sent = session.setNightMode(night)
                // A successful write does not prove the iPhone changed its appearance.
                appendLog(
                    "THEME_DIAGNOSTIC send source=${source.label} applied=${if (night) "dark" else "light"} commandWritten=$sent",
                )
                Log.i(
                    TAG,
                    "AirPlay dark mode=${if (night) "dark" else "light"} eventChannelReady=$sent",
                )
            } catch (error: Throwable) {
                val failureClass = error.javaClass.simpleName.take(64)
                    .filter { it.isLetterOrDigit() || it == '_' || it == '$' }
                    .ifEmpty { "unknown" }
                appendLog("THEME_DIAGNOSTIC send source=${source.label} failureClass=$failureClass")
                Log.w(TAG, "Could not send AirPlay dark mode update", error)
            }
        }
    }

    private fun audioCaptureDirectory(): File? {
        if (!File(filesDir, AUDIO_CAPTURE_MARKER).isFile) return null
        return File(filesDir, AUDIO_CAPTURE_DIRECTORY)
    }

    private fun scheduleDisplaySize(width: Int, height: Int) {
        if (width <= 0 || height <= 0 || shuttingDown.get()) return
        val size = DisplaySize(width, height)
        if (size == pendingDisplaySize) return
        mainHandler.removeCallbacks(applyDisplaySize)
        if (size == activeDisplaySize && !displayLayoutChanged()) {
            pendingDisplaySize = null
            // A rotation back can cancel the last pending resize after teardown has finished.
            maybeStartCarPlay()
            return
        }
        pendingDisplaySize = size
        mainHandler.postDelayed(applyDisplaySize, DISPLAY_CHANGE_DEBOUNCE_MILLIS)
    }

    private fun isMultiWindowActive(): Boolean {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && isInMultiWindowMode
    }


    private fun applyDisplaySize(size: DisplaySize) {
        val display = sessionDisplay
        val layoutChanged = displayLayoutChanged(size)
        if (shuttingDown.get()) return
        if (size == activeDisplaySize && !layoutChanged) {
            // Teardown may have removed the session that made this same-size rotation pending.
            maybeStartCarPlay()
            return
        }
        val previous = activeDisplaySize
        activeDisplaySize = size
        recordDetectedMaximum(size)
        if (previous == null) {
            appendLog("Display detected: ${size.width}x${size.height}")
            maybeStartCarPlay()
        } else if (handshakeResetInProgress) {
            appendLog(
                "Display updated while handshake is reset: " +
                    "${previous.width}x${previous.height} -> ${size.width}x${size.height}",
            )
        } else if (controller == null && display == null) {
            appendLog(
                "Display updated before CarPlay startup: " +
                    "${previous.width}x${previous.height} -> ${size.width}x${size.height}",
            )
            maybeStartCarPlay()
        } else if (display != null && !layoutChanged &&
            size.width <= display.windowWidth && size.height <= display.windowHeight) {
            // Keep camera shrink/restore cycles within the original window connected. If the
            // session started in a camera window, growth beyond it needs a full-size canvas.
            val message = "Display changed ${previous.width}x${previous.height} -> ${size.width}x${size.height}; " +
                "keeping CarPlay session canvas=${display.width}x${display.height}"
            appendLog(message)
            Log.i(TAG, message)
            videoView?.let { updateVideoLayout(it.width, it.height) }
        } else {
            restartCarPlay(
                "Display changed ${previous.width}x${previous.height} -> ${size.width}x${size.height}",
            )
        }
    }

    @Suppress("DEPRECATION")
    private fun displayRotation(): Int = videoView?.display?.rotation ?: windowManager.defaultDisplay.rotation

    private fun displayLayoutChanged(newSize: DisplaySize? = activeDisplaySize): Boolean {
        val display = sessionDisplay ?: return false
        if (display.rotation != displayRotation()) return true
        if (display.hideTopBar != hideTopBar || display.hideBottomBar != hideBottomBar) return true
        return false
    }



    private fun contentRect(viewWidth: Int, viewHeight: Int): CarPlayVideoLayout {
        val display = sessionDisplay ?: return CarPlayVideoLayout(0f, 0f, viewWidth.toFloat(), viewHeight.toFloat())
        return CarPlayVideoLayout.fit(display.width, display.height, viewWidth, viewHeight)
    }

    private fun updateVideoLayout(viewWidth: Int, viewHeight: Int) {
        val view = videoView ?: return
        if (viewWidth <= 0 || viewHeight <= 0) return
        val content = contentRect(viewWidth, viewHeight)
        val fallback = fallbackVideoView
        if (fallback != null) {
            val bounds = CarPlaySurfaceBounds.from(content)
            if (fallbackVideoBounds != bounds) {
                fallbackVideoBounds = bounds
                fallback.layoutParams = FrameLayout.LayoutParams(bounds.width, bounds.height,
                    Gravity.TOP or Gravity.LEFT).apply {
                    leftMargin = bounds.left
                    topMargin = bounds.top
                }
            }
        } else {
            (view as? TextureView)?.setTransform(Matrix().apply {
                setScale(content.width / viewWidth, content.height / viewHeight)
                postTranslate(content.left, content.top)
            })
        }
    }

    private fun recordDetectedMaximum(size: DisplaySize) {
        val width = maxOf(maximumDetectedWidthPixels, size.width)
        val height = maxOf(maximumDetectedHeightPixels, size.height)
        if (width == maximumDetectedWidthPixels && height == maximumDetectedHeightPixels) return
        maximumDetectedWidthPixels = width
        maximumDetectedHeightPixels = height
        AirPlayPersistence.saveMaximumDetectedDisplay(this, width, height)
    }

    private fun maybeStartCarPlay() {
        if (shuttingDown.get() || startupRetryStopped) return
        if (CarPlayBackgroundSession.hasSession() && !CarPlayBackgroundSession.isOwner(this)) {
            if (!adoptBackgroundSession()) mainHandler.postDelayed({ maybeStartCarPlay() }, 500)
            return
        }
        if (controller == null && adoptBackgroundSession()) return
        if (!authenticationBootstrapReady) return
        // The video view is chosen once per activity; a changed video surface setting needs a new one.
        if (controller == null && (AirPlayPersistence.loadSmoothVideo(this) != smoothVideo ||
            AirPlayPersistence.loadDirectSurfaceView(this) != directSurfaceView)) {
            appendLog("Video surface setting changed; rebuilding the video view")
            // No session runs here, but a restart keeps this host as the session owner; the new instance
            // must be able to start its own.
            if (CarPlayBackgroundSession.isOwner(this)) CarPlayBackgroundSession.clear()
            recreate()
            return
        }
        val size = activeDisplaySize ?: return
        val transportReady = if (wirelessEnabled) wirelessPermissionsReady else vpnReady
        val locationReady = !locationReportingEnabled || locationPermissionAvailable
        if (
            !transportReady ||
            !locationReady ||
            !microphonePermissionResolved ||
            shuttingDown.get() ||
            handshakeResetInProgress ||
            pendingDisplaySize != null ||
            controller != null
        ) {
            return
        }
        startCarPlay(size)
    }

    /** MFi files are only needed for a CarPlay session; validate/install them after the UI is drawn. */
    private fun scheduleAuthenticationBootstrapAfterFirstDraw(view: View) {
        // Permission activities can cover this window before its first draw; keep a bounded fallback.
        mainHandler.postDelayed(authenticationBootstrapFallback, 750L)
        val observer = view.viewTreeObserver
        if (!observer.isAlive) {
            mainHandler.removeCallbacks(authenticationBootstrapFallback)
            startAuthenticationBootstrap()
            return
        }
        val listener = object : android.view.ViewTreeObserver.OnDrawListener {
            private var dispatched = false

            override fun onDraw() {
                if (dispatched) return
                dispatched = true
                mainHandler.post {
                    val currentObserver = view.viewTreeObserver
                    if (currentObserver.isAlive) {
                        runCatching { currentObserver.removeOnDrawListener(this) }
                    }
                    mainHandler.removeCallbacks(authenticationBootstrapFallback)
                    startAuthenticationBootstrap()
                }
            }
        }
        observer.addOnDrawListener(listener)
    }

    private fun startAuthenticationBootstrap() {
        if (authenticationBootstrapStarted) return
        authenticationBootstrapStarted = true
        val target = mfiTarget
        authenticationBootstrapExecutor.execute {
            val startedAtNs = SystemClock.elapsedRealtimeNanos()
            val failure = runCatching {
                DiPlayBootstrap.ensure(applicationContext, target)
            }.exceptionOrNull()
            val elapsedMs = (SystemClock.elapsedRealtimeNanos() - startedAtNs)
                .coerceAtLeast(0L) / 1_000_000L
            UiPageDiagnostics.log(
                "UI_STARTUP stage=mfi-bootstrap target=$target elapsedMs=$elapsedMs " +
                    "result=${if (failure == null) "ready" else "failed"} thread=background",
            )
            mainHandler.post {
                if (isFinishing || isDestroyed || shuttingDown.get()) return@post
                if (failure != null) {
                    Log.e(TAG, "CarPlay authentication could not be loaded", failure)
                    appendLog("CarPlay authentication could not be loaded")
                    startActivity(
                        Intent(this, DiPlayActivity::class.java)
                            .putExtra(SETUP_ERROR_EXTRA, getString(R.string.setup_error_auth)),
                    )
                    finish()
                    return@post
                }
                authenticationBootstrapReady = true
                maybeStartCarPlay()
            }
        }
    }

    private fun logStartupStage(stage: String, startedAtNs: Long) {
        val elapsedMs = (SystemClock.elapsedRealtimeNanos() - startedAtNs)
            .coerceAtLeast(0L) / 1_000_000L
        UiPageDiagnostics.log("UI_STARTUP stage=$stage elapsedMs=$elapsedMs thread=main")
    }

    private fun reconnectAfterLoss(reason: String, startupFailure: WirelessStartupFailure? = null) {
        if (!CarPlayBackgroundSession.isOwner(this)) return
        if (shuttingDown.get() || handshakeResetInProgress || startupRetryStopped) return
        if (reconnectScheduled) return
        if (com.shilapi.xcertplay.host.BuildConfig.NISSAN_ANDROID_44_PROFILE) {
            controller?.takeIf { !it.isWirelessSession() }?.preserveNissanHfpGateForReconnect()
        }
        val terminalHotspotFailure = startupFailure == WirelessStartupFailure.HOTSPOT_CONFIGURATION ||
            startupFailure == WirelessStartupFailure.HOTSPOT_CONTROL_UNAVAILABLE
        val startupDelay = if (startupFailure != null && !terminalHotspotFailure)
            startupRetryBudget.nextDelayMillis() else null
        if (startupFailure != null && startupDelay == null) {
            startupRetryStopped = true
            startupRetryButton?.visibility = View.VISIBLE
            setConnectionStage(if (startupFailure == WirelessStartupFailure.HOTSPOT_CONTROL_UNAVAILABLE)
                getString(R.string.hotspot_auto_start_unavailable)
                else if (startupFailure == WirelessStartupFailure.HOTSPOT_CONFIGURATION) reason
                else "$reason\n${getString(R.string.wireless_startup_retries_exhausted)}")
            appendLog("wireless startup recovery stopped generation=$restartGeneration reason=$startupFailure retries=${startupRetryBudget.retries}")
            return
        }
        reconnectScheduled = true
        val generation = restartGeneration
        val delayMillis = if (startupDelay != null) {
            startupDelay
        } else if (reason.contains("AirPlay iAP tunnel", ignoreCase = true)) {
            IAP_TUNNEL_RECONNECT_DELAY_MILLIS
        } else {
            (RECONNECT_DELAY_MILLIS * (1L shl reconnectAttempts.coerceAtMost(4))).coerceAtMost(30_000L)
        }
        reconnectAttempts += 1
        appendLog("$reason; retrying in ${delayMillis}ms generation=$generation startupFailure=$startupFailure startupRetries=${startupRetryBudget.retries}")
        mainHandler.postDelayed(
            {
                reconnectScheduled = false
                if (
                    shuttingDown.get() ||
                            handshakeResetInProgress || startupRetryStopped ||
                    generation != restartGeneration
                ) {
                    return@postDelayed
                }
                restartCarPlay("Reconnecting after $reason")
            },
            delayMillis,
        )
    }

    /** Full-stack fallback when an AirPlay-only reconnect is unavailable. */
    private fun restartCarPlay(reason: String, preserveVideoRecovery: Boolean = false) {
        if (!CarPlayBackgroundSession.isOwner(this)) return
        if (shuttingDown.get() || handshakeResetInProgress) return
        clearFirstFrameRecoveryWatchdog()
        if (preserveVideoRecovery) {
            preserveVideoRecoveryOnNextStart = true
        } else {
            preserveVideoRecoveryOnNextStart = false
            firstFrameRecoveryAttempts = 0
            firstFrameRecoveryExhausted = false
        }
        val size = activeDisplaySize ?: return
        startupRetryBudget.disconnected()
        startupRetryButton?.visibility = View.GONE
        appendLog(reason)
        activeScreenStreamTypes.clear()
        visibleVideoFrameReleased = false
        resetConnectionProgress()
        paintWaitingScreen()
        setConnectionStage(reason)
        Log.i(TAG, "$reason; rebuilding stack at ${size.width}x${size.height}")
        val generation = ++restartGeneration
        handshakeResetInProgress = true
        val oldController = controller
        val oldSink = sink
        CarPlayMediaKeys.detach(oldController, preservePlaybackForReconnect = true)
        CarPlayBackgroundSession.clear(oldController, keepOwner = true)
        controller = null
        oldSink?.let(retiringSinks::add)
        sink = null
        sessionDisplay = null
        val diagnosticLog = sessionLog
        teardownExecutor.execute {
            val started = System.nanoTime()
            oldController?.close()
            val completed = oldController?.awaitClosed(CONTROLLER_CLOSE_TIMEOUT_MILLIS) ?: true
            AsyncDiagnosticLog.append(
                diagnosticLog,
                "${CarPlayController.CONNECTION_DIAGNOSTIC_PREFIX} generation=$generation " +
                    "restart teardownWaitCompleted=$completed " +
                    "elapsedMs=${((System.nanoTime() - started) / 1_000_000L).coerceAtLeast(0)}",
            )
            AsyncDiagnosticLog.append(diagnosticLog, "${CarPlayController.CONNECTION_DIAGNOSTIC_PREFIX} generation=$generation sinkCloseBegin=${oldSink != null}")
            val sinkClosed = oldSink?.let { owner ->
                val finished = java.util.concurrent.CountDownLatch(1)
                Thread({
                    try {
                        closeRetiringSink(owner)
                    } catch (error: Exception) {
                        AsyncDiagnosticLog.append(diagnosticLog,
                            "${CarPlayController.CONNECTION_DIAGNOSTIC_PREFIX} generation=$generation sinkCloseError=${error.javaClass.simpleName}")
                    } finally {
                        finished.countDown()
                    }
                }, "diplay-retiring-sink").apply { isDaemon = true; start() }
                finished.await(4L, java.util.concurrent.TimeUnit.SECONDS)
            } ?: true
            AsyncDiagnosticLog.append(diagnosticLog, "${CarPlayController.CONNECTION_DIAGNOSTIC_PREFIX} generation=$generation sinkCloseEnd=$sinkClosed")
            runOnUiThread {
                if (!shuttingDown.get() && generation == restartGeneration) {
                    handshakeResetInProgress = false
                    AsyncDiagnosticLog.append(diagnosticLog, "${CarPlayController.CONNECTION_DIAGNOSTIC_PREFIX} generation=$generation restartUiResume=true")
                    // The display can rotate again while the old stack is closing. Use the
                    // latest accepted size, and wait for any pending resize to settle first.
                    maybeStartCarPlay()
                }
            }
        }
    }

    private fun cancelConnectionAndShowDiPlay(page: String = "home") {
        if (shuttingDown.get() || isFinishing || isDestroyed) return
        val transport = if (wirelessEnabled) "wireless" else "wired"
        val message = "UI_NAV action=cancel-connection page=$page transport=$transport"
        UiPageDiagnostics.log(message)
        appendLog(message)
        stageWatchdogGeneration++
        stageDiagnosticView?.visibility = View.GONE
        stageStatusView?.setText(R.string.back_to_diplay)
        startupRetryButton?.visibility = View.GONE
        wifiRecoveryButton?.visibility = View.GONE
        mainHandler.removeCallbacks(retryColdUsbVpn)
        // Going straight home would restore this pending session and re-open the waiting page.
        shutdown(terminateProcess = false, reason = "User left connection screen") {
            if (!isFinishing && !isDestroyed) {
                showDiPlayHome(page)
                finish()
            }
        }
    }

    private fun showDiPlayHome(page: String = "home", category: SettingsCategory? = null) {
        controller?.sendTouch(emptyList())
        val targetActivity = if (page == "settings" &&
            com.shilapi.xcertplay.host.BuildConfig.NISSAN_ANDROID_44_PROFILE
        ) {
            CarPlaySettingsActivity::class.java
        } else {
            DiPlayActivity::class.java
        }
        val intent = Intent(this, targetActivity)
            .putExtra("page", page)
            .putExtra(SETTINGS_FROM_CARPLAY_EXTRA, page == "settings")
            .apply { category?.let { putExtra(SETTINGS_CATEGORY_EXTRA, it.name) } }
        if (targetActivity == CarPlaySettingsActivity::class.java) {
            // Keep Settings directly above this host in the same task. Its final Back now
            // finishes to the preserved projection instead of routing through DiPlay home.
            intent.addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION)
        } else {
            intent.addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
        }
        startActivity(intent)
        if (targetActivity == CarPlaySettingsActivity::class.java) overridePendingTransition(0, 0)
    }

    /** Leave the projection for the vehicle's launcher while keeping its session alive in background. */
    private fun returnToHeadUnitHome() {
        controller?.sendTouch(emptyList())
        appendLog(
            "Navigation: Android Back returned to head-unit home; " +
                "active=${CarPlayBackgroundSession.active} sessionRetained=${CarPlayBackgroundSession.hasSession()}",
        )
        startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME))
    }

    /** Keep a timed-out sink visible to surface teardown until its codecs have actually been released. */
    private fun closeRetiringSink(owner: AndroidMediaSink) {
        owner.close()
        val owners = retiringSinks
        owner.whenVideoReleased { owners.remove(owner) }
        // Preserve bounded teardown sequencing without blocking the UI or forgetting a live worker.
        owner.awaitVideoReleased(sinkReleaseWaitMillis)
    }

    private fun shutdown(terminateProcess: Boolean, reason: String, completion: () -> Unit = {}) {
        if (!shuttingDown.compareAndSet(false, true)) { completion(); return }
        completeProjectionRestore("shutdown")
        mainHandler.removeCallbacks(projectionRestoreTimeout)
        startupRetryBudget.disconnected()
        restartGeneration += 1
        mainHandler.removeCallbacks(applyDisplaySize)
        val oldController = controller
        val oldSink = sink
        CarPlayMediaKeys.detach(oldController)
        CarPlayBackgroundSession.clear(oldController)
        controller = null
        oldSink?.let(retiringSinks::add)
        sink = null
        sessionDisplay = null
        Log.i(TAG, "shutdown reason=$reason terminateProcess=$terminateProcess")
        teardownExecutor.execute {
            oldController?.close()
            val clean = oldController?.awaitClosed(CONTROLLER_CLOSE_TIMEOUT_MILLIS) ?: true
            oldSink?.let(::closeRetiringSink)
            airPlayCommandExecutor.shutdown()
            if (terminateProcess) {
                applicationContext.stopService(Intent(applicationContext, CarPlayVpnService::class.java))
            }
            Log.i(TAG, "shutdown complete clean=$clean")
            applicationContext.stopService(Intent(applicationContext, DiPlaySessionService::class.java))
            teardownExecutor.shutdown()
            mainHandler.post { completion() }
            if (terminateProcess) Process.killProcess(Process.myPid())
        }
    }

    private fun observeVideoWindow(texture: TextureView) {
        val probe = object : ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                if (!texture.isAttachedToWindow) return true
                removeVideoSurfaceProbe()
                if (isDestroyed || videoView !== texture) return true
                val mode = carPlayVideoSurfaceMode(texture.isHardwareAccelerated, smoothVideo, directSurfaceView)
                appendLog("Video output mode=$mode windowHardwareAccelerated=${texture.isHardwareAccelerated} " +
                    "smoothVideo=$smoothVideo directSurfaceView=$directSurfaceView")
                if (mode == CarPlayVideoSurfaceMode.TEXTURE) return true
                useFallbackVideoSurface(texture)
                return false // Measure the replacement before drawing the software window.
            }
        }
        videoSurfaceProbe = probe
        texture.viewTreeObserver.addOnPreDrawListener(probe)
    }

    private fun removeVideoSurfaceProbe() {
        val probe = videoSurfaceProbe ?: return
        videoView?.viewTreeObserver?.takeIf { it.isAlive }?.removeOnPreDrawListener(probe)
        videoSurfaceProbe = null
    }

    private fun useFallbackVideoSurface(texture: TextureView) {
        val root = texture.parent as? FrameLayout ?: return
        val index = root.indexOfChild(texture)
        val viewport = FrameLayout(this).apply { clipChildren = true }
        val surfaceView = SurfaceView(this)
        // Detach our wrapper before removing its TextureView; a late destruction callback
        // must not clear the framework-owned replacement surface.
        videoSurfaceOwner.clear()
        currentSurfaceTexture = null
        texture.surfaceTextureListener = null
        root.removeView(texture)
        videoView = viewport
        fallbackVideoView = surfaceView
        surfaceView.holder.addCallback(fallbackSurfaceCallback)
        viewport.addView(surfaceView, FrameLayout.LayoutParams(-1, -1))
        viewport.addOnLayoutChangeListener { _, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
            val width = right - left
            val height = bottom - top
            updateVideoLayout(width, height)
            if (width != oldRight - oldLeft || height != oldBottom - oldTop) {
                scheduleDisplaySize(width, height)
            }
        }
        root.addView(viewport, index, texture.layoutParams)
        appendLog(when {
            smoothVideo ->
                "Using SurfaceView video output: smooth video, frames shown at the iPhone's frame time + a delay " +
                    "starting at ${smoothVideoDelayMillis(fps)} ms; picture adjustments unavailable"
            directSurfaceView ->
                "Using SurfaceView video output: direct hardware overlay (low CPU/GPU overhead); picture adjustments unavailable"
            else ->
                "Using SurfaceView video output: window has no hardware acceleration; picture adjustments unavailable"
        })
    }

    private fun attachSurface(surface: Surface) {
        sink?.setSurface(SCREEN_TYPE_MAIN, surface)
    }

    private fun onHostTouch(view: View, event: MotionEvent): Boolean {
        if (safeAreaEditorActive) return true

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                gestureSequenceActive = false
                gestureTracking = false
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                if (event.pointerCount == gestureFingerCount && !gestureSequenceActive) {
                    gestureSequenceActive = true
                    gestureTracking = true
                    gestureStartX = pointerCentroid(event, horizontal = true)
                    gestureStartY = pointerCentroid(event, horizontal = false)
                    controller?.sendTouch(emptyList())
                    appendLog("Settings swipe tracking started; fingers=$gestureFingerCount")
                    return true
                }
            }
        }

        if (gestureSequenceActive) {
            if (event.actionMasked == MotionEvent.ACTION_POINTER_UP || event.pointerCount != gestureFingerCount) {
                gestureTracking = false
            }
            if (!gestureTracking || event.pointerCount != gestureFingerCount) {
                if (event.actionMasked == MotionEvent.ACTION_UP ||
                    event.actionMasked == MotionEvent.ACTION_CANCEL
                ) {
                    gestureSequenceActive = false
                    gestureTracking = false
                } else if (event.actionMasked == MotionEvent.ACTION_POINTER_UP) {
                    gestureTracking = false
                }
                return true
            }
            if (event.actionMasked == MotionEvent.ACTION_MOVE) {
                val deltaX = Math.abs(pointerCentroid(event, horizontal = true) - gestureStartX)
                val deltaY = pointerCentroid(event, horizontal = false) - gestureStartY
                if (
                    deltaY >= dp(SETTINGS_SWIPE_DISTANCE_DP) &&
                    deltaY >= deltaX * SETTINGS_SWIPE_DIRECTION_RATIO
                ) {
                    gestureSequenceActive = false
                    gestureTracking = false
                    showDiPlayHome("settings")
                    return true
                }
            }
            return true
        }

        val content = contentRect(view.width, view.height)
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            touchOutsideContent = !content.contains(event.x, event.y)
        }
        if (touchOutsideContent) {
            // Ignore the entire touch sequence when it starts in a letterbox bar.
            if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
                touchOutsideContent = false
            }
            return true
        }
        val contacts = CarPlayTouchMapper.contacts(event, content)
        val queued = controller?.sendTouch(contacts) ?: false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN,
            MotionEvent.ACTION_POINTER_DOWN,
            MotionEvent.ACTION_UP,
            MotionEvent.ACTION_POINTER_UP,
            MotionEvent.ACTION_CANCEL -> Log.i(
                TAG,
                "touch action=${MotionEvent.actionToString(event.actionMasked)} " +
                    "pointers=${event.pointerCount} queued=$queued",
            )
        }
        return true
    }

    private fun pointerCentroid(event: MotionEvent, horizontal: Boolean): Float {
        var total = 0f
        for (index in 0 until event.pointerCount) {
            total += if (horizontal) event.getX(index) else event.getY(index)
        }
        return total / event.pointerCount
    }

    private fun onScreenStreamStateChanged(generation: Int, type: Int, active: Boolean) {
        runOnUiThread {
            if (shuttingDown.get() || generation != restartGeneration) return@runOnUiThread
            if (active) {
                activeScreenStreamTypes.add(type)
            } else {
                activeScreenStreamTypes.remove(type)
            }
            appendLog("Screen stream state: type=$type active=$active generation=$generation")
            if (type == SCREEN_TYPE_ALT) {
            }
            updateDebugOverlays()
        }
    }

    /** Starts the compatibility timer only after a decrypted main-screen frame reaches the sink. */
    private fun onMainVideoFrameInput(generation: Int) {
        if (!com.shilapi.xcertplay.host.BuildConfig.NISSAN_ANDROID_44_PROFILE ||
            firstVideoInputAtElapsedMs != 0L || visibleVideoFrameReleased ||
            CarPlayBackgroundSession.hasRenderedVideoFrame ||
            firstFrameRecoveryExhausted ||
            !firstVideoInputPending.compareAndSet(false, true)
        ) return
        mainHandler.post {
            if (generation != restartGeneration || shuttingDown.get() || visibleVideoFrameReleased ||
                CarPlayBackgroundSession.hasRenderedVideoFrame || firstFrameRecoveryExhausted
            ) {
                firstVideoInputPending.set(false)
                return@post
            }
            if (firstVideoInputAtElapsedMs == 0L) {
                firstVideoInputAtElapsedMs = SystemClock.elapsedRealtime()
                firstVideoInputGeneration = generation
                appendLog(
                    "VIDEO_FIRST_FRAME watchdog armed timeoutMs=$FIRST_FRAME_RECOVERY_TIMEOUT_MILLIS " +
                        "surfaceValid=${currentSurface?.isValid == true} attempt=$firstFrameRecoveryAttempts",
                )
                mainHandler.removeCallbacks(firstFrameRecoveryWatchdog)
                mainHandler.postDelayed(firstFrameRecoveryWatchdog, FIRST_FRAME_RECOVERY_TIMEOUT_MILLIS)
            }
            firstVideoInputPending.set(false)
        }
    }

    private fun clearFirstFrameRecoveryWatchdog() {
        mainHandler.removeCallbacks(firstFrameRecoveryWatchdog)
        firstVideoInputAtElapsedMs = 0L
        firstVideoInputGeneration = -1
        firstVideoInputPending.set(false)
    }

    private fun checkFirstFrameRecovery() {
        val generation = firstVideoInputGeneration
        val startedAt = firstVideoInputAtElapsedMs
        if (!com.shilapi.xcertplay.host.BuildConfig.NISSAN_ANDROID_44_PROFILE ||
            generation < 0 || generation != restartGeneration || startedAt == 0L ||
            shuttingDown.get() || handshakeResetInProgress || visibleVideoFrameReleased ||
            CarPlayBackgroundSession.hasRenderedVideoFrame
        ) return

        val elapsed = SystemClock.elapsedRealtime() - startedAt
        if (elapsed < FIRST_FRAME_RECOVERY_TIMEOUT_MILLIS) {
            mainHandler.postDelayed(firstFrameRecoveryWatchdog,
                FIRST_FRAME_RECOVERY_TIMEOUT_MILLIS - elapsed)
            return
        }

        val sessionReady = activeAirPlaySession != null && SCREEN_TYPE_MAIN in activeScreenStreamTypes
        val surfaceReady = currentSurface?.isValid == true
        if (!sessionReady || !surfaceReady) {
            if (elapsed < FIRST_FRAME_RECOVERY_MAX_WAIT_MILLIS) {
                mainHandler.postDelayed(firstFrameRecoveryWatchdog, FIRST_FRAME_RECOVERY_RECHECK_MILLIS)
            } else {
                appendLog(
                    "VIDEO_FIRST_FRAME recovery skipped elapsedMs=$elapsed " +
                        "sessionReady=$sessionReady surfaceValid=$surfaceReady",
                )
                clearFirstFrameRecoveryWatchdog()
            }
            return
        }

        if (firstFrameRecoveryAttempts >= MAX_FIRST_FRAME_RECOVERY_ATTEMPTS) {
            firstFrameRecoveryExhausted = true
            appendLog(
                "VIDEO_FIRST_FRAME recovery exhausted attempts=$firstFrameRecoveryAttempts " +
                    "elapsedMs=$elapsed resolution=${videoCompatibilityResolutionPercent}% " +
                    "action=request-keyframe",
            )
            sink?.refreshPicture(SCREEN_TYPE_MAIN)
            clearFirstFrameRecoveryWatchdog()
            return
        }

        val nextPercent = nextVideoCompatibilityResolution(videoCompatibilityResolutionPercent)
        if (nextPercent == null) {
            firstFrameRecoveryExhausted = true
            appendLog(
                "VIDEO_FIRST_FRAME recovery exhausted minimumResolution=" +
                    "${videoCompatibilityResolutionPercent}% elapsedMs=$elapsed action=request-keyframe",
            )
            sink?.refreshPicture(SCREEN_TYPE_MAIN)
            clearFirstFrameRecoveryWatchdog()
            return
        }

        firstFrameRecoveryAttempts++
        videoCompatibilityProfileKey?.let { key ->
            videoCompatibilityPreferences().edit().putInt(key, nextPercent).apply()
        }
        preserveVideoRecoveryOnNextStart = true
        appendLog(
            "VIDEO_FIRST_FRAME timeout received=true rendered=false elapsedMs=$elapsed " +
                "attempt=$firstFrameRecoveryAttempts/$MAX_FIRST_FRAME_RECOVERY_ATTEMPTS " +
                "resolution=${videoCompatibilityResolutionPercent}%->$nextPercent% action=restart",
        )
        clearFirstFrameRecoveryWatchdog()
        restartCarPlay(
            "Nissan first-frame compatibility recovery " +
                "$firstFrameRecoveryAttempts/$MAX_FIRST_FRAME_RECOVERY_ATTEMPTS",
            preserveVideoRecovery = true,
        )
    }

    private fun nextVideoCompatibilityResolution(currentPercent: Int): Int? {
        val next = listOf(80, 70, 60, 50, 40, CarPlayDisplayScale.MIN_PERCENT)
            .firstOrNull { it < currentPercent }
            ?: (currentPercent - 10).coerceAtLeast(CarPlayDisplayScale.MIN_PERCENT)
        return next.takeIf { it < currentPercent }
    }

    private fun videoCompatibilityPreferences() =
        getSharedPreferences("nissan_video_compatibility", Context.MODE_PRIVATE)

    private fun videoCompatibilityKey(size: DisplaySize, requestedPercent: Int): String =
        "${Build.FINGERPRINT}|${size.width}x${size.height}|" +
            "${if (wirelessEnabled) "wireless" else "wired"}|" +
            "${if (hevcEnabled) "hevc" else "h264"}|${hevcSoftwareDecoderEnabled}|" +
            "${AirPlayPersistence.loadFps(this)}|$requestedPercent"

    private fun recordFirstFrameRendered(generation: Int, session: AirPlaySession) {
        clearFirstFrameRecoveryWatchdog()
        if (!com.shilapi.xcertplay.host.BuildConfig.NISSAN_ANDROID_44_PROFILE) return
        mainHandler.postDelayed({
            if (generation != restartGeneration || activeAirPlaySession !== session ||
                shuttingDown.get() || !visibleVideoFrameReleased
            ) return@postDelayed
            val key = videoCompatibilityProfileKey ?: return@postDelayed
            videoCompatibilityPreferences().edit()
                .putInt(key, videoCompatibilityResolutionPercent)
                .apply()
            appendLog(
                "VIDEO_COMPAT profile stable=true resolution=${videoCompatibilityResolutionPercent}% " +
                    "attempts=$firstFrameRecoveryAttempts saved=true",
            )
            firstFrameRecoveryAttempts = 0
            preserveVideoRecoveryOnNextStart = false
        }, VIDEO_COMPATIBILITY_STABLE_MILLIS)
    }

    private fun showVpnStatus(messageId: Int) {
        val message = getString(messageId)
        stageWatchdogGeneration++
        latestStage = message
        stageStatusView?.text = message
        stageDiagnosticView?.visibility = View.GONE
        updateDebugOverlays()
        appendLog(message)
    }

    private fun setConnectionStage(message: String) {
        latestStage = message
        stageStatusView?.text = friendlyStage(message)
        stageDiagnosticView?.visibility = View.GONE
        val stageStartedAtMillis = SystemClock.elapsedRealtime()
        val generation = ++stageWatchdogGeneration
        var waitLogged = false
        fun tick() {
            if (generation != stageWatchdogGeneration || isDestroyed || shuttingDown.get()) return
            val elapsed = ((SystemClock.elapsedRealtime() - stageStartedAtMillis) / 1000L).coerceAtLeast(0L)
            if (elapsed >= 20L && !waitLogged && controller == null && !wirelessEnabled) {
                waitLogged = true
                appendLog("USB startup waiting mfiReady=$authenticationBootstrapReady vpnReady=$vpnReady " +
                    "vpnConsentPending=$awaitingVpnConsent microphoneResolved=$microphonePermissionResolved " +
                    "locationReady=${!locationReportingEnabled || locationPermissionAvailable} " +
                    "displayReady=${activeDisplaySize != null} resizePending=${pendingDisplaySize != null}")
            }
            if (elapsed >= 20L) {
                stageDiagnosticView?.visibility = View.VISIBLE
                stageDiagnosticView?.text = "当前阶段已等待 ${elapsed} 秒 · 若持续不变，请拍摄此界面"
            }
            mainHandler.postDelayed({ tick() }, 1000L)
        }
        mainHandler.postDelayed({ tick() }, 1000L)
        updateDebugOverlays()
    }

    private fun setFailedConnectionStage(message: String) {
        latestStage = message
        stageWatchdogGeneration++
        connectionProgressFailed = true
        paintConnectionProgress()
        stageDiagnosticView?.visibility = View.VISIBLE
        stageDiagnosticView?.text = DiagnosticRedactor.redact(message)?.take(240)
        val friendly = friendlyStage(message)
        val base = if (friendly == getString(R.string.getting_carplay_ready)) {
            getString(R.string.connection_interrupted_retrying)
        } else {
            friendly
        }
        stageStatusView?.text = base
        updateDebugOverlays()
    }

    private fun resetConnectionProgress() {
        connectionProgressFailed = false
        connectionProgress?.reset(wirelessEnabled)
        paintConnectionProgress()
    }

    private fun updateDebugOverlays() {
        statusScrollView?.visibility = View.GONE
        val restoringRenderedSession = CarPlayBackgroundSession.active &&
            CarPlayBackgroundSession.hasRenderedVideoFrame && !visibleVideoFrameReleased
        projectionRestoreOverlay?.visibility = if (restoringRenderedSession) View.VISIBLE else View.GONE
        val returningToRenderedSession =
            projectionRestorePending ||
                (CarPlayBackgroundSession.active && CarPlayBackgroundSession.hasRenderedVideoFrame)
        connectionPanel?.visibility = when {
            returningToRenderedSession -> View.GONE
            activeScreenStreamTypes.isEmpty() || !visibleVideoFrameReleased -> View.VISIBLE
            else -> View.GONE
        }
        updateWaitingGlowAnimation()
    }

    /** Keep the existing projection surface in front while its host Activity is brought forward. */
    private fun beginProjectionRestore(): Boolean {
        val requested = intent.getBooleanExtra(RESTORE_PROJECTION_EXTRA, false)
        intent.removeExtra(RESTORE_PROJECTION_EXTRA)
        if (!requested || !CarPlayBackgroundSession.hasSession() ||
            !CarPlayBackgroundSession.hasRenderedVideoFrame
        ) return false
        projectionRestorePending = true
        mainHandler.removeCallbacks(projectionRestoreTimeout)
        mainHandler.postDelayed(projectionRestoreTimeout, PROJECTION_RESTORE_GRACE_MILLIS)
        appendLog("Restoring existing CarPlay projection before showing connection progress")
        return true
    }

    private fun completeProjectionRestore(reason: String) {
        if (!projectionRestorePending) return
        projectionRestorePending = false
        mainHandler.removeCallbacks(projectionRestoreTimeout)
        appendLog("Projection restore completed: $reason")
    }

    private fun updateWaitingGlowAnimation() {
        val glow = waitingGlow ?: return
        val animate = uiActivityResumed && hasWindowFocus() &&
            connectionPanel?.visibility == View.VISIBLE && !connectionProgressFailed &&
            Settings.Global.getFloat(contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f
        if (animate) {
            if (waitingGlowAnimator?.isRunning == true) return
            glow.setLayerType(View.LAYER_TYPE_HARDWARE, null)
            waitingGlowAnimator = ObjectAnimator.ofPropertyValuesHolder(glow,
                PropertyValuesHolder.ofFloat(View.ALPHA, 0.44f, 0.75f, 0.51f, 0.68f, 0.44f),
                PropertyValuesHolder.ofFloat(View.SCALE_X, 0.96f, 1.09f, 1.01f, 1.06f, 0.96f),
                PropertyValuesHolder.ofFloat(View.SCALE_Y, 0.96f, 1.07f, 1.03f, 1.09f, 0.96f),
            ).apply {
                duration = 3600L
                repeatCount = ValueAnimator.INFINITE
                interpolator = LinearInterpolator()
                start()
            }
        } else {
            waitingGlowAnimator?.cancel()
            waitingGlowAnimator = null
            glow.alpha = 0.55f
            glow.scaleX = 1f
            glow.scaleY = 1f
            glow.setLayerType(View.LAYER_TYPE_NONE, null)
        }
    }

    private fun friendlyStage(message: String): String = when {
        message == getString(R.string.waiting_for_mfi_coprocessor) ||
            message == getString(R.string.requesting_mfi_usb_permission) -> message
        message.contains("Turn on Wi-Fi", true) -> getString(R.string.turn_on_wi_fi_in_the_head_unit_s_settings_to_connect)
        message.contains("Allow precise Location", true) -> getString(R.string.allow_precise_location_for_diplay_in_the_head_unit_s_app_p)
        message.contains("Allow Nearby devices", true) -> getString(R.string.allow_nearby_devices_for_diplay_in_the_head_unit_s_app_per)
        message.contains("createGroup failed", true) -> getString(R.string.the_head_unit_couldn_t_start_carplay_wi_fi_check_wi_fi_and)
        message.contains("needs a reset", true) -> getString(R.string.a_previous_wi_fi_direct_connection_is_still_running_reset)
        message.contains("socket", true) || message.contains("RFCOMM", true) ->
            getString(R.string.your_iphone_isn_t_available_unlock_it_and_check_bluetooth)
        message.contains("Bluetooth adapter is unavailable", true) -> getString(R.string.bluetooth_adapter_unavailable)
        message.contains("busy", true) || message.contains("EBUSY", true) -> getString(R.string.usb_iphone_busy_or_occupied)
        message.contains("permission was not granted", true) -> getString(R.string.usb_iphone_permission_not_granted)
        message.contains("unsupported", true) || message.contains("not supported", true) -> getString(R.string.this_head_unit_may_not_support_wireless_carplay_try_a_usb)
        message.contains("denied", true) || message.contains("permission", true) -> getString(R.string.allow_the_connection_permission_to_continue)
        message.contains("Failed", true) ||
            message.contains("error", true) ||
            message.contains("timed out", true) ||
            message.contains("closed", true) ||
            message.contains("authentication", true) ||
            message.contains("Could not", true) ->
            getString(R.string.connection_interrupted_retrying)
        message.contains("Waiting for iPhone", true) || message.contains("Discovering iPhone", true) -> getString(R.string.connect_your_iphone_with_a_usb_cable)
        message.contains("paired", true) -> getString(R.string.looking_for_your_paired_iphone)
        message.contains("Bluetooth", true) -> getString(R.string.connecting_to_your_iphone)
        message.contains("reconnect", true) || message.contains("ended", true) -> getString(R.string.reconnecting_to_your_iphone)
        message.contains("active", true) || message.contains("running", true) -> getString(R.string.opening_carplay)
        else -> getString(R.string.getting_carplay_ready)
    }

    private fun appendLog(message: String) {
        AsyncDiagnosticLog.append(sessionLog, message)
    }

    private fun initializeSessionLog() {
        val logFile = File(File(filesDir, "logs"), "diplay.log")
        val activeLog = SessionLogFile(logFile)
        AsyncDiagnosticLog.reset(activeLog,
            "DiPlay log started " +
                "${SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).format(Date())} " +
                "pid=${Process.myPid()} path=${logFile.absolutePath}")
        sessionLog = activeLog
    }

    private fun refreshLogView(nowMillis: Long) {
        val cutoff = nowMillis - LOG_RETENTION_MILLIS
        while (logLines.firstOrNull()?.timestampMillis?.let { it <= cutoff } == true) {
            logLines.removeFirst()
        }
        statusView?.text = logLines.joinToString("\n") { it.text }
        scrollLogsToBottom()

        mainHandler.removeCallbacks(expireOldLogLines)
        logLines.firstOrNull()?.let { oldest ->
            val delay = (oldest.timestampMillis + LOG_RETENTION_MILLIS - nowMillis + 1L)
                .coerceAtLeast(1L)
            mainHandler.postDelayed(expireOldLogLines, delay)
        }
    }

    private fun scrollLogsToBottom() {
        statusScrollView?.post {
            statusScrollView?.fullScroll(View.FOCUS_DOWN)
        }
    }

    private fun applyFullscreenMode() {
        val multiWindow = isMultiWindowActive()
        val hideTop = hideTopBar && !multiWindow
        val hideBottom = hideBottomBar && !multiWindow
        WindowCompat.setDecorFitsSystemWindows(window, !(hideTop && hideBottom))
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        if (hideTop) {
            controller.hide(WindowInsetsCompat.Type.statusBars())
        } else {
            controller.show(WindowInsetsCompat.Type.statusBars())
        }
        if (hideBottom) {
            controller.hide(WindowInsetsCompat.Type.navigationBars())
        } else {
            controller.show(WindowInsetsCompat.Type.navigationBars())
        }
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE

        // On Android 4.4 (KitKat / API 19) and custom head-unit ROMs, WindowInsetsControllerCompat
        // does not toggle WindowManager.LayoutParams.FLAG_FULLSCREEN or sticky immersive systemUiVisibility flags.
        if (hideTop) {
            window.addFlags(android.view.WindowManager.LayoutParams.FLAG_FULLSCREEN)
        } else {
            window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_FULLSCREEN)
        }
        @Suppress("DEPRECATION")
        var flags = window.decorView.systemUiVisibility
        if (hideTop) {
            flags = flags or View.SYSTEM_UI_FLAG_FULLSCREEN
        } else {
            flags = flags and View.SYSTEM_UI_FLAG_FULLSCREEN.inv()
        }
        if (hideBottom) {
            flags = flags or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
        } else {
            flags = flags and View.SYSTEM_UI_FLAG_HIDE_NAVIGATION.inv()
        }
        if (hideTop || hideBottom) {
            flags = flags or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
        }
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = flags
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).roundToInt()

    private fun CarPlayStatus.describe(): String = when (this) {
        CarPlayStatus.DiscoveringMfi -> getString(R.string.preparing_mfi_authentication)
        CarPlayStatus.WaitingForMfi -> getString(R.string.waiting_for_mfi_coprocessor)
        CarPlayStatus.RequestingMfiPermission -> getString(R.string.requesting_mfi_usb_permission)
        CarPlayStatus.MfiReady -> getString(R.string.mfi_authentication_ready)
        CarPlayStatus.StartingHotspot -> getString(if (wirelessHotspotMode == WirelessHotspotMode.EXISTING_WIFI)
            R.string.existing_wifi_attaching else R.string.starting_wireless_hotspot)
        is CarPlayStatus.HotspotReady ->
            if (wirelessHotspotMode == WirelessHotspotMode.EXISTING_WIFI) {
                getString(R.string.existing_wifi_ready, ssid, band, channel, address)
            } else getString(R.string.status_hotspot_ready, backend, ssid, band, if (channel == 0) getString(R.string.auto_value) else channel.toString())
        CarPlayStatus.WaitingForPairedIphone -> getString(R.string.waiting_for_paired_iphone)
        CarPlayStatus.ConnectingBluetooth -> getString(R.string.connecting_bluetooth)
        CarPlayStatus.RunningWireless -> getString(R.string.wireless_carplay_control_running)
        CarPlayStatus.WirelessActive, CarPlayStatus.WirelessActiveFallback -> getString(R.string.wireless_carplay_active)
        CarPlayStatus.DiscoveringIphone -> getString(R.string.discovering_iphone)
        CarPlayStatus.WaitingForIphone -> getString(R.string.waiting_for_iphone_over_usb)
        CarPlayStatus.RequestingIphonePermission -> getString(R.string.requesting_iphone_usb_permission)
        CarPlayStatus.WaitingForReenumeration -> getString(R.string.status_waiting_reenumeration)
        CarPlayStatus.SelectingConfiguration -> getString(R.string.selecting_carplay_configuration)
        CarPlayStatus.OpeningDataPaths -> getString(R.string.opening_usb_data_paths)
        CarPlayStatus.Pairing -> getString(R.string.pairing_with_iphone)
        CarPlayStatus.ConnectingControl -> getString(R.string.connecting_iap2_control)
        CarPlayStatus.AttachingNetwork ->
            if (wirelessEnabled) getString(R.string.starting_airplay_service) else getString(R.string.status_attaching_ncm)
        CarPlayStatus.RunningControl -> getString(R.string.carplay_control_running)
        CarPlayStatus.ControlEnded -> getString(R.string.carplay_control_window_ended)
        is CarPlayStatus.Failed -> when (startupFailure) {
            WirelessStartupFailure.HOTSPOT_NOT_READY -> getString(R.string.hotspot_network_not_ready)
            WirelessStartupFailure.HOTSPOT_CONTROL_UNAVAILABLE -> getString(R.string.hotspot_auto_start_unavailable)
            WirelessStartupFailure.FIRST_TCP_TIMEOUT -> getString(R.string.first_tcp_timeout)
            WirelessStartupFailure.SESSION_AFTER_TCP_TIMEOUT -> getString(R.string.airplay_session_after_tcp_timeout)
            else -> getString(R.string.status_failed, message)
        }
    }

    private companion object {
        const val TAG = "xcertplay-usb"
        const val SCREEN_TYPE_MAIN = 110
        const val SCREEN_TYPE_ALT = 111
        // On the teardown thread: bounded sequencing wait. Release notification retains ownership beyond
        // this budget when a codec is still busy.
        const val SINK_RELEASE_WAIT_MILLIS = 2_000L
        private const val CENTER_MAP_IDLE_MILLIS = 3_000L // a reconnect is quicker; a session end is not
        private const val PROJECTION_RESTORE_GRACE_MILLIS = 2_500L
        const val LOG_RETENTION_MILLIS = 5 * 60_000L
        const val DISPLAY_CHANGE_DEBOUNCE_MILLIS = 500L
        const val CONFIGURATION_POLL_INTERVAL_MILLIS = 2_000L
        const val RECONNECT_DELAY_MILLIS = 2_000L
        private const val USB_STARTUP_VPN_WAIT_MILLIS = 40_000L
        private const val USB_STARTUP_VPN_RECHECK_MILLIS = 3_000L
        const val IAP_TUNNEL_RECONNECT_DELAY_MILLIS = 15_000L
        const val CONTROLLER_CLOSE_TIMEOUT_MILLIS = 4_000L
        const val FIRST_FRAME_RECOVERY_TIMEOUT_MILLIS = 8_000L
        const val FIRST_FRAME_RECOVERY_MAX_WAIT_MILLIS = 15_000L
        const val FIRST_FRAME_RECOVERY_RECHECK_MILLIS = 1_000L
        const val MAX_FIRST_FRAME_RECOVERY_ATTEMPTS = 2
        const val VIDEO_COMPATIBILITY_STABLE_MILLIS = 3_000L
        const val AUDIO_CAPTURE_MARKER = "audio-capture.enabled"
        const val AUDIO_CAPTURE_DIRECTORY = "audio-captures"
        const val SETTINGS_SWIPE_DISTANCE_DP = 72
        const val SETTINGS_SWIPE_DIRECTION_RATIO = 1.15f
        const val MAX_SETTINGS_MENU_WIDTH_PX = 1200
        val MENU_BACKGROUND = Color.rgb(12, 16, 19)
        val MENU_SECONDARY = Color.rgb(170, 180, 190)
        val MENU_ACCENT = Color.rgb(127, 205, 154)
        val MENU_ACCENT_TRACK = Color.rgb(78, 143, 102)
        val MENU_TRACK_OFF = Color.rgb(64, 74, 80)
        val MENU_BUTTON_TEXT = Color.rgb(8, 17, 11)
        val MENU_DANGER = Color.rgb(190, 45, 45)
        val NO_VIDEO_BACKGROUND = Color.rgb(0x16, 0x16, 0x18)
    }

    private data class DisplaySize(val width: Int, val height: Int)
    private data class LogEntry(val timestampMillis: Long, val text: String)
    private data class HotspotStatus(
        val state: String,
        val ssid: String? = null,
        val band: String? = null,
        val channel: Int? = null,
        val backend: String? = null,
    )
}

internal data class CarPlaySessionDisplay(
    val width: Int,
    val height: Int,
    val rotation: Int,
    val hideTopBar: Boolean,
    val hideBottomBar: Boolean,
    // Compare unscaled startup window dimensions, not the scaled video canvas.
    val windowWidth: Int,
    val windowHeight: Int,
    /** The view areas this session declared, or null for the whole screen as one area. */
    val viewAreas: CarPlayViewAreas? = null,
)

/** Process-local hand-off for keeping the CarPlay session alive while no Activity is visible. */
internal object CarPlayBackgroundSession {
    @Volatile var active = false
    @Volatile var hasRenderedVideoFrame = false
        private set
    private var stopAction: (((() -> Unit)) -> Unit)? = null
    private var stopping = false
    private var owner: Any? = null
    @Synchronized fun isOwner(candidate: Any): Boolean = owner === candidate
    @Synchronized fun hasSession(): Boolean = stopAction != null || stopping
    private val stopWaiters = mutableListOf<() -> Unit>()

    fun stop(completion: () -> Unit = {}) {
        val action: (((() -> Unit)) -> Unit)?
        synchronized(this) {
            if (stopping) { stopWaiters.add(completion); return }
            action = stopAction
            if (action != null) { stopping = true; stopWaiters.add(completion) }
        }
        if (action == null) { completion(); return }
        action.invoke {
            val callbacks = synchronized(this) {
                stopping = false
                stopWaiters.toList().also { stopWaiters.clear() }
            }
            callbacks.forEach { it() }
        }
    }

    data class Snapshot(
        val controller: CarPlayController,
        val sink: AndroidMediaSink,
        val width: Int,
        val height: Int,
        val display: CarPlaySessionDisplay,
    )

    private var controller: CarPlayController? = null
    private var sink: AndroidMediaSink? = null
    private var width = 0
    private var height = 0
    private var display: CarPlaySessionDisplay? = null

    @Synchronized
    fun markSessionActive() {
        if (!active) hasRenderedVideoFrame = false
        active = true
    }

    @Synchronized
    fun markSessionInactive() {
        active = false
        hasRenderedVideoFrame = false
    }

    @Synchronized
    fun markVideoFrameRendered() {
        hasRenderedVideoFrame = true
    }

    @Synchronized
    fun snapshot(): Snapshot? {
        val currentController = controller ?: return null
        val currentSink = sink ?: return null
        val currentDisplay = display ?: return null
        return Snapshot(currentController, currentSink, width, height, currentDisplay)
    }

    @Synchronized
    fun store(controller: CarPlayController, sink: AndroidMediaSink, width: Int, height: Int,
        owner: Any, display: CarPlaySessionDisplay, stop: (() -> Unit) -> Unit) {
        this.stopAction = stop
        this.owner = owner
        this.controller = controller
        this.sink = sink
        this.width = width
        this.height = height
        this.display = display
    }

    @Synchronized
    fun clear(expected: CarPlayController? = null, keepOwner: Boolean = false) {
        if (expected != null && controller !== expected) return
        controller = null
        sink = null
        if (!keepOwner) { stopAction = null; owner = null }
        markSessionInactive()
        width = 0
        height = 0
        display = null
    }
}
