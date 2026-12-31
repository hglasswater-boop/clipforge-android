package app.clipforge.ui

import android.app.Activity
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import app.clipforge.MainUiState
import app.clipforge.MainViewModel
import app.clipforge.TrimEditorState
import app.clipforge.media.CutMode
import app.clipforge.media.MediaSegment
import app.clipforge.media.SceneMarker
import app.clipforge.media.SceneMarkerKind
import app.clipforge.media.VideoFormat
import app.clipforge.media.OutputFormat
import app.clipforge.media.OutputFormatPolicy
import app.clipforge.workflow.PickedVideo
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToLong

private const val XFILES_PACKAGE = "app.local1st.files"
private const val XFILES_PICK_ACTION = "app.local1st.files.action.PICK_FILES"
private const val XFILES_ALLOWED_EXTENSIONS = "app.local1st.files.extra.ALLOWED_EXTENSIONS"

@Composable
fun ClipForgeApp(viewModel: MainViewModel) {
    val context = LocalContext.current
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val pickerLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode != Activity.RESULT_OK) return@rememberLauncherForActivityResult
        val uris = result.data.readResultUris()
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        uris.forEach { uri ->
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION,
                )
            }
        }
        viewModel.acceptPickedUris(uris.map(Uri::toString))
    }

    val xFilesAvailable = remember(context) { hasXFilesPicker(context) }

    LaunchedEffect(state.pendingOutput?.localPath) {
        val output = state.pendingOutput ?: return@LaunchedEffect
        val file = File(output.localPath)
        if (!file.isFile) {
            viewModel.outputHandoffFailed("出力ファイルが見つかりません")
            return@LaunchedEffect
        }
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            file,
        )
        val send = Intent(Intent.ACTION_SEND)
            .setType(output.mimeType)
            .putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        send.clipData = ClipData.newUri(context.contentResolver, output.fileName, uri)

        val handedOff = if (xFilesAvailable) {
            runCatching {
                context.startActivity(Intent(send).setPackage(XFILES_PACKAGE))
            }.isSuccess
        } else {
            false
        }
        if (handedOff) {
            viewModel.outputHandedOff()
        } else {
            runCatching {
                context.startActivity(Intent.createChooser(send, "保存先へ送る"))
            }.onSuccess {
                viewModel.outputHandedOff()
            }.onFailure { error ->
                viewModel.outputHandoffFailed(error.message ?: "出力ファイルを渡せませんでした")
            }
        }
    }

    val editor = state.trimEditor
    if (editor != null) {
        TrimEditorScreen(viewModel, state, editor)
    } else {
        HomeScreen(
            viewModel = viewModel,
            state = state,
            xFilesAvailable = xFilesAvailable,
            onPickVideos = { pickerLauncher.launch(buildVideoPickerIntent(context, xFilesAvailable)) },
        )
    }
}

@Composable
private fun HomeScreen(
    viewModel: MainViewModel,
    state: MainUiState,
    xFilesAvailable: Boolean,
    onPickVideos: () -> Unit,
) {
    val inputContext = state.selectedVideos.joinToString("|") { it.uri }
    val singleInput = state.selectedVideos.singleOrNull()
    val defaultFormat = singleInput?.let { OutputFormatPolicy.defaultForConversion(it.displayName) }
        ?: OutputFormat.ORIGINAL
    val outputFormatKey = "${if (singleInput == null) "concat" else "convert"}:$inputContext"
    var outputFormatName by rememberSaveable(outputFormatKey) { mutableStateOf(defaultFormat.name) }
    val outputFormat = runCatching { OutputFormat.valueOf(outputFormatName) }.getOrDefault(defaultFormat)
    val suggestedName = singleInput?.let {
        OutputFormatPolicy.name(it.displayName, outputFormat, "_converted")
    } ?: state.selectedVideos.firstOrNull()?.let {
        OutputFormatPolicy.name(it.displayName, outputFormat, "_concat")
    } ?: state.suggestedConcatOutputName
    var outputName by rememberSaveable(outputFormatKey) { mutableStateOf(suggestedName) }

    Scaffold { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Spacer(Modifier.height(8.dp))
                Text("ClipForge", style = MaterialTheme.typography.headlineMedium)
                Text("動画のカット・結合・無劣化形式変換")
            }
            if (state.busy) {
                item { StatusArea(state, viewModel::cancelProcessing) }
            }
            item {
                Card(Modifier.fillMaxWidth()) {
                    Column(
                        Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text("動画を選択", style = MaterialTheme.typography.titleMedium)
                        Text(
                            if (xFilesAvailable) {
                                "XFilesからMP4 / MKV / MOVを選択できます。"
                            } else {
                                "Androidのファイル選択画面からMP4 / MKV / MOVを選択します。"
                            },
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Button(onClick = onPickVideos, enabled = !state.busy) {
                            Text(if (xFilesAvailable) "XFilesで動画を選ぶ" else "動画を選ぶ")
                        }
                    }
                }
            }

            if (state.selectedVideos.isNotEmpty()) {
                item {
                    EditCard(
                        selectedVideos = state.selectedVideos,
                        outputName = outputName,
                        outputFormat = outputFormat,
                        enabled = !state.busy,
                        onOutputName = { outputName = it },
                        onOutputFormat = { format ->
                            outputFormatName = format.name
                            val source = singleInput?.displayName ?: state.selectedVideos.first().displayName
                            outputName = OutputFormatPolicy.withSelectedExtension(outputName, source, format)
                                ?: outputName
                        },
                        onConvert = { viewModel.convertSelected(outputName, outputFormat) },
                        onConcat = { viewModel.concatSelected(outputName, outputFormat) },
                        onOpenTrim = viewModel::openTrimEditor,
                        onMoveSelected = viewModel::moveSelected,
                        onRemoveSelected = viewModel::removeSelected,
                    )
                }
            }
            if (!state.busy) {
                item { StatusArea(state, viewModel::cancelProcessing) }
            }
        }
    }
}

