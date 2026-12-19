package io.lakio.dorsal.ui.pairing

import android.graphics.ImageFormat
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.assertNull
import org.junit.jupiter.api.Test

/**
 * The luma the scan hands ZXing (R-1.6 device run): the Y plane when the camera packs the rows,
 * repacked when it pads them, and null for any other format or a short buffer — such a frame is
 * skipped, never misread as luma.
 */
class ExtractLumaTest {

    @Test
    fun `the Y plane stands when the rows are packed`() {
        val raw = byteArrayOf(10, 20, 30, 40, 50, 60, 70, 80)

        val luma = extractLuma(ImageFormat.YUV_420_888, width = 4, height = 2, rowStride = 4, raw = raw)

        assertArrayEquals(raw, luma)
    }

    @Test
    fun `the padded Y plane is packed row by row`() {
        // Two rows of 4 bytes, each padded to 6: the decoder must see 8 contiguous bytes.
        val raw = byteArrayOf(1, 2, 3, 4, 9, 9, 5, 6, 7, 8, 9, 9)

        val luma = extractLuma(ImageFormat.YUV_420_888, width = 4, height = 2, rowStride = 6, raw = raw)

        assertArrayEquals(byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8), luma)
    }

    @Test
    fun `any other format answers null`() {
        assertNull(extractLuma(ImageFormat.NV21, width = 4, height = 4, rowStride = 4, raw = ByteArray(16)))
    }

    @Test
    fun `a short buffer answers null`() {
        assertNull(extractLuma(ImageFormat.YUV_420_888, width = 4, height = 4, rowStride = 4, raw = ByteArray(8)))
    }
}
