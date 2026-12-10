package org.stypox.dicio.skills.notes

import android.content.Intent
import kotlinx.coroutines.flow.first
import org.dicio.skill.context.SkillContext
import org.dicio.skill.skill.SkillInfo
import org.dicio.skill.skill.SkillOutput
import org.dicio.skill.standard.StandardRecognizerData
import org.dicio.skill.standard.StandardRecognizerSkill
import org.stypox.dicio.sentences.Sentences.Notes
import org.stypox.dicio.skills.notes.NotesInfo.notesDataStore

class NotesSkill(correspondingSkillInfo: SkillInfo, data: StandardRecognizerData<Notes>) :
    StandardRecognizerSkill<Notes>(correspondingSkillInfo, data) {

    override suspend fun generateOutput(ctx: SkillContext, inputData: Notes): SkillOutput =
        NotesOutput.Listening

    companion object {
        fun shareIntent(note: String): Intent = Intent(Intent.ACTION_SEND)
            .setType("text/plain")
            .putExtra(Intent.EXTRA_TEXT, note)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

        suspend fun saveNote(ctx: SkillContext, note: String): SkillOutput {
            val packageManager = ctx.android.packageManager
            val chosenPackage = ctx.android.notesDataStore.data.first().notesAppPackage
            val intent = shareIntent(note)
            val candidates = packageManager.queryIntentActivities(intent, 0)
            // fall back to guessing if no app was chosen or the chosen one was uninstalled
            val notesApp = candidates.firstOrNull { it.activityInfo.packageName == chosenPackage }
                ?: candidates.firstOrNull { isNotesApp(it.activityInfo.packageName) }
                ?: return NotesOutput.NoApp(note)

            ctx.android.startActivity(
                intent.setClassName(notesApp.activityInfo.packageName, notesApp.activityInfo.name)
            )
            return NotesOutput.Saved(
                note, notesApp.activityInfo.applicationInfo.loadLabel(packageManager).toString()
            )
        }

        // Android has no common "create note" intent that notes apps implement, so guess by package
        // name; "note" covers e.g. Xiaomi, Samsung, Fossify, Evernote, OneNote, Simplenote
        fun isNotesApp(packageName: String) =
            "note" in packageName || packageName in KNOWN_NOTES_APPS

        // notes apps whose package name does not contain "note"
        private val KNOWN_NOTES_APPS = setOf(
            "com.google.android.keep",
            "md.obsidian",
            "net.cozic.joplin",
            "net.gsantner.markor",
            "notion.id",
            "com.logseq.app",
            "io.anytype.app",
            "org.b3log.siyuan",
            "com.omgodse.notally",
            "com.philkes.notallyx",
            "io.github.quillpad",
            "com.orgzly",
            "com.orgzlyrevived",
        )
    }
}
