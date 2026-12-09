package org.stypox.dicio.ui.home

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import org.dicio.skill.skill.SkillOutput
import org.stypox.dicio.io.graphical.ErrorSkillOutput

private val output: SkillOutput = ErrorSkillOutput(Exception(), false)

private fun interaction(vararg questions: String) =
    Interaction(null, questions.map { QuestionAnswer(it, output) })

private fun pending(continuesLastInteraction: Boolean) =
    PendingQuestion("pending", continuesLastInteraction, null)

class InteractionLogTest : StringSpec({
    val old = interaction("old 1", "old 2")

    "interactions from before are not current" {
        val log = InteractionLog(listOf(old), null)
        log.answerCount shouldBe 2
        log.onlyCurrent(2).interactions shouldBe listOf()
    }

    "only the last interaction is current" {
        val new1 = interaction("new 1")
        val new2 = interaction("new 2")
        InteractionLog(listOf(old, new1, new2), null).onlyCurrent(2).interactions shouldBe listOf(new2)
    }

    "an interaction from before becomes current if it is continued" {
        val continued = interaction("old 1", "old 2", "new")
        InteractionLog(listOf(continued), null).onlyCurrent(2).interactions shouldBe listOf(continued)
    }

    "the last interaction is current during a pending question only if it continues it" {
        val new = interaction("new")
        InteractionLog(listOf(old, new), pending(true)).onlyCurrent(2) shouldBe
                InteractionLog(listOf(new), pending(true))
        InteractionLog(listOf(old, new), pending(false)).onlyCurrent(2) shouldBe
                InteractionLog(listOf(), pending(false))
    }
})
