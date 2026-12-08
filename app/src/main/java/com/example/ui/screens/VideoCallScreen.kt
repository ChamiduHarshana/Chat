package com.example.ui.screens

import android.Manifest
import android.graphics.Bitmap
import android.graphics.Matrix
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.CallEnd
import androidx.compose.material.icons.rounded.Cameraswitch
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MicOff
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material.icons.rounded.VideocamOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.R
import com.example.bluetooth.BluetoothPermissionHelper
import com.example.calls.CallState
import com.example.calls.VideoCallUiState
import com.example.ui.theme.StatusConnectedGreen
import com.example.ui.theme.StatusErrorRed
import com.example.ui.theme.StatusWarningAmber
import kotlinx.coroutines.delay
import java.util.Locale
import java.util.concurrent.Executors

@Composable
fun VideoCallScreen(
    uiState: VideoCallUiState,
    remoteVideoFrame: Bitmap?,
    onAcceptCall: () -> Unit,
    onDeclineCall: () -> Unit,
    onEndCall: () -> Unit,
    onToggleMute: () -> Unit,
    onToggleVideo: () -> Unit,
    onFlipCamera: () -> Unit,
    onToggleSpeaker: () -> Unit,
    onSendCameraFrame: (Bitmap) -> Unit
) {
    val context = LocalContext.current
    var hasCallPerms by remember {
        mutableStateOf(
            BluetoothPermissionHelper.hasAudioPermission(context) &&
                BluetoothPermissionHelper.hasCameraPermission(context)
        )
    }
    val permLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) {
        hasCallPerms = BluetoothPermissionHelper.hasAudioPermission(context) &&
            BluetoothPermissionHelper.hasCameraPermission(context)
    }

    LaunchedEffect(Unit) {
        if (!hasCallPerms) {
            permLauncher.launch(
                arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.CAMERA)
            )
        }
    }

    val callState = uiState.callState
    val peerName = when (callState) {
        is CallState.OutgoingRinging -> callState.peerName
        is CallState.IncomingRinging -> callState.peerName
        is CallState.Connected -> callState.peerName
        CallState.Idle -> "BlueChat Peer"
    }

    var elapsedSec by remember { mutableLongStateOf(0L) }
    LaunchedEffect(callState) {
        if (callState is CallState.Connected) {
            while (true) {
                elapsedSec = ((System.currentTimeMillis() - callState.connectedAtMs) / 1000L).coerceAtLeast(0L)
                delay(1000L)
            }
        } else {
            elapsedSec = 0L
        }
    }

    Surface(
        color = Color(0xFF07101F),
        contentColor = Color.White,
        modifier = Modifier
            .fillMaxSize()
            .testTag("video_call_screen")
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            // Remote video canvas or avatar placeholder
            if (remoteVideoFrame != null && !uiState.audioOnlyFallback) {
                Image(
                    bitmap = remoteVideoFrame.asImageBitmap(),
                    contentDescription = "Remote peer video",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Column(
                    modifier = Modifier.align(Alignment.Center),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.25f),
                        modifier = Modifier.size(104.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Rounded.Person,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(52.dp)
                            )
                        }
                    }
                    Text(
                        text = peerName,
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = when (callState) {
                            is CallState.Connected -> String.format(
                                Locale.US,
                                "%02d:%02d • %s",
                                elapsedSec / 60,
                                elapsedSec % 60,
                                uiState.statusNote.ifBlank { "Connected" }
                            )
                            is CallState.IncomingRinging -> uiState.statusNote
                            is CallState.OutgoingRinging -> uiState.statusNote
                            CallState.Idle -> ""
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color.White.copy(alpha = 0.78f)
                    )
                    if (uiState.audioOnlyFallback) {
                        Surface(
                            shape = CircleShape,
                            color = StatusWarningAmber.copy(alpha = 0.22f)
                        ) {
                            Text(
                                text = stringResource(R.string.call_audio_only_badge),
                                style = MaterialTheme.typography.labelMedium,
                                color = StatusWarningAmber,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                            )
                        }
                    }
                }
            }

            // Top badge
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 20.dp, vertical = 14.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = CircleShape,
                    color = Color.Black.copy(alpha = 0.45f)
                ) {
                    Text(
                        text = stringResource(R.string.call_video_title),
                        style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                    )
                }

                // Local CameraX PiP preview when video is active
                if (uiState.isLocalVideoEnabled &&
                    !uiState.audioOnlyFallback &&
                    BluetoothPermissionHelper.hasCameraPermission(context)
                ) {
                    LocalCameraPipPreview(
                        useFrontCamera = uiState.useFrontCamera,
                        onFrame = onSendCameraFrame,
                        modifier = Modifier
                            .size(width = 104.dp, height = 148.dp)
                            .clip(RoundedCornerShape(16.dp))
                    )
                }
            }

            // Bottom call controls
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp, vertical = 28.dp)
            ) {
                if (callState is CallState.IncomingRinging) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        Button(
                            onClick = onDeclineCall,
                            colors = ButtonDefaults.buttonColors(containerColor = StatusErrorRed),
                            shape = RoundedCornerShape(18.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(56.dp)
                                .testTag("call_decline_button")
                        ) {
                            Icon(Icons.Rounded.CallEnd, contentDescription = null)
                            Spacer(modifier = Modifier.size(8.dp))
                            Text(stringResource(R.string.call_decline))
                        }
                        Button(
                            onClick = onAcceptCall,
                            colors = ButtonDefaults.buttonColors(containerColor = StatusConnectedGreen),
                            shape = RoundedCornerShape(18.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(56.dp)
                                .testTag("call_accept_button")
                        ) {
                            Icon(Icons.Rounded.Call, contentDescription = null)
                            Spacer(modifier = Modifier.size(8.dp))
                            Text(stringResource(R.string.call_accept))
                        }
                    }
                } else {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(24.dp))
                            .background(Color.Black.copy(alpha = 0.55f))
                            .padding(vertical = 12.dp, horizontal = 10.dp),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CallCircleAction(
                            icon = if (uiState.isMuted) Icons.Rounded.MicOff else Icons.Rounded.Mic,
                            active = uiState.isMuted,
                            label = "Mute",
                            onClick = onToggleMute
                        )
                        CallCircleAction(
                            icon = if (uiState.isLocalVideoEnabled) Icons.Rounded.Videocam else Icons.Rounded.VideocamOff,
                            active = !uiState.isLocalVideoEnabled,
                            label = "Video",
                            onClick = onToggleVideo
                        )
                        CallCircleAction(
                            icon = Icons.Rounded.Cameraswitch,
                            active = false,
                            label = "Flip",
                            onClick = onFlipCamera
                        )
                        CallCircleAction(
                            icon = Icons.AutoMirrored.Rounded.VolumeUp,
                            active = uiState.speakerphoneOn,
                            label = "Speaker",
                            onClick = onToggleSpeaker
                        )
                        IconButton(
                            onClick = onEndCall,
                            colors = IconButtonDefaults.iconButtonColors(
                                containerColor = StatusErrorRed,
                                contentColor = Color.White
                            ),
                            modifier = Modifier
                                .size(56.dp)
                                .testTag("call_end_button")
                        ) {
                            Icon(Icons.Rounded.CallEnd, contentDescription = stringResource(R.string.call_end))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CallCircleAction(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    active: Boolean,
    label: String,
    onClick: () -> Unit
) {
    IconButton(
        onClick = onClick,
        colors = IconButtonDefaults.iconButtonColors(
            containerColor = if (active) Color.White else Color.White.copy(alpha = 0.16f),
            contentColor = if (active) Color.Black else Color.White
        ),
        modifier = Modifier.size(50.dp)
    ) {
        Icon(icon, contentDescription = label)
    }
}

@Composable
private fun LocalCameraPipPreview(
    useFrontCamera: Boolean,
    onFrame: (Bitmap) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val executor = remember { Executors.newSingleThreadExecutor() }

    DisposableEffect(Unit) {
        onDispose { executor.shutdown() }
    }

    AndroidView(
        factory = { ctx -> PreviewView(ctx) },
        update = { previewView ->
            val cameraProviderFuture = ProcessCameraProvider.getInstance(context)
            cameraProviderFuture.addListener({
                val provider = runCatching { cameraProviderFuture.get() }.getOrNull() ?: return@addListener
                val preview = Preview.Builder().build().apply {
                    setSurfaceProvider(previewView.surfaceProvider)
                }
                val analysis = ImageAnalysis.Builder()
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .build()
                analysis.setAnalyzer(executor) { imageProxy ->
                    try {
                        val bmp = imageProxy.toBitmap()
                        val rotation = imageProxy.imageInfo.rotationDegrees.toFloat()
                        val rotated = if (rotation != 0f) {
                            val matrix = Matrix().apply { postRotate(rotation) }
                            Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, matrix, true)
                        } else {
                            bmp
                        }
                        onFrame(rotated)
                    } catch (_: Exception) {
                    } finally {
                        imageProxy.close()
                    }
                }
                val selector = if (useFrontCamera) {
                    CameraSelector.DEFAULT_FRONT_CAMERA
                } else {
                    CameraSelector.DEFAULT_BACK_CAMERA
                }
                runCatching {
                    provider.unbindAll()
                    provider.bindToLifecycle(lifecycleOwner, selector, preview, analysis)
                }
            }, ContextCompat.getMainExecutor(context))
        },
        modifier = modifier
    )
}
