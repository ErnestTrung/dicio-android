package org.stypox.dicio.skills.notes

import androidx.datastore.core.CorruptionException
import androidx.datastore.core.Serializer
import com.google.protobuf.InvalidProtocolBufferException
import java.io.InputStream
import java.io.OutputStream

object SkillSettingsNotesSerializer : Serializer<SkillSettingsNotes> {
    override val defaultValue: SkillSettingsNotes = SkillSettingsNotes.getDefaultInstance()

    override suspend fun readFrom(input: InputStream): SkillSettingsNotes {
        try {
            return SkillSettingsNotes.parseFrom(input)
        } catch (exception: InvalidProtocolBufferException) {
            throw CorruptionException("Cannot read proto", exception)
        }
    }

    override suspend fun writeTo(t: SkillSettingsNotes, output: OutputStream) {
        t.writeTo(output)
    }
}
