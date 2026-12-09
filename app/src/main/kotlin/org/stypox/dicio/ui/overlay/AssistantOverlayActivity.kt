package org.stypox.dicio.ui.overlay

import android.content.Intent
import android.os.Bundle
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.stypox.dicio.MainActivity
import org.stypox.dicio.di.SpeechOutputDeviceWrapper
import org.stypox.dicio.di.SttInputDeviceWrapper
import org.stypox.dicio.eval.SkillEvaluator
import org.stypox.dicio.io.wake.WakeService
import org.stypox.dicio.settings.datastore.InputDevice
import org.stypox.dicio.ui.home.HomeScreenViewModel
import org.stypox.dicio.ui.home.InteractionList
import org.stypox.dicio.ui.home.PermissionRequesterEffect
import org.stypox.dicio.ui.home.SttFab
import org.stypox.dicio.util.BaseActivity
import javax.inject.Inject

/**
 * Shows the assistant in a bottom sheet above the app the user is currently using.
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AssistantOverlay(
    onOpenApp: () -> Unit,
    onDismissRequest: () -> Unit,
) {
    val viewModel: HomeScreenViewModel = hiltViewModel()
    PermissionRequesterEffect(viewModel.skillEvaluator)

    val interactionLog = viewModel.skillEvaluator.state.collectAsState().value
    val sttState = viewModel.sttInputDevice.uiState.collectAsState().value
    val previousAnswerCount = rememberSaveable { interactionLog.answerCount }

    ModalBottomSheet(
        onDismissRequest = onDismissRequest,
        // the microphone button is at the bottom, so it would not be visible if partially expanded
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Box(
            contentAlignment = Alignment.BottomCenter,
            modifier = Modifier.fillMaxWidth(),
        ) {
            InteractionList(
                skillContext = viewModel.skillContext,
                skills = null,
                interactionLog = interactionLog.onlyCurrent(previousAnswerCount),
                onConfirmedQuestionClick = { onOpenApp() },
                wakeState = null,
                onWakeDownload = {},
                onWakeDisable = {},
            )

            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                SnackbarHost(hostState = viewModel.snackbarHostState)
                if (sttState != null) {
                    SttFab(
                        state = sttState,
                        onClick = {
                            viewModel.sttInputDevice.onClick(
                                viewModel.skillEvaluator::processInputEvent
                            )
                        },
                        modifier = Modifier.padding(16.dp),
                    )
                }
            }
        }
    }
}
