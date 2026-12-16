package com.shilapi.xcertplay.orchestration

import com.shilapi.xcertplay.airplay.CarPlayMediaButton
import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothA2dp
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothHeadset
import android.bluetooth.BluetoothProfile
import com.shilapi.xcertplay.compat.BluetoothCompat
import com.shilapi.xcertplay.compat.MemoryPressureSnapshot
import com.shilapi.xcertplay.compat.realSdkInt
import com.shilapi.xcertplay.bluetooth.BluetoothAddressResolver
import com.shilapi.xcertplay.bluetooth.AnwPhoneLinkSnapshot
import com.shilapi.xcertplay.bluetooth.CarPlayBluetoothManager
import com.shilapi.xcertplay.bluetooth.CarPlayBluetoothDevice
import com.shilapi.xcertplay.bluetooth.HybridBluetoothAdapter
import android.bluetooth.BluetoothSocket
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import com.shilapi.xcertplay.airplay.PairVerifyPreparation
import com.shilapi.xcertplay.airplay.AirPlayListenerIdentity
import com.shilapi.xcertplay.airplay.AirPlayTcpAccepted
import com.shilapi.xcertplay.airplay.AirPlayConfig
import com.shilapi.xcertplay.airplay.AirPlayContact
import com.shilapi.xcertplay.airplay.AirPlayKnobState
import com.shilapi.xcertplay.airplay.AirPlayDeviceInfo
import com.shilapi.xcertplay.airplay.AirPlayIdentity
import com.shilapi.xcertplay.airplay.AirPlayMediaHandler
import com.shilapi.xcertplay.airplay.AirPlayMediaActivity
import com.shilapi.xcertplay.airplay.AirPlaySession
import com.shilapi.xcertplay.airplay.AirPlaySessionListener
import com.shilapi.xcertplay.airplay.PairingStore
import com.shilapi.xcertplay.iap2.session.Iap2Session
import com.shilapi.xcertplay.mfi.Iap2MfiAuthenticationClient
import com.shilapi.xcertplay.mfi.MfiAuthenticationClient
import com.shilapi.xcertplay.mfi.RemoteMfiAuthenticationClient
import com.shilapi.xcertplay.mfi.LocalMfiAuthenticationClient
import com.shilapi.xcertplay.network.CarPlayBonjour
import com.shilapi.xcertplay.network.CancellableHotspotStartup
import com.shilapi.xcertplay.network.diagnosticSummary
import com.shilapi.xcertplay.network.CarPlayVpnService
import com.shilapi.xcertplay.network.VpnAuthorizationRequiredException
import com.shilapi.xcertplay.network.LegacyWifiP2pGroupManager
import com.shilapi.xcertplay.network.ManualHotspotManager
import com.shilapi.xcertplay.network.NissanFirmwareHotspotManager
import com.shilapi.xcertplay.network.ExistingWifiManager
import com.shilapi.xcertplay.network.WifiP2pGroupManager
import com.shilapi.xcertplay.network.WirelessHotspotInfo
import com.shilapi.xcertplay.network.WirelessHotspotBackend
import com.shilapi.xcertplay.network.WirelessHotspotManager
import com.shilapi.xcertplay.network.WirelessInterfaceDiagnostics
import com.shilapi.xcertplay.network.WirelessLinkDiagnostics
import com.shilapi.xcertplay.network.WirelessReceiveDiagnostics
import com.shilapi.xcertplay.network.WirelessStartupPolicy
import com.shilapi.xcertplay.network.WirelessStartupException
import com.shilapi.xcertplay.network.WirelessStartupFailure
import com.shilapi.xcertplay.network.WirelessStartupDiagnostics
import com.shilapi.xcertplay.transport.BlockingDuplexByteStream
import com.shilapi.xcertplay.transport.BluetoothRfcommDuplexStream
import com.shilapi.xcertplay.transport.Ch341DeviceMatcher
import com.shilapi.xcertplay.transport.Ch341I2cTransport
import com.shilapi.xcertplay.transport.Ch341UsbHost
import com.shilapi.xcertplay.transport.Ch341UsbSession
import com.shilapi.xcertplay.transport.Iap2IdentificationConfig
import com.shilapi.xcertplay.transport.Iap2LocationProvider
import com.shilapi.xcertplay.transport.Iap2UsbMuxHost
import com.shilapi.xcertplay.transport.Iap2UsbSession
import com.shilapi.xcertplay.transport.Iap2WiredCarPlayEndpoint
import com.shilapi.xcertplay.transport.Iap2WiredControlClient
import com.shilapi.xcertplay.transport.Iap2WiredControlTerminal
import com.shilapi.xcertplay.transport.Iap2WirelessCarPlayEndpoint
import com.shilapi.xcertplay.transport.Iap2WirelessControlClient
import com.shilapi.xcertplay.transport.Iap2WirelessControlTerminal
import com.shilapi.xcertplay.transport.Iap2WirelessIdentification
import com.shilapi.xcertplay.transport.Iap2WirelessLinkRole
import com.shilapi.xcertplay.transport.forWirelessLink
import com.shilapi.xcertplay.transport.I2cTransport
import com.shilapi.xcertplay.transport.I2cTransportException
import com.shilapi.xcertplay.transport.IphoneCarPlayConfiguration
import com.shilapi.xcertplay.transport.IphoneUsbException
import com.shilapi.xcertplay.transport.IphoneUsbHost
import com.shilapi.xcertplay.transport.IphoneUsbMatcher
import com.shilapi.xcertplay.transport.LinuxI2cTransport
import com.shilapi.xcertplay.transport.LockdownCarKitClient
import com.shilapi.xcertplay.transport.LockdownPairingClient
import com.shilapi.xcertplay.transport.LockdownPairRecord
import com.shilapi.xcertplay.transport.NcmFunctionDiscovery
import com.shilapi.xcertplay.transport.NcmUsbBridge
import com.shilapi.xcertplay.transport.SharedUsbDeviceConnection
import java.io.Closeable
import java.io.IOException
import java.net.InetAddress
import java.net.Inet6Address
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutionException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

sealed class CarPlayStatus {
    data object DiscoveringMfi : CarPlayStatus()
    data object WaitingForMfi : CarPlayStatus()
    data object RequestingMfiPermission : CarPlayStatus()
    data object MfiReady : CarPlayStatus()
    data object StartingHotspot : CarPlayStatus()
    data class HotspotReady(
        val ssid: String,
        val band: String,
        val channel: Int,
        val bssid: String,
        val address: String,
        val backend: String,
    ) : CarPlayStatus()
    data object WaitingForPairedIphone : CarPlayStatus()
    data object ConnectingBluetooth : CarPlayStatus()
    data object RunningWireless : CarPlayStatus()
    data object WirelessActive : CarPlayStatus()
    data object WirelessActiveFallback : CarPlayStatus()
    data object DiscoveringIphone : CarPlayStatus()
    data object WaitingForIphone : CarPlayStatus()
    data object RequestingIphonePermission : CarPlayStatus()
    data object WaitingForReenumeration : CarPlayStatus()
    data object SelectingConfiguration : CarPlayStatus()
    data object OpeningDataPaths : CarPlayStatus()
    data object Pairing : CarPlayStatus()
    data object ConnectingControl : CarPlayStatus()
    data object AttachingNetwork : CarPlayStatus()
    data object RunningControl : CarPlayStatus()
    data object ControlEnded : CarPlayStatus()
    data class Failed(
        val message: String,
        val wifiResetRequired: Boolean = false,
        val startupFailure: WirelessStartupFailure? = null,
        val recoveryAction: CarPlayRecoveryAction? = null,
    ) : CarPlayStatus()
}

enum class CarPlayRecoveryAction {
    FORCE_WIRED_USB_REENUMERATION,
    RECHECK_WIRED_VPN_PREPARATION,
}

internal fun isWirelessHandoffInProgress(
    handoffRequested: Boolean,
    tunnelActive: Boolean,
    sessionActive: Boolean,
    startSessionSent: Boolean = false,
): Boolean = handoffRequested || tunnelActive || sessionActive || startSessionSent

/**
 * Wires the complete wired or wireless CarPlay path: MFi coprocessor discovery, iPhone bring-up,
 * iAP2 control, transport setup, and the AirPlay media/input sessions.
 *
 * All blocking USB/I2C work runs on one worker executor. Status callbacks are delivered on the
 * main thread. This class is the integration seam only and is not evidence of hardware operation.
 */
