package com.goldatlas.smartswitch.ui.voice

import android.Manifest
import android.content.pm.PackageManager
import android.speech.SpeechRecognizer
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.goldatlas.smartswitch.R
import com.goldatlas.smartswitch.ui.AppState
import com.goldatlas.smartswitch.ui.AppViewModel
import com.goldatlas.smartswitch.ui.GreyChip
import com.goldatlas.smartswitch.ui.components.CircleIconButton
import com.goldatlas.smartswitch.ui.components.StatusDot
import com.goldatlas.smartswitch.ui.components.VoiceGlow
import com.goldatlas.smartswitch.ui.switchName
import com.goldatlas.smartswitch.ui.theme.Palette
import com.goldatlas.smartswitch.voice.SpeechListener
import com.goldatlas.smartswitch.voice.VoiceCommand

private enum class Phase { IDLE, LISTENING, DONE }

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun VoiceScreen(state: AppState, viewModel: AppViewModel, onBack: () -> Unit) {
    val context = LocalContext.current
    var phase by remember { mutableStateOf(Phase.IDLE) }
    var heard by remember { mutableStateOf("") }
    var micLevel by remember { mutableFloatStateOf(0f) }
    var command by remember { mutableStateOf<VoiceCommand?>(null) }
    var error by remember { mutableStateOf<Int?>(null) }

    val listener = remember {
        SpeechListener(context, object : SpeechListener.Events {
            override fun onListening() {
                phase = Phase.LISTENING
            }

            override fun onLevel(level: Float) {
                if (phase == Phase.LISTENING) micLevel = level
            }

            override fun onPartial(text: String) {
                heard = text
            }

            override fun onResult(alternatives: List<String>) {
                micLevel = 0f
                phase = Phase.DONE
                // The first guess that makes sense, else the likeliest.
                val parsed = alternatives.map { it to viewModel.parseVoice(it) }
                val (text, result) = parsed.firstOrNull { (_, c) ->
                    c is VoiceCommand.SetSwitches || c is VoiceCommand.RunScene
                } ?: parsed.firstOrNull() ?: ("" to VoiceCommand.NoAction)
                heard = text
                command = result
                if (text.isBlank()) error = R.string.voice_not_heard
                viewModel.runVoice(result)
            }

            override fun onError(code: Int) {
                micLevel = 0f
                if (phase == Phase.DONE) return
                phase = Phase.DONE
                error = when (code) {
                    SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> R.string.voice_not_heard
                    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> R.string.voice_permission
                    SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT,
                    SpeechRecognizer.ERROR_SERVER -> R.string.voice_network
                    else -> R.string.voice_failed
                }
            }
        })
    }
    DisposableEffect(listener) { onDispose { listener.destroy() } }

    fun start() {
        heard = ""
        command = null
        error = null
        micLevel = 0f
        if (!listener.available) {
            phase = Phase.DONE
            error = R.string.voice_unavailable
            return
        }
        phase = Phase.LISTENING
        listener.start()
    }

    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) start() else {
            phase = Phase.DONE
            error = R.string.voice_permission
        }
    }
    fun startWithPermission() {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            start()
        } else {
            permission.launch(Manifest.permission.RECORD_AUDIO)
        }
    }
    LaunchedEffect(Unit) { startWithPermission() }

    // What to show: the command once understood, else what was heard so far.
    val (headline, detail) = describe(phase, heard, command, error)

    Box(
        Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(Color(0xFFF6F6F6), Color(0xFFEDEDED)))),
    ) {
        Column(Modifier.fillMaxSize()) {
            Row(
                Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 20.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CircleIconButton(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.back), onBack)
                Row(Modifier.weight(1f), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                    StatusDot(if (phase == Phase.LISTENING) Palette.Online else Palette.InkSoft)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        stringResource(if (phase == Phase.LISTENING) R.string.listening else R.string.voice_control),
                        style = MaterialTheme.typography.titleMedium,
                    )
                }
                Spacer(Modifier.size(48.dp))
            }

            Spacer(Modifier.height(36.dp))
            Text(
                headline,
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 32.dp),
            )
            Spacer(Modifier.height(6.dp))
            Row(Modifier.fillMaxWidth().padding(horizontal = 32.dp), horizontalArrangement = Arrangement.Center) {
                Text(
                    detail,
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Normal,
                    color = Palette.InkSoft,
                    textAlign = TextAlign.Center,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
                if (phase == Phase.LISTENING) ListeningDots()
            }

            val ambiguous = command as? VoiceCommand.Ambiguous
            if (ambiguous != null) {
                Spacer(Modifier.height(16.dp))
                FlowRow(
                    Modifier.fillMaxWidth().padding(horizontal = 32.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ambiguous.switches.forEach { s ->
                        GreyChip(switchName(s) + (state.home.room(s.roomId)?.let { " · ${it.name}" } ?: ""), false) {
                            viewModel.setSwitch(s.key, ambiguous.on)
                            command = VoiceCommand.SetSwitches(listOf(s), ambiguous.on)
                        }
                    }
                }
            }

            Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                VoiceGlow(micLevel, active = phase == Phase.LISTENING, modifier = Modifier.size(380.dp))
            }

            Row(
                Modifier
                    .align(Alignment.CenterHorizontally)
                    .navigationBarsPadding()
                    .padding(bottom = 28.dp)
                    .shadow(18.dp, CircleShape, ambientColor = Color.Black.copy(alpha = 0.15f))
                    .background(Color.White, CircleShape)
                    .padding(10.dp),
                horizontalArrangement = Arrangement.spacedBy(28.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CircleIconButton(Icons.Rounded.Close, stringResource(R.string.close), onBack, container = Palette.Fill)
                CircleIconButton(
                    if (phase == Phase.LISTENING) Icons.Rounded.Stop else Icons.Rounded.GraphicEq,
                    stringResource(if (phase == Phase.LISTENING) R.string.stop_listening else R.string.speak),
                    onClick = { if (phase == Phase.LISTENING) listener.stop() else startWithPermission() },
                    size = 64.dp,
                    container = Palette.Ink,
                    content = Color.White,
                )
                CircleIconButton(
                    Icons.Rounded.Refresh, stringResource(R.string.try_again),
                    onClick = { listener.cancel(); startWithPermission() },
                    container = Palette.Fill,
                )
            }
        }
    }
}

