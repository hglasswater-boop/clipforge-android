package app.clipforge.ui

import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.AudioAttributes
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import app.clipforge.AudioPreviewState
import app.clipforge.workflow.AudioEnhancementPreview

@Composable
internal fun AudioEnhancementPreviewDialog(
    preview: AudioPreviewState,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("音声の聴き比べ") },
        text = {
            when (preview) {
                AudioPreviewState.Preparing -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("試聴用の音声を準備しています")
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                }
                is AudioPreviewState.Ready -> PreviewPlayback(preview.files)
                is AudioPreviewState.Failed -> Text(preview.message, color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("閉じる") } },
    )
}

@Composable
private fun PreviewPlayback(files: AudioEnhancementPreview) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val player = remember(context, lifecycle, files) {
        ExoPlayer.Builder(context).build().apply {
            setAudioAttributes(AudioAttributes.DEFAULT, true)
        }
    }
    val before = remember(files) { MediaItem.fromUri(Uri.fromFile(files.before)) }
    val after = remember(files) { MediaItem.fromUri(Uri.fromFile(files.after)) }
    var playbackFailed by remember(player) { mutableStateOf(false) }

    DisposableEffect(player, lifecycle) {
        val listener = object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                playbackFailed = true
            }
        }
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) player.pause()
        }
        player.addListener(listener)
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            player.removeListener(listener)
            player.release()
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(
            onClick = {
                playbackFailed = false
                playComparison(player, before)
            },
            modifier = Modifier.fillMaxWidth(),
        ) { Text("補正前を再生") }
        OutlinedButton(
            onClick = {
                playbackFailed = false
                playComparison(player, after)
            },
            modifier = Modifier.fillMaxWidth(),
        ) { Text("補正後を再生") }
        TextButton(onClick = { player.pause() }) { Text("一時停止") }
        if (playbackFailed) {
            Text("試聴用の音声を再生できません", color = MaterialTheme.colorScheme.error)
        }
    }
}

private fun playComparison(player: ExoPlayer, sample: MediaItem) {
    val ended = player.playbackState == Player.STATE_ENDED
    if (player.currentMediaItem != sample) {
        player.setMediaItem(sample, if (ended) 0L else player.currentPosition)
        player.prepare()
    } else if (ended) {
        player.seekTo(0L)
    } else if (player.playbackState == Player.STATE_IDLE) {
        player.prepare()
    }
    player.play()
}
