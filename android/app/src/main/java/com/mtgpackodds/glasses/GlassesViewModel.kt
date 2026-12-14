package com.mtgpackodds.glasses

import android.app.Activity
import android.app.Application
import android.graphics.Bitmap
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.meta.wearable.dat.camera.Camera
import com.meta.wearable.dat.camera.Stream
import com.meta.wearable.dat.camera.addCamera
import com.meta.wearable.dat.camera.types.StreamConfiguration
import com.meta.wearable.dat.camera.types.StreamError
import com.meta.wearable.dat.camera.types.StreamState
import com.meta.wearable.dat.camera.types.VideoQuality
import com.meta.wearable.dat.core.session.DeviceSession
import com.meta.wearable.dat.core.session.DeviceSessionState
import com.meta.wearable.dat.core.types.DeviceIdentifier
import com.meta.wearable.dat.core.types.DeviceSessionError
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Connection + camera state for the Meta glasses integration.
 *
 * Lifecycle follows Meta's documented DAT session model (and the
 * CameraAccess sample's structure):
 *   register (via Meta AI app) -> create session -> session STARTED ->
 *   addCamera -> stream start -> capturePhoto / video frames -> stop.
 *
 * A stopped session/stream/camera is terminal in the SDK and is never
 * reused here — stopping drops the references and the next start builds
 * fresh ones.
 */
data class GlassesUiState(
    val initialized: Boolean = false,
    val isRegistered: Boolean = false,
    val registrationLabel: String = "Not registered",
    val devices: List<String> = emptyList(),
    val hasActiveDevice: Boolean = false,
    val sessionLabel: String = "No session",
    val streamLabel: String = "Stream stopped",
    /** Stream is in a state where capturePhoto() is allowed. */
    val streamActive: Boolean = false,
    val isStreaming: Boolean = false,
    val framesReceived: Int = 0,
    val capturing: Boolean = false,
    val lastPhoto: Bitmap? = null,
    val firmwareUpdateRequired: Boolean = false,
    val message: String? = null,
)

class GlassesViewModel(app: Application) : AndroidViewModel(app) {

    private val _state = MutableStateFlow(GlassesUiState())
    val state: StateFlow<GlassesUiState> = _state.asStateFlow()

    private val tts = GlassesTts(app)

    private var session: DeviceSession? = null
    private var camera: Camera? = null
    private var stream: Stream? = null

    private var sessionStateJob: Job? = null
    private var sessionErrorJob: Job? = null
    private var streamStateJob: Job? = null
    private var streamErrorJob: Job? = null
    private var videoJob: Job? = null

    private var monitoringStarted = false
    private var frameCount = 0

    private val deviceNameJobs = mutableMapOf<DeviceIdentifier, Job>()
    private val deviceNames = mutableMapOf<DeviceIdentifier, String>()
    private var currentDeviceIds: Set<DeviceIdentifier> = emptySet()

    /* ------------------------------------------------------------ setup */

    /**
     * Initializes the DAT SDK and starts observing registration/device
     * state. Call only after the Android Bluetooth/Internet permissions
     * are granted (MainActivity.ensureGlassesReady arranges that).
     * Safe to call repeatedly — later calls are no-ops.
     */
    fun initialize() {
        if (monitoringStarted) return
        if (!DatSdk.initialize(getApplication())) {
            setMessage("Glasses SDK failed to initialize — see logcat (DatSdk).")
            return
        }
        monitoringStarted = true
        _state.update { it.copy(initialized = true) }

        viewModelScope.launch {
            DatSdk.registrationState.collect { regState ->
                val registered = DatSdk.isRegistered(regState)
                _state.update {
                    it.copy(
                        isRegistered = registered,
                        registrationLabel =
                            if (registered) "Registered" else "Not registered",
                    )
                }
            }
        }
        viewModelScope.launch {
            DatSdk.devices.collect { ids -> onDevicesChanged(ids) }
        }
        viewModelScope.launch {
            DatSdk.activeDeviceFlow().collect { device ->
                _state.update { it.copy(hasActiveDevice = device != null) }
            }
        }
    }

    fun onAndroidPermissionsDenied() {
        setMessage(
            "Bluetooth and Internet permissions are required for the glasses connection."
        )
    }

