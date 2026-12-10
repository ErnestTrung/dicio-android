package org.stypox.dicio.skills.notes

import android.content.Context
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import org.dicio.skill.context.SkillContext
import org.dicio.skill.skill.Skill
import org.dicio.skill.skill.SkillInfo
import org.stypox.dicio.R
import org.stypox.dicio.sentences.Sentences

object NotesInfo : SkillInfo("notes") {
    override fun name(context: Context) =
        context.getString(R.string.skill_name_notes)

    override fun sentenceExample(context: Context) =
        context.getString(R.string.skill_sentence_example_notes)

    @Composable
    override fun icon() =
        rememberVectorPainter(Icons.Default.EditNote)

    override fun build(ctx: SkillContext): Skill<*>? {
        val data = Sentences.Notes[ctx.sentencesLanguage] ?: return null
        return NotesSkill(NotesInfo, data)
    }
}
