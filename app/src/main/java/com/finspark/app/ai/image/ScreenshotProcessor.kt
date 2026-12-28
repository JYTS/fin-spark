package com.finspark.app.ai.image

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import android.util.Base64
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.graphics.scale
import androidx.exifinterface.media.ExifInterface
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

enum class ScreenshotFailureKind {
    UNREADABLE_URI,
    TOO_LARGE_RAW,
    DECODE_FAILED,
    COMPRESS_LIMIT_EXCEEDED,
}

data class ProcessedScreenshot(
    val base64DataUri: String,
    val width: Int,
    val height: Int,
    val sizeBytes: Int,
)

sealed interface ScreenshotProcessResult {
    data class Success(val screenshot: ProcessedScreenshot) : ScreenshotProcessResult
    data class Failure(
        val kind: ScreenshotFailureKind,
        val userMessage: String,
    ) : ScreenshotProcessResult
}

/**
 * Processes gallery screenshots into bounded base64 JPEG data URIs for Vision models:
 * - Streaming 20 MB raw input guard (prevents OOM before allocation)
 * - Two-phase BitmapFactory sampling (`inSampleSize`)
 * - All 8 EXIF orientation transforms (rotations + horizontal/vertical flips)
 * - Short edge <= 1024 px and total pixels <= 4_000_000
 * - Iterative JPEG quality + downscale fallback guaranteeing <= 1.5 MiB output
 */
