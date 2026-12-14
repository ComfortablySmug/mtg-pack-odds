package com.mtgpackodds

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.core.content.ContextCompat
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.darkColorScheme
import com.meta.wearable.dat.core.types.PermissionStatus
import com.mtgpackodds.glasses.DatSdk
import com.mtgpackodds.glasses.GlassesViewModel

class MainActivity : ComponentActivity() {

    // Shared with PackOddsApp (same ViewModel store).
    private val glassesVm: GlassesViewModel by viewModels()

    /* ---- DAT (glasses) permission plumbing --------------------------
     * The DAT camera permission is granted in the Meta AI app, not in a
     * system dialog: the SDK's RequestPermissionContract routes the user
     * there and delivers the result here. Mirrors Meta's CameraAccess
     * sample, including reading the result via getOrDefault. */
    private var datPermissionCallback: ((Boolean) -> Unit)? = null

    private val datPermissionLauncher =
        registerForActivityResult(DatSdk.cameraPermissionContract()) { result ->
            val callback = datPermissionCallback
            datPermissionCallback = null
            callback?.invoke(
                result.getOrDefault(PermissionStatus.Denied) == PermissionStatus.Granted
            )
        }

    /** Asks the glasses for the DAT camera permission (via Meta AI app). */
    fun requestGlassesCameraPermission(onResult: (Boolean) -> Unit) {
        datPermissionCallback = onResult
        datPermissionLauncher.launch(DatSdk.cameraPermission)
    }

    /* The Android permissions the DAT SDK needs. BLUETOOTH and INTERNET
     * are install-time; BLUETOOTH_CONNECT is a runtime permission on
     * Android 12+. Requested when glasses mode is first used so
     * phone-only users are never prompted. */
    private val datPermissionsLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            if (hasDatBluetoothPermission()) glassesVm.initialize()
            else glassesVm.onAndroidPermissionsDenied()
        }

    private fun hasDatBluetoothPermission(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
            ContextCompat.checkSelfPermission(
                this, Manifest.permission.BLUETOOTH_CONNECT
            ) == PackageManager.PERMISSION_GRANTED

    /** Called when glasses mode opens: grant Bluetooth, then init DAT. */
    fun ensureGlassesReady() {
        if (hasDatBluetoothPermission()) {
            glassesVm.initialize()
        } else {
            datPermissionsLauncher.launch(
                arrayOf(
                    Manifest.permission.BLUETOOTH,
                    Manifest.permission.BLUETOOTH_CONNECT,
                    Manifest.permission.INTERNET
                )
            )
        }
    }

    fun registerGlasses() = glassesVm.register(this)

    fun unregisterGlasses() = glassesVm.unregister(this)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                Surface(color = MaterialTheme.colorScheme.background) {
                    PackOddsApp(
                        glassesVm = glassesVm,
                        onEnsureGlassesReady = { ensureGlassesReady() },
                        onRegisterGlasses = { registerGlasses() },
                        onUnregisterGlasses = { unregisterGlasses() },
                        onRequestDatPermission = { cb -> requestGlassesCameraPermission(cb) }
                    )
                }
            }
        }
    }
}
