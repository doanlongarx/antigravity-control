package com.antigravity.control

import com.antigravity.control.data.quota.QuotaRepository
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class QuotaCountdownTest {

    @Test
    fun formatsLiveResetCountdownCleanly() {
        val inTwoHours = Instant.now().plusSeconds(2 * 3600 + 25 * 60).toString()
        val label = QuotaRepository.formatLiveCountdown(inTwoHours)
        assertTrue("Expected hours/mins countdown, got: $label", label.startsWith("Còn 2g"))

        val inTwoDays = Instant.now().plusSeconds(2 * 86400 + 3 * 3600).toString()
        val daysLabel = QuotaRepository.formatLiveCountdown(inTwoDays)
        assertTrue("Expected days countdown, got: $daysLabel", daysLabel.startsWith("Còn 2ng"))
    }
}
