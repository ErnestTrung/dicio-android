package org.stypox.dicio.skills.notes

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.dicio.skill.context.SkillContext
import org.dicio.skill.skill.InteractionPlan
import org.dicio.skill.skill.SkillOutput
import org.stypox.dicio.R
import org.stypox.dicio.io.graphical.Body
import org.stypox.dicio.io.graphical.Headline
import org.stypox.dicio.io.graphical.HeadlineSpeechSkillOutput
import org.stypox.dicio.util.RecognizeEverythingSkill
import org.stypox.dicio.util.getString

sealed interface NotesOutput : SkillOutput {
    data object Listening : NotesOutput, HeadlineSpeechSkillOutput {
        override fun getSpeechOutput(ctx: SkillContext): String =
            ctx.getString(R.string.skill_notes_listening)

        override fun getInteractionPlan(ctx: SkillContext): InteractionPlan =
            InteractionPlan.StartSubInteraction(
                reopenMicrophone = true,
                nextSkills = listOf(object : RecognizeEverythingSkill(NotesInfo) {
                    override suspend fun generateOutput(
                        ctx: SkillContext,
                        inputData: String
                    ): SkillOutput = NotesSkill.saveNote(ctx, inputData.trim())
                }),
            )
    }

    data class Saved(private val note: String, private val appName: String) : NotesOutput {
        override fun getSpeechOutput(ctx: SkillContext): String =
            ctx.getString(R.string.skill_notes_saved, appName)

        @Composable
        override fun GraphicalOutput(ctx: SkillContext) = NoteWithHeadline(getSpeechOutput(ctx), note)
    }

    data class NoApp(private val note: String) : NotesOutput {
        override fun getSpeechOutput(ctx: SkillContext): String =
            ctx.getString(R.string.skill_notes_no_app)

        @Composable
        override fun GraphicalOutput(ctx: SkillContext) = NoteWithHeadline(getSpeechOutput(ctx), note)
    }
}

@Composable
private fun NoteWithHeadline(headline: String, note: String) {
    Column {
        Headline(text = headline)
        Spacer(modifier = Modifier.height(4.dp))
        Body(text = note)
    }
}
