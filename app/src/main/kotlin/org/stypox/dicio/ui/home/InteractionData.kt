package org.stypox.dicio.ui.home

import org.dicio.skill.skill.SkillInfo
import org.dicio.skill.skill.SkillOutput

data class QuestionAnswer(
    val question: String?,
    val answer: SkillOutput,
)

data class Interaction(
    val skill: SkillInfo?,
    val questionsAnswers: List<QuestionAnswer>
)

data class PendingQuestion(
    val userInput: String,
    val continuesLastInteraction: Boolean,
    val skillBeingEvaluated: SkillInfo?,
)

data class InteractionLog(
    val interactions: List<Interaction>,
    val pendingQuestion: PendingQuestion?,
) {
    val answerCount: Int get() = interactions.sumOf { it.questionsAnswers.size }

    /**
     * @return only the interaction currently taking place, without any interaction that was already
     * over when there were [previousAnswerCount] answers
     */
    fun onlyCurrent(previousAnswerCount: Int): InteractionLog {
        val lastIsCurrent = answerCount > previousAnswerCount &&
                pendingQuestion?.continuesLastInteraction != false
        return copy(interactions = if (lastIsCurrent) interactions.takeLast(1) else listOf())
    }
}