@Composable
private fun TrimEditorScreen(viewModel: MainViewModel, state: MainUiState, editor: TrimEditorState) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val player = remember(editor.sourceUri, editor.localPath) {
        val mediaUri = editor.localPath
            ?.let { Uri.fromFile(File(it)) }
            ?: Uri.parse(editor.sourceUri)
        ExoPlayer.Builder(context).build().apply {
            setMediaItem(MediaItem.fromUri(mediaUri))
            prepare()
        }
    }
    var outputFormatName by rememberSaveable("cut:${editor.sourceUri}") { mutableStateOf(OutputFormat.ORIGINAL.name) }
    val outputFormat = runCatching { OutputFormat.valueOf(outputFormatName) }.getOrDefault(OutputFormat.ORIGINAL)
    var outputName by rememberSaveable("cut-name:${editor.sourceUri}") {
        mutableStateOf(OutputFormatPolicy.name(editor.sourceName, outputFormat, "-cut").orEmpty())
    }
    var previewSelection by remember(editor.sessionPath) { mutableStateOf(false) }
    var playheadMs by remember(editor.sessionPath) { mutableStateOf(0L) }
    var keyframeNavigationBusy by remember(editor.sessionPath) { mutableStateOf(false) }

    LaunchedEffect(editor.sessionPath) {
        viewModel.loadTrimThumbnails()
    }

    LaunchedEffect(player, editor.durationMs) {
        while (true) {
            playheadMs = player.currentPosition.coerceIn(0L, editor.durationMs)
            delay(100)
        }
    }

    DisposableEffect(player) {
        onDispose { player.release() }
    }

    LaunchedEffect(player, previewSelection, editor.startMs, editor.endMs) {
        while (previewSelection) {
            if (player.currentPosition >= editor.endMs) {
                player.pause()
                previewSelection = false
                break
            }
            delay(50)
        }
    }

    fun seekBy(deltaMs: Long) {
        player.seekTo((player.currentPosition + deltaMs).coerceIn(0L, editor.durationMs))
    }

    fun jumpTo(positionMs: Long) {
        previewSelection = false
        player.pause()
        val target = positionMs.coerceIn(0L, editor.durationMs)
        player.seekTo(target)
        playheadMs = target
    }

    fun jumpKeyframe(forward: Boolean) {
        if (keyframeNavigationBusy || state.sceneSearchBusy) return
        keyframeNavigationBusy = true
        scope.launch {
            try {
                val target = viewModel.adjacentKeyframe(player.currentPosition, forward)
                if (target != null) {
                    player.pause()
                    player.seekTo(target)
                    playheadMs = target
                }
            } finally {
                keyframeNavigationBusy = false
            }
        }
    }

    fun jumpSceneCandidate(kind: SceneMarkerKind, forward: Boolean) {
        if (keyframeNavigationBusy || state.sceneSearchBusy) return
        scope.launch {
            val target = viewModel.adjacentSceneMarker(player.currentPosition, forward, kind)
            if (target != null) {
                player.pause()
                player.seekTo(target)
                playheadMs = target
            }
        }
    }

    fun requestCloseEditor() {
        if (state.busy) return
        viewModel.cancelTrimEditor()
    }

    BackHandler {
        requestCloseEditor()
    }

    Scaffold(
        bottomBar = {
            if (!state.busy) {
                EditorBottomBar(
                    editingExistingRange = editor.editingCutIndex != null,
                    canSave = editor.cutRanges.isNotEmpty(),
                    onCommitRange = viewModel::addCurrentCutRange,
                    onSave = { viewModel.applyTrim(outputName, outputFormat) },
                )
            }
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Spacer(Modifier.height(8.dp))
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("カット・分割編集", style = MaterialTheme.typography.headlineMedium)
                        Text(
                            editor.sourceName,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Text(
                            "切断点とカット方式はアプリ内に自動保存されます",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    TextButton(onClick = ::requestCloseEditor, enabled = !state.busy) {
                        Text("終了")
                    }
                }
            }
            if (state.busy) {
                item { StatusArea(state, viewModel::cancelProcessing) }
            }
            item {
                AndroidView(
                    factory = { ctx ->
                        PlayerView(ctx).apply {
                            this.player = player
                            useController = true
                        }
                    },
                    update = { it.player = player },
                    modifier = Modifier.fillMaxWidth().height(240.dp),
                )
            }
            item {
                EditorTransportControls(
                    playheadMs = playheadMs,
                    durationMs = editor.durationMs,
                    enabled = !state.busy,
                    keyframeNavigationBusy = keyframeNavigationBusy,
                    sceneNavigationBusy = state.sceneSearchBusy,
                    sceneMarkerCount = state.sceneMarkers.count { it.kind == SceneMarkerKind.SCENE_CHANGE },
                    blackMarkerCount = state.sceneMarkers.count { it.kind == SceneMarkerKind.BLACK },
                    onJumpStart = { jumpTo(0L) },
                    onJumpEnd = { jumpTo(editor.durationMs) },
                    onSeekBy = ::seekBy,
                    onPreviousKeyframe = { jumpKeyframe(false) },
                    onNextKeyframe = { jumpKeyframe(true) },
                    onPreviousScene = { jumpSceneCandidate(SceneMarkerKind.SCENE_CHANGE, false) },
                    onNextScene = { jumpSceneCandidate(SceneMarkerKind.SCENE_CHANGE, true) },
                    onPreviousBlack = { jumpSceneCandidate(SceneMarkerKind.BLACK, false) },
                    onNextBlack = { jumpSceneCandidate(SceneMarkerKind.BLACK, true) },
                    onSetIn = {
                        player.pause()
                        viewModel.setTrimStartAt(player.currentPosition)
                    },
                    onSetOut = {
                        player.pause()
                        viewModel.setTrimEndAt(player.currentPosition)
                    },
                )
            }
            item {
                Card(Modifier.fillMaxWidth()) {
                    Column(
                        Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text("削除する範囲", style = MaterialTheme.typography.titleMedium)
                        CutModeSelector(
                            editor = editor,
                            enabled = !state.busy,
                            onMode = viewModel::setCutMode,
                        )
                        TrimRangeControls(
                            viewModel = viewModel,
                            player = player,
                            editor = editor,
                            playheadMs = playheadMs,
                            sceneMarkers = state.sceneMarkers,
                        )
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            OutlinedButton(
                                onClick = {
                                    previewSelection = false
                                    player.pause()
                                    player.seekTo(editor.startMs)
                                },
                                enabled = !state.busy,
                                modifier = Modifier.weight(1f),
                            ) { Text("開始へ") }
                            OutlinedButton(
                                onClick = {
                                    player.seekTo(editor.startMs)
                                    player.play()
                                    previewSelection = true
                                },
                                enabled = !state.busy,
                                modifier = Modifier.weight(1f),
                            ) { Text("範囲再生") }
                            OutlinedButton(
                                onClick = {
                                    previewSelection = false
                                    player.pause()
                                    player.seekTo(editor.endMs.coerceAtMost(editor.durationMs))
                                },
                                enabled = !state.busy,
                                modifier = Modifier.weight(1f),
                            ) { Text("終了へ") }
                        }
                        if (editor.editingCutIndex != null) {
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    "#${editor.editingCutIndex + 1} を編集中",
                                    style = MaterialTheme.typography.labelLarge,
                                )
                                TextButton(onClick = viewModel::startNewCutRange) {
                                    Text("新しい範囲")
                                }
                            }
                        }
                    }
                }
            }
            item {
                Card(Modifier.fillMaxWidth()) {
                    Column(
                        Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text("分割", style = MaterialTheme.typography.titleMedium)
                        Text("削除範囲に関係なく元動画全編を無劣化分割します。キーフレームにより位置が前後する場合があります。出力形式は下の設定を使います。")
                        OutlinedButton(
                            onClick = {
                                previewSelection = false
                                player.pause()
                                viewModel.addSplitPoint(player.currentPosition)
                            },
                            enabled = !state.busy && playheadMs > 0L && playheadMs < editor.durationMs,
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text("現在位置で分割点を追加") }
                        editor.splitPointsMs.forEach { point ->
                            Row(
                                Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                TextButton(onClick = { jumpTo(point) }, enabled = !state.busy) {
                                    Text(formatTime(point))
                                }
                                TextButton(onClick = { viewModel.removeSplitPoint(point) }, enabled = !state.busy) {
                                    Text("解除")
                                }
                            }
                        }
                        Button(
                            onClick = { viewModel.requestSplitDestination(outputFormat) },
                            enabled = !state.busy && editor.splitPointsMs.isNotEmpty(),
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text("${editor.splitPointsMs.size + 1}本に分割して保存") }
                    }
                }
            }
            item {
                CutRangeList(
                    editor = editor,
                    enabled = !state.busy,
                    canUndo = state.canUndoEdit,
                    onSelect = { index ->
                        editor.cutRanges.getOrNull(index)?.let { range ->
                            previewSelection = false
                            player.pause()
                            player.seekTo(range.startMs)
                            playheadMs = range.startMs
                            viewModel.selectCutRange(index)
                        }
                    },
                    onRemove = viewModel::removeCutRange,
                    onClear = viewModel::clearCutRanges,
                    onUndo = viewModel::undoEdit,
                )
            }
            item {
                Card(Modifier.fillMaxWidth()) {
                    Column(
                        Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text("書き出し", style = MaterialTheme.typography.titleMedium)
                        Text(
                            if (editor.cutMode == CutMode.SMART) {
                                "正確カット: 指定位置どおり、境界だけ再エンコード"
                            } else {
                                "完全無劣化: 再エンコードなし、キーフレーム単位"
                            },
                            style = MaterialTheme.typography.bodySmall,
                        )
                        OutlinedTextField(
                            value = outputName,
                            onValueChange = { outputName = it },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text("出力ファイル名") },
                            placeholder = { Text("空欄なら元ファイル名-cut") },
                            enabled = !state.busy,
                        )
                        OutputFormatSelector(
                            selected = outputFormat,
                            enabled = !state.busy,
                            onSelected = { format ->
                                outputFormatName = format.name
                                outputName = OutputFormatPolicy.withSelectedExtension(outputName, editor.sourceName, format)
                                    ?: outputName
                            },
                        )
                    }
                }
            }
            if (!state.busy) {
                item { StatusArea(state, viewModel::cancelProcessing) }
            }
        }
    }
}

