package io.github.jeremiahcallahan.spokecanvas

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import io.github.jeremiahcallahan.spokecanvas.ble.AndroidBleTransport
import io.github.jeremiahcallahan.spokecanvas.imaging.ImagingResult
import io.github.jeremiahcallahan.spokecanvas.ui.SpokeCanvasScreen
import io.github.jeremiahcallahan.spokecanvas.ui.SpokeCanvasTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {

    private lateinit var viewModel: SpokeCanvasViewModel
    private val loaderScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        viewModel = SpokeCanvasViewModel(
            transport = AndroidBleTransport(applicationContext),
            slotStore = SharedPrefsWheelStore(applicationContext),
            albumStore = SharedPrefsAlbumStore(applicationContext),
            labelStore = SharedPrefsResourceLabelStore(applicationContext),
        )

        setContent {
            SpokeCanvasTheme {
                val state by viewModel.uiState.collectAsState()
                var hasBlePermissions by remember { mutableStateOf(checkBlePermissions()) }

                val permissionLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.RequestMultiplePermissions(),
                ) { results ->
                    hasBlePermissions = results.values.all { it } && checkBlePermissions()
                    if (!hasBlePermissions) {
                        viewModel.reportError("Bluetooth Scan & Connect permissions are required to find lights.")
                    }
                }

                val photoPickerLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.PickVisualMedia(),
                ) { uri ->
                    if (uri != null) {
                        loaderScope.launch {
                            val decoded = AndroidMediaLoader.load(contentResolver, uri)
                            withContext(Dispatchers.Main) {
                                when (decoded) {
                                    is ImagingResult.Success -> viewModel.selectImportedMediaForPreview(
                                        label = "Imported Media",
                                        media = decoded.value,
                                    )
                                    is ImagingResult.Failure -> viewModel.reportError("Could not load media: ${decoded.error}")
                                }
                            }
                        }
                    }
                }

                SpokeCanvasScreen(
                    state = state,
                    hasBlePermissions = hasBlePermissions,
                    onRequestBlePermissions = {
                        permissionLauncher.launch(
                            arrayOf(
                                Manifest.permission.BLUETOOTH_SCAN,
                                Manifest.permission.BLUETOOTH_CONNECT,
                            ),
                        )
                    },
                    onSelectSlot = viewModel::selectWheelSlot,
                    onStartScan = viewModel::startScan,
                    onStopScan = viewModel::stopScan,
                    onToggleShowUnnamed = viewModel::setShowUnnamedDevices,
                    onPairAndConnect = viewModel::pairAndConnect,
                    onConnectActiveSlot = viewModel::connectActiveSlot,
                    onDisconnect = viewModel::disconnect,
                    onForgetActiveSlot = viewModel::forgetActiveSlot,
                    onToggleSleep = viewModel::toggleSleep,
                    onBrightnessChange = viewModel::setBrightness,
                    onReverseChange = viewModel::setReverseDisplay,
                    onGammaChange = viewModel::setGammaEnabled,
                    onSlideshowIntervalChange = viewModel::setSlideshowIntervalSeconds,
                    onSlideshowRandomChange = viewModel::setSlideshowRandomOrder,
                    onGifSpeedChange = viewModel::setGifSpeedMultiplier,
                    onApplyAutoSleep = viewModel::configureAutoSleep,
                    onRenameLight = viewModel::renameActiveLight,
                    onFramingChange = viewModel::updateFraming,
                    onSelectPreset = viewModel::selectPresetForPreview,
                    onUploadSelected = viewModel::uploadSelectedPreview,
                    onPickLocalMedia = {
                        photoPickerLauncher.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                        )
                    },
                    onCancelUpload = viewModel::cancelUpload,
                    onPlayStored = viewModel::playStoredItem,
                    onPlayAllStored = viewModel::playAllStoredItems,
                    onDeleteStored = viewModel::deleteStoredItem,
                    onClearAllStorage = viewModel::clearAllLightStorage,
                    onSaveAlbum = viewModel::saveAlbum,
                    onDeleteAlbum = viewModel::deleteAlbum,
                    onPlayAlbum = viewModel::uploadAndPlayAlbum,
                    onMergeAsGif = viewModel::mergePresetsAsGifAndPreview,
                    onSetHallMonitorActive = viewModel::setHallMonitorActive,
                    onResetHallMonitor = viewModel::resetHallMonitor,
                    onDismissHallFault = viewModel::dismissHallFault,
                    onDismissBanner = viewModel::dismissBanner,
                )
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        loaderScope.cancel()
        viewModel.onClearedForTest()
    }

    private fun checkBlePermissions(): Boolean {
        val scan = ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED
        val connect = ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
        return scan && connect
    }
}
