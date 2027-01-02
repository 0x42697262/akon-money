package com.wineff.akonmoney.ui.feature.scan.capture

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.compose.CameraXViewfinder
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.core.SurfaceRequest
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.lifecycle.awaitInstance
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.wineff.akonmoney.domain.scan.ScanBatchLimits
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.components.LoadingScreen
import com.wineff.akonmoney.ui.core.icons.AkonIcons
import com.wineff.akonmoney.ui.core.icons.ScanIcons
import com.wineff.akonmoney.ui.core.navigation.LocalRouteNavigator
import com.wineff.akonmoney.ui.core.navigation.Route
import com.wineff.akonmoney.ui.core.navigation.ScanSource
import com.wineff.akonmoney.ui.core.navigation.routeViewModel
import com.wineff.akonmoney.ui.core.theme.padding
import com.wineff.akonmoney.ui.feature.scan.R
import kotlinx.coroutines.awaitCancellation
import java.io.File
import java.util.concurrent.Executor

private val ShutterSize = 72.dp
private val ShutterRing = 4.dp
private val GuideShape = RoundedCornerShape(12.dp)
private val GuideStroke = 2.dp
private val GlyphSize = 72.dp
private val GalleryPlaceholder = 48.dp
private const val SETTINGS_SCHEME = "package"

fun cameraAllowed(context: Context): Boolean =
    context.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

@Stable
class CaptureActions(
    val onClose: () -> Unit = {},
    val onShutter: () -> Unit = {},
    val onGallery: () -> Unit = {},
    val onAllow: () -> Unit = {},
    val onOpenSettings: () -> Unit = {},
    val onDone: () -> Unit = {},
    val crop: CropActions = CropActions(),
)

private class CaptureLaunchers(val requestCamera: () -> Unit, val pickImage: () -> Unit, val pickImages: () -> Unit)

@Composable
fun ScanCaptureScreen(route: Route.ScanCapture) {
    val viewModel = routeViewModel<CaptureViewModel>(route)
    val state by viewModel.state.collectAsStateWithLifecycle()
    val imageCapture =
        remember { ImageCapture.Builder().setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY).build() }
    val permission =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission(), viewModel::onPermission)
    val picker =
        rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
            viewModel.onPicked(uri?.toString())
        }
    val multiPicker =
        rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(ScanBatchLimits.MAX_PHOTOS)) {
            viewModel.onPickedMany(it.map(Uri::toString))
        }
    val launchers =
        remember(permission, picker, multiPicker) {
            val request = PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
            CaptureLaunchers(
                requestCamera = { permission.launch(Manifest.permission.CAMERA) },
                pickImage = { picker.launch(request) },
                pickImages = { if (route.target == null) multiPicker.launch(request) else picker.launch(request) },
            )
        }
    CaptureEffects(viewModel, launchers)
    BackHandler(onBack = viewModel::leave)
    val actions = rememberCaptureActions(viewModel, imageCapture, launchers, route.target)
    if (state.lostPhotos > 0) LostPhotosDialog(state.lostPhotos, viewModel::dismissLost)
    when (val step = state.step) {
        CaptureStep.Camera -> CameraContent(imageCapture, actions, state.added)

        is CaptureStep.Permission -> PermissionContent(step.denied, actions)

        CaptureStep.Picking, CaptureStep.Loading -> LoadingScreen(Modifier.fillMaxSize().background(Color.Black))

        is CaptureStep.Crop ->
            CropContent(step, state.source, actions.crop, CropPlace(state.position, state.total, state.canTakeAnother))

        is CaptureStep.Failed -> CaptureFailedContent(state.source, step.code, viewModel::retake, viewModel::leave)
    }
}

@Composable
private fun LostPhotosDialog(count: Int, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(text = stringResource(R.string.capture_lost_title)) },
        text = { Text(text = pluralStringResource(R.plurals.capture_lost_text, count, count)) },
        confirmButton = { TextButton(onClick = onDismiss) { Text(text = stringResource(R.string.capture_lost_ok)) } },
    )
}

@Composable
private fun CaptureEffects(viewModel: CaptureViewModel, launchers: CaptureLaunchers) {
    val navigator = LocalRouteNavigator.current
    val context = LocalContext.current
    LaunchedEffect(Unit) {
        when (val step = viewModel.state.value.step) {
            CaptureStep.Picking -> launchers.pickImages()
            is CaptureStep.Permission -> if (!step.denied) launchers.requestCamera()
            else -> Unit
        }
    }
    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                CaptureEvent.Processing -> navigator.replace(Route.ScanProcessing)
                CaptureEvent.Close -> navigator.back()
                CaptureEvent.PickAgain -> launchers.pickImage()
            }
        }
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle, viewModel) {
        val observer = LifecycleEventObserver { _, event ->
            val waiting = viewModel.state.value.step is CaptureStep.Permission
            if (event == Lifecycle.Event.ON_RESUME && waiting && cameraAllowed(context)) viewModel.onPermission(true)
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
}

@Composable
private fun rememberCaptureActions(
    viewModel: CaptureViewModel,
    imageCapture: ImageCapture,
    launchers: CaptureLaunchers,
    target: String?,
): CaptureActions {
    val navigator = LocalRouteNavigator.current
    val context = LocalContext.current
    return remember(viewModel, launchers) {
        CaptureActions(
            onClose = viewModel::leave,
            onShutter = { takePhoto(imageCapture, viewModel) },
            onGallery = { navigator.replace(Route.ScanCapture(ScanSource.Gallery, target)) },
            onAllow = launchers.requestCamera,
            onOpenSettings = {
                val uri = Uri.fromParts(SETTINGS_SCHEME, context.packageName, null)
                context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, uri))
            },
            onDone = viewModel::leave,
            crop =
            CropActions(
                onMove = viewModel::moveCorner,
                onRotate = viewModel::rotate,
                onRetake = viewModel::retake,
                onUse = viewModel::use,
                onClose = viewModel::leave,
                onTakeAnother = viewModel::takeAnother,
            ),
        )
    }
}

