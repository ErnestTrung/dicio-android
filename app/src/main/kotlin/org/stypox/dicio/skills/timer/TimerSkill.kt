package org.stypox.dicio.skills.timer

import android.app.ActivityManager
import android.content.ActivityNotFoundException
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioManager
import android.os.Build
import android.provider.AlarmClock
import android.provider.Settings
import android.util.Log
import org.dicio.skill.context.SkillContext
import org.dicio.skill.skill.SkillInfo
import org.dicio.skill.skill.SkillOutput
import org.dicio.skill.standard.StandardRecognizerData
import org.dicio.skill.standard.StandardRecognizerSkill
import org.stypox.dicio.R
import org.stypox.dicio.sentences.Sentences.Timer
import org.stypox.dicio.util.getString
import java.time.Duration

class TimerSkill(correspondingSkillInfo: SkillInfo, data: StandardRecognizerData<Timer>)
    : StandardRecognizerSkill<Timer>(correspondingSkillInfo, data) {

    override suspend fun generateOutput(ctx: SkillContext, inputData: Timer): SkillOutput {
        return when (inputData) {
            is Timer.Set -> {
                if (inputData.duration == null) {
                    TimerOutput.SetAskDuration { setTimer(ctx, it, inputData.name) }
                } else {
                    setTimer(ctx, inputData.duration.toJavaDuration(), inputData.name)
                }
            }
            is Timer.Query -> showTimers(ctx)
            is Timer.Cancel -> {
                // Android can only dismiss ringing timers, so let the user cancel running ones
                if (isAlarmRinging(ctx)
                    && startClockApp(ctx, Intent(AlarmClock.ACTION_DISMISS_TIMER)) == null
                ) {
                    TimerOutput.Message(ctx.getString(R.string.skill_timer_canceled))
                } else {
                    showTimers(ctx)
                }
            }
        }
    }

    private fun setTimer(ctx: SkillContext, duration: Duration, name: String?): SkillOutput {
        // clock apps silently ignore lengths outside of the range specified by EXTRA_LENGTH
        if (duration.seconds !in 1L..MAX_TIMER_SECONDS) {
            return TimerOutput.Message(ctx.getString(R.string.skill_timer_invalid_duration))
        }

        val trimmedName = name?.trim()
        val intent = Intent(AlarmClock.ACTION_SET_TIMER)
            .putExtra(AlarmClock.EXTRA_LENGTH, duration.seconds.toInt())
            .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
        if (trimmedName != null) {
            intent.putExtra(AlarmClock.EXTRA_MESSAGE, trimmedName)
        }

        return startClockApp(ctx, intent)?.let { TimerOutput.Message(it) }
            ?: TimerOutput.Set(duration.toMillis(), trimmedName)
    }

    private fun showTimers(ctx: SkillContext): SkillOutput {
        return TimerOutput.Message(
            startClockApp(ctx, Intent(AlarmClock.ACTION_SHOW_TIMERS))
                ?: ctx.getString(R.string.skill_timer_show)
        )
    }

    // shortcut: can't tell timers from alarms, so a ringing alarm is reported as a canceled timer;
    // upgrade if Android ever allows querying timers
    private fun isAlarmRinging(ctx: SkillContext): Boolean {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q // needed for ACTION_DISMISS_TIMER
                && ctx.android.getSystemService(AudioManager::class.java)
                    .activePlaybackConfigurations
                    .any { it.audioAttributes.usage == AudioAttributes.USAGE_ALARM }
    }

    /**
     * @return null if the clock app was opened, otherwise the message to tell the user
     */
    private fun startClockApp(ctx: SkillContext, intent: Intent): String? {
        if (!canStartActivities(ctx)) {
            return ctx.getString(R.string.skill_timer_background)
        }
        return try {
            ctx.android.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            null
        } catch (e: ActivityNotFoundException) {
            Log.w(TAG, "No clock app can handle ${intent.action}", e)
            ctx.getString(R.string.no_app_to_open_intent)
        }
    }

    // Android 10+ silently blocks starting activities while Dicio is in the background (e.g. when
    // triggered by the wake word), unless Dicio is allowed to display over other apps
    private fun canStartActivities(ctx: SkillContext): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || Settings.canDrawOverlays(ctx.android)) {
            return true
        }
        val state = ActivityManager.RunningAppProcessInfo()
        ActivityManager.getMyMemoryState(state)
        return state.importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND
    }

    companion object {
        private const val MAX_TIMER_SECONDS = 24 * 60 * 60L
        val TAG: String = TimerSkill::class.simpleName!!
    }
}
