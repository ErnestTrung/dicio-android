package org.stypox.dicio.skills.notes

import android.content.Intent
import org.dicio.skill.context.SkillContext
import org.dicio.skill.skill.SkillInfo
import org.dicio.skill.skill.SkillOutput
import org.dicio.skill.standard.StandardRecognizerData
import org.dicio.skill.standard.StandardRecognizerSkill
import org.stypox.dicio.sentences.Sentences.Notes

class NotesSkill(correspondingSkillInfo: SkillInfo, data: StandardRecognizerData<Notes>) :
    StandardRecognizerSkill<Notes>(correspondingSkillInfo, data) {

    override suspend fun generateOutput(ctx: SkillContext, inputData: Notes): SkillOutput =
        NotesOutput.Listening

    companion object {
        fun saveNote(ctx: SkillContext, note: String): SkillOutput {
            val packageManager = ctx.android.packageManager
            val intent = Intent(Intent.ACTION_SEND)
                .setType("text/plain")
                .putExtra(Intent.EXTRA_TEXT, note)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val notesApp = packageManager.queryIntentActivities(intent, 0)
                .firstOrNull { isNotesApp(it.activityInfo.packageName) }
                ?: return NotesOutput.NoApp(note)

            ctx.android.startActivity(
                intent.setClassName(notesApp.activityInfo.packageName, notesApp.activityInfo.name)
            )
            return NotesOutput.Saved(note, notesApp.loadLabel(packageManager).toString())
        }

        // shortcut: Android has no common "create note" intent that notes apps implement, so guess
        // by package name (Xiaomi, Samsung, Fossify, Evernote, OneNote, Keep...); add a setting to
        // pick the app if this guesses wrong
        private fun isNotesApp(packageName: String) =
            "note" in packageName || packageName == "com.google.android.keep"
    }
}