@Composable
private fun EditorBottomBar(
    editingExistingRange: Boolean,
    canSave: Boolean,
    onCommitRange: () -> Unit,
    onSave: () -> Unit,
) {
    Surface(tonalElevation = 6.dp, shadowElevation = 6.dp) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedButton(
                onClick = onCommitRange,
                modifier = Modifier.weight(1f),
            ) {
                Text(if (editingExistingRange) "範囲を更新" else "範囲を追加")
            }
            Button(
                onClick = onSave,
                enabled = canSave,
                modifier = Modifier.weight(1f),
            ) {
                Text("編集結果を保存")
            }
        }
    }
}

@Composable
private fun EditorTransportControls(
    playheadMs: Long,
    durationMs: Long,
    enabled: Boolean,
    keyframeNavigationBusy: Boolean,
    sceneNavigationBusy: Boolean,
    sceneMarkerCount: Int,
    blackMarkerCount: Int,
    onJumpStart: () -> Unit,
    onJumpEnd: () -> Unit,
    onSeekBy: (Long) -> Unit,
    onPreviousKeyframe: () -> Unit,
    onNextKeyframe: () -> Unit,
    onPreviousScene: () -> Unit,
    onNextScene: () -> Unit,
    onPreviousBlack: () -> Unit,
    onNextBlack: () -> Unit,
    onSetIn: () -> Unit,
    onSetOut: () -> Unit,
) {
    Card(Modifier.fillMaxWidth()) {
        Column(
            Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("現在位置", style = MaterialTheme.typography.labelLarge)
                Text(
                    "${formatTime(playheadMs)} / ${formatTime(durationMs)}",
                    style = MaterialTheme.typography.titleMedium,
                )
            }
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(
                    onClick = onJumpStart,
                    enabled = enabled,
                    modifier = Modifier.weight(1f),
                ) { Text("⏮ 先頭へ") }
                OutlinedButton(
                    onClick = onJumpEnd,
                    enabled = enabled,
                    modifier = Modifier.weight(1f),
                ) { Text("末尾へ ⏭") }
            }
            listOf(10L, 5L, 1L).forEach { seconds ->
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedButton(
                        onClick = { onSeekBy(-seconds * 1_000L) },
                        enabled = enabled,
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("◀ ${seconds}秒")
                    }
                    OutlinedButton(
                        onClick = { onSeekBy(seconds * 1_000L) },
                        enabled = enabled,
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("${seconds}秒 ▶")
                    }
                }
            }
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(
                    onClick = onPreviousKeyframe,
                    enabled = enabled && !keyframeNavigationBusy && !sceneNavigationBusy,
                    modifier = Modifier.weight(1f),
                ) { Text("前のキーフレーム") }
                OutlinedButton(
                    onClick = onNextKeyframe,
                    enabled = enabled && !keyframeNavigationBusy && !sceneNavigationBusy,
                    modifier = Modifier.weight(1f),
                ) { Text("次のキーフレーム") }
            }
            Text(
                "カット候補  シーン $sceneMarkerCount / 黒画面 $blackMarkerCount",
                style = MaterialTheme.typography.labelLarge,
            )
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(
                    onClick = onPreviousScene,
                    enabled = enabled && !keyframeNavigationBusy && !sceneNavigationBusy,
                    modifier = Modifier.weight(1f),
                ) { Text("◀ 前のシーン") }
                OutlinedButton(
                    onClick = onNextScene,
                    enabled = enabled && !keyframeNavigationBusy && !sceneNavigationBusy,
                    modifier = Modifier.weight(1f),
                ) { Text("次のシーン ▶") }
            }
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(
                    onClick = onPreviousBlack,
                    enabled = enabled && !keyframeNavigationBusy && !sceneNavigationBusy,
                    modifier = Modifier.weight(1f),
                ) { Text("◀ 前の黒画面") }
                OutlinedButton(
                    onClick = onNextBlack,
                    enabled = enabled && !keyframeNavigationBusy && !sceneNavigationBusy,
                    modifier = Modifier.weight(1f),
                ) { Text("次の黒画面 ▶") }
            }
            if (sceneNavigationBusy) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                Text("周辺だけ解析して候補を蓄積しています", style = MaterialTheme.typography.bodySmall)
            }
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(
                    onClick = onSetIn,
                    enabled = enabled,
                    modifier = Modifier.weight(1f),
                ) {
                    Text("開始位置に設定")
                }
                Button(
                    onClick = onSetOut,
                    enabled = enabled,
                    modifier = Modifier.weight(1f),
                ) {
                    Text("終了位置に設定")
                }
            }
        }
    }
}