    private fun onDevicesChanged(ids: Set<DeviceIdentifier>) {
        currentDeviceIds = ids
        (deviceNameJobs.keys - ids).forEach { id ->
            deviceNameJobs.remove(id)?.cancel()
            deviceNames.remove(id)
        }
        (ids - deviceNameJobs.keys).forEach { id ->
            deviceNameJobs[id] = viewModelScope.launch {
                DatSdk.deviceName(id).collect { name ->
                    if (name != null) {
                        deviceNames[id] = name
                        publishDevices()
                    }
                }
            }
        }
        publishDevices()
    }

    private fun publishDevices() {
        val labels = currentDeviceIds.map { id -> deviceNames[id] ?: id.toString() }
        _state.update { it.copy(devices = labels) }
    }

    /* ------------------------------------------------------ registration */

    fun register(activity: Activity) = DatSdk.startRegistration(activity)

    fun unregister(activity: Activity) = DatSdk.startUnregistration(activity)

    /* ------------------------------------------------------------ camera */

    /**
     * Starts the glasses camera, requesting the DAT camera permission
     * first if it isn't already granted. [requestPermission] is supplied
     * by MainActivity (it owns the activity-result launcher); it must
     * invoke its callback with the grant result.
     */
    fun startCameraFlow(requestPermission: ((Boolean) -> Unit) -> Unit) {
        if (stream != null) return
        if (!_state.value.isRegistered) {
            setMessage("Register the app with your glasses first (Connect button).")
            return
        }
        viewModelScope.launch {
            if (DatSdk.isCameraPermissionGranted()) {
                beginStream()
            } else {
                // The actual request redirects to the Meta AI app.
                requestPermission { granted ->
                    if (granted) beginStream()
                    else setMessage("Camera permission for the glasses was denied.")
                }
            }
        }
    }

    private fun beginStream() {
        val existing = session
        if (existing != null) {
            if (existing.state.value == DeviceSessionState.STARTED) attachCamera(existing)
            return
        }
        DatSdk.createSession().fold(
            onSuccess = { created ->
                session = created
                // Subscribe before start() so no transitions are missed.
                observeSession(created)
                _state.update { it.copy(sessionLabel = DeviceSessionState.STARTING.name) }
                created.start()
            },
            onFailure = { error, _ ->
                setMessage("Could not create a glasses session: ${error.description}")
            },
        )
    }

    private fun observeSession(activeSession: DeviceSession) {
        sessionStateJob?.cancel()
        sessionStateJob = viewModelScope.launch {
            activeSession.state.collect { sessionState ->
                _state.update { it.copy(sessionLabel = sessionState.name) }
                when (sessionState) {
                    DeviceSessionState.STARTED -> attachCamera(activeSession)
                    DeviceSessionState.STOPPED -> handleSessionStopped(activeSession)
                    else -> Unit
                }
            }
        }
        sessionErrorJob?.cancel()
        sessionErrorJob = viewModelScope.launch {
            activeSession.errors.collect { error ->
                Log.e(TAG, "Session error: ${error.description}")
                if (error == DeviceSessionError.DAT_APP_ON_THE_GLASSES_UPDATE_REQUIRED) {
                    _state.update { it.copy(firmwareUpdateRequired = true) }
                    setMessage("The glasses need an update before the camera can be used.")
                } else {
                    setMessage("Glasses session error: ${error.description}")
                }
            }
        }
    }

    private fun handleSessionStopped(stopped: DeviceSession) {
        if (session !== stopped) return
        clearStreamRefs()
        session = null
        sessionStateJob?.cancel()
        sessionErrorJob?.cancel()
        _state.update {
            it.copy(sessionLabel = DeviceSessionState.STOPPED.name, streamActive = false)
        }
    }

    private fun attachCamera(activeSession: DeviceSession) {
        if (camera != null) return
        activeSession.addCamera(
            StreamConfiguration(
                videoQuality = VideoQuality.MEDIUM,
                frameRate = 24,
                // Compressed (HEVC) frames, as in Meta's sample: Phase A
                // identifies products from capturePhoto() stills, and the
                // live frames are only counted as a liveness signal, so
                // there is no reason to pay uncompressed-YUV bandwidth.
                compressVideo = true,
            ),
        ).fold(
            onSuccess = { addedCamera ->
                camera = addedCamera
                val addedStream = addedCamera.stream
                stream = addedStream
                // Subscribe before start() so no transitions are missed.
                observeStream(addedStream)
                addedStream.start().onFailure { error, _ ->
                    setMessage("Could not start the glasses camera: ${error.description}")
                    stopCamera()
                }
            },
            onFailure = { error, _ ->
                setMessage("Could not attach the glasses camera: ${error.description}")
            },
        )
    }