private fun takePhoto(imageCapture: ImageCapture, viewModel: CaptureViewModel) {
    val path = viewModel.captureFile()
    val options = ImageCapture.OutputFileOptions.Builder(File(path)).build()
    val main = Handler(Looper.getMainLooper())
    imageCapture.takePicture(
        options,
        Executor { command -> main.post(command) },
        object : ImageCapture.OnImageSavedCallback {
            override fun onImageSaved(output: ImageCapture.OutputFileResults) = viewModel.onCaptured(path)

            override fun onError(exception: ImageCaptureException) = viewModel.onCaptureFailed()
        },
    )
}

@Composable
private fun CameraContent(imageCapture: ImageCapture, actions: CaptureActions, added: Int) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var surfaceRequest by remember { mutableStateOf<SurfaceRequest?>(null) }
    LaunchedEffect(lifecycleOwner) {
        val provider = ProcessCameraProvider.awaitInstance(context)
        val preview = Preview.Builder().build().apply { setSurfaceProvider { request -> surfaceRequest = request } }
        provider.unbindAll()
        provider.bindToLifecycle(lifecycleOwner, CameraSelector.DEFAULT_BACK_CAMERA, preview, imageCapture)
        try {
            awaitCancellation()
        } finally {
            provider.unbindAll()
        }
    }
    Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        surfaceRequest?.let { CameraXViewfinder(surfaceRequest = it, modifier = Modifier.fillMaxSize()) }
        CameraOverlay(actions, added)
    }
}

@Composable
fun CameraOverlay(actions: CaptureActions, added: Int = 0) {
    Column(modifier = Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
        CameraHint(actions, added)
        Box(
            modifier =
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(MaterialTheme.padding.large)
                .border(GuideStroke, Color.White.copy(alpha = GUIDE_ALPHA), GuideShape),
        )
        Row(
            modifier = Modifier.fillMaxWidth().padding(MaterialTheme.padding.large),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = actions.onClose) {
                Icon(AkonIcons.Close, contentDescription = stringResource(R.string.scan_close), tint = Color.White)
            }
            Box(
                modifier =
                Modifier
                    .size(ShutterSize)
                    .border(ShutterRing, Color.White, CircleShape)
                    .padding(ShutterRing * 2)
                    .background(Color.White, CircleShape),
            ) {
                IconButton(
                    onClick = actions.onShutter,
                    modifier = Modifier.fillMaxSize().testTag(TestTags.SCAN_CAMERA_SHUTTER),
                ) {
                    Icon(
                        ScanIcons.PhotoCamera,
                        contentDescription = stringResource(R.string.camera_shutter),
                        tint = Color.Black,
                    )
                }
            }
            if (added == 0) {
                IconButton(onClick = actions.onGallery, modifier = Modifier.testTag(TestTags.SCAN_CAMERA_GALLERY)) {
                    Icon(
                        ScanIcons.PhotoLibrary,
                        contentDescription = stringResource(R.string.camera_gallery),
                        tint = Color.White,
                    )
                }
            } else {
                Spacer(modifier = Modifier.size(GalleryPlaceholder))
            }
        }
    }
}

@Composable
private fun CameraHint(actions: CaptureActions, added: Int) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Text(
            text = stringResource(R.string.camera_hint),
            color = Color.White,
            style = MaterialTheme.typography.bodyLarge,
            textAlign = TextAlign.Center,
            modifier = Modifier.weight(1f).padding(MaterialTheme.padding.medium),
        )
        if (added > 0) {
            TextButton(onClick = actions.onDone, modifier = Modifier.testTag(TestTags.SCAN_CAMERA_DONE)) {
                Text(text = pluralStringResource(R.plurals.camera_done, added, added), color = Color.White)
            }
        }
    }
}

@Composable
fun PermissionContent(denied: Boolean, actions: CaptureActions) {
    Column(
        modifier =
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
            .navigationBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(MaterialTheme.padding.large),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.medium),
    ) {
        IconButton(onClick = actions.onClose, modifier = Modifier.align(Alignment.Start)) {
            Icon(AkonIcons.Close, contentDescription = stringResource(R.string.scan_close))
        }
        Icon(
            ScanIcons.NoPhotography,
            contentDescription = null,
            modifier = Modifier.size(GlyphSize),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = stringResource(R.string.camera_permission_title),
            style = MaterialTheme.typography.headlineSmall,
            textAlign = TextAlign.Center,
        )
        Text(
            text = stringResource(
                if (denied) R.string.camera_permission_denied_text else R.string.camera_permission_text,
            ),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Button(
            onClick = if (denied) actions.onOpenSettings else actions.onAllow,
            modifier = Modifier.fillMaxWidth().testTag(TestTags.SCAN_CAMERA_ALLOW),
        ) { Text(text = stringResource(if (denied) R.string.camera_open_settings else R.string.camera_allow)) }
        OutlinedButton(onClick = actions.onGallery, modifier = Modifier.fillMaxWidth()) {
            Text(text = stringResource(R.string.camera_gallery_instead))
        }
    }
}

private const val GUIDE_ALPHA = 0.7f