@Composable
private fun CutModeSelector(
    editor: TrimEditorState,
    enabled: Boolean,
    onMode: (CutMode) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("カット方式", style = MaterialTheme.typography.labelLarge)
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (editor.cutMode == CutMode.SMART) {
                Button(
                    onClick = { onMode(CutMode.SMART) },
                    enabled = enabled,
                    modifier = Modifier.weight(1f),
                ) { Text("正確カット") }
            } else {
                OutlinedButton(
                    onClick = { onMode(CutMode.SMART) },
                    enabled = enabled,
                    modifier = Modifier.weight(1f),
                ) { Text("正確カット") }
            }

            if (editor.cutMode == CutMode.LOSSLESS) {
                Button(
                    onClick = { onMode(CutMode.LOSSLESS) },
                    enabled = enabled,
                    modifier = Modifier.weight(1f),
                ) { Text("完全無劣化") }
            } else {
                OutlinedButton(
                    onClick = { onMode(CutMode.LOSSLESS) },
                    enabled = enabled,
                    modifier = Modifier.weight(1f),
                ) { Text("完全無劣化") }
            }
        }
        Text(
            if (editor.cutMode == CutMode.SMART) {
                "指定位置を維持します。"
            } else {
                "登録済み範囲もキーフレームへ合わせます。"
            },
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

@Composable
private fun CutRangeList(
    editor: TrimEditorState,
    enabled: Boolean,
    canUndo: Boolean,
    onSelect: (Int) -> Unit,
    onRemove: (Int) -> Unit,
    onClear: () -> Unit,
    onUndo: () -> Unit,
) {
    Card(Modifier.fillMaxWidth()) {
        Column(
            Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("削除リスト", style = MaterialTheme.typography.titleMedium)
                if (canUndo) {
                    TextButton(onClick = onUndo, enabled = enabled) { Text("元に戻す") }
                }
            }
            if (editor.cutRanges.isEmpty()) {
                Text("削除範囲はありません。", style = MaterialTheme.typography.bodySmall)
            } else {
                editor.cutRanges.forEachIndexed { index, range ->
                    val selected = editor.editingCutIndex == index
                    val rowModifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(
                            if (selected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent,
                        )
                        .clickable(enabled = enabled) { onSelect(index) }
                        .padding(start = 8.dp)
                    Row(
                        rowModifier,
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
                            Text("#${index + 1}  ${formatTime(range.startMs)} → ${formatTime(range.endMs)}")
                            Text(
                                if (selected) "編集中 / 削除 ${formatTime(range.durationMs)}" else "削除 ${formatTime(range.durationMs)}",
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        IconButton(
                            onClick = { onRemove(index) },
                            enabled = enabled,
                        ) {
                            Text("×", style = MaterialTheme.typography.titleLarge)
                        }
                    }
                    if (index < editor.cutRanges.lastIndex) HorizontalDivider()
                }
                HorizontalDivider()
                Text(
                    "${editor.cutRanges.size}箇所 / 削除 ${formatTime(editor.removedDurationMs)} / 完成 ${formatTime(editor.resultDurationMs)}",
                    style = MaterialTheme.typography.bodyMedium,
                )
                OutlinedButton(
                    onClick = onClear,
                    enabled = enabled,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("すべて解除")
                }
            }
        }
    }
}

@Composable
private fun EditCard(
    selectedVideos: List<PickedVideo>,
    outputName: String,
    outputFormat: OutputFormat,
    enabled: Boolean,
    onOutputName: (String) -> Unit,
    onOutputFormat: (OutputFormat) -> Unit,
    onConvert: () -> Unit,
    onConcat: () -> Unit,
    onOpenTrim: () -> Unit,
    onMoveSelected: (String, Int) -> Unit,
    onRemoveSelected: (String) -> Unit,
) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("編集", style = MaterialTheme.typography.titleMedium)
            Text("選択: ${selectedVideos.size}本")
            when {
                selectedVideos.size == 1 -> {
                    SelectedVideoRow(
                        index = 0,
                        video = selectedVideos.single(),
                        count = 1,
                        enabled = enabled,
                        onMove = onMoveSelected,
                        onRemove = onRemoveSelected,
                    )
                    Button(onClick = onOpenTrim, enabled = enabled) {
                        Text("カット・分割編集を開く")
                    }
                    OutputFormatSelector(outputFormat, enabled, onOutputFormat)
                    OutlinedTextField(
                        value = outputName,
                        onValueChange = onOutputName,
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("変換後のファイル名") },
                        enabled = enabled,
                    )
                    Button(onClick = onConvert, enabled = enabled) { Text("無劣化で形式変換") }
                }
                selectedVideos.size >= 2 -> {
                    Text("結合キュー", style = MaterialTheme.typography.titleSmall)
                    selectedVideos.forEachIndexed { index, video ->
                        key(video.uri) {
                            SelectedVideoRow(
                                index = index,
                                video = video,
                                count = selectedVideos.size,
                                enabled = enabled,
                                onMove = onMoveSelected,
                                onRemove = onRemoveSelected,
                            )
                        }
                    }
                    OutlinedTextField(
                        value = outputName,
                        onValueChange = onOutputName,
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("出力ファイル名") },
                        supportingText = { Text("空欄なら先頭ファイル名 + _concat") },
                        enabled = enabled,
                    )
                    OutputFormatSelector(outputFormat, enabled, onOutputFormat)
                    Button(onClick = onConcat, enabled = enabled) {
                        Text("この順番で無劣化結合")
                    }
                }
            }
        }
    }
}

