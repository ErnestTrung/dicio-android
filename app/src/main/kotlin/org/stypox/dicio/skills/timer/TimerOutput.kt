package org.stypox.dicio.skills.timer

import org.dicio.skill.context.SkillContext
import org.dicio.skill.skill.AlwaysBestScore
import org.dicio.skill.skill.AlwaysWorstScore
import org.dicio.skill.skill.InteractionPlan
import org.dicio.skill.skill.Score
import org.dicio.skill.skill.Skill
import org.dicio.skill.skill.SkillOutput
import org.dicio.skill.skill.Specificity
import org.stypox.dicio.R
import org.stypox.dicio.io.graphical.HeadlineSpeechSkillOutput
import org.stypox.dicio.util.getString
import java.time.Duration

sealed interface TimerOutput : SkillOutput {
    class Set(
        private val milliseconds: Long,
        private val name: String?
    ) : TimerOutput, HeadlineSpeechSkillOutput {
        override fun getSpeechOutput(ctx: SkillContext): String {
            val duration = ctx.parserFormatter!!
                .niceDuration(org.dicio.numbers.unit.Duration(Duration.ofMillis(milliseconds)))
                .speech(true)
                .get()
            return if (name == null) {
                ctx.getString(R.string.skill_timer_set, duration)
            } else {
                ctx.getString(R.string.skill_timer_set_name, name, duration)
            }
        }
    }

    class SetAskDuration(
        private val onGotDuration: suspend (Duration) -> SkillOutput,
    ) : TimerOutput, HeadlineSpeechSkillOutput {
        override fun getSpeechOutput(ctx: SkillContext): String =
            ctx.getString(R.string.skill_timer_how_much_time)

        override fun getInteractionPlan(ctx: SkillContext): InteractionPlan {
            val durationSkill = object : Skill<Duration?>(TimerInfo, Specificity.HIGH) {
                override fun score(
                    ctx: SkillContext,
                    input: String
                ): Pair<Score, Duration?> {
                    val duration = ctx.parserFormatter!!
                        .extractDuration(input)
                        .parseFirst()
                        ?.toJavaDuration()

                    return Pair(
                        if (duration == null) AlwaysWorstScore else AlwaysBestScore,
                        duration
                    )
                }

                override suspend fun generateOutput(
                    ctx: SkillContext,
                    inputData: Duration?
                ): SkillOutput {
                    return if (inputData == null) {
                        // impossible situation, since AlwaysWorstScore was used above
                        throw RuntimeException("AlwaysWorstScore still triggered generateOutput")
                    } else {
                        onGotDuration(inputData)
                    }
                }
            }

            return InteractionPlan.StartSubInteraction(
                reopenMicrophone = true,
                nextSkills = listOf(durationSkill),
            )
        }
    }

    class Message(
        private val speechOutput: String,
    ) : TimerOutput, HeadlineSpeechSkillOutput {
        override fun getSpeechOutput(ctx: SkillContext): String = speechOutput
    }
}