    private fun observeStream(activeStream: Stream) {
        streamStateJob?.cancel()
        streamStateJob = viewModelScope.launch {
            activeStream.state.collect { streamState ->
                val terminal =
                    streamState == StreamState.STOPPED || streamState == StreamState.CLOSED
                _state.update {
                    it.copy(
                        streamLabel = streamState.name,
                        isStreaming = streamState == StreamState.STREAMING,
                        streamActive =
                            streamState == StreamState.STREAMING ||
                                streamState == StreamState.STARTED,
                    )
                }
                if (terminal) clearStreamRefs()
            }
        }
        streamErrorJob?.cancel()
        streamErrorJob = viewModelScope.launch {
            activeStream.errorStream.collect { error ->
                Log.e(TAG, "Stream error: ${error.description}")
                if (error == StreamError.CRITICAL_STREAM_ERROR) {
                    setMessage("The glasses camera stream failed: ${error.description}")
                    clearStreamRefs()
                }
                // STREAM_ERROR is informational per the SDK docs; the
                // stream continues, so it is only logged.
            }
        }
        videoJob?.cancel()
        frameCount = 0
        videoJob = viewModelScope.launch {
            // Frames are counted as a liveness signal only. Product
            // identification runs on capturePhoto() stills (see
            // GlassesCameraSource) — the docs do not specify an
            // uncompressed pixel layout stable enough to decode frames
            // into bitmaps, so Phase A deliberately does not try.
            activeStream.videoStream.collect {
                frameCount += 1
                if (frameCount % 30 == 0) {
                    _state.update { it.copy(framesReceived = frameCount) }
                }
            }
        }
    }

    private fun clearStreamRefs() {
        videoJob?.cancel(); videoJob = null
        streamStateJob?.cancel(); streamStateJob = null
        streamErrorJob?.cancel(); streamErrorJob = null
        stream = null
        camera = null
        _state.update {
            it.copy(
                streamLabel = StreamState.STOPPED.name,
                streamActive = false,
                isStreaming = false,
            )
        }
    }

    /**
     * Captures one photo from the glasses camera and returns it as a
     * Bitmap, or null when the stream isn't active or the capture failed.
     * Only one capture can be in flight at a time (SDK constraint).
     */
    suspend fun capturePhotoBitmap(): Bitmap? {
        val activeStream = stream ?: return null
        if (!_state.value.streamActive || _state.value.capturing) return null
        _state.update { it.copy(capturing = true) }
        try {
            var bitmap: Bitmap? = null
            activeStream.capturePhoto().fold(
                onSuccess = { photoData -> bitmap = photoData.toBitmap() },
                onFailure = { error, _ ->
                    setMessage("Photo capture failed: ${error.description}")
                },
            )
            if (bitmap == null) {
                setMessage("The glasses returned a photo that could not be decoded.")
            } else {
                _state.update { it.copy(lastPhoto = bitmap) }
            }
            return bitmap
        } finally {
            _state.update { it.copy(capturing = false) }
        }
    }

    /** Stops the camera and the session. Both are terminal in the SDK;
     *  the next start builds fresh ones. */
    fun stopCamera() {
        val currentCamera = camera
        val currentSession = session
        clearStreamRefs()
        // Stopping the camera invalidates it and its stream; stopping the
        // session cascades to any remaining capabilities.
        currentCamera?.stop()
        currentSession?.stop()
        session = null
        sessionStateJob?.cancel()
        sessionErrorJob?.cancel()
    }

    /* -------------------------------------------------------------- misc */

    fun speak(text: String) = tts.speak(text)

    private fun setMessage(text: String) {
        Log.i(TAG, text)
        _state.update { it.copy(message = text) }
    }

    override fun onCleared() {
        super.onCleared()
        stopCamera()
        deviceNameJobs.values.forEach { it.cancel() }
        tts.shutdown()
    }

    private companion object {
        const val TAG = "GlassesViewModel"
    }
}
