package org.stypox.dicio.io.speech

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.floats.plusOrMinus
import io.kotest.matchers.shouldBe
import java.nio.ByteBuffer
import java.nio.ByteOrder

// 1000 Hz mono, so each 30ms window has 30 samples
private fun envelope() = SpeechEnvelope(sampleRate = 1000, channelCount = 1)

private fun pcm(vararg samples: Int): ByteArray {
    val buffer = ByteBuffer.allocate(samples.size * 2).order(ByteOrder.nativeOrder())
    samples.forEach { buffer.putShort(it.toShort()) }
    return buffer.array()
}

class SpeechEnvelopeTest : StringSpec({
    "silence is 0" {
        val e = envelope()
        e.add(pcm(*IntArray(30)))
        e.levelAt(0) shouldBe 0f
    }
    "full scale square wave is about 1" {
        val e = envelope()
        e.add(pcm(*IntArray(30) { if (it % 2 == 0) Short.MAX_VALUE.toInt() else Short.MIN_VALUE.toInt() }))
        e.levelAt(0)!! shouldBe (1f plusOrMinus 0.001f)
    }
    "a window split across chunks gives one level" {
        val e = envelope()
        e.add(pcm(*IntArray(20) { 16384 }))
        e.levelAt(0) shouldBe null
        e.add(pcm(*IntArray(10) { 16384 }))
        e.levelAt(0)!! shouldBe (0.5f plusOrMinus 0.001f)
        e.levelAt(1) shouldBe null
    }
})
