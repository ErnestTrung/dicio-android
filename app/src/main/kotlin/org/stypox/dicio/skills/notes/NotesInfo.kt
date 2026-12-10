package org.stypox.dicio.skills.notes

import android.content.Context
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.dataStore
import kotlinx.coroutines.launch
import org.dicio.skill.context.SkillContext
import org.dicio.skill.skill.Skill
import org.dicio.skill.skill.SkillInfo
import org.stypox.dicio.R
import org.stypox.dicio.sentences.Sentences
import org.stypox.dicio.settings.ui.ListSetting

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

    // no need to use Hilt injection here, let DataStore take care of handling the singleton itself
    internal val Context.notesDataStore by dataStore(
        fileName = "skill_settings_notes.pb",
        serializer = SkillSettingsNotesSerializer,
        corruptionHandler = ReplaceFileCorruptionHandler {
            SkillSettingsNotesSerializer.defaultValue
        },
    )

    override val renderSettings: @Composable () -> Unit get() = @Composable {
        val context = LocalContext.current
        val dataStore = context.notesDataStore
        val data by dataStore.data.collectAsState(SkillSettingsNotesSerializer.defaultValue)
        val scope = rememberCoroutineScope()
        val notesAppsTitle = stringResource(R.string.pref_notes_app_section_notes)
        val otherAppsTitle = stringResource(R.string.pref_notes_app_section_other)
        val apps = remember {
            val packageManager = context.packageManager
            val (notesApps, otherApps) = packageManager
                .queryIntentActivities(NotesSkill.shareIntent(""), 0)
                .map { it.activityInfo.applicationInfo }
                .distinctBy { it.packageName }
                .map { Pair(it.packageName, it.loadLabel(packageManager).toString()) }
                .sortedBy { it.second.lowercase() }
                .partition { NotesSkill.isNotesApp(it.first) }

            listOf(Pair(notesApps, notesAppsTitle), Pair(otherApps, otherAppsTitle))
                .flatMap { (section, title) ->
                    section.mapIndexed { i, (packageName, label) ->
                        ListSetting.Value(
                            value = packageName,
                            name = label,
                            description = packageName,
                            sectionTitle = title.takeIf { i == 0 },
                        )
                    }
                }
        }

        ListSetting(
            title = stringResource(R.string.pref_notes_app),
            possibleValues = listOf(
                ListSetting.Value(value = "", name = stringResource(R.string.pref_notes_app_automatic))
            ) + apps,
        ).Render(
            value = data.notesAppPackage,
            onValueChange = { notesAppPackage ->
                scope.launch {
                    dataStore.updateData {
                        it.toBuilder().setNotesAppPackage(notesAppPackage).build()
                    }
                }
            },
        )
    }
}
