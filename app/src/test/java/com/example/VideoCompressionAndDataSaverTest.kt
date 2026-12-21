package com.example

import com.example.ui.utils.VideoCompressor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoCompressionAndDataSaverTest {

    @Test
    fun computeTargetDimensions_downscales1080pPortraitAndLandscapeTo480pWithEvenDimensions() {
        val portrait = VideoCompressor.computeTargetDimensions(1080, 1920, VideoCompressor.STANDARD_MAX_SHORT_SIDE_PX)
        assertEquals(480 to 852, portrait)

        val landscape = VideoCompressor.computeTargetDimensions(1920, 1080, VideoCompressor.STANDARD_MAX_SHORT_SIDE_PX)
        assertEquals(852 to 480, landscape)
    }

    @Test
    fun computeTargetDimensions_downscalesTo360pForDataSaverProfile() {
        val portrait360 = VideoCompressor.computeTargetDimensions(480, 854, VideoCompressor.DATA_SAVER_MAX_SHORT_SIDE_PX)
        assertEquals(360 to 640, portrait360)

        val landscape360 = VideoCompressor.computeTargetDimensions(1280, 720, VideoCompressor.DATA_SAVER_MAX_SHORT_SIDE_PX)
        assertEquals(640 to 360, landscape360)
    }

    @Test
    fun computeTargetDimensions_neverUpscalesSmallerOrUnknownVideos() {
        assertNull(VideoCompressor.computeTargetDimensions(360, 640, VideoCompressor.STANDARD_MAX_SHORT_SIDE_PX))
        assertNull(VideoCompressor.computeTargetDimensions(240, 426, VideoCompressor.STANDARD_MAX_SHORT_SIDE_PX))
        assertNull(VideoCompressor.computeTargetDimensions(480, 854, VideoCompressor.STANDARD_MAX_SHORT_SIDE_PX))
        assertNull(VideoCompressor.computeTargetDimensions(0, 0, VideoCompressor.STANDARD_MAX_SHORT_SIDE_PX))
    }

    @Test
    fun shouldSkipCompression_neverSkipsHighResolutionVideos() {
        assertFalse(
            VideoCompressor.shouldSkipCompression(
                sizeBytes = 1_500_000L,
                effectiveWidth = 1080,
                effectiveHeight = 1920,
                bitrateBps = 900_000,
                maxShortSidePx = VideoCompressor.STANDARD_MAX_SHORT_SIDE_PX,
                targetBitrateBps = VideoCompressor.STANDARD_TARGET_VIDEO_BITRATE_BPS
            )
        )
        assertTrue(
            VideoCompressor.shouldSkipCompression(
                sizeBytes = 1_500_000L,
                effectiveWidth = 360,
                effectiveHeight = 640,
                bitrateBps = 500_000,
                maxShortSidePx = VideoCompressor.STANDARD_MAX_SHORT_SIDE_PX,
                targetBitrateBps = VideoCompressor.STANDARD_TARGET_VIDEO_BITRATE_BPS
            )
        )
    }

    @Test
    fun selectPlaybackVideoUrl_switchesBetween360pAndStandard480p() {
        val standardUrl = "https://cdn.example.com/yousnap__user__1.mp4"
        val lowResUrl = "https://cdn.example.com/yousnap__user__1_360p.mp4"

        assertEquals(
            lowResUrl,
            VideoCompressor.selectPlaybackVideoUrl(standardUrl, lowResUrl, dataSaverEnabled = true)
        )
        assertEquals(
            standardUrl,
            VideoCompressor.selectPlaybackVideoUrl(standardUrl, lowResUrl, dataSaverEnabled = false)
        )
        assertEquals(
            standardUrl,
            VideoCompressor.selectPlaybackVideoUrl(standardUrl, "", dataSaverEnabled = true)
        )
    }
}