@Composable
private fun OutputFormatSelector(
    selected: OutputFormat,
    enabled: Boolean,
    onSelected: (OutputFormat) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("出力形式", style = MaterialTheme.typography.labelLarge)
        Box {
            OutlinedButton(onClick = { expanded = true }, enabled = enabled) { Text(selected.label) }
            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                OutputFormat.entries.forEach { format ->
                    DropdownMenuItem(
                        text = { Text(format.label) },
                        onClick = {
                            expanded = false
                            onSelected(format)
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun SelectedVideoRow(
    index: Int,
    video: PickedVideo,
    count: Int,
    enabled: Boolean,
    onMove: (String, Int) -> Unit,
    onRemove: (String) -> Unit,
) {
    var dragOffsetY by remember(video.uri) { mutableStateOf(0f) }
    var rowHeightPx by remember(video.uri) { mutableStateOf(0f) }
    val currentIndex by rememberUpdatedState(index)
    val currentCount by rememberUpdatedState(count)
    val currentOnMove by rememberUpdatedState(onMove)
    val visibleName = remember(video.displayName) { compactDisplayName(video.displayName) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .onSizeChanged { rowHeightPx = it.height.toFloat() }
            .graphicsLayer { translationY = dragOffsetY },
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                "#${index + 1}",
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.padding(end = 2.dp),
            )
            Column(Modifier.weight(1f)) {
                Text(
                    text = visibleName,
                    minLines = 2,
                    maxLines = 2,
                    overflow = TextOverflow.Clip,
                    style = MaterialTheme.typography.bodyLarge,
                )
                video.sizeBytes?.let {
                    Text(formatBytes(it), style = MaterialTheme.typography.bodySmall)
                }
            }
            if (count > 1) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .pointerInput(video.uri, enabled, count) {
                            if (!enabled) return@pointerInput
                            detectDragGestures(
                                onDragStart = { dragOffsetY = 0f },
                                onDragEnd = { dragOffsetY = 0f },
                                onDragCancel = { dragOffsetY = 0f },
                            ) { change, dragAmount ->
                                change.consume()
                                dragOffsetY += dragAmount.y
                                val rowStep = rowHeightPx.takeIf { it > 0f } ?: 72.dp.toPx()
                                val threshold = (rowStep * 0.5f).coerceAtLeast(36.dp.toPx())
                                when {
                                    dragOffsetY <= -threshold && currentIndex > 0 -> {
                                        currentOnMove(video.uri, -1)
                                        dragOffsetY += rowStep
                                    }
                                    dragOffsetY >= threshold && currentIndex < currentCount - 1 -> {
                                        currentOnMove(video.uri, 1)
                                        dragOffsetY -= rowStep
                                    }
                                }
                            }
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Text("≡", style = MaterialTheme.typography.titleLarge)
                }
            }
            IconButton(
                onClick = { onRemove(video.uri) },
                enabled = enabled,
            ) {
                Text("×", style = MaterialTheme.typography.titleLarge)
            }
        }
        HorizontalDivider()
    }
}

private fun compactDisplayName(name: String): String {
    val normalized = name.ifBlank { "video" }
    if (normalized.length <= 24) return normalized
    return normalized.take(10) + "…" + normalized.takeLast(13)
}

@Composable
private fun TrimRangeControls(
    viewModel: MainViewModel,
    player: ExoPlayer,
    editor: TrimEditorState,
    playheadMs: Long,
    sceneMarkers: List<SceneMarker>,
) {
    val duration = editor.durationMs.coerceAtLeast(1L)
    val startFraction = (editor.startMs.toDouble() / duration).toFloat().coerceIn(0f, 1f)
    val endFraction = (editor.endMs.toDouble() / duration).toFloat().coerceIn(0f, 1f)

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        TimelineThumbnailStrip(
            paths = editor.thumbnailPaths,
            durationMs = duration,
            playheadMs = playheadMs,
            selectionStartMs = editor.startMs,
            selectionEndMs = editor.endMs,
            cutRanges = editor.cutRanges,
            splitPointsMs = editor.splitPointsMs,
            sceneMarkers = sceneMarkers,
            onSeek = { targetMs ->
                player.pause()
                player.seekTo(targetMs)
            },
        )
        Text(
            "削除範囲は塗りつぶし、選択範囲は両端線、現在位置は中央線。分割点は太線、蓄積したシーン/黒画面候補は細線で残します。",
            style = MaterialTheme.typography.bodySmall,
        )
        RangeSlider(
            value = startFraction..endFraction,
            onValueChange = { range ->
                val requestedStart = (range.start * duration).roundToLong()
                val requestedEnd = (range.endInclusive * duration).roundToLong()
                val startMoved = abs(requestedStart - editor.startMs) >= abs(requestedEnd - editor.endMs)
                val updated = viewModel.updateTrimRange(requestedStart, requestedEnd)
                if (updated != null) {
                    player.pause()
                    player.seekTo(if (startMoved) updated.startMs else updated.endMs)
                }
            },
            onValueChangeFinished = viewModel::snapTrimRangeToKeyframes,
            valueRange = 0f..1f,
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("開始 ${formatTime(editor.startMs)}")
            Text("終了 ${formatTime(editor.endMs)}")
        }
        Text(
            "選択 ${formatTime(editor.endMs - editor.startMs)} / 全体 ${formatTime(editor.durationMs)}",
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

@Composable
private fun TimelineThumbnailStrip(
    paths: List<String>,
    durationMs: Long,
    playheadMs: Long,
    selectionStartMs: Long,
    selectionEndMs: Long,
    cutRanges: List<MediaSegment>,
    splitPointsMs: List<Long>,
    sceneMarkers: List<SceneMarker>,
    onSeek: (Long) -> Unit,
) {
    val slots = if (paths.isEmpty()) List(8) { "" } else paths
    val placeholder = MaterialTheme.colorScheme.surfaceVariant
    val cutColor = MaterialTheme.colorScheme.error.copy(alpha = 0.34f)
    val selectionColor = MaterialTheme.colorScheme.primary
    val playheadColor = MaterialTheme.colorScheme.onSurface
    val sceneColor = MaterialTheme.colorScheme.tertiary
    val blackColor = MaterialTheme.colorScheme.outline
    val splitColor = MaterialTheme.colorScheme.secondary

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(76.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(placeholder)
            .pointerInput(durationMs) {
                detectTapGestures { offset ->
                    val width = size.width.toFloat().coerceAtLeast(1f)
                    val fraction = (offset.x / width).coerceIn(0f, 1f)
                    val targetMs = (durationMs.toDouble() * fraction.toDouble())
                        .roundToLong()
                        .coerceIn(0L, durationMs)
                    onSeek(targetMs)
                }
            },
    ) {
        Row(
            modifier = Modifier.fillMaxSize(),
            horizontalArrangement = Arrangement.spacedBy(1.dp),
        ) {
            slots.forEach { path ->
                val image = remember(path) {
                    path.takeIf { it.isNotBlank() }?.let(BitmapFactory::decodeFile)?.asImageBitmap()
                }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .background(placeholder),
                ) {
                    if (image != null) {
                        Image(
                            bitmap = image,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
            }
        }
        Canvas(Modifier.fillMaxSize()) {
            fun xFor(ms: Long): Float =
                (size.width * (ms.coerceIn(0L, durationMs).toDouble() / durationMs.toDouble())).toFloat()

            cutRanges.forEach { range ->
                val left = xFor(range.startMs)
                val right = xFor(range.endMs)
                drawRect(
                    color = cutColor,
                    topLeft = Offset(left, 0f),
                    size = Size((right - left).coerceAtLeast(1f), size.height),
                )
            }

            sceneMarkers.forEach { marker ->
                val markerX = xFor(marker.timeMs)
                drawLine(
                    color = if (marker.kind == SceneMarkerKind.SCENE_CHANGE) sceneColor else blackColor,
                    start = Offset(markerX, 0f),
                    end = Offset(markerX, size.height),
                    strokeWidth = 2f,
                )
            }

            splitPointsMs.forEach { point ->
                val x = xFor(point)
                drawLine(splitColor, Offset(x, 0f), Offset(x, size.height), strokeWidth = 6f)
            }

            val startX = xFor(selectionStartMs)
            val endX = xFor(selectionEndMs)
            drawLine(
                color = selectionColor,
                start = Offset(startX, 0f),
                end = Offset(startX, size.height),
                strokeWidth = 4f,
            )
            drawLine(
                color = selectionColor,
                start = Offset(endX, 0f),
                end = Offset(endX, size.height),
                strokeWidth = 4f,
            )

            val playheadX = xFor(playheadMs)
            drawLine(
                color = playheadColor,
                start = Offset(playheadX, 0f),
                end = Offset(playheadX, size.height),
                strokeWidth = 2f,
            )
        }
    }
}

@Composable
private fun StatusArea(
    state: MainUiState,
    onCancelProcessing: () -> Unit,
) {
    if (state.busy) {
        Card(Modifier.fillMaxWidth()) {
            Column(
                Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("処理中", style = MaterialTheme.typography.titleMedium)
                    state.progressPercent?.let { percent ->
                        Text("$percent%", style = MaterialTheme.typography.titleMedium)
                    }
                }
                val percent = state.progressPercent
                if (percent != null) {
                    LinearProgressIndicator(
                        progress = { percent / 100f },
                        modifier = Modifier.fillMaxWidth(),
                    )
                } else {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                }
                Text(state.status, style = MaterialTheme.typography.bodyMedium)
                if (state.canCancelProcessing) {
                    OutlinedButton(
                        onClick = onCancelProcessing,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("処理をキャンセル")
                    }
                } else if (state.status.startsWith("キャンセル")) {
                    Text("停止処理が完了するまで操作は無効です。", style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    } else {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(state.status, style = MaterialTheme.typography.bodyMedium)
            state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            Spacer(Modifier.height(24.dp))
        }
    }
}

private fun hasXFilesPicker(context: Context): Boolean {
    val intent = Intent(XFILES_PICK_ACTION).setPackage(XFILES_PACKAGE)
    return context.packageManager.resolveActivity(intent, 0) != null
}

private fun buildVideoPickerIntent(context: Context, xFilesAvailable: Boolean): Intent {
    if (xFilesAvailable) {
        return Intent(XFILES_PICK_ACTION)
            .setPackage(XFILES_PACKAGE)
            .putExtra(XFILES_ALLOWED_EXTENSIONS, VideoFormat.extensions.toTypedArray())
    }
    return Intent(Intent.ACTION_OPEN_DOCUMENT)
        .addCategory(Intent.CATEGORY_OPENABLE)
        .setType("video/*")
        .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
        .putExtra(
            Intent.EXTRA_MIME_TYPES,
            VideoFormat.mimeTypes.toTypedArray() + "video/*",
        )
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
}

private fun Intent?.readResultUris(): List<Uri> {
    val result = LinkedHashSet<Uri>()
    this?.clipData?.let { clips ->
        for (index in 0 until clips.itemCount) {
            clips.getItemAt(index).uri?.let(result::add)
        }
    }
    this?.data?.let(result::add)
    return result.toList()
}

private fun formatBytes(bytes: Long): String {
    if (bytes < 1024) return "$bytes B"
    val kb = bytes / 1024.0
    if (kb < 1024) return "%.1f KB".format(Locale.US, kb)
    val mb = kb / 1024.0
    if (mb < 1024) return "%.1f MB".format(Locale.US, mb)
    return "%.2f GB".format(Locale.US, mb / 1024.0)
}

private fun formatTime(ms: Long): String {
    val safe = ms.coerceAtLeast(0L)
    val hours = safe / 3_600_000L
    val minutes = (safe / 60_000L) % 60L
    val seconds = (safe / 1_000L) % 60L
    val millis = safe % 1_000L
    return if (hours > 0) {
        String.format(Locale.US, "%d:%02d:%02d.%03d", hours, minutes, seconds, millis)
    } else {
        String.format(Locale.US, "%02d:%02d.%03d", minutes, seconds, millis)
    }
}
