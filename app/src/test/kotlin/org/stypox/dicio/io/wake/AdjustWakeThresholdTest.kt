package org.stypox.dicio.io.wake

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.floats.plusOrMinus
import io.kotest.matchers.shouldBe

class AdjustWakeThresholdTest : StringSpec({
    "zero keeps the model threshold" {
        adjustWakeThreshold(0.8f, 0) shouldBe 0.8f
    }
    "positive lowers the threshold towards 0" {
        adjustWakeThreshold(0.8f, 1) shouldBe (0.64f plusOrMinus 1e-5f)
        adjustWakeThreshold(0.8f, 4) shouldBe (0.16f plusOrMinus 1e-5f)
    }
    "negative raises the threshold towards 1" {
        adjustWakeThreshold(0.5f, -1) shouldBe (0.6f plusOrMinus 1e-5f)
        adjustWakeThreshold(0.8f, -4) shouldBe (0.96f plusOrMinus 1e-5f)
    }
    "out of range values are clamped" {
        adjustWakeThreshold(0.8f, -100) shouldBe adjustWakeThreshold(0.8f, -MAX_WAKE_SENSITIVITY)
    }
})
