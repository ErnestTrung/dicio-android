package org.stypox.dicio.io.input.parakeet

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe

class TrimPunctuationTest : StringSpec({
    "sentence punctuation is removed only at the ends" {
        trimPunctuation(" How's the weather in Paris, France?") shouldBe
                "How's the weather in Paris, France"
        trimPunctuation("¿Qué hora es?") shouldBe "Qué hora es"
        trimPunctuation("What is 2.5 times 10%?") shouldBe "What is 2.5 times 10%"
    }
    "noise becomes empty" {
        trimPunctuation(" . ") shouldBe ""
    }
})
