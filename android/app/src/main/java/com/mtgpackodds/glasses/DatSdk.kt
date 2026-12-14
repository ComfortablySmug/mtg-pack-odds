package com.mtgpackodds.glasses

import android.app.Activity
import android.content.Context
import android.util.Log
import com.meta.wearable.dat.core.Wearables
import com.meta.wearable.dat.core.selectors.AutoDeviceSelector
import com.meta.wearable.dat.core.selectors.DeviceSelector
import com.meta.wearable.dat.core.types.DeviceIdentifier
import com.meta.wearable.dat.core.types.Permission
import com.meta.wearable.dat.core.types.PermissionStatus
import com.meta.wearable.dat.core.types.RegistrationState
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

/**
 * Thin adapter over the Meta Wearables DAT SDK's `Wearables` entry point.
 *
 * Every call into `com.meta.wearable.dat.core.Wearables` lives in this file,
 * so if a future SDK release renames or moves something, this is the only
 * place that changes. Everything here traces to Meta's official DAT docs and
 * the CameraAccess sample in github.com/meta/meta-wearables-dat-android
 * (SDK 1.1.0). See INTEGRATION_NOTES.md for the doc trail and the points
 * that could not be verified from the docs alone.
 *
 * Nothing outside the `com.mtgpackodds.glasses` package touches the SDK.
 */
object DatSdk {

    private const val TAG = "DatSdk"

    /** URL scheme the Meta AI app uses to return to this app after the
     *  registration flow. Must match the scheme declared on MainActivity in
     *  AndroidManifest.xml and the scheme registered for the project in the
     *  Wearables Developer Center. */
    const val REGISTRATION_CALLBACK_SCHEME = "mtgpackodds"

    /** The single device selector used for registration state, the active
     *  device flow, and session creation, so all three agree on the device. */
    val deviceSelector: DeviceSelector by lazy { AutoDeviceSelector() }

    /** Input value for the camera-permission request contract below. */
    val cameraPermission: Permission = Permission.CAMERA

    /**
     * Activity-result contract that asks the glasses (via the Meta AI app)
     * for a DAT permission. The result is a DatResult<PermissionStatus, *>;
     * read it with `result.getOrDefault(PermissionStatus.Denied)` exactly
     * as Meta's CameraAccess sample does, so the DatResult type itself
     * never has to be named. Creating the contract does not require the
     * SDK to be initialized yet — the sample registers its launcher the
     * same way, before initialize() runs.
     */
    fun cameraPermissionContract() = Wearables.RequestPermissionContract()

    /**
     * Initializes the SDK. Must be called before any other Wearables API.
     * Returns true on success; failures are logged with the SDK's typed
     * error description. Per Meta's sample, call this only after the
     * Android Bluetooth/Internet permissions have been granted.
     */
    fun initialize(context: Context): Boolean {
        var ok = false
        Wearables.initialize(context.applicationContext)
            .onSuccess { ok = true }
            .onFailure { error, _ ->
                Log.e(TAG, "Wearables.initialize failed: ${error.description}")
            }
        return ok
    }

    /** Registration state stream; REGISTERED is the only value the flow
     *  gates on — anything else is treated as "not registered". */
    val registrationState: StateFlow<RegistrationState>
        get() = Wearables.registrationState

    fun isRegistered(state: RegistrationState): Boolean =
        state == RegistrationState.REGISTERED

    /** Hands the user to the Meta AI app to register this app with their
     *  glasses. Completion arrives via [registrationState] and the
     *  registration callback intent filter on MainActivity. */
    fun startRegistration(activity: Activity) {
        Wearables.startRegistration(activity)
    }

    fun startUnregistration(activity: Activity) {
        Wearables.startUnregistration(activity)
    }

    /** Identifiers of glasses currently known to the SDK. */
    val devices: Flow<Set<DeviceIdentifier>>
        get() = Wearables.devices

    /**
     * Display name for a device, from the SDK's per-device metadata flow
     * (the same `Wearables.devicesMetadata[id]` access pattern Meta's
     * sample uses). Emits null while no name is known.
     */
    fun deviceName(deviceId: DeviceIdentifier): Flow<String?> =
        Wearables.devicesMetadata[deviceId]?.map { metadata ->
            metadata.name.ifEmpty { null }
        } ?: flowOf(null)

    /** Flow of the selector's active device; null when none is active.
     *  The element type is the SDK's device handle — we only need to know
     *  whether one exists, so it is exposed as Flow<Any?>. */
    fun activeDeviceFlow(): Flow<Any?> = deviceSelector.activeDeviceFlow()

    /** Suspend permission check that does NOT redirect to the Meta AI app.
     *  Returns true only when the camera permission is already granted;
     *  false when denied or when the check itself fails. */
    suspend fun isCameraPermissionGranted(): Boolean {
        var granted = false
        Wearables.checkPermissionStatus(Permission.CAMERA)
            .onSuccess { status -> granted = status == PermissionStatus.Granted }
            .onFailure { error, _ ->
                Log.w(TAG, "checkPermissionStatus(CAMERA) failed: ${error.description}")
            }
        return granted
    }

    /**
     * Creates a device session against the auto-selected glasses. The
     * result is the SDK's DatResult — callers use fold/onSuccess/onFailure
     * on it directly, so its type never has to be named outside this
     * package. The returned session is NOT started yet; subscribe to its
     * state/errors first, then call start() (per the SDK lifecycle docs).
     */
    fun createSession() = Wearables.createSession(deviceSelector)
}
