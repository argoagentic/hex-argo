package com.argoagentic.hex.speech

import org.junit.Assert.assertEquals
import org.junit.Test

class GigaamModelTest {
    private val gib = 1024L * 1024L * 1024L

    @Test fun recommendedModelFollowsPhoneRam() {
        assertEquals(GigaamModel.Full, GigaamModel.recommendedForRamBytes(8 * gib))
        assertEquals(GigaamModel.Q8, GigaamModel.recommendedForRamBytes(6 * gib))
        assertEquals(GigaamModel.Q6, GigaamModel.recommendedForRamBytes(4 * gib))
        assertEquals(GigaamModel.Q4, GigaamModel.recommendedForRamBytes(2 * gib))
    }

    @Test fun recommendationToleratesAndroidReportingLessRamThanTheBox() {
        // Android reports about 1.8 GiB on a 2 GB phone, 3.6 GiB on 4 GB, 5.6 GiB on 6 GB and 7.4 GiB on 8 GB.
        assertEquals(GigaamModel.Q4, GigaamModel.recommendedForRamBytes((1.8 * gib).toLong()))
        assertEquals(GigaamModel.Q6, GigaamModel.recommendedForRamBytes((3.6 * gib).toLong()))
        assertEquals(GigaamModel.Q8, GigaamModel.recommendedForRamBytes((5.6 * gib).toLong()))
        assertEquals(GigaamModel.Full, GigaamModel.recommendedForRamBytes((7.4 * gib).toLong()))
    }

    @Test fun savedKeyMapsBackToItsModelAndUnknownFallsBackToQ8() {
        for (model in GigaamModel.entries) assertEquals(model, GigaamModel.matching(model.key))
        assertEquals(GigaamModel.Q8, GigaamModel.matching(null))
        assertEquals(GigaamModel.Q8, GigaamModel.matching("unknown"))
    }
}
