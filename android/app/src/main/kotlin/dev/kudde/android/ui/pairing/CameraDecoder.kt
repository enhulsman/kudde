package dev.kudde.android.ui.pairing

import android.content.Context
import android.util.Log
import android.util.Size
import android.view.View
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.ReaderException
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import java.util.concurrent.Executors

/** The scan screen's decoder: CameraX's preview and frames, read by ZXing (design D5). */
@Composable
fun rememberCodeDecoder(): CodeDecoder {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    return remember(context, owner) { CameraXDecoder(context, owner) }
}

/**
 * CameraX's back camera (the front one on a phone without it), a preview and an
 * [ImageAnalysis] whose frames ZXing's [QRCodeReader] reads: QR only, TRY_HARDER off.
 * Every text read goes to the flows, which decide what it is; the same text twice in
 * a row goes once. Any camera error is "cannot be opened".
 */
class CameraXDecoder(private val context: Context, private val owner: LifecycleOwner) : CodeDecoder, CameraPreviewSource {
    private var preview: PreviewView? = null

    override fun previewView(context: Context): View =
        preview ?: PreviewView(context).apply {
            // A TextureView: drawn in the composition's own layer, under the frame.
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
        }.also { preview = it }

    override fun start(onText: (String) -> Unit, onCameraFailed: () -> Unit): ScanHandle {
        val main = ContextCompat.getMainExecutor(context)
        val frames = Executors.newSingleThreadExecutor()
        val view = previewView(context) as PreviewView
        var stopped = false
        var failed = false
        var provider: ProcessCameraProvider? = null
        var useCases: Array<androidx.camera.core.UseCase> = emptyArray()
        var bound: androidx.camera.core.Camera? = null
        fun fail(why: String, e: Throwable? = null) {
            Log.w(TAG, "camera: $why", e)
            if (stopped || failed) return
            failed = true
            onCameraFailed()
        }
        val reader = QRCodeReader()
        val hints = mapOf(DecodeHintType.POSSIBLE_FORMATS to listOf(com.google.zxing.BarcodeFormat.QR_CODE))
        var last: String? = null
        val future = ProcessCameraProvider.getInstance(context)
        future.addListener({
            if (stopped) return@addListener
            val cameras = try {
                future.get()
            } catch (e: Exception) {
                return@addListener fail("no camera provider", e)
            }
            provider = cameras
            val selector = when {
                cameras.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA) -> CameraSelector.DEFAULT_BACK_CAMERA
                cameras.hasCamera(CameraSelector.DEFAULT_FRONT_CAMERA) -> CameraSelector.DEFAULT_FRONT_CAMERA
                else -> return@addListener fail("no camera")
            }
            val shown = Preview.Builder().build().also { it.surfaceProvider = view.surfaceProvider }
            val analysis = ImageAnalysis.Builder()
                .setResolutionSelector(
                    ResolutionSelector.Builder().setResolutionStrategy(
                        ResolutionStrategy(Size(1280, 720), ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER),
                    ).build(),
                )
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .build()
            analysis.setAnalyzer(frames) { image ->
                val text = image.use { read(reader, hints, it) }
                if (text != null) main.execute {
                    if (!stopped && text != last) {
                        last = text
                        onText(text)
                    }
                }
            }
            useCases = arrayOf(shown, analysis)
            try {
                val camera = cameras.bindToLifecycle(owner, selector, *useCases).also { bound = it }
                // The privacy switch, another app holding the camera, or a failure.
                camera.cameraInfo.cameraState.observe(owner) { state ->
                    state.error?.let { fail("state error ${it.code}", it.cause) }
                }
            } catch (e: Exception) {
                fail("cannot bind", e)
            }
        }, main)
        return ScanHandle {
            stopped = true
            bound?.cameraInfo?.cameraState?.removeObservers(owner)
            provider?.let { p -> runCatching { p.unbind(*useCases) } }
            frames.shutdown()
        }
    }

    /** The frame's luminance (its Y plane) as ZXing reads it; null when it holds no QR code. */
    private fun read(reader: QRCodeReader, hints: Map<DecodeHintType, Any>, image: ImageProxy): String? {
        val plane = image.planes.firstOrNull() ?: return null
        val rowStride = plane.rowStride
        val width = image.width
        val height = image.height
        val buffer = plane.buffer.duplicate().apply { rewind() }
        val bytes = ByteArray(rowStride * height)
        buffer.get(bytes, 0, minOf(buffer.remaining(), bytes.size))
        return try {
            val source = PlanarYUVLuminanceSource(bytes, rowStride, height, 0, 0, width, height, false)
            reader.decode(BinaryBitmap(HybridBinarizer(source)), hints).text
        } catch (_: ReaderException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        } finally {
            reader.reset()
        }
    }

    private companion object {
        const val TAG = "kudde-scan"
    }
}
