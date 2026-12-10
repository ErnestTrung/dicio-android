package org.stypox.dicio.ui.overlay

import android.Manifest
import android.content.Intent
import android.os.Bundle
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.material3.SnackbarHost
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import dagger.hilt.android.AndroidEntryPoint
import dev.shreyaspatil.permissionflow.compose.rememberPermissionState
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.stypox.dicio.MainActivity
import org.stypox.dicio.R
import org.stypox.dicio.di.SpeechOutputDeviceWrapper
import org.stypox.dicio.di.SttInputDeviceWrapper
import org.stypox.dicio.eval.SkillEvaluator
import org.stypox.dicio.io.input.SttState
import org.stypox.dicio.io.wake.WakeService
import org.stypox.dicio.settings.datastore.InputDevice
import org.stypox.dicio.ui.home.HomeScreenViewModel
import org.stypox.dicio.ui.home.InteractionList
import org.stypox.dicio.ui.home.PermissionRequesterEffect
import org.stypox.dicio.ui.home.SttFab
import org.stypox.dicio.util.BaseActivity
import javax.inject.Inject

/**
 * Shows the assistant as an orb at the bottom of the app the user is currently using.
 */
@AndroidEntryPoint
class AssistantOverlayActivity : BaseActivity() {

    @Inject
    lateinit var skillEvaluator: SkillEvaluator
    @Inject
    lateinit var sttInputDevice: SttInputDeviceWrapper
    @Inject
    lateinit var speechOutputDevice: SpeechOutputDeviceWrapper

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val inputDevice = runBlocking { dataStore.data.first().inputDevice }
        if (inputDevice == InputDevice.INPUT_DEVICE_EXTERNAL_POPUP ||
            inputDevice == InputDevice.INPUT_DEVICE_NOTHING
        ) {
            // the overlay has no text box and can't show other popups, so open the full app instead
            startActivity(intent.setClass(this, MainActivity::class.java))
            finish()
            return
        }

        if (savedInstanceState == null) {
            startListening()
        }

        composeSetContent {
            AssistantOverlay(
                onOpenApp = { startActivity(Intent(this, MainActivity::class.java)) },
                onDismissRequest = {
                    speechOutputDevice.stopSpeaking()
                    finish()
                },
            )
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        startListening()
    }

    override fun onResume() {
        super.onResume()
        WakeService.cancelTriggeredNotification(this)
    }

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) {
            // dismissed, or hidden by another app (which may have been opened by a skill)
            sttInputDevice.stopListening()
            finish()
        }
    }

    private fun startListening() {
        // does nothing if already listening, e.g. because the WakeService took care of that
        sttInputDevice.tryLoad(skillEvaluator::processInputEvent)
    }
}

@Composable
private fun AssistantOverlay(
    onOpenApp: () -> Unit,
    onDismissRequest: () -> Unit,
) {
    val viewModel: HomeScreenViewModel = hiltViewModel()
    PermissionRequesterEffect(viewModel.skillEvaluator)
    BackHandler(onBack = onDismissRequest)

    val interactionLog = viewModel.skillEvaluator.state.collectAsState().value
    val sttState = viewModel.sttInputDevice.uiState.collectAsState().value
    val previousAnswerCount = rememberSaveable { interactionLog.answerCount }
    val microphonePermission by rememberPermissionState(Manifest.permission.RECORD_AUDIO)
    val onSttClick = {
        viewModel.sttInputDevice.onClick(viewModel.skillEvaluator::processInputEvent)
    }

    Box(modifier = Modifier.fillMaxSize()) {
        // a sibling of the content, so that tapping on the cards does not dismiss the overlay
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.3f))
                .clickable(
                    interactionSource = null,
                    indication = null,
                    onClick = onDismissRequest,
                )
        )

        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .systemBarsPadding(),
        ) {
            InteractionList(
                skillContext = viewModel.skillContext,
                skills = null,
                interactionLog = interactionLog.onlyCurrent(previousAnswerCount),
                onConfirmedQuestionClick = { onOpenApp() },
                wakeState = null,
                onWakeDownload = {},
                onWakeDisable = {},
                modifier = Modifier.weight(1f, fill = false),
            )
            SnackbarHost(hostState = viewModel.snackbarHostState)

            if (microphonePermission.isGranted && (sttState == null || sttState.isReady())) {
                AssistantOrb(
                    listening = sttState == SttState.Listening,
                    speechLevel = viewModel.speechOutputDevice::speechLevel,
                    onClick = onSttClick,
                    contentDescription = stringResource(
                        if (sttState == SttState.Listening) R.string.listening
                        else R.string.start_listening
                    ),
                    modifier = Modifier.padding(vertical = 16.dp),
                )
            } else if (sttState != null) {
                // the download, permission and error states need a label and an action
                SttFab(
                    state = sttState,
                    onClick = onSttClick,
                    modifier = Modifier.padding(16.dp),
                )
            }
        }
    }
}

private fun SttState.isReady() = when (this) {
    SttState.NotInitialized, SttState.NotLoaded, is SttState.Loading, SttState.Loaded,
    SttState.Listening, SttState.WaitingForResult -> true
    else -> false
}