@android.annotation.SuppressLint("MissingPermission")
class CarPlayController(
    context: Context,
    private val config: CarPlayRuntimeConfig,
    private val airPlayConfig: AirPlayConfig,
    private val identity: AirPlayIdentity,
    private val pairings: PairingStore,
    listener: AirPlaySessionListener,
    private val media: AirPlayMediaHandler,
    reportStatus: (CarPlayStatus) -> Unit,
    private val loadPairRecord: () -> LockdownPairRecord? = { null },
    private val savePairRecord: (LockdownPairRecord) -> Unit = {},
    private val clearPairRecord: () -> Unit = {},
    private val locationProvider: Iap2LocationProvider? = null,
    private val vehicleStatusProvider: com.shilapi.xcertplay.transport.VehicleStatusProvider? = null,
    private val nissanAndroid44Profile: Boolean = false,
    private val nissanCarPlayAudioMode: Boolean = false,
    private val onCallMediaActiveChanged: (Boolean) -> Unit = {},
    private val onNavigationUpdate: () -> Unit = {},
    private val onAirPlayDucking: (Boolean) -> Unit = {},
    private val forceWiredUsbReenumerationAtStart: Boolean = false,
    private val onAirPlayDuckSessionReset: () -> Unit = {},
    private val preparedLocalMfi: LocalMfiAuthenticationClient? = null,
    private val automaticWirelessLaunch: Boolean = false,
) : Closeable {
    init {
        require(!config.locationReportingEnabled || locationProvider != null) {
            "A location provider is required when location reporting is enabled"
        }
    }

    private enum class Phase { IDLE, MFI, WIRELESS, IPHONE, REENUMERATION, DATAPATHS, CONTROL }

    private val appContext = context.applicationContext
    private val diagnosticAttempt = diagnosticAttempts.incrementAndGet()
    private val diagnosticRun = AtomicInteger()
    private val startupStages = ConcurrentHashMap<String, Int>()
    @Volatile private var startupStartedAtNanos = 0L
    private val usbManager: UsbManager? = if (realSdkInt() >= Build.VERSION_CODES.M) {
        context.getSystemService(UsbManager::class.java)
    } else {
        @Suppress("DEPRECATION")
        context.getSystemService(Context.USB_SERVICE) as? UsbManager
    }
    private val bluetoothAdapter = BluetoothCompat.getAdapter(appContext)
    private val iphoneHost by lazy {
        IphoneUsbHost(
            appContext,
            requireUsbManager(),
            if (config.iphoneDevices.isNotEmpty()) {
                IphoneUsbMatcher(config.iphoneDevices)
            } else {
                IphoneUsbMatcher.appleVendor()
            },
            onDiagnostic = ::connectionDiagnostic,
        )
    }
    private val executor: ExecutorService = Executors.newSingleThreadExecutor()
    private val touchExecutor: ExecutorService = Executors.newSingleThreadExecutor()
    private val tunnelExecutor: ExecutorService = Executors.newSingleThreadExecutor()
    private val stallSnapshotExecutor: ExecutorService = Executors.newSingleThreadExecutor { task ->
        Thread(task, "diplay-wireless-stall-snapshot").apply { isDaemon = true }
    }
    private val pairVerifyPreparation = if (nissanAndroid44Profile && realSdkInt() == 19) PairVerifyPreparation() else null
    private val takePreparedPairVerifyKey = pairVerifyPreparation?.let { preparation ->
        {
            preparation.take().also { key ->
                connectionDiagnostic("AIRPLAY_STARTUP pairVerifyKey=${if (key != null) "prepared" else "generated_on_request"}")
            }
        }
    }
    @Volatile private var stallSnapshot: (() -> String)? = null
    private val lastStallSnapshotNs = java.util.concurrent.atomic.AtomicLong(0L)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val hostId = UUID.randomUUID().toString().uppercase(Locale.US)
    private val systemBuid = UUID.randomUUID().toString().uppercase(Locale.US)
    private val lifecycleLock = Any()
    @Volatile private var uiListener: AirPlaySessionListener? = listener
    @Volatile private var uiStatusReporter: ((CarPlayStatus) -> Unit)? = reportStatus
    private val permissionGrant = AtomicBoolean(false)
    private val forcedUsbReenumerationPending = AtomicBoolean(forceWiredUsbReenumerationAtStart)
    private val availabilityPollGeneration = AtomicInteger(0)
    private var permissionPollGeneration = 0
    private var reenumerationAttempts = 0
    private var lastReportedStatus: CarPlayStatus? = null
    private var mfiResetLogged = false
    private var lastNoIphoneDevicesLogNanos = 0L
    private val modeChangeLogLock = Any()
    private var lastModeChangeLogMs = 0L
    private var modeChangesSinceLog = 0

    @Volatile private var closed = false
    @Volatile private var phase = Phase.IDLE
    @Volatile private var ch341Host: Ch341UsbHost? = null
    @Volatile private var mfiSession: MfiSession? = null
    @Volatile private var mux: Iap2UsbMuxHost? = null
    @Volatile private var csm: Iap2Session? = null
    @Volatile private var activeSession: AirPlaySession? = null
    private var firmwareHfpSession: com.shilapi.xcertplay.media.NissanHfpSessionClient? = null
    private val playbackStatus = com.shilapi.xcertplay.media.CarPlayPlaybackStatus()
    private val callState = CarPlayCallState()
    private var reconnectPlaybackWasPlayingHint: Boolean? = null
    private var reconnectPlaybackHintAtMs = 0L
    private val postCallSeek = PostCallSeek()
    private var resumeMediaAfterCall = false
    private var mediaCommandGeneration = 0
    private var resumeMediaScheduledGeneration: Int? = null
    private val phoneIdentityDiagnosticRunning = java.util.concurrent.atomic.AtomicBoolean(false)
    // Guard key events that straddle the final call-state update; protected by callState.
    private var lastCallEndedAtMs = 0L

    /** Told when the iPhone starts or stops playing media; may run on any thread. */
    @Volatile var playbackListener: ((Boolean) -> Unit)? = null

    /** Told when retained iPhone now-playing metadata changes; may run on any thread. */
    @Volatile var nowPlayingListener: ((com.shilapi.xcertplay.media.CarPlayNowPlaying) -> Unit)? = null

    /** Told when an iAP2 Now Playing artwork transfer completes; may run on the link worker. */
    @Volatile var artworkListener: ((Int, ByteArray) -> Unit)? = null

    // KitKat's Nissan media controls and instrument display have no artwork consumer.
    private val includeNowPlayingArtwork = !nissanAndroid44Profile || realSdkInt() >= 21
    private val artworkReceiver = if (includeNowPlayingArtwork) ::onArtworkTransfer else null

    /** Receives raw CarPlay route-guidance frames for a metadata consumer; may run on any thread. */
    @Volatile var navigationFrameListener: ((com.shilapi.xcertplay.iap2.wire.Iap2Frame) -> Unit)? = null

    @Volatile private var hotspot: WirelessHotspotManager? = null
    @Volatile private var bonjour: CarPlayBonjour? = null
    private val wirelessResourceLock = Any()
    private val wirelessFailureReported = AtomicBoolean(false)
    /** Set once a wired AirPlay session becomes active; the wired control loop uses it to detect missing TCP. */
    private val wiredTcpArrived = AtomicBoolean(false)
    @Volatile private var firstTcpWatchdog: FirstTcpWatchdog? = null
    private val startupTimer = java.util.concurrent.ScheduledThreadPoolExecutor(1) { task ->
        Thread(task, "diplay-first-tcp-timeout").apply { isDaemon = true }
    }.apply { if (Build.VERSION.SDK_INT >= 21) removeOnCancelPolicy = true }
    @Volatile private var wirelessDiagnostics: WirelessStartupDiagnostics? = null
    @Volatile private var bluetoothSocket: BluetoothSocket? = null
    @Volatile private var bluetoothStream: BlockingDuplexByteStream? = null
    @Volatile private var wirelessTunnelChannel: Iap2Session? = null
    @Volatile private var wirelessRuntimeIdentification: Iap2IdentificationConfig? = null
    @Volatile private var wirelessAirPlayEndpoint: Iap2WirelessCarPlayEndpoint? = null
    @Volatile private var vpnService: CarPlayVpnService? = null
    @Volatile private var vpnBound = false
    private val wirelessHandoffRequested = AtomicBoolean(false)
    private val wirelessTunnelReady = AtomicBoolean(false)
    private val wirelessActiveReported = AtomicBoolean(false)
    private val wirelessBootstrapReleased = AtomicBoolean(false)
    private val wirelessBluetoothPowerOffRequested = AtomicBoolean(false)
    /** Set when the handoff fell back and kept Bluetooth as the only iAP2 channel. */
    private val wirelessHandoffFellBack = AtomicBoolean(false)
    private val wirelessGeneration = AtomicInteger(0)
    private val wirelessConnectionProof = WirelessConnectionProof<AirPlaySession>()

    private var permissionCloseable: Closeable? = null
    private var attachCloseable: Closeable? = null
    private var detachCloseable: Closeable? = null
    private var ch341PermissionCloseable: Closeable? = null
    private val vpnBindingLock = Any()
    private var vpnLatch = CountDownLatch(1)
    private val teardownComplete = CountDownLatch(1)

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, binder: IBinder) {
            synchronized(vpnBindingLock) {
                if (closed || !vpnBound) return
                vpnService = (binder as CarPlayVpnService.LocalBinder).service
                vpnLatch.countDown()
            }
            recordStartupStage("airplay-service-bound")
        }

        override fun onServiceDisconnected(name: ComponentName) {
            synchronized(vpnBindingLock) {
                if (closed || !vpnBound) return
                vpnService = null
            }
            fail(IphoneUsbException.DeviceUnavailable("CarPlay VPN service disconnected"))
        }
    }

    private val sessionListener = object : AirPlaySessionListener {
        override fun onSessionActive(session: AirPlaySession) {
            if (activeSession !== session) {
                onAirPlayDuckSessionReset()
            }
            activeSession = session
            recordStartupStage("airplay-session-active")
            val pendingCall = synchronized(callState) {
                if (callState.current() == null) lastCallEndedAtMs = 0L
                callState.current()
            }
            firmwareHfpSession?.refresh()
            if (config.transport == CarPlayTransport.WIRED) wiredTcpArrived.set(true)
            debugLog(
                "AirPlay session active controller=${session.controllerId ?: "unknown"} " +
                    "peer=${session.host}",
            )
            debugLog("memory snapshot point=airplay-session-active ${MemoryPressureSnapshot.describe(appContext)}")
            if (pendingCall != null && nissanCarPlayAudioMode) {
                onCallMediaActiveChanged(true)
                debugLog("Call media: session recovered during phase=${pendingCall.phase}; " +
                    "pause queued=${sendMediaButton(com.shilapi.xcertplay.airplay.CarPlayMediaButton.PAUSE)}")
            } else if (nissanCarPlayAudioMode) {
                resumeMediaAfterCallIfNeeded()
            }
            diagnoseNissanPhoneIdentity(session, "session-active")
            uiListener?.onSessionActive(session)
        }

        override fun onVideoFrameRendered(session: AirPlaySession) {
            if (closed || activeSession !== session) return
            if (recordStartupStage("first-video-frame")) sampleMemoryAsync("first-video-frame")
            uiListener?.onVideoFrameRendered(session)
        }

        override fun onSessionEnded(session: AirPlaySession) {
            if (activeSession === session) {
                onAirPlayDuckSessionReset()
                activeSession = null
                if (config.transport == CarPlayTransport.WIRED) {
                    wiredTcpArrived.set(false)
                    if (!closed) {
                        connectionDiagnostic("wired-loss signal=active-airplay-ended")
                        sampleMemoryAsync("wired-airplay-ended")
                    }
                    debugLog("wired AirPlay session ended; clearing control-loop liveness marker")
                }
                firmwareHfpSession?.refresh()
                val pendingCall = synchronized(callState) { callState.current() }
                if (pendingCall != null) {
                    debugLog("Call media: CarPlay session ended during phase=${pendingCall.phase}; " +
                        "retaining call state for reconnect")
                } else {
                    synchronized(callState) { lastCallEndedAtMs = 0L; postCallSeek.reset() }
                }
                synchronized(playbackStatus) {
                    val wasPlaying = playbackStatus.playing
                    playbackStatus.clearAll()?.let { it to wasPlaying }
                }?.let { (cleared, wasPlaying) ->
                    nowPlayingListener?.invoke(cleared)
                    if (wasPlaying) playbackListener?.invoke(false)
                }
            }
            debugLog("AirPlay session ended peer=${session.host}")
            if (config.transport == CarPlayTransport.WIRED &&
                runCatching { iphoneHost.discover().isEmpty() }.getOrDefault(false)) {
                uiListener?.onUsbDeviceDisconnected("iPhone absent when wired AirPlay session ended")
            }
            uiListener?.onSessionEnded(session)
        }

        override fun onTransportError(message: String) {
            if (!closed && config.transport == CarPlayTransport.WIRED) {
                connectionDiagnostic("wired-loss signal=transport-error")
            }
            sampleMemoryAsync("transport-error")
            debugLog("AirPlay transport error: $message")
            uiListener?.onTransportError(message)
        }

        override fun onDeviceInfo(session: AirPlaySession, info: AirPlayDeviceInfo) {
            debugLog(
                "AirPlay device info name=${info.name} deviceId=${info.deviceId} " +
                    "wifiMac=${info.wifiMac} model=${info.model}",
            )
            uiListener?.onDeviceInfo(session, info)
        }

        // The user tapped the car icon in CarPlay: show the head unit's own menu, like its Home button.
        // The session keeps running in the background, so returning to DiPlay resumes CarPlay.
        override fun onHostUiRequested(session: AirPlaySession) {
            debugLog("CarPlay requested the car UI; opening the head-unit home screen")
            runCatching {
                appContext.startActivity(
                    Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            }.onFailure { debugLog("Car home screen could not open: ${it.javaClass.simpleName}") }
            uiListener?.onHostUiRequested(session)
        }

        override fun onCommand(session: AirPlaySession, type: String, params: Map<String, Any?>) {
            if (!closed && activeSession === session && (type == "duckAudio" || type == "unduckAudio")) {
                onAirPlayDucking(type == "duckAudio")
            }
            val deviceId = params["deviceID"] as? String ?: params["deviceIdentifier"] as? String
            val modeChangeCount = if (type == "modesChanged") synchronized(modeChangeLogLock) {
                val nowMs = SystemClock.elapsedRealtime()
                modeChangesSinceLog++
                if (lastModeChangeLogMs == 0L || nowMs - lastModeChangeLogMs >= 5_000L) {
                    lastModeChangeLogMs = nowMs
                    modeChangesSinceLog.also { modeChangesSinceLog = 0 }
                } else null
            } else null
            if (type != "modesChanged" || modeChangeCount != null) {
                val resourceSummary = if (type == "modesChanged") {
                    (params["resources"] as? List<*>)?.filterIsInstance<Map<*, *>>()
                        ?.map { resource ->
                            "id=${resource["resourceID"] ?: "?"}:owner=${resource["owner"] ?: "?"}:" +
                                "transfer=${resource["transferType"] ?: "?"}:state=${resource["state"] ?: "?"}:" +
                                "keys=${resource.keys.filterIsInstance<String>().sorted()}"
                        }?.joinToString(";") ?: "unavailable"
                } else null
                val appStateSummary = if (type == "modesChanged") {
                    (params["appStates"] as? List<*>)?.filterIsInstance<Map<*, *>>()
                        ?.map { state ->
                            "id=${state["appStateID"] ?: "?"}:state=${state["state"] ?: "?"}:" +
                                "speech=${state["speechMode"] ?: "?"}"
                        }?.joinToString(";") ?: "unavailable"
                } else null
                debugLog(
                    "AirPlay command type=$type params=${params.keys.sorted().joinToString(",")} " +
                        "deviceId=${if (deviceId != null) "[address]" else "none"}" +
                        (if (modeChangeCount != null) {
                            " count=$modeChangeCount/5s resources=$resourceSummary appStates=$appStateSummary"
                        } else ""),
                )
            }
            if (
                config.transport == CarPlayTransport.WIRELESS &&
                !closed &&
                activeSession === session &&
                isBluetoothHandoffCommand(type) &&
                wirelessHandoffRequested.compareAndSet(false, true)
            ) {
                debugLog(
                    "wireless CarPlay Bluetooth handoff requested; " +
                        "waiting for tunnel iAP2 readiness",
                )
                armWirelessHandoffWatchdog(wirelessGeneration.get())
                maybeCompleteWirelessHandoff()
            }
            uiListener?.onCommand(session, type, params)
        }

        override fun onAudioStreamAccepted(session: AirPlaySession, type: Int) {
            if (config.transport != CarPlayTransport.WIRELESS || activeSession !== session) return
            debugLog("Nissan CarPlay audio stream accepted type=$type")
        }

        override fun onDebugLog(message: String) {
            if (message.startsWith("NCM_STARTUP ") || message.startsWith("AIRPLAY_STARTUP ")) {
                connectionDiagnostic(message)
                return
            }
            when {
                message.startsWith("wired VPN TUN established ") -> recordStartupStage("vpn-tun-ready")
                message == "wired NCM IPv6 bridge started" -> recordStartupStage("ncm-bridge-ready")
                message == "airplay control encryption enabled" -> recordStartupStage("airplay-control-encrypted")
                message.startsWith("airplay screen stream type=110 dataPort=") && !message.endsWith("rejected") ->
                    recordStartupStage("airplay-main-stream-ready")
            }
            debugLog(message)
        }
    }

    fun attachUi(
        listener: AirPlaySessionListener,
        reportStatus: (CarPlayStatus) -> Unit,
    ) {
        uiListener = listener
        uiStatusReporter = reportStatus
        mainHandler.post {
            if (uiListener === listener) lastReportedStatus?.let(reportStatus)
        }
    }

    fun isClosed(): Boolean = closed

    fun isWirelessSession(): Boolean = config.transport == CarPlayTransport.WIRELESS

    /** Carries a recent playing state across a full-stack reconnect, for an in-flight call. */
    fun seedReconnectPlaybackHint(playing: Boolean?) {
        reconnectPlaybackWasPlayingHint = playing
        reconnectPlaybackHintAtMs = SystemClock.elapsedRealtime()
        debugLog("Call media: reconnect playback hint available=${playing != null} playing=$playing")
    }

    /** Ask the paired Nissan firmware to keep this wired phone's HFP request gate briefly on loss. */
    fun preserveNissanHfpGateForReconnect() {
        if (!closed && config.transport == CarPlayTransport.WIRED) {
            firmwareHfpSession?.preserveForReconnect()
        }
    }

    /** Nonblocking identity for wheel controls: only an unclosed phone with an accepted primary stream. */
    fun activeAirPlaySessionToken(): Any? {
        if (closed) return null
        val session = activeSession ?: return null
        val token = session.mainScreenSessionToken() ?: return null
        return token.takeIf { !closed && activeSession === session && session.mainScreenSessionToken() === token }
    }

    /** iAP2 call state for the current session; no caller details leave this controller. */
    fun currentCallSnapshot(): CarPlayCallSnapshot? =
        if (closed || activeSession == null) null else synchronized(callState) { callState.current() }

    /** True briefly after a reported call ends, scoped to the current AirPlay session. */
    fun callEndedRecently(windowMs: Long): Boolean =
        if (closed || activeSession == null) false else synchronized(callState) {
            val elapsed = SystemClock.elapsedRealtime() - lastCallEndedAtMs
            lastCallEndedAtMs != 0L && elapsed in 0L..windowMs
        }

    /** Compare only as a diagnostic; the AirPlay device ID is not a verified HFP identity. */
    private fun diagnoseNissanPhoneIdentity(session: AirPlaySession, reason: String) {
        if (!AnwPhoneLinkSnapshot.isInstalled(appContext)) return
        if (!phoneIdentityDiagnosticRunning.compareAndSet(false, true)) return
        val candidate = BluetoothAddressResolver.normalize(session.deviceBtMac)
        Thread({
            try {
                val result = runCatching { AnwPhoneLinkSnapshot.connectedDevice(appContext, 1_500L) }
                if (closed || activeSession !== session) return@Thread
                val oemAddress = result.getOrNull()?.address
                val match = when {
                    result.isFailure -> "unavailable"
                    oemAddress == null -> "oem_hfp_unavailable_or_disconnected"
                    candidate == null -> "no_airplay_candidate"
                    candidate.equals(oemAddress, ignoreCase = true) -> "equal"
                    else -> "different"
                }
                debugLog("Nissan phone identity diagnostic reason=$reason transport=${config.transport} " +
                    "candidateComparison=$match candidateIsVerifiedHfpIdentity=false")
            } finally {
                phoneIdentityDiagnosticRunning.set(false)
            }
        }, "nissan-phone-identity").apply { isDaemon = true; start() }
    }

    fun hasActiveAirPlayAttachment(): Boolean = synchronized(lifecycleLock) {
        !closed && vpnService?.isAttached() == true
    }

    fun start() {
        synchronized(this) {
            if (closed) return
        }
        startupStartedAtNanos = System.nanoTime()
        recordStartupStage("controller-start")
        connectionDiagnostic("start transport=${config.transport} nowPlayingArtwork=$includeNowPlayingArtwork")
        connectionDiagnostic("memory snapshot point=controller-start ${MemoryPressureSnapshot.describe(appContext)}")
        if (config.transport == CarPlayTransport.WIRED && firmwareHfpSession == null &&
            AnwPhoneLinkSnapshot.isInstalled(appContext)) {
            firmwareHfpSession = com.shilapi.xcertplay.media.NissanHfpSessionClient(appContext, {
                val session = activeSession
                val token = activeAirPlaySessionToken()
                val address = session?.deviceBtMac?.let(BluetoothAddressResolver::normalize)
                if (closed || session == null || token == null || address == null || activeSession !== session) null
                else token to address
            }, ::debugLog)
        }
        if (!hasRequiredUsbService()) return
        pairVerifyPreparation?.let { preparation ->
            try {
                stallSnapshotExecutor.execute {
                    val startedAt = System.nanoTime()
                    val result = runCatching { preparation.prepare() }
                    if (!closed) connectionDiagnostic(
                        "AIRPLAY_STARTUP pairVerifyPreparation=${when (result.getOrNull()) {
                            true -> "ready"
                            false -> "unused"
                            null -> "failed"
                        }} elapsedMs=${(System.nanoTime() - startedAt) / 1_000_000L}",
                    )
                }
            } catch (_: java.util.concurrent.RejectedExecutionException) {
                // Controller closed while startup was scheduling optional preparation.
            }
        }
        if (config.transport == CarPlayTransport.WIRED) {
            permissionCloseable = iphoneHost.registerPermissionReceiver(::onIphonePermission)
            attachCloseable = iphoneHost.registerAttachReceiver(::onIphoneAttached)
            detachCloseable = iphoneHost.registerDetachReceiver(::onIphoneDetached)
        }
        // Binding does not establish a VPN. Do it while preparing the local identity and USB/radio.
        if (nissanAndroid44Profile) bindVpn()
        startMfi()
    }

    /** Reopens the CH341/MFi path without restarting the app. */
    fun reconnectMfi() = synchronized(lifecycleLock) {
        if (closed) return
        closeMfiSession()
        startMfi()
    }

    /** Re-runs iPhone discovery/bring-up using the already-open MFi session. */
    fun reconnectIphone() = synchronized(lifecycleLock) {
        if (closed) return
        if (mfiSession == null) {
            startMfi()
        } else if (config.transport == CarPlayTransport.WIRELESS) {
            restartWireless()
        } else {
            startIphone()
        }
    }

    fun sendTouch(contacts: List<AirPlayContact>): Boolean {
        if (closed) return false
        val session = activeSession ?: return false
        return try {
            touchExecutor.execute { session.sendTouch(contacts) }
            true
        } catch (_: Exception) {
            false
        }
    }

    /** Moves CarPlay on the main screen to its declared view area [index], for example another dock edge. */
    fun showViewArea(index: Int): Boolean {
        if (closed) return false
        val session = activeSession ?: return false
        val token = session.mainScreenSessionToken() ?: return false
        return try {
            touchExecutor.execute {
                if (!closed && activeSession === session && session.mainScreenSessionToken() === token) {
                    debugLog("View area $index sent=${session.showViewArea(index)}")
                }
            }
            true
        } catch (_: Exception) {
            false
        }
    }

    /** Sends a CarPlay knob/touchpad movement or button state through the AirPlay HID channel. */
    fun sendKnob(state: AirPlayKnobState, momentary: Boolean = true): Boolean {
        if (closed) return false
        val session = activeSession ?: return false
        val token = session.mainScreenSessionToken() ?: return false
        if (closed || activeSession !== session) return false
        return try {
            touchExecutor.execute {
                if (!closed && activeSession === session && session.mainScreenSessionToken() === token) {
                    session.sendKnob(state, momentary)
                }
            }
            true
        } catch (_: Exception) {
            false
        }
    }

    /** Opens Siri on the iPhone, as the car's voice button does in CarPlay. */
    fun requestSiri(): Boolean {
        if (closed) return false
        val session = activeSession ?: return false
        return try {
            touchExecutor.execute { session.invokeSiri() }
            true
        } catch (_: Exception) {
            false
        }
    }

    /** Answers the ringing call on the iPhone (telephony Hook Switch), as the wheel's call button does. */
    fun answerCall(): Boolean = sendTelephony(TELEPHONY_HOOK_SWITCH)

    /** Ends the current call or declines the ringing one (telephony Drop). */
    fun endCall(): Boolean = sendTelephony(TELEPHONY_DROP)

    private fun sendTelephony(index: Int): Boolean {
        if (closed) return false
        val session = activeSession ?: return false
        return try {
            touchExecutor.execute {
                if (!closed && activeSession === session) session.sendTelephony(index)
            }
            true
        } catch (_: Exception) {
            false
        }
    }

    fun sendMediaButton(index: Int, userInitiated: Boolean = false): Boolean {
        if (closed) return false
        val session = activeSession ?: return false
        var awaitingScheduledPlay = false
        val recovery = if (userInitiated) synchronized(callState) {
            val playing = synchronized(playbackStatus) { playbackStatus.playing }
            val inCall = callState.current() != null
            val seek = index == CarPlayMediaButton.NEXT || index == CarPlayMediaButton.PREVIOUS
            val wake = nissanAndroid44Profile && !inCall &&
                postCallSeek.command(index, playing, SystemClock.elapsedRealtime())
            // A normal seek must not cancel the delayed PLAY while call audio is draining.
            awaitingScheduledPlay = wake && resumeMediaAfterCall &&
                resumeMediaScheduledGeneration == mediaCommandGeneration
            if (!seek || (wake && !awaitingScheduledPlay) || inCall) {
                mediaCommandGeneration++
                resumeMediaScheduledGeneration = null
                resumeMediaAfterCall = inCall && when (index) {
                    CarPlayMediaButton.PAUSE -> false
                    CarPlayMediaButton.PLAY_PAUSE -> !playing
                    else -> true
                }
            }
            if (wake) mediaCommandGeneration else null
        } else null
        return try {
            touchExecutor.execute {
                if (closed || activeSession !== session) return@execute
                if (recovery == null) {
                    session.sendMedia(index)
                } else {
                    synchronized(callState) {
                        if (mediaCommandGeneration != recovery || callState.current() != null ||
                            !postCallSeek.hasPending()) return@execute
                    }
                    debugLog("Call media: post-call seek waiting for playback index=$index")
                    startupTimer.schedule({
                        synchronized(callState) {
                            if (mediaCommandGeneration == recovery && activeSession === session &&
                                !closed && callState.current() == null) {
                                postCallSeek.takePending()?.let { dispatchRecoveredSeek(it, "timeout") }
                            }
                        }
                    }, if (awaitingScheduledPlay) POST_CALL_MEDIA_RESUME_DELAY_MS + 1_500L else 1_500L,
                        TimeUnit.MILLISECONDS)
                    if (!awaitingScheduledPlay) session.sendMedia(CarPlayMediaButton.PLAY)
                }
            }
            true
        } catch (_: Exception) {
            false
        }
    }

    // Called under callState. Both the iAP2 confirmation and timeout consume the same key.
    private fun dispatchRecoveredSeek(index: Int, reason: String) {
        val session = activeSession ?: return
        val generation = mediaCommandGeneration
        runCatching {
            touchExecutor.execute {
                synchronized(callState) {
                    if (closed || activeSession !== session || callState.current() != null ||
                        generation != mediaCommandGeneration) return@execute
                }
                session.sendMedia(index)
                debugLog("Call media: post-call seek sent index=$index reason=$reason")
            }
        }
    }

    override fun close() {
        synchronized(this) {
            if (closed) return
            closed = true
        }
        firmwareHfpSession?.close()
        firmwareHfpSession = null
        synchronized(callState) {
            callState.clear()
            postCallSeek.reset()
            lastCallEndedAtMs = 0L
            resumeMediaAfterCall = false
            resumeMediaScheduledGeneration = null
        }
        firstTcpWatchdog?.terminate()
        startupTimer.shutdownNow()
        (hotspot as? CancellableHotspotStartup)?.cancelStartup()
        val teardownStarted = System.nanoTime()
        connectionDiagnostic("teardown begin transport=${config.transport}")
        closeReceivers()
        availabilityPollGeneration.incrementAndGet()
        wirelessGeneration.incrementAndGet()
        permissionPollGeneration += 1
        touchExecutor.shutdownNow()
        tunnelExecutor.shutdownNow()
        stallSnapshot = null
        pairVerifyPreparation?.close()
        stallSnapshotExecutor.shutdownNow()
        val service = vpnService
        unbindVpn()
        Thread(
            {
                try {
                    if (config.transport == CarPlayTransport.WIRELESS) {
                        closeBestEffort("wireless stack") { closeWirelessStack(service) }
                    } else {
                        closeBestEffort("CSM") { csm?.close() }
                        csm = null
                    }
                    closeBestEffort("USBMUX") { mux?.close() }
                    mux = null
                    if (config.transport == CarPlayTransport.WIRED) {
                        closeBestEffort("VPN/NCM") { service?.detach() }
                    }
                    closeBestEffort("MFi") { mfiSession?.close() }
                    mfiSession = null
                    wirelessRuntimeIdentification = null
                    wirelessAirPlayEndpoint = null
                    closeBestEffort("location provider") { locationProvider?.close() }
                } finally {
                    executor.shutdownNow()
                    var executorTerminated = false
                    try {
                        executorTerminated = executor.awaitTermination(EXECUTOR_CLOSE_TIMEOUT_MILLIS, TimeUnit.MILLISECONDS)
                    } catch (_: InterruptedException) {
                        Thread.currentThread().interrupt()
                    }
                    connectionDiagnostic(
                        "teardown end elapsedMs=${elapsedMillis(teardownStarted)} " +
                            "executorTerminated=$executorTerminated",
                    )
                    teardownComplete.countDown()
                }
            },
            "xcertplay-controller-teardown",
        ).apply {
            isDaemon = true
            start()
        }
    }

    /** Waits for USB, iAP2, MFi and VPN teardown; intended for a non-main lifecycle thread. */
    fun awaitClosed(timeoutMillis: Long): Boolean {
        require(timeoutMillis >= 0) { "timeoutMillis must not be negative" }
        return try {
            teardownComplete.await(timeoutMillis, TimeUnit.MILLISECONDS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            false
        }
    }

    // Route and media metadata stay separate so a malformed update cannot block video or transport work.
    private fun onRouteFrame(frame: com.shilapi.xcertplay.iap2.wire.Iap2Frame) {
        if (frame.messageId == 0x5201 || frame.messageId == 0x5202 || frame.messageId == 0x5204) {
            runCatching { navigationFrameListener?.invoke(frame) }
                .onFailure { debugLog("navigation metadata callback failed class=${it.javaClass.simpleName}") }
            onNavigationUpdate()
        }
        if (frame.messageId == CarPlayCallState.CALL_STATE_UPDATE && !closed) {
            val update = synchronized(callState) {
                val previous = callState.current()
                callState.accept(frame)?.let { status ->
                    val current = callState.current()
                    if (nissanAndroid44Profile && previous == null && current != null) {
                        mediaCommandGeneration++
                        resumeMediaScheduledGeneration = null
                        postCallSeek.begin(synchronized(playbackStatus) { playbackStatus.playing }, SystemClock.elapsedRealtime())
                    }
                    if (previous != null && current == null) {
                        lastCallEndedAtMs = SystemClock.elapsedRealtime()
                        postCallSeek.end(lastCallEndedAtMs)
                    } else if (current != null) lastCallEndedAtMs = 0L
                    Pair(
                        Triple(status, current?.phase, callState.count()),
                        Triple(previous != current, previous == null && current != null, previous != null && current == null),
                    )
                }
            }
            if (update != null) {
                val (state, transition) = update
                val changed = transition.first
                debugLog("iAP2 call state status=${state.first} phase=${state.second ?: "ENDED"} count=${state.third}")
                // Capture before queuing PAUSE. During recovery, the next callback can already
                // report paused because call setup stopped playback.
                if (nissanCarPlayAudioMode && transition.second) captureCallResumeIntent()
                if (changed && nissanCarPlayAudioMode) {
                    onCallMediaActiveChanged(state.second != null)
                    if (state.second != null) {
                        debugLog("Call media: pause on phase=${state.second} queued=${sendMediaButton(com.shilapi.xcertplay.airplay.CarPlayMediaButton.PAUSE)}")
                    }
                }
                if (nissanCarPlayAudioMode) {
                    if (transition.third) resumeMediaAfterCallIfNeeded()
                }
                if (state.second == CarPlayCallPhase.RINGING) {
                    activeSession?.let { diagnoseNissanPhoneIdentity(it, "call-ringing") }
                }
            } else {
                debugLog("iAP2 call state malformed")
            }
        }
        synchronized(playbackStatus) {
            val previousPlaying = playbackStatus.playing
            playbackStatus.acceptUpdate(frame)?.let { it to (it.playing != previousPlaying) }
        }?.let { (update, playingChanged) ->
            nowPlayingListener?.invoke(update)
            if (playingChanged) {
                debugLog("iAP2 playback state playing=${update.playing} callActive=${currentCallSnapshot() != null}")
                if (nissanAndroid44Profile) synchronized(callState) {
                    postCallSeek.playbackChanged(update.playing, callState.current() != null, SystemClock.elapsedRealtime())
                        ?.let { dispatchRecoveredSeek(it, "playing") }
                }
                playbackListener?.invoke(update.playing)
            }
            if (playingChanged && update.playing && nissanCarPlayAudioMode && currentCallSnapshot() != null) {
                debugLog("Call media: pause on playback restart queued=${sendMediaButton(com.shilapi.xcertplay.airplay.CarPlayMediaButton.PAUSE)}")
            }
        }
    }

    private fun captureCallResumeIntent() {
        val playback = synchronized(playbackStatus) {
            playbackStatus.hasPlaybackStatus to playbackStatus.playing
        }
        val now = SystemClock.elapsedRealtime()
        val hintAge = now - reconnectPlaybackHintAtMs
        val hintValid = reconnectPlaybackWasPlayingHint != null && hintAge in 0L..RECONNECT_PLAYBACK_HINT_MAX_AGE_MS
        val preReconnectWasPlaying = hintValid && reconnectPlaybackWasPlayingHint == true
        // Prefer a positive pre-loss playing signal when this call spans a reconnect. A new
        // session can report paused because its call setup already stopped media playback.
        val resume = preReconnectWasPlaying || (playback.first && playback.second)
        val source = when {
            preReconnectWasPlaying -> "pre_reconnect_state"
            playback.first && playback.second -> "iAP2_playback_status"
            playback.first -> "iAP2_paused"
            hintValid -> "recent_playback_hint"
            else -> "unknown"
        }
        reconnectPlaybackWasPlayingHint = null
        reconnectPlaybackHintAtMs = 0L
        synchronized(callState) { resumeMediaAfterCall = resume }
        debugLog("Call media: resume intent captured eligible=$resume source=$source " +
            "statusKnown=${playback.first} statusPlaying=${playback.second}")
    }

    private fun resumeMediaAfterCallIfNeeded() {
        if (closed) return
        val generation = synchronized(callState) {
            if (callState.current() != null || !resumeMediaAfterCall) {
                null
            } else {
                val currentGeneration = mediaCommandGeneration
                if (resumeMediaScheduledGeneration == currentGeneration) null
                else {
                    resumeMediaScheduledGeneration = currentGeneration
                    currentGeneration
                }
            }
        }
        debugLog("Call media: ended resumeEligible=${generation != null}")
        if (generation == null) return
        if (activeSession == null) {
            clearPostCallResumeSchedule(generation)
            debugLog("Call media: post-call PLAY deferred reason=session_unavailable")
            if (!closed && activeSession != null) resumeMediaAfterCallIfNeeded()
            return
        }
        runCatching {
            startupTimer.schedule({
                val stillEligible = synchronized(callState) {
                    callState.current() == null && resumeMediaAfterCall &&
                        mediaCommandGeneration == generation && resumeMediaScheduledGeneration == generation
                }
                if (!stillEligible || closed) {
                    clearPostCallResumeSchedule(generation)
                    return@schedule
                }
                val targetSession = activeSession
                if (targetSession == null) {
                    clearPostCallResumeSchedule(generation)
                    debugLog("Call media: post-call resume skipped reason=session_unavailable")
                    if (!closed && activeSession != null) resumeMediaAfterCallIfNeeded()
                    return@schedule
                }
                try {
                    touchExecutor.execute {
                        val canSend = synchronized(callState) {
                            !closed && callState.current() == null && resumeMediaAfterCall &&
                                mediaCommandGeneration == generation &&
                                resumeMediaScheduledGeneration == generation && activeSession === targetSession
                        }
                        if (!canSend) {
                            clearPostCallResumeSchedule(generation)
                            if (!closed && activeSession != null && activeSession !== targetSession) {
                                debugLog("Call media: session changed before post-call PLAY; retrying on active session")
                                resumeMediaAfterCallIfNeeded()
                            }
                            return@execute
                        }
                        runCatching {
                            // PLAY is idempotent. Send it even when retained status says "playing":
                            // on this head unit that status can remain stale while media is silent.
                            targetSession.sendMedia(com.shilapi.xcertplay.airplay.CarPlayMediaButton.PLAY)
                        }.onSuccess {
                            val consumed = synchronized(callState) {
                                if (callState.current() == null && resumeMediaAfterCall &&
                                    mediaCommandGeneration == generation && activeSession === targetSession) {
                                    resumeMediaAfterCall = false
                                    resumeMediaScheduledGeneration = null
                                    true
                                } else {
                                    if (resumeMediaScheduledGeneration == generation) resumeMediaScheduledGeneration = null
                                    false
                                }
                            }
                            debugLog("Call media: post-call PLAY sent=true intentConsumed=$consumed")
                            if (!consumed && !closed && activeSession != null && activeSession !== targetSession) {
                                resumeMediaAfterCallIfNeeded()
                            }
                        }.onFailure { error ->
                            clearPostCallResumeSchedule(generation)
                            debugLog("Call media: post-call PLAY failed error=${error.javaClass.simpleName}")
                        }
                    }
                } catch (error: Exception) {
                    clearPostCallResumeSchedule(generation)
                    debugLog("Call media: post-call PLAY enqueue failed error=${error.javaClass.simpleName}")
                }
            }, POST_CALL_MEDIA_RESUME_DELAY_MS, TimeUnit.MILLISECONDS)
        }.onFailure {
            clearPostCallResumeSchedule(generation)
            debugLog("Call media: post-call resume schedule failed error=${it.javaClass.simpleName}")
        }
    }

    private fun clearPostCallResumeSchedule(generation: Int) {
        synchronized(callState) {
            if (resumeMediaScheduledGeneration == generation) resumeMediaScheduledGeneration = null
        }
    }

    private fun onArtworkTransfer(transfer: com.shilapi.xcertplay.transport.Iap2ArtworkTransfer) {
        debugLog("iap2 artwork transfer id=0x${transfer.id.toString(16)} bytes=${transfer.bytes.size}")
        artworkListener?.invoke(transfer.id, transfer.bytes)
    }

    private fun startMfi() {
        if (!hasRequiredUsbService()) return
        availabilityPollGeneration.incrementAndGet()
        phase = Phase.MFI
        onStatus(CarPlayStatus.DiscoveringMfi)
        val privateRoot = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) appContext.noBackupFilesDir else appContext.filesDir
        val offlineDirectory = java.io.File(privateRoot, LocalMfiAuthenticationClient.DIRECTORY)
        when (config.mfiTarget) {
            MfiTarget.LOCAL -> openLocalMfi(offlineDirectory)
            MfiTarget.USB_CH341 -> {
                debugLog("mfi discovery backend=CH341 devices=${config.ch341Devices}")
                val host = ch341Host ?: Ch341UsbHost(
                    appContext,
                    requireUsbManager(),
                    Ch341DeviceMatcher(config.ch341Devices),
                ).also {
                    ch341Host = it
                    ch341PermissionCloseable = it.registerPermissionReceiver(::onCh341Permission)
                }
                checkCh341Mfi(host)
            }
            MfiTarget.I2C -> {
                debugLog("mfi discovery backend=Linux I2C path=${config.linuxI2cPath}")
                openLinuxMfi()
            }
            MfiTarget.REMOTE -> {
                debugLog("mfi discovery backend=Remote server=${config.remoteMfiServer.orEmpty()}")
                openRemoteMfi()
            }
        }
    }

    private fun openLocalMfi(directory: java.io.File) {
        debugLog("mfi discovery backend=LocalOffline remoteFallback=disabled")
        executor.execute {
            try {
                val signatures = AtomicInteger(0)
                val onSignature: (Int) -> Unit = { size ->
                    debugLog("mfi local signature count=${signatures.incrementAndGet()} digestBytes=$size")
                }
                val client = preparedLocalMfi?.withSignatureListener(onSignature)
                    ?: LocalMfiAuthenticationClient.load(directory, onSignature)
                if (closed || phase != Phase.MFI) return@execute
                mfiSession = MfiSession(client, null)
                debugLog("mfi local offline ready protocolMajor=${client.protocolMajor()} certificateBytes=${client.readCertificate().size}")
                onStatus(CarPlayStatus.MfiReady)
                startPhone()
            } catch (error: Throwable) {
                // A broken local identity must fail closed rather than silently use the helper.
                fail(error)
            }
        }
    }

    private fun openRemoteMfi() {
        executor.execute {
            try {
                val client = RemoteMfiAuthenticationClient(
                    serverAddress = checkNotNull(config.remoteMfiServer),
                    token = config.remoteMfiToken,
                )
                client.reset()
                val protocolMajor = client.protocolMajor()
                if (closed || phase != Phase.MFI) return@execute
                mfiSession = MfiSession(client, null)
                debugLog(
                    "mfi remote service ready server=${config.remoteMfiServer} " +
                        "protocolMajor=$protocolMajor",
                )
                onStatus(CarPlayStatus.MfiReady)
                startPhone()
            } catch (error: Throwable) {
                fail(error)
            }
        }
    }

    private fun checkCh341Mfi(host: Ch341UsbHost) {
        if (closed || phase != Phase.MFI) return
        val device = host.discover().firstOrNull()
        if (device == null) {
            waitForMfi()
        } else {
            availabilityPollGeneration.incrementAndGet()
            requestCh341Permission(device)
        }
    }

    private fun openLinuxMfi() {
        executor.execute {
            try {
                val transport = LinuxI2cTransport.open(config.linuxI2cPath!!)
                try {
                    mfiSession = MfiSession(MfiRuntime.scan(transport), transport)
                    debugLog("mfi Linux I2C coprocessor ready path=${config.linuxI2cPath}")
                    onStatus(CarPlayStatus.MfiReady)
                    startPhone()
                } catch (error: Throwable) {
                    transport.close()
                    throw error
                }
            } catch (error: MfiCoprocessorNotFoundException) {
                debugLog("mfi Linux discovery failed: ${error.message}")
                waitForMfi()
            } catch (error: Throwable) {
                fail(error)
            }
        }
    }

    private fun requestCh341Permission(device: UsbDevice) {
        try {
            when (val request = ch341Host!!.requestPermission(device)) {
                is Ch341UsbHost.PermissionRequest.AlreadyGranted -> {
                    permissionGrant.set(false)
                    onCh341Permission(Ch341UsbHost.PermissionResult.Granted(request.device))
                }
                is Ch341UsbHost.PermissionRequest.Requested -> {
                    permissionGrant.set(false)
                    onStatus(CarPlayStatus.RequestingMfiPermission)
                    pollCh341Permission(device)
                }
            }
        } catch (error: Throwable) {
            fail(error)
        }
    }

    private fun onCh341Permission(result: Ch341UsbHost.PermissionResult) {
        if (closed || phase != Phase.MFI) return
        when (result) {
            is Ch341UsbHost.PermissionResult.Granted -> {
                // The system broadcast and CarUsbHandler's direct grant can both observe success.
                if (!permissionGrant.compareAndSet(false, true)) return
                permissionPollGeneration++
                openCh341(result.device)
            }
            is Ch341UsbHost.PermissionResult.Denied -> {
                permissionGrant.set(true)
                onStatus(CarPlayStatus.Failed("CH341 USB permission was denied"))
            }
        }
    }

    /** Some car systems grant USB access through CarUsbHandler without delivering a broadcast. */
    private fun pollCh341Permission(device: UsbDevice) {
        val generation = ++permissionPollGeneration
        val deadlineNanos = System.nanoTime() + PERMISSION_POLL_TIMEOUT_MILLIS * 1_000_000L
        val check = object : Runnable {
            override fun run() {
                if (closed || phase != Phase.MFI || generation != permissionPollGeneration) return
                if (requireUsbManager().hasPermission(device)) {
                    onCh341Permission(Ch341UsbHost.PermissionResult.Granted(device))
                    return
                }
                if (System.nanoTime() >= deadlineNanos) {
                    if (permissionGrant.compareAndSet(false, true)) {
                        onStatus(
                            CarPlayStatus.Failed(
                                "MFi USB permission was not granted; reconnect the CH341 to retry",
                            ),
                        )
                    }
                    return
                }
                mainHandler.postDelayed(this, PERMISSION_POLL_INTERVAL_MILLIS)
            }
        }
        mainHandler.postDelayed(check, PERMISSION_POLL_INTERVAL_MILLIS)
    }

    private fun openCh341(device: UsbDevice) {
        ch341Host!!.openAsync(device, executor) { result ->
            when (result) {
                is Ch341UsbHost.OpenResult.Connected -> {
                    val session: Ch341UsbSession = result.session
                    if (closed || phase != Phase.MFI) {
                        session.close()
                        return@openAsync
                    }
                    try {
                        val transport = Ch341I2cTransport(session)
                        config.ch341MfiResetGpio?.let { gpio ->
                            transport.pulseActiveLowReset(gpio)
                            if (!mfiResetLogged) {
                                mfiResetLogged = true
                                debugLog("mfi reset pulse gpio=D$gpio mode=low/high-z")
                            }
                        }
                        val client = MfiRuntime.scan(transport)
                        val probes = mfiCandidateAddresses
                            .associateWith { address -> probeMfiCandidate(transport, address) }
                        for ((address, probe) in probes) {
                            debugLog("mfi probe address=0x${address.toString(16)} ${probe.describe()}")
                        }
                        val selected = preferCertificateBearingAddress(client, transport, probes)
                        debugLog(
                            "mfi coprocessor address=0x${selected.address7Bit.toString(16)} " +
                                "protocolMajor=${selected.protocolMajor()}",
                        )
                        mfiSession = MfiSession(selected, session)
                        debugLog("mfi CH341 session ready")
                        onStatus(CarPlayStatus.MfiReady)
                        startPhone()
                    } catch (error: MfiCoprocessorNotFoundException) {
                        debugLog("mfi CH341 discovery failed: ${error.message}")
                        Log.w(IphoneCarPlayConfiguration.TAG, error.message ?: "MFi discovery failed")
                        session.close()
                        waitForMfi()
                    } catch (error: Throwable) {
                        session.close()
                        fail(error)
                    }
                }
                is Ch341UsbHost.OpenResult.Failed -> when (result.error) {
                    is I2cTransportException.DeviceUnavailable -> waitForMfi()
                    else -> fail(result.error)
                }
            }
        }
    }

    private val mfiCandidateAddresses = listOf(0x10, 0x11)
    private val maxMfiCertificateBytes = 1280

    private data class MfiCandidateProbe(
        val deviceVersion: Int?,
        val firmwareVersion: Int?,
        val protocolMajor: Int?,
        val accessoryCertificateLength: Int?,
        val appleCertificateLength: Int?,
        val failure: String?,
    ) {
        val hasAccessoryCertificate: Boolean
            get() = (accessoryCertificateLength ?: 0) in 1..1280

        fun describe(): String {
            if (failure != null) return failure
            return "deviceVersion=" + hex(deviceVersion) +
                " firmwareVersion=" + hex(firmwareVersion) +
                " protocolMajor=" + hex(protocolMajor) +
                " accessoryCertificateLength=" + accessoryCertificateLength +
                " appleCertificateLength=" + appleCertificateLength
        }

        private fun hex(value: Int?): String =
            if (value == null) "?" else "0x" + value.toString(16).padStart(2, '0')
    }

    private fun probeMfiCandidate(transport: I2cTransport, address7Bit: Int): MfiCandidateProbe = try {
        MfiCandidateProbe(
            deviceVersion = readMfiRegister(transport, address7Bit, 0x00, 1),
            firmwareVersion = readMfiRegister(transport, address7Bit, 0x01, 1),
            protocolMajor = readMfiRegister(transport, address7Bit, 0x02, 1),
            accessoryCertificateLength = readMfiRegister(transport, address7Bit, 0x30, 2),
            appleCertificateLength = readMfiRegister(transport, address7Bit, 0x50, 2),
            failure = null,
        )
    } catch (error: Throwable) {
        MfiCandidateProbe(
            deviceVersion = null,
            firmwareVersion = null,
            protocolMajor = null,
            accessoryCertificateLength = null,
            appleCertificateLength = null,
            failure = "failed: " + error.javaClass.simpleName + ": " + error.message,
        )
    }

    private fun readMfiRegister(
        transport: I2cTransport,
        address7Bit: Int,
        register: Int,
        length: Int,
    ): Int {
        transport.transaction(address7Bit, byteArrayOf(register.toByte()), 0)
        var value = 0
        for (byte in transport.transaction(address7Bit, ByteArray(0), length)) {
            value = (value shl 8) or (byte.toInt() and 0xff)
        }
        return value
    }

    private fun preferCertificateBearingAddress(
        client: MfiAuthenticationClient,
        transport: I2cTransport,
        probes: Map<Int, MfiCandidateProbe>,
    ): MfiAuthenticationClient {
        if (probes[client.address7Bit]?.hasAccessoryCertificate == true) return client
        val alternative = probes.entries.firstOrNull { (address, probe) ->
            address != client.address7Bit && probe.hasAccessoryCertificate
        } ?: return client
        debugLog(
            "mfi address override: 0x" + client.address7Bit.toString(16) +
                " has no accessory certificate; using 0x" + alternative.key.toString(16),
        )
        return MfiAuthenticationClient(transport, alternative.key)
    }

    private fun waitForMfi() {
        if (closed || phase != Phase.MFI) return
        onStatus(CarPlayStatus.WaitingForMfi)
        scheduleAvailabilityPoll(Phase.MFI) {
            when (config.mfiTarget) {
                MfiTarget.USB_CH341 -> ch341Host?.let(::checkCh341Mfi)
                MfiTarget.I2C -> openLinuxMfi()
                MfiTarget.REMOTE, MfiTarget.LOCAL -> Unit
            }
        }
    }

    private fun startPhone() {
        recordStartupStage("mfi-ready")
        if (config.locationReportingEnabled) {
            val started = try {
                locationProvider?.start() == true
            } catch (error: Throwable) {
                Log.w(
                    IphoneCarPlayConfiguration.TAG,
                    "Could not prewarm the Android location provider",
                    error,
                )
                false
            }
            debugLog("location provider prewarmed=$started")
        }
        if (config.transport == CarPlayTransport.WIRELESS) {
            startWireless()
        } else {
            startIphone()
        }
    }

    private fun startWireless(expectedGeneration: Int? = null) {
        val generation = synchronized(wirelessResourceLock) {
            if (closed || expectedGeneration != null && expectedGeneration != wirelessGeneration.get()) return
            wirelessFailureReported.set(false)
            diagnosticRun.incrementAndGet()
            availabilityPollGeneration.incrementAndGet()
            phase = Phase.WIRELESS
            wirelessHandoffRequested.set(false)
            wirelessTunnelReady.set(false)
            wirelessActiveReported.set(false)
            wirelessBootstrapReleased.set(false)
            wirelessBluetoothPowerOffRequested.set(false)
            wirelessHandoffFellBack.set(false)
            val next = wirelessGeneration.incrementAndGet()
            onStatus(CarPlayStatus.StartingHotspot, next)
            next
        }
        executor.execute { runWireless(generation) }
    }

    private fun restartWireless() {
        val generation = synchronized(wirelessResourceLock) {
            firstTcpWatchdog?.terminate()
            wirelessGeneration.incrementAndGet()
        }
        Thread(
            {
                closeWirelessStack(generation = generation)
                startWireless(generation)
            },
            "xcertplay-wireless-restart",
        ).apply {
            isDaemon = true
            start()
        }
    }

    private fun runWireless(generation: Int) {
        var stage = "hotspot startup"
        var bluetoothPreparation: FutureTask<Unit>? = null
        try {
            debugLog("wireless bring-up generation=$generation starting")
            closeWirelessStack(generation = generation)
            if (
                closed ||
                phase != Phase.WIRELESS ||
                generation != wirelessGeneration.get()
            ) {
                return
            }

            val listenerIdentity = AirPlayListenerIdentity(generation)
            val watchdog = FirstTcpWatchdog(
                listener = listenerIdentity,
                schedule = { delay, action ->
                    val future = startupTimer.schedule({ action() }, delay, TimeUnit.MILLISECONDS)
                    val cancel: () -> Unit = { future.cancel(false); Unit }
                    cancel
                },
                onTimeout = {
                    if (!closed && generation == wirelessGeneration.get()) {
                        fail(WirelessStartupException(WirelessStartupFailure.FIRST_TCP_TIMEOUT,
                            "No AirPlay TCP after CarPlay StartSession"), generation)
                        Thread({ closeWirelessStack(generation = generation) }, "diplay-startup-cleanup")
                            .apply { isDaemon = true; start() }
                    }
                },
                onSessionTimeout = {
                    if (!closed && generation == wirelessGeneration.get()) {
                        fail(WirelessStartupException(WirelessStartupFailure.SESSION_AFTER_TCP_TIMEOUT,
                            "AirPlay session did not start after TCP connection"), generation)
                        Thread({ closeWirelessStack(generation = generation) }, "diplay-session-timeout-cleanup")
                            .apply { isDaemon = true; start() }
                    }
                },
                log = { debugLog("wireless startup generation=$generation listener=${listenerIdentity.id} $it") },
            )
            firstTcpWatchdog = watchdog
            val mfi = mfiSession?.client
                ?: throw IOException("MFi coprocessor client is unavailable")
            val adapter = bluetoothAdapter
            val hybridAdapter = CarPlayBluetoothManager.get(appContext)
            if (nissanAndroid44Profile) {
                bluetoothPreparation = FutureTask { prepareWirelessBluetooth(generation, adapter, hybridAdapter) }
                Thread(bluetoothPreparation, "diplay-wireless-bluetooth-start").apply {
                    isDaemon = true
                    start()
                }
            }
            val hotspotInfo = startWirelessHotspot(generation)
            if (isStaleWirelessRun(generation)) return
            recordStartupStage("hotspot-ready")
            val startedHotspot = hotspot
            wirelessConnectionProof.begin(generation) {
                if (!isStaleWirelessRun(generation)) startedHotspot?.onCarPlayConfirmed()
            }
            val hostAddress = hotspotInfo.hostAddress
                ?: throw IOException(
                    "Wireless hotspot did not provide a usable host address",
                )
            if (
                hostAddress is Inet6Address &&
                (!hostAddress.isLinkLocalAddress || hostAddress.scopeId == 0)
            ) {
                throw IOException(
                    "Wireless hotspot link-local IPv6 address is not scoped",
                )
            }
            val hostAddressText = hostAddressText(hostAddress)
            val deviceIdentifier = hotspotInfo.bssid
                ?.takeUnless { it.equals(ADAPTER_ADDRESS_PLACEHOLDER, ignoreCase = true) }
                ?: airPlayConfig.deviceId
            debugLog(
                "wireless hotspot backend=${hotspotInfo.backend.label} " +
                    "iface=${hotspotInfo.interfaceName ?: "unknown"} " +
                    "family=${if (hostAddress is Inet6Address) "IPv6" else "IPv4"} " +
                    "identitySource=${if (deviceIdentifier == hotspotInfo.bssid) "interface" else "saved"} " +
                    "host=$hostAddressText " +
                    "band=${hotspotInfo.bandLabel} channel=${hotspotInfo.channel} " +
                    "frequency=${hotspotInfo.frequencyMHz?.toString() ?: "unknown"}MHz",
            )
            var startedBonjour: CarPlayBonjour? = null
            val linkDiagnostics = WirelessLinkDiagnostics(appContext, hotspotInfo)
            val receiveDiagnostics = WirelessReceiveDiagnostics(hotspotInfo.interfaceName)
            stallSnapshot = {
                "${linkDiagnostics.snapshot()}\n${receiveDiagnostics.extendedSnapshot()}"
            }
            val diagnostics = WirelessStartupDiagnostics(
                sample = {
                    "${WirelessInterfaceDiagnostics.snapshot(hotspotInfo.interfaceName)}\n" +
                        "${linkDiagnostics.snapshot()} " +
                        "${startedHotspot?.connectionDiagnosticSnapshot() ?: "association=unknown"} " +
                        (startedBonjour?.diagnosticSnapshot() ?: "bonjour=not_started") + "\n" +
                        receiveDiagnostics.extendedSnapshot()
                },
                log = { message -> if (!isStaleWirelessRun(generation)) debugLog(message) },
            )
            wirelessDiagnostics = diagnostics
            onStatus(
                CarPlayStatus.HotspotReady(
                    ssid = hotspotInfo.ssid,
                    band = hotspotInfo.bandLabel,
                    channel = hotspotInfo.channel,
                    bssid = deviceIdentifier,
                    address = hostAddressText,
                    backend = hotspotInfo.backend.label,
                ),
            )
            fun selectDevice(): CarPlayBluetoothDevice? = try {
                val savedAddress = config.wirelessBluetoothDeviceAddress
                val hasSavedDevice = savedAddress != null && BluetoothAdapter.checkBluetoothAddress(savedAddress)
                if (hasSavedDevice || adapter?.isEnabled == true || hybridAdapter.isEnabled()) {
                    selectWirelessBluetoothDevice(adapter, hybridAdapter)
                } else {
                    null
                }
            } catch (error: Exception) {
                debugLog("wireless Bluetooth device selection not available: ${error.javaClass.simpleName}; proceeding with Wi-Fi discovery")
                null
            }

            fun awaitBluetoothPreparation() {
                val preparation = bluetoothPreparation
                if (preparation == null) prepareWirelessBluetooth(generation, adapter, hybridAdapter)
                else awaitStartupTask(preparation)
            }

            // A saved or cached local Bluetooth address lets an already associated iPhone
            // discover the listener while the radio is still powering up.
            val knownHostMac = if (nissanAndroid44Profile) {
                BluetoothAddressResolver.normalize(airPlayConfig.manualBluetoothMac)
                    ?: BluetoothAddressResolver.normalize(airPlayConfig.btMac)
                        ?.takeUnless { it.equals(airPlayConfig.deviceId, ignoreCase = true) }
            } else null
            val selectedBeforeListener: CarPlayBluetoothDevice?
            val hostBluetoothMac: String
            if (knownHostMac != null) {
                selectedBeforeListener = null
                hostBluetoothMac = knownHostMac
            } else {
                onStatus(CarPlayStatus.WaitingForPairedIphone)
                stage = "Bluetooth preparation"
                awaitBluetoothPreparation()
                if (isStaleWirelessRun(generation)) return
                selectedBeforeListener = selectDevice()
                hostBluetoothMac = accessoryBluetoothMac()
            }
            val wirelessAirPlayConfig = airPlayConfig.copy(
                deviceId = deviceIdentifier,
                btMac = hostBluetoothMac,
            )

            onStatus(CarPlayStatus.AttachingNetwork)
            stage = "AirPlay listener startup"
            val service = awaitVpnService()
                ?: throw IOException("Could not bind the CarPlay AirPlay service")
            synchronized(wirelessResourceLock) {
                if (isStaleWirelessRun(generation)) return
                startedHotspot?.validateReady()
                when (
                    val result = service.attachWireless(
                        bindAddress = hostAddress,
                        config = wirelessAirPlayConfig,
                        identity = identity,
                        pairings = pairings,
                        mfi = mfi,
                        listener = wirelessSessionListener(generation, watchdog),
                        listenerIdentity = watchdog.listener,
                        media = media,
                        additionalBindAddresses = hotspotInfo.hostAddresses.filter { it != hostAddress },
                        takePreparedPairVerifyKey = takePreparedPairVerifyKey,
                    )
                ) {
                    is CarPlayVpnService.AttachResult.Started -> Unit
                    CarPlayVpnService.AttachResult.AlreadyStarted ->
                        throw IOException("Wireless AirPlay transport is already attached")
                    is CarPlayVpnService.AttachResult.Failed ->
                        throw IOException(result.message)
                }
            }
            recordStartupStage("airplay-listener-ready")
            val listenerPort = service.boundPort() ?: wirelessAirPlayConfig.port
            val advertisedAirPlayConfig = wirelessAirPlayConfig.copy(port = listenerPort)
            debugLog(
                "wireless AirPlay listener attached bind=$hostAddressText " +
                    "port=$listenerPort" +
                    (if (listenerPort != airPlayConfig.port) " (preferred ${airPlayConfig.port} in use)" else ""),
            )
            if (isStaleWirelessRun(generation)) {
                return
            }

            val wirelessIdentification = Iap2WirelessIdentification(hostBluetoothMac, hotspotInfo.ssid)
            val bootstrapIdentification = config.identification.forWirelessLink(
                Iap2WirelessLinkRole.BLUETOOTH_BOOTSTRAP,
                wirelessIdentification,
            )
            val runtimeIdentification = config.identification.forWirelessLink(
                Iap2WirelessLinkRole.RUNTIME_TUNNEL,
                wirelessIdentification,
            )
            val endpoint = Iap2WirelessCarPlayEndpoint(
                ssid = hotspotInfo.ssid,
                passphrase = hotspotInfo.passphrase,
                channel = hotspotInfo.channel,
                security = hotspotInfo.security,
                ipAddresses = listOf(hostAddressText),
                airPlayPort = listenerPort,
                deviceIdentifier = deviceIdentifier,
                publicKey = identity.publicKeyHex,
                sourceVersion = airPlayConfig.sourceVersion,
                accessPointBssid = hotspotInfo.accessPointBssid,
            )
            wirelessRuntimeIdentification = runtimeIdentification
            wirelessAirPlayEndpoint = endpoint
            debugLog(
                "wireless endpoint addressCount=${endpoint.ipAddresses.size} " +
                    "family=${if (hostAddress is Inet6Address) "IPv6" else "IPv4"} " +
                    "port=${endpoint.airPlayPort} channel=${endpoint.channel} security=${endpoint.security}",
            )
            media.setIapTunnelHandler(::startWirelessTunnelControl)

            stage = "Bonjour discovery startup"
            val bonjourClient = CarPlayBonjour(
                context = appContext,
                config = advertisedAirPlayConfig,
                identity = identity,
                advertisedHost = hostAddress.hostAddress,
                // Bind discovery and its connect probe to the same AP/address family as AirPlay.
                // The car hotspot previously used system NSD, which could resolve another interface
                // or IPv6 while the listener/probe was bound to the AP's IPv4 address.
                useInterfaceMdns = Build.VERSION.SDK_INT > Build.VERSION_CODES.P,
                onEvent = { event -> debugLog("wireless bonjour: ${event.diagnosticSummary()}") },
                // Ported from dagou888/DiPlay-UIS8141E@9741cac: some Android 8.1
                // head units are much more reliable when the Personal Hotspot session
                // stays on one IPv4 interface; don't let JmDNS create an IPv6
                // responder on a second address family during the CarPlay handoff.
                additionalAddresses = hotspotInfo.hostAddresses.filter {
                    it != hostAddress && (
                        Build.VERSION.SDK_INT > Build.VERSION_CODES.P ||
                            hotspotInfo.backend != WirelessHotspotBackend.EXISTING_WIFI ||
                            it is java.net.Inet4Address
                        )
                },
            )
            synchronized(wirelessResourceLock) {
                if (isStaleWirelessRun(generation)) return
                bonjour = bonjourClient
                startedHotspot?.validateReady()
                bonjourClient.start()
            }
            startedBonjour = bonjourClient
            diagnostics.start()
            debugLog("wireless Bonjour services started mode=interface iface=${hotspotInfo.interfaceName ?: "unknown"}")
            recordStartupStage("bonjour-ready")
            if (isStaleWirelessRun(generation)) {
                return
            }

            val device = if (knownHostMac != null) {
                if (activeSession != null || wirelessActiveReported.get()) return
                onStatus(CarPlayStatus.WaitingForPairedIphone)
                stage = "Bluetooth device selection"
                awaitBluetoothPreparation()
                if (isStaleWirelessRun(generation) || activeSession != null || wirelessActiveReported.get()) return
                selectDevice()
            } else selectedBeforeListener
            debugLog("wireless selected Bluetooth target targetAddress=${device?.address ?: "none"} localBt=$hostBluetoothMac")

            if (device != null) {
                onStatus(CarPlayStatus.ConnectingBluetooth)
                stage = "Bluetooth RFCOMM connection"
                debugLog(
                    "wireless RFCOMM connecting address=${device.address} " +
                        "uuid=$IAP2_IPHONE_UUID",
                )
                logBluetoothConnectionSnapshot(device, "before-connect")
                val bluetoothStarted = System.nanoTime()

                var stream: BlockingDuplexByteStream? = null
                var connectError: Throwable? = null
                val connectDeadline = System.currentTimeMillis() + 20000L

                while (stream == null && System.currentTimeMillis() < connectDeadline && !isStaleWirelessRun(generation)) {
                    if (activeSession != null || wirelessActiveReported.get()) {
                        debugLog("AirPlay session active over Wi-Fi; continuing without Bluetooth bootstrap")
                        break
                    }
                    try {
                        stream = hybridAdapter.openRfcommStream(device.address, IAP2_IPHONE_UUID)
                        bluetoothStream = stream
                        val elapsed = elapsedMillis(bluetoothStarted)
                        connectionDiagnostic("Bluetooth connect completed elapsedMs=$elapsed")
                        recordStartupStage("rfcomm-connected")
                        debugLog("wireless RFCOMM connected address=${device.address}")
                        break
                    } catch (e: Throwable) {
                        connectError = e
                        val elapsed = elapsedMillis(bluetoothStarted)
                        connectionDiagnostic(
                            "Bluetooth connect attempt failed elapsedMs=$elapsed " +
                                "failureClass=${diagnosticFailureClass(e)}",
                        )
                        logBluetoothConnectionSnapshot(device, "after-failure")
                        if (activeSession != null || wirelessActiveReported.get()) {
                            break
                        }
                        try {
                            Thread.sleep(1500L)
                        } catch (_: InterruptedException) {
                            break
                        }
                    }
                }

                if (isStaleWirelessRun(generation)) {
                    closeWirelessStack(generation = generation)
                    return
                }

                if (stream == null) {
                    if (activeSession != null || wirelessActiveReported.get()) {
                        onStatus(CarPlayStatus.WirelessActive)
                        return
                    }
                    throw (connectError ?: IOException("Failed to connect Bluetooth RFCOMM to ${device.address}"))
                }
                val channel = Iap2Session.openWireless(
                    stream,
                    traceContext = "wireless-rfcomm",
                    onTrace = ::debugLog,
                    onArtwork = artworkReceiver,
                )
                synchronized(wirelessResourceLock) {
                    if (isStaleWirelessRun(generation)) {
                        channel.close()
                        return
                    }
                    csm = channel
                }
                debugLog("wireless iAP2 CSM channel opened over RFCOMM")
                if (isStaleWirelessRun(generation)) {
                    return
                }

                onStatus(CarPlayStatus.RunningWireless)
                debugLog(
                    "wireless Bluetooth iAP2 bootstrap starting " +
                        "location=false vehicleStatus=false",
                )
                startedHotspot?.validateReady()
                val result = Iap2WirelessControlClient(
                    session = channel,
                    mfi = Iap2MfiAuthenticationClient(mfi),
                    includeArtwork = includeNowPlayingArtwork,
                ).run(
                    identification = bootstrapIdentification,
                    endpoint = endpoint,
                    timeoutMillis = controlLoopTimeoutMillis(),
                    keepAliveAfterDeadline = { keepBluetoothControlAlive(generation) },
                    beforeStartSession = { startedHotspot?.validateReady() },
                    onStartSessionSent = {
                        recordStartupStage("start-session-sent", it.sentAtNanos)
                        watchdog.startSessionSent(it.sentAtNanos)
                    },
                    startOnWirelessAvailability = nissanAndroid44Profile,
                    airPlayConnectionPending = { vpnService?.hasAirPlaySessions() == true },
                    onIncoming = ::onRouteFrame,
                    onProgress = { message ->
                        diagnostics.controlProgress(message)
                        recordIap2StartupStage(message)
                        debugLog(message)
                    },
                )
                if (isStaleWirelessRun(generation)) {
                    return
                }
                when (result.terminal) {
                    Iap2WirelessControlTerminal.CHANNEL_CLOSED -> {
                        debugLog(
                            "wireless RFCOMM EOF: iap2State=${result.stage} " +
                                "wirelessCarPlayAvailable=${result.wirelessCarPlayAvailableSeen} " +
                                "transportIdentifier=${result.transportNotificationSeen} " +
                                "carPlayStartSessions=${result.carPlayStartSessionsSent} " +
                                "postTransportConfigs=${result.postTransportWiFiConfigurationsSent} " +
                                "handoffRequested=${wirelessHandoffRequested.get()} " +
                                "tunnelReady=${wirelessTunnelReady.get()} " +
                                "wirelessActive=${wirelessActiveReported.get()}",
                        )
                        if (!wirelessActiveReported.get()) {
                            val handoffInProgress = isWirelessHandoffInProgress(
                                handoffRequested = wirelessHandoffRequested.get(),
                                tunnelActive = wirelessTunnelChannel != null,
                                sessionActive = activeSession != null,
                                startSessionSent = result.carPlayStartSessionsSent > 0,
                            )
                            if (!handoffInProgress) {
                                throw IOException(
                                    "Wireless CarPlay control channel closed before tunnel iAP2 ready",
                                )
                            }
                            if (result.carPlayStartSessionsSent > 0 && !wirelessHandoffRequested.get()) {
                                armWirelessHandoffWatchdog(generation)
                            }
                            debugLog(
                                "wireless Bluetooth bootstrap closed during handoff; " +
                                    "keeping the Wi-Fi AirPlay tunnel alive",
                            )
                        }
                    }
                    Iap2WirelessControlTerminal.TIMED_OUT -> {
                        debugLog("wireless RFCOMM timeout: iap2State=${result.stage} " +
                            "wirelessCarPlayAvailable=${result.wirelessCarPlayAvailableSeen} " +
                            "transportIdentifier=${result.transportNotificationSeen} " +
                            "carPlayStartSessions=${result.carPlayStartSessionsSent} " +
                            "handoffRequested=${wirelessHandoffRequested.get()} " +
                            "tunnelReady=${wirelessTunnelReady.get()} " +
                            "sessionActive=${activeSession != null} " +
                            "wirelessActive=${wirelessActiveReported.get()}")
                        if (!wirelessActiveReported.get() && activeSession == null) {
                            throw IOException("Wireless CarPlay bootstrap timed out at ${result.stage}")
                        }
                    }
                }
            } else {
                debugLog("wireless Bluetooth bootstrap unavailable; waiting for AirPlay connection over Wi-Fi")
                val wifiWaitDeadline = System.currentTimeMillis() + 60000L
                while (activeSession == null && !wirelessActiveReported.get() && System.currentTimeMillis() < wifiWaitDeadline && !isStaleWirelessRun(generation)) {
                    try {
                        Thread.sleep(500L)
                    } catch (_: InterruptedException) {
                        break
                    }
                }
                if (isStaleWirelessRun(generation)) {
                    closeWirelessStack(generation = generation)
                    return
                }
                if (activeSession != null || wirelessActiveReported.get()) {
                    debugLog("AirPlay session active over Wi-Fi without Bluetooth bootstrap")
                    onStatus(CarPlayStatus.WirelessActive)
                    return
                }
                throw IOException("Timed out waiting for iPhone to connect over Wi-Fi hotspot")
            }
        } catch (error: Throwable) {
            if (isStaleWirelessRun(generation)) {
                return
            }
            if (wirelessActiveReported.get() && error !is Error) {
                debugLog("wireless RFCOMM control ended after tunnel handoff: ${error.message}")
            } else {
                debugLog("wireless bring-up failed", error)
                if (error is Error) throw error
                fail(error, generation)
                closeWirelessStack(generation = generation)
            }
        } finally {
            bluetoothPreparation?.cancel(true)
        }
    }

    private fun prepareWirelessBluetooth(
        generation: Int,
        adapter: BluetoothAdapter?,
        hybridAdapter: HybridBluetoothAdapter,
    ) {
        if (isStaleWirelessRun(generation)) return
        if (nissanAndroid44Profile) {
            // The Nissan Android adapter may be absent when the OEM radio is available.
            if (!hybridAdapter.isEnabled() && !isStaleWirelessRun(generation)) {
                val requested = hybridAdapter.enable()
                debugLog("Nissan Bluetooth startup power-on requested=$requested backend=${hybridAdapter.getAdapterName()}")
                val waitMillis = if (automaticWirelessLaunch) AUTO_BLUETOOTH_READY_MILLIS else BLUETOOTH_READY_MILLIS
                val deadline = SystemClock.elapsedRealtime() + waitMillis
                while (!isStaleWirelessRun(generation) && activeSession == null &&
                    !hybridAdapter.isEnabled() && SystemClock.elapsedRealtime() < deadline) {
                    Thread.sleep(BLUETOOTH_STARTUP_POLL_MILLIS)
                }
            }
            val enabled = hybridAdapter.isEnabled()
            debugLog("Nissan Bluetooth startup enabled=$enabled")
            if (enabled && !isStaleWirelessRun(generation)) recordStartupStage("bluetooth-ready")
        } else if (adapter != null) {
            if (!adapter.isEnabled) {
                runCatching { adapter.enable() }
                val deadline = SystemClock.elapsedRealtime() + BLUETOOTH_READY_MILLIS
                while (!isStaleWirelessRun(generation) && !adapter.isEnabled &&
                    SystemClock.elapsedRealtime() < deadline) {
                    Thread.sleep(BLUETOOTH_STARTUP_POLL_MILLIS)
                }
            }
            if (adapter.isEnabled && !isStaleWirelessRun(generation)) recordStartupStage("bluetooth-ready")
        }
    }

    private fun startWirelessTunnelControl(stream: BlockingDuplexByteStream): Boolean {
        if (closed || config.transport != CarPlayTransport.WIRELESS) return false
        val identification = wirelessRuntimeIdentification ?: return false
        val endpoint = wirelessAirPlayEndpoint ?: return false
        val mfi = mfiSession?.client ?: return false
        debugLog("wireless type-130 tunnel data stream accepted")
        val channel = try {
            Iap2Session.openTunnel(
                stream,
                traceContext = "wireless-tunnel",
                onTrace = ::debugLog,
                onArtwork = artworkReceiver,
            )
        } catch (error: Throwable) {
            debugLog("Could not open the tunneled iAP2 link", error)
            return false
        }
        wirelessTunnelChannel = channel
        val generation = wirelessGeneration.get()
        debugLog(
            "wireless iAP2 runtime tunnel control starting " +
                "location=${identification.locationInformationEnabled} " +
                "vehicleStatus=${identification.vehicleStatusEnabled}",
        )
        return try {
            tunnelExecutor.execute {
                try {
                    val result = Iap2WirelessControlClient(
                        session = channel,
                        mfi = Iap2MfiAuthenticationClient(mfi),
                        includeArtwork = includeNowPlayingArtwork,
                    ).run(
                        identification = identification,
                        endpoint = endpoint,
                        timeoutMillis = Iap2WirelessControlClient.NO_TIMEOUT_MILLIS,
                        locationProvider = locationProvider,
                        vehicleStatusProvider = vehicleStatusProvider,
                        onReady = {
                            onWirelessTunnelReady(generation)
                        },
                        onIncoming = ::onRouteFrame,
                        onProgress = { message -> debugLog("iAP tunnel $message") },
                    )
                    if (closed || generation != wirelessGeneration.get()) return@execute
                    when (result.terminal) {
                        Iap2WirelessControlTerminal.TIMED_OUT ->
                            onStatus(CarPlayStatus.ControlEnded)
                        Iap2WirelessControlTerminal.CHANNEL_CLOSED ->
                            onStatus(CarPlayStatus.Failed("Wireless iAP2 tunnel closed"))
                    }
                } catch (error: Throwable) {
                    if (!closed && generation == wirelessGeneration.get()) {
                        debugLog("tunneled iAP2 control failed", error)
                        onStatus(
                            CarPlayStatus.Failed(
                                error.message ?: error.javaClass.simpleName,
                            ),
                        )
                    }
                } finally {
                    if (wirelessTunnelChannel === channel) wirelessTunnelChannel = null
                }
            }
            true
        } catch (error: Throwable) {
            if (wirelessTunnelChannel === channel) wirelessTunnelChannel = null
            closeBestEffort("tunneled iAP2 link") { channel.close() }
            debugLog("iAP2 tunnel executor rejected the link", error)
            false
        }
    }

    private fun wirelessSessionListener(generation: Int, watchdog: FirstTcpWatchdog): AirPlaySessionListener =
        object : AirPlaySessionListener by sessionListener {
            private var reportedFrameSession: AirPlaySession? = null

            override fun onTcpAccepted(event: AirPlayTcpAccepted) {
                if (isStaleWirelessRun(generation)) return
                if (watchdog.accepted(event)) {
                    recordStartupStage("first-airplay-tcp", event.acceptedAtNanos)
                    wirelessDiagnostics?.connectionAccepted()
                }
            }

            override fun onTransportError(message: String) {
                if (isStaleWirelessRun(generation)) return
                watchdog.terminate()
                sessionListener.onTransportError(message)
            }

            override fun onSessionActive(session: AirPlaySession) {
                if (isStaleWirelessRun(generation) || !watchdog.sessionEstablished()) return
                wirelessDiagnostics?.let {
                    it.sessionActive()
                    it.close()
                }
                wirelessConnectionProof.activate(generation, session)
                // Keep wirelessActiveReported false until maybeCompleteWirelessHandoff() closes
                // the Bluetooth bootstrap after the tunneled iAP2 channel is ready.
                sessionListener.onSessionActive(session)
            }

            override fun onSessionEnded(session: AirPlaySession) {
                if (isStaleWirelessRun(generation)) return
                wirelessConnectionProof.end(generation, session)
                sessionListener.onSessionEnded(session)
            }

            override fun onAudioStreamAccepted(session: AirPlaySession, type: Int) {
                if (isStaleWirelessRun(generation)) return
                sessionListener.onAudioStreamAccepted(session, type)
            }

            override fun onVideoFrameRendered(session: AirPlaySession) {
                if (isStaleWirelessRun(generation) || activeSession !== session) return
                if (!watchdog.sessionEstablished()) return
                wirelessConnectionProof.rendered(generation, session)
                maybeCloseNissanBluetoothForCarPlayAudio(generation)
                val firstFrame = synchronized(this) {
                    if (reportedFrameSession === session) false else {
                        reportedFrameSession = session
                        true
                    }
                }
                if (firstFrame) sessionListener.onVideoFrameRendered(session)
            }

            override fun onDebugLog(message: String) {
                if (isStaleWirelessRun(generation)) return
                sessionListener.onDebugLog(message)
            }

        }

    private fun onWirelessTunnelReady(generation: Int) {
        synchronized(wirelessResourceLock) {
            if (closed || phase != Phase.WIRELESS || generation != wirelessGeneration.get() ||
                wirelessFailureReported.get()) return
            wirelessTunnelReady.set(true)
        }
        wirelessConnectionProof.authenticated(generation)
        debugLog("wireless iAP2 tunnel ready; handoffRequested=${wirelessHandoffRequested.get()}")
        maybeCompleteWirelessHandoff()
    }

    /** One owner releases Bluetooth, including when a rendered-video fallback gains a tunnel later. */
    private fun maybeCompleteWirelessHandoff() {
        val generation = synchronized(wirelessResourceLock) {
            if (closed || phase != Phase.WIRELESS || wirelessFailureReported.get() ||
                !wirelessHandoffRequested.get() || !wirelessTunnelReady.get()) return
            val firstHandoff = wirelessActiveReported.compareAndSet(false, true)
            val promotesFallback = wirelessHandoffFellBack.compareAndSet(true, false)
            if (!firstHandoff && !promotesFallback) return
            wirelessGeneration.get()
        }
        Thread(
            {
                synchronized(wirelessResourceLock) {
                    // A queued completion must not close a replacement generation's bootstrap.
                    if (closed || phase != Phase.WIRELESS || generation != wirelessGeneration.get() ||
                        wirelessFailureReported.get() || !wirelessTunnelReady.get()) return@Thread
                    debugLog("wireless handoff ready; closing Bluetooth bootstrap transport")
                    // The authenticated iAP tunnel can now carry control. Start the OEM radio
                    // shutdown while RFCOMM teardown runs; disable() itself may take seconds.
                    maybeCloseNissanBluetoothForCarPlayAudio(generation)
                    closeBluetoothBootstrapTransport()
                    wirelessBootstrapReleased.set(true)
                    onStatus(CarPlayStatus.WirelessActive, generation)
                }
                maybeCloseNissanBluetoothForCarPlayAudio(generation)
            },
            "xcertplay-wireless-handoff",
        ).apply {
            isDaemon = true
            start()
        }
    }

    /** Start power-off once tunneled iAP is authenticated and handoff has begun. */
    private fun maybeCloseNissanBluetoothForCarPlayAudio(generation: Int) {
        if (!nissanCarPlayAudioMode || isStaleWirelessRun(generation) ||
            !wirelessActiveReported.get() || !wirelessHandoffRequested.get() ||
            !wirelessTunnelReady.get() || activeSession == null ||
            !wirelessBluetoothPowerOffRequested.compareAndSet(false, true)) return
        Thread({
            if (isStaleWirelessRun(generation)) return@Thread
            runCatching {
                val adapter = CarPlayBluetoothManager.get(appContext)
                val before = adapter.isEnabled()
                if (isStaleWirelessRun(generation)) return@runCatching
                val requested = adapter.disable()
                val after = adapter.isEnabled()
                if (!isStaleWirelessRun(generation)) {
                    debugLog(
                        "Nissan CarPlay audio Bluetooth power-off after tunnel ready " +
                            "before=$before requested=$requested after=$after backend=${adapter.getAdapterName()}",
                    )
                }
            }.onFailure { error ->
                if (!isStaleWirelessRun(generation)) debugLog("Nissan Bluetooth power-off failed", error)
            }
        }, "diplay-nissan-bluetooth-handoff").apply { isDaemon = true; start() }
    }

    private fun keepBluetoothControlAlive(generation: Int): Boolean = synchronized(wirelessResourceLock) {
        !closed && phase == Phase.WIRELESS && generation == wirelessGeneration.get() &&
            !wirelessFailureReported.get() && activeSession != null &&
            wirelessConnectionProof.hasRenderedFrame(generation)
    }

    private fun armWirelessHandoffWatchdog(generation: Int) {
        mainHandler.postDelayed(
            {
                if (
                    closed ||
                    phase != Phase.WIRELESS ||
                    generation != wirelessGeneration.get() ||
                    !wirelessHandoffRequested.get() ||
                    wirelessActiveReported.get()
                ) {
                    return@postDelayed
                }
                debugLog("wireless handoff timed out waiting for tunnel iAP2 readiness")
                Thread(
                    { handleWirelessHandoffTimeout(generation) },
                    "xcertplay-wireless-handoff-timeout",
                ).apply {
                    isDaemon = true
                    start()
                }
            },
            WIRELESS_HANDOFF_TIMEOUT_MILLIS,
        )
    }

    private fun handleWirelessHandoffTimeout(generation: Int) = synchronized(wirelessResourceLock) {
        if (closed || phase != Phase.WIRELESS || generation != wirelessGeneration.get() || wirelessFailureReported.get() ||
            !wirelessHandoffRequested.get() || wirelessActiveReported.get() || wirelessTunnelReady.get()) {
            return@synchronized
        }
        // Session establishment alone also occurs on black-screen failures. Only a rendered
        // frame proves that projection is usable when the optional tunneled control is absent.
        if (activeSession != null && wirelessConnectionProof.hasRenderedFrame(generation)) {
            if (!wirelessActiveReported.compareAndSet(false, true)) return@synchronized
            wirelessHandoffFellBack.set(true)
            // The Bluetooth link is the only iAP2 channel here. Closing it would stop NowPlaying,
            // route guidance and call updates for the rest of the session, so keep it until the
            // tunnel really takes over (see maybeCompleteWirelessHandoff).
            debugLog("wireless handoff fallback after rendered video; tunnel iAP2 unavailable; " +
                "preserving AirPlay and keeping the Bluetooth bootstrap for iAP2 control")
            onStatus(CarPlayStatus.WirelessActiveFallback, generation)
        } else {
            closeWirelessStack(generation = generation)
            fail(IOException("Wireless CarPlay handoff timed out waiting for tunnel iAP2"), generation)
        }
    }

    private fun closeBluetoothBootstrapTransport() {
        val activeCsm = csm
        csm = null
        if (activeCsm != null) closeBestEffort("wireless CSM") { activeCsm.close() }

        val activeStream = bluetoothStream
        bluetoothStream = null
        if (activeStream != null) closeBestEffort("wireless RFCOMM stream") { activeStream.close() }

        val activeSocket = bluetoothSocket
        bluetoothSocket = null
        if (activeSocket != null) closeBestEffort("wireless Bluetooth socket") { activeSocket.close() }
    }

    private fun startIphone() {
        diagnosticRun.incrementAndGet()
        availabilityPollGeneration.incrementAndGet()
        phase = Phase.IPHONE
        reenumerationAttempts = 0
        onStatus(CarPlayStatus.DiscoveringIphone)
        checkIphoneAvailability()
    }

    private fun checkIphoneAvailability() {
        if (closed || phase != Phase.IPHONE) return
        val device = iphoneHost.discover().firstOrNull()
        if (device == null) {
            onStatus(CarPlayStatus.WaitingForIphone)
            logVisibleUsbDevicesThrottled()
            scheduleAvailabilityPoll(Phase.IPHONE, ::checkIphoneAvailability)
        } else {
            recordStartupStage("usb-device-present")
            debugLog(
                "wired iPhone discovered vid=0x${device.vendorId.toString(16)} " +
                    "pid=0x${device.productId.toString(16)}",
            )
            availabilityPollGeneration.incrementAndGet()
            requestIphonePermission(device)
        }
    }

    /** Records VID/PID while waiting so diagnostics distinguish enumeration from filtering. */
    private fun logVisibleUsbDevicesThrottled() {
        val now = SystemClock.elapsedRealtime()
        if (now - lastNoIphoneDevicesLogNanos < NO_IPHONE_DEVICES_LOG_INTERVAL_MILLIS) return
        lastNoIphoneDevicesLogNanos = now
        val summary = runCatching {
            usbManager?.deviceList?.values?.joinToString(" | ") {
                "vid=0x${it.vendorId.toString(16)} pid=0x${it.productId.toString(16)}"
            }.orEmpty()
        }.getOrDefault("<unavailable>")
        debugLog("wired waiting for iPhone; visible USB devices: [$summary]")
    }

    private fun requestIphonePermission(device: UsbDevice) {
        mainHandler.post { doRequestIphonePermission(device) }
    }

    private fun doRequestIphonePermission(device: UsbDevice) {
        if (closed) return
        try {
            when (val request = iphoneHost.requestPermission(device)) {
                is IphoneUsbHost.PermissionRequest.AlreadyGranted -> {
                    debugLog("wired iPhone USB permission already granted")
                    permissionGrant.set(false)
                    onIphonePermission(IphoneUsbHost.PermissionResult.Granted(request.device))
                }
                is IphoneUsbHost.PermissionRequest.Requested -> {
                    debugLog("wired iPhone USB permission requested")
                    permissionGrant.set(false)
                    onStatus(CarPlayStatus.RequestingIphonePermission)
                    pollIphonePermission(device)
                }
            }
        } catch (error: Throwable) {
            fail(error)
        }
    }

    private fun onIphonePermission(result: IphoneUsbHost.PermissionResult) {
        try {
            when (result) {
                is IphoneUsbHost.PermissionResult.Granted -> {
                    // The system broadcast and the polling fallback can both observe the grant.
                    if (!permissionGrant.compareAndSet(false, true)) return
                    recordStartupStage(
                        if (phase == Phase.REENUMERATION) "usb-reenumerated" else "usb-permission-granted",
                    )
                    debugLog("wired iPhone USB permission granted")
                    permissionPollGeneration++
                    when (phase) {
                        Phase.REENUMERATION, Phase.IPHONE -> {
                            if (phase == Phase.IPHONE && forcedUsbReenumerationPending.compareAndSet(true, false)) {
                                connectionDiagnostic("USB recovery action=force-reenumeration reason=no-airplay-tcp")
                                beginReenumeration(result.device)
                                return
                            }
                            if (realSdkInt() < Build.VERSION_CODES.LOLLIPOP) {
                                val attempts = reenumerationAttempts
                                val permissionGeneration = permissionPollGeneration
                                iphoneHost.inspectCarPlayConfigurationAsync(result.device, executor) { configuration ->
                                    mainHandler.post {
                                        try {
                                            if (!closed && reenumerationAttempts == attempts &&
                                                permissionPollGeneration == permissionGeneration &&
                                                (phase == Phase.REENUMERATION || phase == Phase.IPHONE)) {
                                                useIphoneConfiguration(result.device, configuration)
                                            }
                                        } catch (error: Throwable) {
                                            fail(error)
                                        }
                                    }
                                }
                                return
                            }
                            val configuration = runCatching { IphoneCarPlayConfiguration.find(result.device) }.getOrNull()
                            connectionDiagnostic(
                                "USB configuration ready=${configuration != null} " +
                                    "configurationId=${configuration?.id ?: "none"} " +
                                    "reenumerationAttempts=$reenumerationAttempts " +
                                    "action=${when {
                                        configuration != null -> "reuse-descriptors"
                                        reenumerationAttempts < MAXIMUM_REENUMERATION_ATTEMPTS -> "request-transition"
                                        else -> "reject-missing-configuration"
                                    }}",
                            )
                            if (configuration != null) {
                                openDataPaths(result.device)
                            } else if (reenumerationAttempts < MAXIMUM_REENUMERATION_ATTEMPTS) {
                                beginReenumeration(result.device)
                            } else {
                                fail(
                                    IphoneUsbException.Protocol(
                                        "iPhone did not expose a complete CarPlay USB configuration",
                                    ),
                                )
                            }
                        }
                        else -> Unit
                    }
                }
                is IphoneUsbHost.PermissionResult.Denied -> {
                    if (phase != Phase.IPHONE && phase != Phase.REENUMERATION) {
                        connectionDiagnostic("Ignoring stale USB permission denial while phase=$phase")
                        return
                    }
                    val currentGranted = runCatching { requireUsbManager().hasPermission(result.device) }.getOrDefault(false) ||
                        runCatching { iphoneHost.discover().any { requireUsbManager().hasPermission(it) } }.getOrDefault(false)
                    if (currentGranted) {
                        connectionDiagnostic("Ignoring USB permission denial because UsbManager reports granted for matching iPhone")
                        return
                    }
                    if (permissionGrant.get()) {
                        connectionDiagnostic("Ignoring USB permission denial because permission was already granted")
                        return
                    }
                    permissionGrant.set(true)
                    onStatus(CarPlayStatus.Failed("iPhone USB permission was denied"))
                }
            }
        } catch (error: Throwable) {
            fail(error)
        }
    }

    /** Some Android builds grant the dialog without delivering the permission broadcast. */
    private fun pollIphonePermission(device: UsbDevice) {
        val generation = ++permissionPollGeneration
        val deadlineNanos = System.nanoTime() + PERMISSION_POLL_TIMEOUT_MILLIS * 1_000_000L
        val check = object : Runnable {
            override fun run() {
                try {
                    if (closed || generation != permissionPollGeneration) return
                    val hasPerm = runCatching { requireUsbManager().hasPermission(device) }.getOrDefault(false)
                    if (hasPerm) {
                        onIphonePermission(IphoneUsbHost.PermissionResult.Granted(device))
                        return
                    }
                    if (System.nanoTime() >= deadlineNanos) {
                        if (permissionGrant.compareAndSet(false, true)) {
                            onStatus(
                                CarPlayStatus.Failed(
                                    "iPhone USB permission was not granted; tap Reconnect iPhone to retry",
                                ),
                            )
                        }
                        return
                    }
                    mainHandler.postDelayed(this, PERMISSION_POLL_INTERVAL_MILLIS)
                } catch (error: Throwable) {
                    fail(error)
                }
            }
        }
        mainHandler.postDelayed(check, PERMISSION_POLL_INTERVAL_MILLIS)
    }

    private fun beginReenumeration(device: UsbDevice) {
        phase = Phase.REENUMERATION
        reenumerationAttempts += 1
        val generation = availabilityPollGeneration.incrementAndGet()
        recordStartupStage("usb-reenumeration-requested")
        connectionDiagnostic("USB transition requested count=$reenumerationAttempts")
        onStatus(CarPlayStatus.SelectingConfiguration)
        iphoneHost.requestCarPlayReenumerationAsync(device, executor) { transition ->
            when (transition) {
                IphoneUsbHost.TransitionResult.ReenumerationRequested -> {
                    if (closed || phase != Phase.REENUMERATION || generation != availabilityPollGeneration.get()) return@requestCarPlayReenumerationAsync
                    onStatus(CarPlayStatus.WaitingForReenumeration)
                    pollReenumeration(device)
                }
                is IphoneUsbHost.TransitionResult.Failed -> fail(transition.error)
            }
        }
    }

    private fun useIphoneConfiguration(device: UsbDevice, configuration: com.shilapi.xcertplay.transport.CarPlayUsbConfiguration?) {
        connectionDiagnostic("USB descriptor inspection sdk=${Build.VERSION.SDK_INT} " +
            "configuration=${configuration?.id ?: "none"} transitions=$reenumerationAttempts")
        if (configuration != null) openDataPaths(device)
        else if (reenumerationAttempts < MAXIMUM_REENUMERATION_ATTEMPTS) beginReenumeration(device)
        else fail(IphoneUsbException.Protocol("iPhone did not expose a complete CarPlay USB configuration"))
    }

    /** Old vendor USB services sometimes omit ATTACHED after the phone switches configuration. */
    private fun pollReenumeration(previous: UsbDevice) {
        val generation = availabilityPollGeneration.incrementAndGet()
        val started = System.nanoTime()
        val poll = object : Runnable {
            override fun run() {
                try {
                    if (closed || phase != Phase.REENUMERATION || generation != availabilityPollGeneration.get()) return
                    val elapsed = (System.nanoTime() - started) / 1_000_000
                    val found = runCatching { iphoneHost.discover().firstOrNull() }.getOrNull()
                    if (found != null && (found.deviceName != previous.deviceName || elapsed >= 2500)) {
                        availabilityPollGeneration.incrementAndGet()
                        connectionDiagnostic("USB transition polling found device after ${elapsed}ms")
                        requestIphonePermission(found)
                        return
                    }
                    if (elapsed >= 30000) {
                        fail(IphoneUsbException.DeviceUnavailable("iPhone USB re-enumeration timed out after 30 seconds"))
                        return
                    }
                    mainHandler.postDelayed(this, 500)
                } catch (error: Throwable) {
                    fail(error)
                }
            }
        }
        mainHandler.postDelayed(poll, 500)
    }

    private fun onIphoneAttached(device: UsbDevice) {
        when (phase) {
            Phase.REENUMERATION, Phase.IPHONE -> {
                recordStartupStage("usb-device-present")
                availabilityPollGeneration.incrementAndGet()
                requestIphonePermission(device)
            }
            else -> Unit
        }
    }

    private fun onIphoneDetached(device: UsbDevice) {
        if (closed || config.transport != CarPlayTransport.WIRED ||
            (phase != Phase.IPHONE && phase != Phase.DATAPATHS && phase != Phase.CONTROL)) return
        val reason = "iPhone USB detached vid=0x${device.vendorId.toString(16)} " +
            "pid=0x${device.productId.toString(16)}"
        connectionDiagnostic("wired-loss signal=usb-detached")
        connectionDiagnostic("$reason; ending wired CarPlay session")
        sampleMemoryAsync("wired-usb-detached")
        uiListener?.onUsbDeviceDisconnected(reason)
    }

    private fun scheduleAvailabilityPoll(phase: Phase, check: () -> Unit) {
        val generation = availabilityPollGeneration.get()
        mainHandler.postDelayed(
            {
                if (
                    !closed &&
                    this.phase == phase &&
                    generation == availabilityPollGeneration.get()
                ) {
                    check()
                }
            },
            DEVICE_AVAILABILITY_POLL_INTERVAL_MILLIS,
        )
    }

    private fun openDataPaths(device: UsbDevice) {
        phase = Phase.DATAPATHS
        availabilityPollGeneration.incrementAndGet()
        debugLog("wired opening iPhone USB data paths")
        onStatus(CarPlayStatus.SelectingConfiguration)
        onStatus(CarPlayStatus.OpeningDataPaths)
        iphoneHost.openIap2UsbSessionAsync(device, executor) { result ->
            when (result) {
                is IphoneUsbHost.Iap2SessionResult.Connected -> {
                    try {
                        val ncm = openNcm(device, result.session)
                        recordStartupStage("usb-data-paths-ready")
                        runStack(device, result.session, ncm)
                    } catch (error: Throwable) {
                        result.session.close()
                        fail(error)
                    }
                }
                is IphoneUsbHost.Iap2SessionResult.Failed -> fail(result.error)
            }
        }
    }

    private fun openNcm(device: UsbDevice, usbSession: Iap2UsbSession): NcmUsbBridge {
        val configuration = usbSession.carPlayConfiguration ?: IphoneCarPlayConfiguration.find(device)
            ?: throw IphoneUsbException.Protocol(
                "iPhone exposes no CarPlay configuration for NCM",
            )
        val function = NcmFunctionDiscovery.find(configuration)
            ?: throw IphoneUsbException.Protocol("iPhone configuration does not expose an NCM function")
        debugLog(
            "ncm config=${configuration.id} control=${function.control.id}/${IphoneCarPlayConfiguration.alternateSetting(function.control)}" +
                " data=${function.data.id}/${IphoneCarPlayConfiguration.alternateSetting(function.data)}" +
                " status=${function.statusIn?.address?.let { "0x${it.toString(16)}" } ?: "none"}" +
                " in=0x${function.bulkIn.address.toString(16)} out=0x${function.bulkOut.address.toString(16)}",
        )
        // Keep USBMUX and NCM on the same authorized usbfs fd. Several Android 7/T3
        // kernels reject interface claims made through a second openDevice() fd even
        // though the CarPlay configuration is active; usbfs then reports ENOENT.
        val sharedConnection = usbSession.retainConnectionForNcm()
        debugLog("ncm sharing USBMUX UsbDeviceConnection")
        return NcmUsbBridge.open(
            sharedConnection = sharedConnection,
            function = function,
            expectedConfiguration = configuration.id,
            vendorId = device.vendorId,
            useAsyncRead = realSdkInt() >= ASYNC_USB_READ_MIN_SDK,
            onDiagnostic = ::connectionDiagnostic,
        )
    }

    private fun runStack(device: UsbDevice, usbSession: Iap2UsbSession, ncm: NcmUsbBridge) {
        phase = Phase.CONTROL
        wiredTcpArrived.set(false)
        var ncmOwnedLocally = true
        var preparedNetwork: FutureTask<Iap2WiredCarPlayEndpoint>? = null
        try {
            if (closed) return
            val mux = Iap2UsbMuxHost.open(usbSession, onDiagnostic = ::connectionDiagnostic)
            this.mux = mux
            debugLog("wired USBMUX host opened")
            onStatus(CarPlayStatus.Pairing)
            val pairingClient = LockdownPairingClient(mux)
            val savedPairRecord = loadPairRecord()
            var pairRecord = savedPairRecord ?: pairNewRecord(pairingClient)
            debugLog(
                if (savedPairRecord != null) {
                    "wired using saved Lockdown pair record"
                } else {
                    "wired created a new Lockdown pair record"
                },
            )
            onStatus(CarPlayStatus.ConnectingControl)
            val carKitClient = LockdownCarKitClient(mux)
            // Keep the lab-only syslog relay disabled in production builds. Opening an additional
            // USBMUX service on legacy head units increases USB-host concurrency during bring-up.
            if (ENABLE_PHONE_DIAGNOSTIC_CAPTURE) try {
                val relay = carKitClient.openService(pairRecord, config.label, "com.apple.syslog_relay")
                Thread({
                    try {
                        relay.use {
                            val deadline = System.nanoTime() + 120_000_000_000L
                            val pending = StringBuilder()
                            val relevant = Regex(" (accessoryd|ACCCarPlayService|iap2d|CarPlay)([\\[(])", RegexOption.IGNORE_CASE)
                            while (!closed && System.nanoTime() < deadline) {
                                val bytes = relay.recv(8192, 1000) ?: continue
                                if (bytes.isEmpty()) break
                                pending.append(bytes.toString(Charsets.UTF_8).replace('\u0000', '\n'))
                                while (true) {
                                    val end = pending.indexOf("\n")
                                    if (end < 0) break
                                    val line = pending.substring(0, end)
                                    pending.delete(0, end + 1)
                                    if (relevant.containsMatchIn(line)) debugLog("PHONE ${line.take(2000)}")
                                }
                                if (pending.length > 65536) pending.clear()
                            }
                        }
                        debugLog("phone authentication diagnostic capture ended")
                    } catch (error: Exception) {
                        debugLog("phone authentication diagnostic capture ended: ${error.javaClass.simpleName}")
                    }
                }, "carplay-lab-phone-diagnostics").apply { isDaemon = true; start() }
                debugLog("phone authentication diagnostic capture started")
            } catch (error: Exception) {
                debugLog("phone authentication diagnostics unavailable: ${error.message}")
            }
            val carkit = try {
                carKitClient.open(pairRecord, config.label)
            } catch (error: Throwable) {
                val rejection = rejectedPairRecordError(error)
                if (savedPairRecord == null || rejection == null) throw error
                debugLog("saved Lockdown pair record rejected by Lockdown error=$rejection; clearing and pairing again")
                clearPairRecord()
                pairRecord = pairNewRecord(pairingClient)
                carKitClient.open(pairRecord, config.label)
            }
            debugLog("wired com.apple.carkit.service stream opened")
            recordStartupStage("lockdown-carkit-open")
            // Lab transport diagnostics: packet headers only, never certificate or challenge data.
            fun wireSummary(bytes: ByteArray): String {
                if (bytes.size < 9 || bytes[0].toInt() and 0xff != 0xff ||
                    bytes[1].toInt() and 0xff != 0x5a) return "bytes=${bytes.size}"
                fun value(index: Int) = bytes[index].toInt() and 0xff
                return "bytes=${bytes.size} length=${(value(2) shl 8) or value(3)} " +
                    "flags=${value(4)} seq=${value(5)} ack=${value(6)} session=${value(7)}"
            }
            val tracedCarkit = object : com.shilapi.xcertplay.transport.BlockingDuplexByteStream {
                private val io = ConnectionIoDiagnostics(::connectionDiagnostic)
                private fun reportFailure(operation: ConnectionIoDiagnostics.Operation, failure: Exception) {
                    if (closed) return
                    val classes = generateSequence<Throwable>(failure) { it.cause }.take(4)
                        .joinToString("/") { diagnosticFailureClass(it) }
                    connectionDiagnostic("wired carkit io failure operation=$operation causeClasses=$classes")
                }

                override fun send(data: ByteArray) {
                    val started = System.nanoTime()
                    var result = ConnectionIoDiagnostics.Result.FAILED
                    try {
                        debugLog("wired link TX begin ${wireSummary(data)}")
                        // Bound each TLS write while diagnosing the stalled certificate transfer.
                        for (offset in data.indices step 256) {
                            carkit.send(data.copyOfRange(offset, minOf(offset + 256, data.size)))
                        }
                        debugLog("wired link TX completed bytes=${data.size}")
                        result = ConnectionIoDiagnostics.Result.COMPLETED
                    } catch (failure: Exception) {
                        reportFailure(ConnectionIoDiagnostics.Operation.WRITE, failure)
                        throw failure
                    } finally {
                        io.record(ConnectionIoDiagnostics.Operation.WRITE, result, elapsedMillis(started))
                    }
                }
                override fun recv(maxBytes: Int, timeoutMillis: Long): ByteArray? {
                    val started = System.nanoTime()
                    var result = ConnectionIoDiagnostics.Result.FAILED
                    try {
                        return carkit.recv(maxBytes, timeoutMillis).also { bytes ->
                            result = when {
                                bytes == null -> ConnectionIoDiagnostics.Result.TIMED_OUT
                                bytes.isEmpty() -> ConnectionIoDiagnostics.Result.ENDED
                                else -> ConnectionIoDiagnostics.Result.COMPLETED
                            }
                            if (bytes != null) debugLog("wired link RX ${wireSummary(bytes)}")
                        }
                    } catch (failure: Exception) {
                        reportFailure(ConnectionIoDiagnostics.Operation.READ, failure)
                        throw failure
                    } finally {
                        io.record(ConnectionIoDiagnostics.Operation.READ, result, elapsedMillis(started))
                    }
                }
                override fun close() {
                    try { carkit.close() } finally { io.finish() }
                }
            }
            val csm = Iap2Session.open(
                tracedCarkit,
                traceContext = "wired",
                onTrace = ::debugLog,
                onArtwork = artworkReceiver,
            )
            this.csm = csm
            debugLog("wired iAP2 CSM channel opened")

            recordStartupStage("wired-iap2-channel-open")
            val ncmHostMac = ncm.hostMac ?: config.hostMac
            val mfi = mfiSession?.client
                ?: throw IphoneUsbException.DeviceUnavailable("MFi coprocessor client is unavailable")
            fun endpoint(port: Int) = Iap2WiredCarPlayEndpoint(
                ipv6Addresses = listOf(config.linkLocal),
                airPlayPort = port,
                publicKey = identity.publicKeyHex,
                sourceVersion = airPlayConfig.sourceVersion,
                deviceIdentifier = ncmHostMac.macString(),
            )
            val attachNetwork = {
                if (closed) throw java.io.InterruptedIOException("Wired startup cancelled")
                attachVpn(ncm, ncmHostMac, reportStatus = false)?.let { error ->
                    throw IphoneUsbException.DeviceUnavailable("Could not attach the NCM/VPN AirPlay transport: $error")
                }
                recordStartupStage("airplay-listener-ready")
                debugLog("wired NCM/VPN AirPlay transport attached")
                val port = vpnService?.boundPort()
                    ?: throw IphoneUsbException.DeviceUnavailable("The wired AirPlay listener has no bound port")
                endpoint(port)
            }
            onStatus(CarPlayStatus.AttachingNetwork)
            val controlEndpoint = if (nissanAndroid44Profile) {
                // NCM and iAP2 use separate endpoints on the same authorized usbfs fd.
                // The iAP2 loop waits for the actual bound port before sending StartSession.
                val task = FutureTask(attachNetwork)
                Thread(task, "diplay-wired-network-start").apply { isDaemon = true; start() }
                preparedNetwork = task
                endpoint(airPlayConfig.port)
            } else {
                attachNetwork().also { ncmOwnedLocally = false }
            }
            if (closed) {
                if (!ncmOwnedLocally) vpnService?.detach()
                return
            }

            onStatus(CarPlayStatus.RunningControl)
            debugLog(
                "wired iAP2 runtime control starting " +
                    "location=${config.identification.locationInformationEnabled} " +
                    "vehicleStatus=${config.identification.vehicleStatusEnabled}",
            )
            val result = Iap2WiredControlClient(
                session = csm,
                mfi = Iap2MfiAuthenticationClient(mfi),
                includeArtwork = includeNowPlayingArtwork,
            ).run(
                identification = config.identification,
                endpoint = controlEndpoint,
                availableCurrentMilliAmps = config.availableCurrentMilliAmps,
                timeoutMillis = controlLoopTimeoutMillis(),
                locationProvider = locationProvider,
                vehicleStatusProvider = vehicleStatusProvider,
                onIncoming = ::onRouteFrame,
                onProgress = { message ->
                    recordIap2StartupStage(message)
                    debugLog("wired $message")
                    if (message.startsWith("iap2 tx=0x4301 carplay-start-session")) {
                        recordStartupStage("start-session-sent")
                        vpnService?.onWiredCarPlayStartSessionSent()
                    }
                },
                airPlayTcpArrived = { wiredTcpArrived.get() },
                airPlayDataRecent = AirPlayMediaActivity::recent,
                airPlayConnectionPending = if (nissanAndroid44Profile) {
                    { vpnService?.hasAirPlaySessions() == true }
                } else {
                    { false }
                },
                reattachNcmVpn = if (nissanAndroid44Profile) {
                    { currentEndpoint -> reattachWiredNcmVpn(device, usbSession, currentEndpoint) }
                } else null,
                awaitAirPlayEndpoint = preparedNetwork?.let { task ->
                    {
                        val ready = awaitStartupTask(task)
                        ncmOwnedLocally = false
                        if (closed) throw java.io.InterruptedIOException("Wired startup cancelled")
                        ready
                    }
                },
            )
            if (!closed) {
                val usbDevicePresent = runCatching { iphoneHost.discover().any { it.deviceName == device.deviceName } }
                    .getOrNull()
                connectionDiagnostic("wired-loss signal=iap2-terminal terminal=${result.terminal} " +
                    "stage=${result.stage} usbDevicePresent=${usbDevicePresent ?: "unknown"}")
                sampleMemoryAsync("wired-iap2-terminal")
            }
            debugLog("wired control ended terminal=${result.terminal} stage=${result.stage} " +
                "forwarded=${result.forwardedFrames} starts=${result.carPlayStartSessionsSent} " +
                "airPlaySessionActive=${wiredTcpArrived.get()}")
            onStatus(
                when (result.terminal) {
                    Iap2WiredControlTerminal.TIMED_OUT ->
                        CarPlayStatus.Failed(
                            "Wired CarPlay control timed out at ${result.stage}; " +
                                "StartSession sent=${result.carPlayStartSessionsSent}",
                        )
                    Iap2WiredControlTerminal.CHANNEL_CLOSED ->
                        CarPlayStatus.Failed("CarPlay control channel closed")
                    Iap2WiredControlTerminal.PEER_SILENT ->
                        CarPlayStatus.Failed("Wired CarPlay peer silent; resetting link")
                    Iap2WiredControlTerminal.NO_AIRPLAY_TCP ->
                        CarPlayStatus.Failed(
                            "No AirPlay TCP after CarPlay StartSession; resetting the wired USB session",
                            recoveryAction = if (nissanAndroid44Profile) {
                                CarPlayRecoveryAction.FORCE_WIRED_USB_REENUMERATION
                            } else null,
                        )
                },
            )
        } catch (error: Throwable) {
            debugLog("wired bring-up failed", error)
            if (!ncmOwnedLocally) vpnService?.detach()
            fail(error)
        } finally {
            if (ncmOwnedLocally) {
                // The control side can end before the phone sends availability. Drain network
                // preparation before releasing the shared USB connection or starting a retry.
                val task = preparedNetwork
                if (task != null && runCatching { awaitStartupTask(task) }.isSuccess) {
                    vpnService?.detach()
                } else {
                    ncm.close()
                }
            }
        }
    }

    private fun <T> awaitStartupTask(task: FutureTask<T>): T =
        try {
            task.get()
        } catch (error: ExecutionException) {
            throw error.cause ?: error
        } catch (error: InterruptedException) {
            Thread.currentThread().interrupt()
            throw java.io.InterruptedIOException("Connection preparation cancelled").apply { initCause(error) }
        }

    /**
     * Rebuilds only the wired NCM/VPN path. USBMUX and its authenticated iAP2 session stay open;
     * the caller sends a fresh 0x4301 using the endpoint returned here.
     */
    private fun reattachWiredNcmVpn(
        device: UsbDevice,
        usbSession: Iap2UsbSession,
        previousEndpoint: Iap2WiredCarPlayEndpoint,
    ): Iap2WiredCarPlayEndpoint? {
        if (closed || phase != Phase.CONTROL || wiredTcpArrived.get()) {
            connectionDiagnostic("wired recovery action=ncm-vpn-reattach skipped reason=control-not-idle")
            return null
        }
        val service = vpnService ?: run {
            connectionDiagnostic("wired recovery action=ncm-vpn-reattach failed reason=vpn-service-unavailable")
            return null
        }
        val startedAt = System.nanoTime()
        if (!service.detachIfNoAirPlaySessions()) {
            connectionDiagnostic("wired recovery action=ncm-vpn-reattach deferred reason=airplay-session-pending")
            return null
        }
        connectionDiagnostic("wired recovery action=ncm-vpn-reattach stage=detached-iap2-usb-retained")
        return try {
            val replacementNcm = openNcm(device, usbSession)
            val hostMac = replacementNcm.hostMac ?: config.hostMac
            val attachError = attachVpn(replacementNcm, hostMac, reportStatus = false)
            if (attachError != null) {
                connectionDiagnostic(
                    "wired recovery action=ncm-vpn-reattach result=failed " +
                        "stage=attach",
                )
                runCatching { service.detach() }
                null
            } else {
                val port = service.boundPort()
                if (port == null) {
                    connectionDiagnostic("wired recovery action=ncm-vpn-reattach result=failed reason=listener-port-unavailable")
                    runCatching { service.detach() }
                    null
                } else {
                    connectionDiagnostic(
                        "wired recovery action=ncm-vpn-reattach result=attached elapsedMs=${elapsedMillis(startedAt)} " +
                            "port=$port",
                    )
                    Iap2WiredCarPlayEndpoint(
                        ipv6Addresses = previousEndpoint.ipv6Addresses,
                        airPlayPort = port,
                        publicKey = previousEndpoint.publicKey,
                        sourceVersion = previousEndpoint.sourceVersion,
                        deviceIdentifier = hostMac.macString(),
                    )
                }
            }
        } catch (error: Throwable) {
            runCatching { service.detach() }
            connectionDiagnostic(
                "wired recovery action=ncm-vpn-reattach result=failed " +
                    "elapsedMs=${elapsedMillis(startedAt)} failureClass=${diagnosticFailureClass(error)}",
            )
            debugLog("wired NCM/VPN in-place recovery failed", error)
            if (error is VpnAuthorizationRequiredException) throw error
            null
        }
    }

    private fun pairNewRecord(client: LockdownPairingClient): LockdownPairRecord =
        client.pair(
            label = config.label,
            hostId = hostId,
            systemBuid = systemBuid,
            totalTimeoutMillis = PAIR_TIMEOUT_MILLIS,
            isCancelled = { closed },
        ).pairRecord.also(savePairRecord)

    private fun rejectedPairRecordError(error: Throwable): String? {
        var cause: Throwable? = error
        while (cause != null) {
            val message = cause.message.orEmpty()
            if (message.contains("InvalidPairRecord", ignoreCase = true)) return "InvalidPairRecord"
            if (message.contains("InvalidHostID", ignoreCase = true)) return "InvalidHostID"
            cause = cause.cause
        }
        return null
    }

    private fun isBluetoothHandoffCommand(type: String): Boolean =
        type.equals("disableBluetooth", ignoreCase = true) ||
            type.equals("disable-bluetooth", ignoreCase = true)

    private fun startWirelessHotspot(generation: Int): WirelessHotspotInfo {
        if (config.wirelessHotspotMode == WirelessHotspotMode.WIFI_P2P && Build.VERSION.SDK_INT < 28) {
            return startLegacyWifiDirect(generation)
        }
        val readyDeadline = System.nanoTime() + WirelessStartupPolicy.HOTSPOT_READY_MILLIS * 1_000_000
        val hotspotMode = config.wirelessHotspotMode
        if (Build.VERSION.SDK_INT > 28 && !nissanAndroid44Profile &&
            hotspotMode == WirelessHotspotMode.MANUAL &&
            com.shilapi.xcertplay.network.CarHotspotStatus.isEnabled(appContext) == false
        ) {
            throw WirelessStartupException(WirelessStartupFailure.HOTSPOT_CONFIGURATION,
                "The car hotspot is off. Turn it on in the car settings and connect again.")
        }
        val manager: WirelessHotspotManager = when (hotspotMode) {
            WirelessHotspotMode.WIFI_P2P -> {
                check(Build.VERSION.SDK_INT >= 28)
                WifiP2pGroupManager(appContext, ::debugLog, preferredChannel = config.wifiP2pPreferredChannel)
            }
            WirelessHotspotMode.EXISTING_WIFI -> ExistingWifiManager(
                appContext, config.existingWifiSsid, config.existingWifiPassphrase, ::debugLog,
                onNetworkChanged = { if (!isStaleWirelessRun(generation)) restartWireless() },
            )
            WirelessHotspotMode.MANUAL -> {
                val manual = ManualHotspotManager(
                    context = appContext,
                    ssid = config.manualHotspotSsid
                        ?: throw WirelessStartupException(WirelessStartupFailure.HOTSPOT_CONFIGURATION, "Manual hotspot SSID is not configured"),
                    passphrase = config.manualHotspotPassphrase.orEmpty(),
                    band = config.manualHotspotBand,
                    channel = config.manualHotspotChannel,
                    security = config.manualHotspotSecurity,
                    onDiagnostic = { debugLog("generation=$generation $it") },
                    isCancelled = { isStaleWirelessRun(generation) },
                )
                if (nissanAndroid44Profile) NissanFirmwareHotspotManager(
                    context = appContext,
                    delegate = manual,
                    onDiagnostic = { debugLog("generation=$generation $it") },
                    isCancelled = { isStaleWirelessRun(generation) },
                ) else manual
            }
        }
        synchronized(wirelessResourceLock) {
            if (isStaleWirelessRun(generation)) {
                manager.close()
                throw java.io.InterruptedIOException("Hotspot startup cancelled")
            }
            hotspot = manager
        }
        val timeoutMillis = if (hotspotMode == WirelessHotspotMode.WIFI_P2P) {
            WIFI_P2P_START_TIMEOUT_MILLIS
        } else if (hotspotMode == WirelessHotspotMode.MANUAL) {
            ((readyDeadline - System.nanoTime()) / 1_000_000).coerceAtLeast(1)
        } else {
            HOTSPOT_START_TIMEOUT_MILLIS
        }
        return try {
            manager.start(timeoutMillis)
        } catch (failure: Exception) {
            if (hotspot === manager) hotspot = null
            closeBestEffort(hotspotMode.name) { manager.close() }
            if (isStaleWirelessRun(generation)) throw failure
            throw IOException(
                "Could not establish ${hotspotMode.name} hotspot: " +
                    (failure.message ?: failure.javaClass.simpleName),
                failure,
            )
        }
    }

    private fun startLegacyWifiDirect(generation: Int): WirelessHotspotInfo {
        var primary: WirelessHotspotManager? = null
        try {
            primary = LegacyWifiP2pGroupManager(appContext, ::debugLog)
            hotspot = primary
            debugLog("wireless legacy Wi-Fi Direct starting")
            return primary.start(LEGACY_WIFI_P2P_START_TIMEOUT_MILLIS)
        } catch (primaryFailure: Exception) {
            if (hotspot === primary) hotspot = null
            closeBestEffort("legacy-wifi-p2p") { primary?.close() }
            if (isStaleWirelessRun(generation)) throw primaryFailure
            throw IOException(
                "Wi-Fi Direct could not start; use the car hotspot: " +
                    (primaryFailure.message ?: primaryFailure.javaClass.simpleName),
                primaryFailure,
            )
        }
    }
    private fun isStaleWirelessRun(generation: Int): Boolean =
        closed || phase != Phase.WIRELESS || generation != wirelessGeneration.get() || wirelessFailureReported.get()

    private fun selectWirelessBluetoothDevice(
        adapter: BluetoothAdapter?,
        hybridBt: HybridBluetoothAdapter,
    ): CarPlayBluetoothDevice {
        config.wirelessBluetoothDeviceAddress?.let { selected ->
            if (BluetoothAdapter.checkBluetoothAddress(selected)) {
                val normalized = selected.uppercase(Locale.US)
                val nativeName = runCatching {
                    adapter?.bondedDevices?.firstOrNull { it.address.equals(normalized, ignoreCase = true) }?.name
                }.getOrNull()
                // The selection UI already obtained this address from the vehicle's paired list.
                // Do not require a second adapter lookup or an Android BluetoothDevice wrapper here.
                return CarPlayBluetoothDevice(nativeName?.takeIf { it.isNotBlank() } ?: "iPhone", normalized)
            }
            debugLog("saved wireless iPhone address is invalid; falling back to paired devices")
        }

        val bonded = runCatching { adapter?.bondedDevices.orEmpty() }.getOrDefault(emptySet())
        val paired = LinkedHashMap<String, CarPlayBluetoothDevice>()
        for (device in bonded) {
            val address = device.address?.uppercase(Locale.US) ?: continue
            if (!BluetoothAdapter.checkBluetoothAddress(address)) continue
            paired[address] = CarPlayBluetoothDevice(
                name = device.name?.takeIf { it.isNotBlank() } ?: "iPhone",
                address = address,
                isConnected = isBluetoothDeviceConnected(device),
            )
        }
        runCatching { hybridBt.getPairedDevices() }
            .onFailure { debugLog("wireless vendor paired-device lookup failed: ${it.javaClass.simpleName}") }
            .getOrDefault(emptyList())
            .forEach { device ->
                val address = device.address.uppercase(Locale.US)
                if (!BluetoothAdapter.checkBluetoothAddress(address)) return@forEach
                val previous = paired[address]
                paired[address] = device.copy(
                    name = device.name.takeIf { it.isNotBlank() } ?: previous?.name ?: "iPhone",
                    address = address,
                    isConnected = device.isConnected || previous?.isConnected == true,
                )
            }

        val devices = paired.values.toList()
        val iPhones = devices.filter { it.name.contains("iPhone", ignoreCase = true) }
        val directlyConnectedIPhones = iPhones.filter { it.isConnected }
        Log.i(
            IphoneCarPlayConfiguration.TAG,
            "wireless Bluetooth bondedIPhones=${iPhones.size} " +
                "directlyConnected=${directlyConnectedIPhones.size}",
        )
        val connectedIPhones = if (directlyConnectedIPhones.isNotEmpty()) {
            directlyConnectedIPhones
        } else {
            val connectedAddresses = adapter?.let { nativeAdapter ->
                connectedBluetoothDevices(nativeAdapter).mapTo(mutableSetOf()) { it.address.uppercase(Locale.US) }
            }.orEmpty()
            iPhones.filter { it.address.uppercase(Locale.US) in connectedAddresses }
        }
        if (connectedIPhones.size == 1) return connectedIPhones.single()
        if (connectedIPhones.size > 1) {
            throw IOException(
                "Multiple connected iPhones found: " +
                    connectedIPhones.joinToString { "${it.name} (${it.address})" },
            )
        }
        if (iPhones.size == 1) return iPhones.single()
        if (iPhones.size > 1) {
            throw IOException(
                "Multiple bonded iPhones found and none is currently connected; " +
                    "connect one iPhone and retry",
            )
        }
        val connectedDevice = hybridBt.getConnectedDevice()
        if (connectedDevice != null && BluetoothAdapter.checkBluetoothAddress(connectedDevice.address)) {
            Log.i(
                IphoneCarPlayConfiguration.TAG,
                "Using connected device from ${hybridBt.getAdapterName()}: " +
                    "${connectedDevice.name} (${connectedDevice.address})",
            )
            return connectedDevice
        }
        if (devices.size == 1) return devices.single()
        throw IOException(
            "No unambiguous bonded iPhone found; pair one iPhone and retry",
        )
    }

    private fun connectBluetoothSocket(socket: BluetoothSocket, address: String) {
        runCatching { bluetoothAdapter?.cancelDiscovery() }
            .onFailure { debugLog("wireless Bluetooth discovery cancel failed: ${it.javaClass.simpleName}") }
        val result = AtomicReference<Throwable?>()
        val connected = CountDownLatch(1)
        Thread(
            {
                try {
                    socket.connect()
                } catch (error: Throwable) {
                    result.set(error)
                } finally {
                    connected.countDown()
                }
            },
            "wireless-rfcomm-connect",
        ).apply {
            isDaemon = true
            start()
        }
        val completed = try {
            connected.await(RFCOMM_CONNECT_TIMEOUT_MILLIS, TimeUnit.MILLISECONDS)
        } catch (error: InterruptedException) {
            Thread.currentThread().interrupt()
            runCatching { socket.close() }
            throw IOException("Interrupted while connecting RFCOMM to $address", error)
        }
        if (!completed) {
            debugLog(
                "wireless RFCOMM connect timed out after " +
                    "${RFCOMM_CONNECT_TIMEOUT_MILLIS}ms address=$address",
            )
            runCatching { socket.close() }
            throw IOException(
                "Timed out after ${RFCOMM_CONNECT_TIMEOUT_MILLIS}ms connecting RFCOMM to $address",
            )
        }
        when (val failure = result.get()) {
            null -> Unit
            is IOException -> throw failure
            else -> throw IOException("Could not connect RFCOMM to $address", failure)
        }
    }

    /** Reads cached service metadata only; it does not start/cancel discovery or require SCAN. */
    private fun logBluetoothConnectionSnapshot(device: CarPlayBluetoothDevice, point: String) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                appContext.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED
            ) {
                connectionDiagnostic("Bluetooth snapshot point=$point unavailable reason=connect-permission")
                return
            }
            val nativeDevice = runCatching {
                bluetoothAdapter?.bondedDevices?.firstOrNull { it.address.equals(device.address, ignoreCase = true) }
            }.getOrNull()
            if (nativeDevice == null) {
                connectionDiagnostic(
                    "Bluetooth snapshot point=$point source=vendor-pairing-list " +
                        "name=${device.name} address=${device.address} enabled=${bluetoothAdapter?.isEnabled}",
                )
                return
            }
            val bondState = nativeDevice.bondState
            val bondName = when (bondState) {
                BluetoothDevice.BOND_NONE -> "NONE"
                BluetoothDevice.BOND_BONDING -> "BONDING"
                BluetoothDevice.BOND_BONDED -> "BONDED"
                else -> "UNKNOWN"
            }
            val cachedServices = runCatching { nativeDevice.uuids }
            val uuids = cachedServices.getOrNull()
            val service = UUID.fromString(IAP2_IPHONE_UUID)
            connectionDiagnostic(
                "Bluetooth snapshot point=$point enabled=${bluetoothAdapter?.isEnabled} " +
                    "bondState=$bondState bondName=$bondName cachedServicesReadable=${cachedServices.isSuccess} " +
                    "cachedServiceCount=${uuids?.size ?: "unknown"} " +
                    "cachedIap2Service=${uuids?.any { it.uuid == service } ?: "unknown"}",
            )
        } catch (error: RuntimeException) {
            connectionDiagnostic("Bluetooth snapshot point=$point unavailable failureClass=${diagnosticFailureClass(error)}")
        }
    }

    private fun closeWirelessStack(service: CarPlayVpnService? = vpnService, generation: Int? = null) =
        synchronized(wirelessResourceLock) {
            if (generation != null && generation != wirelessGeneration.get()) return@synchronized
            val owner = firstTcpWatchdog?.listener
            firstTcpWatchdog?.terminate()
            val diagnostics = wirelessDiagnostics
            wirelessDiagnostics = null
            diagnostics?.close()
            stallSnapshot = null
            wirelessConnectionProof.clear()
            media.setIapTunnelHandler(null)
            val activeTunnel = wirelessTunnelChannel
            wirelessTunnelChannel = null
            if (activeTunnel != null) closeBestEffort("tunneled iAP2 link") { activeTunnel.close() }

            closeBluetoothBootstrapTransport()

            val activeBonjour = bonjour
            bonjour = null
            if (activeBonjour != null) closeBestEffort("Bonjour") { activeBonjour.close() }

            val activeHotspot = hotspot
            hotspot = null
            if (activeHotspot != null) closeBestEffort("wireless hotspot") { activeHotspot.close() }
            wirelessRuntimeIdentification = null
            wirelessAirPlayEndpoint = null
            wirelessHandoffRequested.set(false)
            wirelessTunnelReady.set(false)
            wirelessActiveReported.set(false)
            wirelessHandoffFellBack.set(false)

            if (service != null && owner != null) closeBestEffort("AirPlay service") { service.detachWireless(owner) }
        }

    private fun isBluetoothDeviceConnected(device: BluetoothDevice): Boolean = try {
        val method = BluetoothDevice::class.java.getMethod("isConnected")
        method.invoke(device) as? Boolean == true
    } catch (error: ReflectiveOperationException) {
        false
    } catch (error: RuntimeException) {
        Log.w(IphoneCarPlayConfiguration.TAG, "Could not read Bluetooth connection state", error)
        false
    }

    private fun connectedBluetoothDevices(adapter: BluetoothAdapter): Set<BluetoothDevice> =
        buildSet {
            addAll(connectedBluetoothDevices(adapter, BluetoothProfile.HEADSET, BluetoothHeadset::class.java))
            addAll(connectedBluetoothDevices(adapter, BluetoothProfile.A2DP, BluetoothA2dp::class.java))
        }

    private fun <T : BluetoothProfile> connectedBluetoothDevices(
        adapter: BluetoothAdapter,
        profile: Int,
        profileClass: Class<T>,
    ): Set<BluetoothDevice> {
        val latch = CountDownLatch(1)
        val devices = java.util.Collections.synchronizedSet(mutableSetOf<BluetoothDevice>())
        val listener = object : BluetoothProfile.ServiceListener {
            override fun onServiceConnected(profileId: Int, proxy: BluetoothProfile) {
                try {
                    if (profileClass.isInstance(proxy)) {
                        devices.addAll(proxy.connectedDevices.orEmpty())
                    }
                } catch (error: SecurityException) {
                    Log.w(IphoneCarPlayConfiguration.TAG, "Could not read connected Bluetooth devices", error)
                } finally {
                    adapter.closeProfileProxy(profileId, proxy)
                    latch.countDown()
                }
            }

            override fun onServiceDisconnected(profileId: Int) {
                latch.countDown()
            }
        }
        if (!adapter.getProfileProxy(appContext, listener, profile)) return emptySet()
        if (!latch.await(3, TimeUnit.SECONDS)) {
            Log.w(IphoneCarPlayConfiguration.TAG, "Timed out reading Bluetooth profile $profile")
        }
        return synchronized(devices) { devices.toSet() }
    }

    @Suppress("DEPRECATION")
    private fun accessoryBluetoothMac(): String {
        BluetoothAddressResolver.normalize(airPlayConfig.manualBluetoothMac)?.let { return it }
        val managerAddress = try {
            CarPlayBluetoothManager.get(appContext).localAddress(appContext)
        } catch (_: Throwable) {
            null
        }
        val address = BluetoothAddressResolver.normalize(managerAddress)
            ?: BluetoothAddressResolver.resolve(appContext)
        return address ?: airPlayConfig.btMac
    }

    private fun hostAddressText(address: InetAddress): String {
        val text = address.hostAddress?.substringBefore('%')
        if (text.isNullOrBlank()) {
            throw IOException("LocalOnlyHotspot host address is unavailable")
        }
        return text
    }

    private fun closeBestEffort(name: String, close: () -> Unit) {
        val started = System.nanoTime()
        var completed = false
        try {
            close()
            completed = true
        } catch (error: Throwable) {
            debugLog("$name teardown failed", error)
        } finally {
            connectionDiagnostic("teardown resource=$name completed=$completed elapsedMs=${elapsedMillis(started)}")
        }
    }

    private fun controlLoopTimeoutMillis(): Long = when {
        config.transport == CarPlayTransport.WIRED -> Iap2WiredControlClient.NO_TIMEOUT_MILLIS
        config.locationReportingEnabled -> LOCATION_CONTROL_LOOP_TIMEOUT_MILLIS
        // Identification/authentication remain bounded. The bootstrap loop can extend this
        // deadline only once this generation has actually rendered a CarPlay frame.
        else -> CONTROL_LOOP_TIMEOUT_MILLIS
    }

    private fun attachVpn(
        ncm: NcmUsbBridge,
        hostMac: ByteArray,
        reportStatus: Boolean = true,
    ): String? {
        if (reportStatus) onStatus(CarPlayStatus.AttachingNetwork)
        val service = awaitVpnService() ?: run {
            debugLog("wired VPN service bind failed")
            ncm.close()
            return "VPN service bind timed out or was unavailable"
        }
        if (closed) {
            ncm.close()
            throw java.io.InterruptedIOException("Wired startup cancelled")
        }
        debugLog("wired VPN service bound; attaching NCM transport")
        val result = try {
            service.attach(
                ncm = ncm,
                linkLocal = config.linkLocal,
                hostMac = hostMac,
                config = airPlayConfig,
                identity = identity,
                pairings = pairings,
                mfi = mfiSession?.client,
                listener = sessionListener,
                media = media,
                asyncNeighborAdvertisement = nissanAndroid44Profile,
                onWiredTcpAccepted = { recordStartupStage("first-airplay-tcp", it) },
                takePreparedPairVerifyKey = takePreparedPairVerifyKey,
            )
        } catch (error: Throwable) {
            ncm.close()
            if (reportStatus) onStatus(CarPlayStatus.Failed(error.message ?: error.javaClass.simpleName))
            return "VPN service attach raised ${error.javaClass.simpleName}: ${error.message ?: "unknown"}"
        }
        return when (result) {
            is CarPlayVpnService.AttachResult.Started -> {
                if (closed) {
                    service.detach()
                    throw java.io.InterruptedIOException("Wired startup cancelled")
                }
                debugLog("wired VPN/NCM transport attach result=started")
                null
            }
            CarPlayVpnService.AttachResult.AlreadyStarted -> {
                debugLog("wired VPN/NCM transport attach result=already-started")
                ncm.close()
                "VPN/NCM attachment was already started"
            }
            is CarPlayVpnService.AttachResult.Failed -> {
                debugLog("wired VPN/NCM transport attach result=failed ${result.message}")
                service.lastAttachFailure?.let { debugLog("wired VPN/NCM root failure $it") }
                ncm.close()
                if (result.vpnPreparationRequired) throw VpnAuthorizationRequiredException()
                if (reportStatus) onStatus(CarPlayStatus.Failed(result.message))
                result.message
            }
        }
    }

    private fun ByteArray.macString(): String =
        joinToString(":") { byte -> "%02x".format(byte.toInt() and 0xff) }

    private fun awaitVpnService(): CarPlayVpnService? {
        vpnService?.let { return it }
        val latch = bindVpn() ?: return null
        return try {
            if (latch.await(VPN_CONNECT_TIMEOUT_MILLIS, TimeUnit.MILLISECONDS)) vpnService else null
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            null
        }
    }

    private fun bindVpn(): CountDownLatch? = synchronized(vpnBindingLock) {
        if (closed) return null
        if (vpnBound) return vpnLatch
        vpnLatch = CountDownLatch(1)
        vpnBound = true
        try {
            val intent = Intent(appContext, CarPlayVpnService::class.java)
            if (!appContext.bindService(intent, serviceConnection, Context.BIND_AUTO_CREATE)) {
                vpnBound = false
                vpnLatch.countDown()
            }
        } catch (_: Exception) {
            vpnBound = false
            vpnLatch.countDown()
        }
        vpnLatch
    }

    private fun unbindVpn() = synchronized(vpnBindingLock) {
        if (!vpnBound) return
        vpnBound = false
        vpnService = null
        vpnLatch.countDown()
        try {
            appContext.unbindService(serviceConnection)
        } catch (_: Exception) {
            // The service may have already been unbound.
        }
    }

    private fun closeReceivers() {
        listOfNotNull(permissionCloseable, attachCloseable, detachCloseable, ch341PermissionCloseable).forEach {
            try {
                it.close()
            } catch (_: Exception) {
                // Receiver is already unregistered.
            }
        }
        permissionCloseable = null
        attachCloseable = null
        detachCloseable = null
        ch341PermissionCloseable = null
    }

    private fun closeMfiSession() {
        val session = mfiSession
        mfiSession = null
        if (session != null) {
            executor.execute {
                try {
                    session.close()
                } catch (_: Exception) {
                    // Best effort.
                }
            }
        }
    }

    private fun requireUsbManager(): UsbManager =
        usbManager ?: throw IOException("USB service is unavailable on this device")

    private fun hasRequiredUsbService(): Boolean {
        if (usbManager != null ||
            config.transport != CarPlayTransport.WIRED && config.mfiTarget != MfiTarget.USB_CH341) return true
        fail(IOException("USB service is unavailable on this device"))
        return false
    }

    private fun fail(error: Throwable, generation: Int? = null) {
        synchronized(wirelessResourceLock) {
            if (closed || generation != null && generation != wirelessGeneration.get()) return
            connectionDiagnostic("memory snapshot point=connection-failure ${MemoryPressureSnapshot.describe(appContext)}")
            val wireless = config.transport == CarPlayTransport.WIRELESS
            if (wireless) {
                if (!wirelessFailureReported.compareAndSet(false, true)) return
                firstTcpWatchdog?.terminate()
            }
            val causes = generateSequence(error) { it.cause }.toList()
            onStatus(CarPlayStatus.Failed(error.message ?: error.javaClass.simpleName,
                causes.any { it is com.shilapi.xcertplay.network.P2pResetRequiredException },
                causes.filterIsInstance<WirelessStartupException>().firstOrNull()?.reason,
                recoveryAction = if (!wireless && causes.any { it is VpnAuthorizationRequiredException })
                    CarPlayRecoveryAction.RECHECK_WIRED_VPN_PREPARATION else null),
                if (wireless) wirelessGeneration.get() else null)
        }
    }

    private fun debugLog(message: String) {
        Log.i(IphoneCarPlayConfiguration.TAG, message)
        if (message.startsWith("Video: input_stall gapMs=")) {
            val now = System.nanoTime()
            val last = lastStallSnapshotNs.get()
            if ((last == 0L || now - last >= 2_000_000_000L) &&
                lastStallSnapshotNs.compareAndSet(last, now)) {
                val sample = stallSnapshot
                if (sample != null) runCatching {
                    stallSnapshotExecutor.execute {
                        val snapshot = runCatching { sample() }.getOrElse {
                            "unavailable failureClass=${it.javaClass.simpleName}"
                        }
                        if (!closed) snapshot.lineSequence().forEach { line ->
                            debugLog("wireless input_stall_link_snapshot $line")
                        }
                    }
                }
            }
        }
        try {
            uiListener?.onDebugLog(message)
        } catch (error: Exception) {
            Log.w(IphoneCarPlayConfiguration.TAG, "debug log callback failed", error)
        }
    }

    private fun connectionDiagnostic(message: String) {
        try {
            // The redactor reserves "PHONE " for private phone-side log captures.
            val diagnosticPhase = if (phase == Phase.IPHONE) "USB_DISCOVERY" else phase.name
            debugLog("$CONNECTION_DIAGNOSTIC_PREFIX attempt=$diagnosticAttempt run=${diagnosticRun.get()} phase=$diagnosticPhase $message")
        } catch (_: Exception) {
            // Optional diagnostics must not change transport or shutdown behavior.
        }
    }

    private fun recordStartupStage(stage: String, atNanos: Long = System.nanoTime()): Boolean {
        val started = startupStartedAtNanos
        if (closed || started == 0L) return false
        val run = diagnosticRun.get()
        if (startupStages.put(stage, run) == run) return false
        val totalMs = (atNanos - started).coerceAtLeast(0L) / 1_000_000L
        connectionDiagnostic("startupTiming transport=${config.transport} point=$stage totalMs=$totalMs")
        return true
    }

    private fun sampleMemoryAsync(point: String) {
        if (closed) return
        val run = diagnosticRun.get()
        runCatching {
            stallSnapshotExecutor.execute {
                if (run == diagnosticRun.get()) {
                    connectionDiagnostic("memory snapshot point=$point ${MemoryPressureSnapshot.describe(appContext)}")
                }
            }
        }
    }

    private fun recordIap2StartupStage(progress: String) {
        val stage = when (progress) {
            "iap2 identification accepted" -> "iap2-identified"
            "iap2 authentication accepted" -> "iap2-authenticated"
            "iap2 tx=0x5703 accessory-wifi-configuration",
            "iap2 tx=0x5703 post-transport accessory-wifi-configuration" -> "wifi-configuration-sent"
            else -> return
        }
        recordStartupStage(stage)
    }

    private fun diagnosticFailureClass(error: Throwable): String =
        error.javaClass.simpleName.take(80).replace(Regex("[^A-Za-z0-9_$]"), "?")

    private fun elapsedMillis(startedNanos: Long): Long =
        ((System.nanoTime() - startedNanos) / 1_000_000L).coerceAtLeast(0)

    private fun debugLog(message: String, error: Throwable) {
        Log.w(IphoneCarPlayConfiguration.TAG, message, error)
        try {
            uiListener?.onDebugLog("$message: ${describeThrowable(error)}")
        } catch (callbackError: Exception) {
            Log.w(IphoneCarPlayConfiguration.TAG, "debug log callback failed", callbackError)
        }
    }

    /**
     * Renders a throwable and its cause chain with the top stack frame of each, so failures that
     * are wrapped (e.g. "USBMUX read failed" hiding the real cause) are diagnosable from the session
     * log alone, without logcat. Bounded in depth; the redactor still runs on the result.
     */
    private fun describeThrowable(error: Throwable): String {
        val builder = StringBuilder()
        var current: Throwable? = error
        var depth = 0
        while (current != null && depth < 5) {
            if (depth > 0) builder.append(" <- ")
            builder.append(current.javaClass.simpleName)
            current.message?.let { builder.append(": ").append(it) }
            current.stackTrace.firstOrNull()?.let { frame ->
                builder.append(" @ ").append(frame.className.substringAfterLast('.'))
                    .append('.').append(frame.methodName)
                    .append('(').append(frame.fileName).append(':').append(frame.lineNumber).append(')')
            }
            current = current.cause
            depth++
        }
        return builder.toString()
    }

    private fun onStatus(status: CarPlayStatus, generation: Int? = null) {
        if (closed) return
        mainHandler.post {
            if (!closed && (generation == null || generation == wirelessGeneration.get()) && status != lastReportedStatus) {
                lastReportedStatus = status
                connectionDiagnostic("stage=${status.javaClass.simpleName}")
                uiListener?.onDebugLog(status.debugLogMessage())
                uiStatusReporter?.invoke(status)
            }
        }
    }

    private fun CarPlayStatus.debugLogMessage(): String = when (this) {
        CarPlayStatus.DiscoveringMfi ->
            "STEP mfi/start: preparing the configured MFi authentication provider"
        CarPlayStatus.WaitingForMfi ->
            "STEP mfi/wait: MFi coprocessor not present; polling"
        CarPlayStatus.RequestingMfiPermission ->
            "STEP mfi/permission: requesting CH341 USB access"
        CarPlayStatus.MfiReady ->
            "STEP mfi/ready: MFi authentication provider is ready"
        CarPlayStatus.StartingHotspot ->
            "STEP wifi/ap: starting the wireless CarPlay access point"
        is CarPlayStatus.HotspotReady ->
            "STEP wifi/ap-ready: backend=$backend ssid=$ssid band=$band " +
                "channel=$channel bssid=$bssid address=$address"
        CarPlayStatus.WaitingForPairedIphone ->
            "STEP bt/select: waiting for a paired or connected iPhone"
        CarPlayStatus.ConnectingBluetooth ->
            "STEP bt/rfcomm: connecting to the iPhone iAP2 RFCOMM service"
        CarPlayStatus.RunningWireless ->
            "STEP iap2/wireless: Bluetooth control loop running"
        CarPlayStatus.WirelessActive ->
            "STEP handoff/complete: tunnel iAP2 ready; Bluetooth bootstrap released"
        CarPlayStatus.WirelessActiveFallback ->
            "STEP handoff/fallback: rendered video preserved; tunnel iAP2 unavailable; Bluetooth bootstrap preserved"
        CarPlayStatus.DiscoveringIphone ->
            "STEP usb/discover: searching for an iPhone USB device"
        CarPlayStatus.WaitingForIphone ->
            "STEP usb/wait: iPhone USB device not present; polling"
        CarPlayStatus.RequestingIphonePermission ->
            "STEP usb/permission: requesting USB access to the iPhone"
        CarPlayStatus.WaitingForReenumeration ->
            "STEP usb/reenum: waiting for the CarPlay USB configuration"
        CarPlayStatus.SelectingConfiguration ->
            "STEP usb/config: selecting the iPhone CarPlay configuration"
        CarPlayStatus.OpeningDataPaths ->
            "STEP usb/data: opening iAP2 and NCM USB data paths"
        CarPlayStatus.Pairing ->
            "STEP lockdown/pair: loading or creating the pairing record"
        CarPlayStatus.ConnectingControl ->
            "STEP lockdown/carkit: opening com.apple.carkit.service"
        CarPlayStatus.AttachingNetwork ->
            "STEP network/attach: attaching the AirPlay network transport"
        CarPlayStatus.RunningControl ->
            "STEP iap2/wired: wired iAP2 control loop running"
        CarPlayStatus.ControlEnded ->
            "STEP control/end: the control window ended"
        is CarPlayStatus.Failed ->
            "ERROR $message"
    }

    companion object {
        private const val ENABLE_PHONE_DIAGNOSTIC_CAPTURE = false
        const val CONNECTION_DIAGNOSTIC_PREFIX = "CONNECTION_DIAGNOSTIC"
        private const val ASYNC_USB_READ_MIN_SDK = Build.VERSION_CODES.N
        // Indices in the telephony HID report (AirPlayHid.telephonyDescriptor).
        private const val TELEPHONY_HOOK_SWITCH = 1
        private const val TELEPHONY_DROP = 3
        private val diagnosticAttempts = AtomicInteger()
        private const val IAP2_IPHONE_UUID = "00000000-deca-fade-deca-deafdecacafe"
        private const val HOTSPOT_START_TIMEOUT_MILLIS = 60_000L
        private const val WIFI_P2P_START_TIMEOUT_MILLIS = 20_000L
        private const val LEGACY_WIFI_P2P_START_TIMEOUT_MILLIS = 25_000L
        private const val PAIR_TIMEOUT_MILLIS = 5 * 60_000L
        private const val VPN_CONNECT_TIMEOUT_MILLIS = 10_000L
        private const val CONTROL_LOOP_TIMEOUT_MILLIS = 5 * 60_000L
        private const val LOCATION_CONTROL_LOOP_TIMEOUT_MILLIS = 24 * 60 * 60 * 1_000L
        private const val PERMISSION_POLL_INTERVAL_MILLIS = 500L
        private const val PERMISSION_POLL_TIMEOUT_MILLIS = 120_000L
        private const val DEVICE_AVAILABILITY_POLL_INTERVAL_MILLIS = 2_000L
        private const val NO_IPHONE_DEVICES_LOG_INTERVAL_MILLIS = 10_000L
        private const val WIRELESS_HANDOFF_TIMEOUT_MILLIS = 45_000L
        private const val BLUETOOTH_READY_MILLIS = 2_500L
        private const val AUTO_BLUETOOTH_READY_MILLIS = 20_000L
        private const val BLUETOOTH_STARTUP_POLL_MILLIS = 200L
        private const val RFCOMM_CONNECT_TIMEOUT_MILLIS = 15_000L
        private const val MAXIMUM_REENUMERATION_ATTEMPTS = 2
        private const val EXECUTOR_CLOSE_TIMEOUT_MILLIS = 2_000L
        private const val RECONNECT_PLAYBACK_HINT_MAX_AGE_MS = 90_000L
        private const val POST_CALL_MEDIA_RESUME_DELAY_MS = 1_200L
        private const val ADAPTER_ADDRESS_PLACEHOLDER = "02:00:00:00:00:00"
        private val BLUETOOTH_ADDRESS = Regex("^[0-9A-Fa-f]{2}(:[0-9A-Fa-f]{2}){5}$")
    }
}