class ScreenshotProcessor(
    private val contentResolver: ContentResolver,
) {
    suspend fun processUri(uri: Uri): ScreenshotProcessResult = withContext(Dispatchers.IO) {
        val ctx = currentCoroutineContext()
        when (val readResult = readBoundedBytesFromUri(uri, MAX_RAW_INPUT_BYTES, ctx::ensureActive)) {
            BoundedReadResult.Unreadable -> ScreenshotProcessResult.Failure(
                kind = ScreenshotFailureKind.UNREADABLE_URI,
                userMessage = "无法读取所选图片，请重新选择截图",
            )
            BoundedReadResult.ExceededLimit -> ScreenshotProcessResult.Failure(
                kind = ScreenshotFailureKind.TOO_LARGE_RAW,
                userMessage = "原图超过 20 MB 上限，请选择更小的截图",
            )
            is BoundedReadResult.Success -> {
                if (readResult.bytes.isEmpty()) {
                    ScreenshotProcessResult.Failure(
                        kind = ScreenshotFailureKind.DECODE_FAILED,
                        userMessage = "所选图片文件为空，请重新选择有效截图",
                    )
                } else {
                    processRawBytes(readResult.bytes, ctx::ensureActive)
                }
            }
        }
    }

    /**
     * Decodes a small independent thumbnail on [Dispatchers.IO] without Coil/Glide
     * and without sharing any Bitmap that will be recycled during upload encoding.
     */
    suspend fun decodeThumbnail(
        uri: Uri,
        maxSidePx: Int = DEFAULT_THUMBNAIL_MAX_SIDE,
    ): ImageBitmap? = withContext(Dispatchers.IO) {
        val ctx = currentCoroutineContext()
        var decoded: Bitmap? = null
        try {
            val readResult = readBoundedBytesFromUri(uri, MAX_RAW_INPUT_BYTES, ctx::ensureActive)
            val rawBytes = (readResult as? BoundedReadResult.Success)?.bytes
                ?.takeIf { it.isNotEmpty() }
                ?: return@withContext null
            val exifOrientation = readExifOrientation(rawBytes)
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@withContext null

            val sampleSize = computeInSampleSize(
                srcWidth = bounds.outWidth,
                srcHeight = bounds.outHeight,
                maxShortSide = maxSidePx,
                maxPixels = maxSidePx * maxSidePx,
            )
            decoded = BitmapFactory.decodeByteArray(
                rawBytes,
                0,
                rawBytes.size,
                BitmapFactory.Options().apply { inSampleSize = sampleSize },
            ) ?: return@withContext null

            val oriented = applyExifOrientation(decoded, exifOrientation)
            if (oriented !== decoded) {
                decoded.recycle()
                decoded = null
            }
            oriented.asImageBitmap()
        } catch (e: CancellationException) {
            decoded?.let { if (!it.isRecycled) it.recycle() }
            throw e
        } catch (_: Throwable) {
            decoded?.let { if (!it.isRecycled) it.recycle() }
            null
        }
    }

    suspend fun processBytes(rawBytes: ByteArray): ScreenshotProcessResult = withContext(Dispatchers.IO) {
        val ctx = currentCoroutineContext()
        if (rawBytes.isEmpty()) {
            ScreenshotProcessResult.Failure(
                kind = ScreenshotFailureKind.DECODE_FAILED,
                userMessage = "截图数据为空，请重试",
            )
        } else {
            processRawBytes(rawBytes, ctx::ensureActive)
        }
    }

    suspend fun decodeThumbnail(
        rawBytes: ByteArray,
        maxSidePx: Int = DEFAULT_THUMBNAIL_MAX_SIDE,
    ): ImageBitmap? = withContext(Dispatchers.IO) {
        var decoded: Bitmap? = null
        try {
            if (rawBytes.isEmpty() || rawBytes.size > MAX_RAW_INPUT_BYTES) return@withContext null
            val exifOrientation = readExifOrientation(rawBytes)
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@withContext null

            val sampleSize = computeInSampleSize(
                srcWidth = bounds.outWidth,
                srcHeight = bounds.outHeight,
                maxShortSide = maxSidePx,
                maxPixels = maxSidePx * maxSidePx,
            )
            decoded = BitmapFactory.decodeByteArray(
                rawBytes,
                0,
                rawBytes.size,
                BitmapFactory.Options().apply { inSampleSize = sampleSize },
            ) ?: return@withContext null

            val oriented = applyExifOrientation(decoded, exifOrientation)
            if (oriented !== decoded) {
                decoded.recycle()
                decoded = null
            }
            oriented.asImageBitmap()
        } catch (e: CancellationException) {
            decoded?.let { if (!it.isRecycled) it.recycle() }
            throw e
        } catch (_: Throwable) {
            decoded?.let { if (!it.isRecycled) it.recycle() }
            null
        }
    }

    internal fun processRawBytes(
        rawBytes: ByteArray,
        checkActive: () -> Unit = {},
    ): ScreenshotProcessResult {
        if (rawBytes.size > MAX_RAW_INPUT_BYTES) {
            return ScreenshotProcessResult.Failure(
                kind = ScreenshotFailureKind.TOO_LARGE_RAW,
                userMessage = "原图超过 20 MB 上限，请选择更小的截图",
            )
        }

        val exifOrientation = readExifOrientation(rawBytes)
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            return ScreenshotProcessResult.Failure(
                kind = ScreenshotFailureKind.DECODE_FAILED,
                userMessage = "图片格式无法解码，请选择常见 PNG/JPG/WebP 截图",
            )
        }

        val sampleSize = computeInSampleSize(
            srcWidth = bounds.outWidth,
            srcHeight = bounds.outHeight,
            maxShortSide = MAX_SHORT_SIDE_PX,
            maxPixels = MAX_TOTAL_PIXELS,
        )
        var currentBitmap: Bitmap? = null
        try {
            val decoded = BitmapFactory.decodeByteArray(
                rawBytes,
                0,
                rawBytes.size,
                BitmapFactory.Options().apply { inSampleSize = sampleSize },
            ) ?: return ScreenshotProcessResult.Failure(
                kind = ScreenshotFailureKind.DECODE_FAILED,
                userMessage = "图片解码失败，请重试",
            )
            currentBitmap = decoded

            val oriented = applyExifOrientation(decoded, exifOrientation)
            if (oriented !== decoded) {
                decoded.recycle()
                currentBitmap = oriented
            }

            val (targetW, targetH) = computeTargetDimensions(
                srcWidth = oriented.width,
                srcHeight = oriented.height,
                maxShortSide = MAX_SHORT_SIDE_PX,
                maxPixels = MAX_TOTAL_PIXELS,
            )
            if (targetW < oriented.width || targetH < oriented.height) {
                val scaled = oriented.scale(targetW, targetH)
                if (scaled !== oriented) {
                    oriented.recycle()
                    currentBitmap = scaled
                }
            }

            // Pass 1: JPEG quality ladder at target dimensions
            var working = currentBitmap ?: return ScreenshotProcessResult.Failure(
                kind = ScreenshotFailureKind.DECODE_FAILED,
                userMessage = "图片处理失败",
            )
            var compressed = compressWithinBudget(working, PRIMARY_QUALITY_LADDER, MAX_OUTPUT_JPEG_BYTES, checkActive)

            // Pass 2: Iterative 0.8x downscale fallback (up to 3 rounds) if dense image still > 1.5 MiB
            var round = 0
            while (compressed == null && round < MAX_FALLBACK_DOWNSCALE_ROUNDS) {
                checkActive()
                val nextW = (working.width * FALLBACK_SCALE_FACTOR).roundToInt().coerceAtLeast(1)
                val nextH = (working.height * FALLBACK_SCALE_FACTOR).roundToInt().coerceAtLeast(1)
                if (nextW == working.width && nextH == working.height) break
                val smaller = working.scale(nextW, nextH)
                if (smaller !== working) {
                    working.recycle()
                    working = smaller
                    currentBitmap = smaller
                }
                compressed = compressWithinBudget(working, FALLBACK_QUALITY_LADDER, MAX_OUTPUT_JPEG_BYTES, checkActive)
                round++
            }

            if (compressed == null) {
                return ScreenshotProcessResult.Failure(
                    kind = ScreenshotFailureKind.COMPRESS_LIMIT_EXCEEDED,
                    userMessage = "图片过于复杂，压缩后仍超过 1.5 MB 上限，请裁剪后再试",
                )
            }

            val finalWidth = working.width
            val finalHeight = working.height
            val base64 = Base64.encodeToString(compressed, Base64.NO_WRAP)
            return ScreenshotProcessResult.Success(
                ProcessedScreenshot(
                    base64DataUri = "data:image/jpeg;base64,$base64",
                    width = finalWidth,
                    height = finalHeight,
                    sizeBytes = compressed.size,
                ),
            )
        } catch (e: CancellationException) {
            throw e
        } catch (_: OutOfMemoryError) {
            return ScreenshotProcessResult.Failure(
                kind = ScreenshotFailureKind.TOO_LARGE_RAW,
                userMessage = "图片分辨率过大导致内存不足，请裁剪后重试",
            )
        } catch (_: Throwable) {
            return ScreenshotProcessResult.Failure(
                kind = ScreenshotFailureKind.DECODE_FAILED,
                userMessage = "截图处理失败，请重试",
            )
        } finally {
            currentBitmap?.let { bmp ->
                if (!bmp.isRecycled) bmp.recycle()
            }
        }
    }

    private fun readBoundedBytesFromUri(
        uri: Uri,
        maxBytes: Int,
        onChunk: () -> Unit = {},
    ): BoundedReadResult {
        return try {
            val stream = contentResolver.openInputStream(uri) ?: return BoundedReadResult.Unreadable
            stream.use { readBoundedBytes(it, maxBytes, onChunk) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            BoundedReadResult.Unreadable
        }
    }

    private fun readExifOrientation(rawBytes: ByteArray): Int = try {
        ExifInterface(ByteArrayInputStream(rawBytes)).getAttributeInt(
            ExifInterface.TAG_ORIENTATION,
            ExifInterface.ORIENTATION_NORMAL,
        )
    } catch (_: Exception) {
        ExifInterface.ORIENTATION_NORMAL
    }

    private fun applyExifOrientation(bitmap: Bitmap, orientation: Int): Bitmap {
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.setScale(-1f, 1f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.setRotate(180f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> {
                matrix.setRotate(180f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.setRotate(90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.setRotate(90f)
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.setRotate(-90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.setRotate(-90f)
            else -> return bitmap
        }
        return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
    }

    private fun compressWithinBudget(
        bitmap: Bitmap,
        qualities: IntArray,
        maxBytes: Int,
        checkActive: () -> Unit = {},
    ): ByteArray? {
        val out = ByteArrayOutputStream()
        for (quality in qualities) {
            checkActive()
            out.reset()
            val ok = bitmap.compress(Bitmap.CompressFormat.JPEG, quality, out)
            if (!ok) continue
            if (out.size() <= maxBytes) {
                return out.toByteArray()
            }
        }
        return null
    }

    companion object {
        const val MAX_RAW_INPUT_BYTES: Int = 20 * 1024 * 1024 // 20 MiB
        const val MAX_OUTPUT_JPEG_BYTES: Int = 1_572_864 // 1.5 MiB
        const val MAX_SHORT_SIDE_PX: Int = 1024
        const val MAX_TOTAL_PIXELS: Int = 4_000_000
        const val DEFAULT_THUMBNAIL_MAX_SIDE: Int = 360

        private val PRIMARY_QUALITY_LADDER = intArrayOf(85, 75, 65, 55, 45)
        private val FALLBACK_QUALITY_LADDER = intArrayOf(65, 55, 45)
        private const val FALLBACK_SCALE_FACTOR = 0.8f
        private const val MAX_FALLBACK_DOWNSCALE_ROUNDS = 3

        internal sealed interface BoundedReadResult {
            data class Success(val bytes: ByteArray) : BoundedReadResult
            data object ExceededLimit : BoundedReadResult
            data object Unreadable : BoundedReadResult
        }

        /**
         * Streaming bounded reader distinguishing empty streams from over-limit inputs.
         */
        internal fun readBoundedBytes(
            stream: InputStream,
            maxBytes: Int,
            onChunk: () -> Unit = {},
        ): BoundedReadResult {
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(16 * 1024)
            var total = 0
            while (true) {
                onChunk()
                val read = stream.read(buffer)
                if (read < 0) break
                if (read == 0) continue
                total += read
                if (total > maxBytes) {
                    return BoundedReadResult.ExceededLimit
                }
                out.write(buffer, 0, read)
            }
            return BoundedReadResult.Success(out.toByteArray())
        }

        /**
         * Computes power-of-2 `inSampleSize` against target dimensions so tall/scrolling
         * screenshots (e.g. 1080x25000) are downsampled during decode instead of allocating OOM bitmaps.
         */
        fun computeInSampleSize(
            srcWidth: Int,
            srcHeight: Int,
            maxShortSide: Int = MAX_SHORT_SIDE_PX,
            maxPixels: Int = MAX_TOTAL_PIXELS,
        ): Int {
            if (srcWidth <= 0 || srcHeight <= 0) return 1
            val (targetW, targetH) = computeTargetDimensions(srcWidth, srcHeight, maxShortSide, maxPixels)
            var sampleSize = 1
            while ((srcWidth / (sampleSize * 2)) >= targetW && (srcHeight / (sampleSize * 2)) >= targetH) {
                sampleSize *= 2
            }
            return sampleSize
        }

        /**
         * Computes exact aspect-preserving target dimensions satisfying BOTH
         * `min(w, h) <= maxShortSide` AND `w * h <= maxPixels`.
         */
        fun computeTargetDimensions(
            srcWidth: Int,
            srcHeight: Int,
            maxShortSide: Int = MAX_SHORT_SIDE_PX,
            maxPixels: Int = MAX_TOTAL_PIXELS,
        ): Pair<Int, Int> {
            if (srcWidth <= 0 || srcHeight <= 0) return 1 to 1
            val shortSide = min(srcWidth, srcHeight)
            val shortScale = if (shortSide > maxShortSide) {
                maxShortSide.toDouble() / shortSide.toDouble()
            } else {
                1.0
            }
            val totalPixels = srcWidth.toDouble() * srcHeight.toDouble()
            val pixelScale = if (totalPixels > maxPixels.toDouble()) {
                sqrt(maxPixels.toDouble() / totalPixels)
            } else {
                1.0
            }
            val scale = min(1.0, min(shortScale, pixelScale))
            val targetW = floor(srcWidth * scale).toInt().coerceAtLeast(1)
            val targetH = floor(srcHeight * scale).toInt().coerceAtLeast(1)
            return targetW to targetH
        }
    }
}
