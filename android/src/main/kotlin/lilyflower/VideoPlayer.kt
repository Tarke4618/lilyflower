package lilyflower

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.media3.common.AudioAttributes
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import com.composables.icons.lucide.*
import io.github.tarke4618.lilyflower.R
import kotlinx.coroutines.delay

@Composable
internal fun VideoPlayer(
    activity: MainActivity, item: Media, modifier: Modifier, openExternally: () -> Unit,
) = key(item) {
    val player = remember {
        ExoPlayer.Builder(activity).build().apply {
            setAudioAttributes(AudioAttributes.DEFAULT, true)
            setHandleAudioBecomingNoisy(true)
            setMediaItem(MediaItem.fromUri(item.uri))
        }
    }
    var state by remember { mutableIntStateOf(Player.STATE_IDLE) }
    var failed by remember { mutableStateOf(false) }
    var playing by remember { mutableStateOf(false) }
    var duration by remember { mutableLongStateOf(item.duration) }
    var position by remember { mutableLongStateOf(0) }
    var scrub by remember { mutableStateOf<Float?>(null) }
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) {
                state = player.playbackState
                failed = player.playerError != null
                playing = player.isPlaying
                position = player.currentPosition
                if (player.duration > 0) duration = player.duration
            }
        }
        val stop = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE) player.pause()
        }
        activity.lifecycle.addObserver(stop)
        player.addListener(listener)
        player.prepare()
        onDispose {
            activity.lifecycle.removeObserver(stop)
            player.removeListener(listener)
            player.release()
        }
    }
    LaunchedEffect(playing) {
        while (playing) {
            position = player.currentPosition
            delay(250)
        }
    }
    Box(modifier.background(Color.Black), contentAlignment = Alignment.Center) {
        if (failed) {
            Column(Modifier.padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("This video couldn’t be played. Check the file or its format.", color = Color.White)
                Button(openExternally) { Text("Open in another player") }
            }
            return@Box
        }
        val host = LocalView.current as? ViewGroup
        AndroidView(
            factory = {
                (LayoutInflater.from(it).inflate(R.layout.video, host, false) as PlayerView).apply {
                    this.player = player
                }
            },
            onRelease = { it.player = null },
            modifier = Modifier.fillMaxSize(),
        )
        if (state == Player.STATE_BUFFERING || state == Player.STATE_IDLE) {
            CircularProgressIndicator(Modifier.size(32.dp), color = Color.White)
        }
        val ended = state == Player.STATE_ENDED
        Row(Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Color.Black.copy(alpha = .72f))
            .padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(
                onClick = {
                    if (playing) player.pause() else {
                        if (ended) player.seekTo(0)
                        player.play()
                    }
                },
                modifier = Modifier.size(48.dp).background(ink.primary, CircleShape),
            ) {
                Icon(
                    when { playing -> Lucide.Pause; ended -> Lucide.RotateCcw; else -> Lucide.Play },
                    when { playing -> "Pause video"; ended -> "Replay video"; else -> "Play video" },
                    tint = ink.onPrimary,
                )
            }
            val fraction = scrub ?: (position.toFloat() / duration.coerceAtLeast(1)).coerceIn(0f, 1f)
            Slider(
                value = fraction,
                onValueChange = { scrub = it },
                onValueChangeFinished = {
                    scrub?.let { player.seekTo((it * duration).toLong()) }
                    scrub = null
                },
                enabled = duration > 0,
                modifier = Modifier.weight(1f).padding(horizontal = 12.dp),
                colors = SliderDefaults.colors(inactiveTrackColor = Color.DarkGray),
            )
            val elapsed = (fraction * duration).toLong()
            val time = if (elapsed < 1000) "0:00" else runtime(elapsed)
            Text("$time / ${if (duration > 0) runtime(duration) else "–:––"}", style = type.labelMedium, color = Color.White)
        }
    }
}
