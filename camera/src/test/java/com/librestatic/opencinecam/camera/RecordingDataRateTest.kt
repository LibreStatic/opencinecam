/* SPDX-License-Identifier: Apache-2.0 */
package com.librestatic.opencinecam.camera

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RecordingDataRateTest {
    @Test fun recorderScalesByCaptureRateAndClamps() {
        assertEquals(20_000_000, RecordingDataRate.recorderVideoBps(20_000_000, 30))
        assertEquals(80_000_000, RecordingDataRate.recorderVideoBps(20_000_000, 120))
        assertEquals(8_000_000, RecordingDataRate.recorderVideoBps(1_000_000, 30))
        assertEquals(200_000_000, RecordingDataRate.recorderVideoBps(100_000_000, 240))
    }

    @Test fun slowMotionRecorderBitrateKeepsTheCaptureRatePerFrameShare() {
        // Real time: the file plays at the capture rate, so the bitrate is the recorder rate.
        assertEquals(160_000_000, RecordingDataRate.recorderEncodingBps(20_000_000, 240, 240))
        // 240 fps played at 30: MediaRecorder spreads the bitrate over 30 fps, so an eighth.
        assertEquals(20_000_000, RecordingDataRate.recorderEncodingBps(20_000_000, 240, 30))
        assertEquals(20_000_000, RecordingDataRate.recorderEncodingBps(20_000_000, 120, 30))
        // The 200 Mbps clamp applies to the capture-time rate before the scaling.
        assertEquals(25_000_000, RecordingDataRate.recorderEncodingBps(40_000_000, 240, 30))
    }

    @Test fun gpuPathScalesByEncoderRateAndClampsAt12Mbps() {
        assertEquals(40_000_000, RecordingDataRate.gpuVideoBps(20_000_000, 60))
        assertEquals(12_000_000, RecordingDataRate.gpuVideoBps(8_000_000, 30))
        assertEquals(200_000_000, RecordingDataRate.gpuVideoBps(100_000_000, 120))
    }

    @Test fun timelapseWritesOnlyTheCapturedShareOfTheNominalRate() {
        // One frame per second into a 30 fps timeline: a thirtieth, held at the tenth floor.
        assertEquals(2_000_000L, RecordingDataRate.timelapseVideoBps(20_000_000, 30.0, 1000))
        // Capturing as fast as the project plays is the nominal rate.
        assertEquals(20_000_000L, RecordingDataRate.timelapseVideoBps(20_000_000, 30.0, 33))
        assertTrue(RecordingDataRate.timelapseVideoBps(20_000_000, 30.0, 500) in 2_000_000L..20_000_000L)
    }

    @Test fun bytesPerMinuteAddsAudioAndNeverGoesNegative() {
        assertEquals((20_000_000L + 128_000L) / 8 * 60, RecordingDataRate.bytesPerMinute(20_000_000L, 128_000L))
        assertEquals(0L, RecordingDataRate.bytesPerMinute(-5L, -5L))
    }
}