@Composable
private fun describe(phase: Phase, heard: String, command: VoiceCommand?, error: Int?): Pair<String, String> {
    if (error != null) return stringResource(R.string.voice_sorry) to stringResource(error)
    return when (command) {
        null -> if (heard.isBlank()) {
            stringResource(R.string.voice_prompt) to stringResource(R.string.voice_example)
        } else heard to ""
        is VoiceCommand.SetSwitches -> {
            val action = stringResource(if (command.on) R.string.turn_on else R.string.turn_off)
            val target = when {
                command.everything -> stringResource(R.string.everything)
                command.room != null -> command.room.name
                command.switches.size == 1 -> switchName(command.switches.first())
                else -> command.switches.map { switchName(it) }.joinToString(", ")
            }
            action to target
        }
        is VoiceCommand.RunScene -> stringResource(R.string.scene) to command.scene.name
        is VoiceCommand.Ambiguous -> stringResource(R.string.voice_which_one) to "“$heard”"
        VoiceCommand.NoAction -> stringResource(R.string.voice_sorry) to stringResource(R.string.voice_no_action, heard)
        VoiceCommand.NoTarget -> stringResource(R.string.voice_sorry) to stringResource(R.string.voice_no_target, heard)
    }.let { (a, b) -> if (phase == Phase.LISTENING && command == null && heard.isNotBlank()) heard to "" else a to b }
}

/** The three bouncing dots after "Air Conditioner" in the design. */
@Composable
private fun ListeningDots() {
    val transition = rememberInfiniteTransition(label = "dots")
    val t by transition.animateFloat(0f, 3f, infiniteRepeatable(tween(1200, easing = LinearEasing)), label = "t")
    Row(Modifier.padding(start = 6.dp, top = 14.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        repeat(3) { i ->
            val lift = if (t.toInt() == i) 4.dp else 0.dp
            Box(
                Modifier
                    .padding(bottom = lift)
                    .size(5.dp)
                    .background(Palette.Ink, CircleShape),
            )
        }
    }
}
