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
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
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
                Text("動画のカット・結合・無劣化形式変換・音声補正")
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
            if (singleInput != null) {
                item(key = "audio-enhancement:${singleInput.uri}") {
                    AudioEnhancementCard(
                        enabled = !state.busy,
                        onPreview = viewModel::requestAudioPreview,
                        onSettingsChanged = viewModel::dismissAudioPreview,
                        onSave = viewModel::requestAudioEnhancementDestination,
                    )
                }
            }
            if (!state.busy) {
                item { StatusArea(state, viewModel::cancelProcessing) }
            }
        }
    }
    state.audioPreview?.let { preview ->
        AudioEnhancementPreviewDialog(preview = preview, onDismiss = viewModel::dismissAudioPreview)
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

    var toolMode by rememberSaveable(editor.sourceUri) {
        mutableStateOf(if (editor.cutRanges.isEmpty() && editor.splitPointsMs.isNotEmpty())
            EditorToolMode.SPLIT.name else EditorToolMode.CUT.name)
    }
    val mode = EditorToolMode.valueOf(toolMode)
    var dialog by rememberSaveable(editor.sourceUri) { mutableStateOf("") }
    var more by remember { mutableStateOf(false) }
    var fullscreen by rememberSaveable(editor.sourceUri) { mutableStateOf(false) }
    var conversionFormatName by rememberSaveable(editor.sourceUri) {
        mutableStateOf(OutputFormatPolicy.defaultForConversion(editor.sourceName).name)
    }
    val conversionFormat = OutputFormat.valueOf(conversionFormatName)
    var conversionName by rememberSaveable(editor.sourceUri) {
        mutableStateOf(OutputFormatPolicy.name(editor.sourceName, conversionFormat, "_converted").orEmpty())
    }
    val enabled = !state.busy
    val navigationEnabled = enabled && !keyframeNavigationBusy && !state.sceneSearchBusy

    fun pausePreview() {
        previewSelection = false
        player.pause()
    }

    Scaffold { padding ->
        BoxWithConstraints(Modifier.fillMaxSize().padding(padding).padding(horizontal = 4.dp)) {
            val widthDp = maxWidth.value.toInt()
            val fontScale = LocalDensity.current.fontScale
            val previewHeight = editorPreviewHeight(maxHeight.value.toInt(), widthDp, fontScale)
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(EDITOR_BUTTON_GAP_DP.dp), verticalAlignment = Alignment.CenterVertically) {
                    EditorIconButton(EditorAction("編集を終了", EditorGlyph.BACK, ::requestCloseEditor, enabled))
                    Text(
                        "ClipForge", Modifier.weight(1f).padding(horizontal = 8.dp),
                        style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    EditorIconButton(EditorAction("動画情報と操作説明", EditorGlyph.INFO, { dialog = "info" }))
                    EditorIconButton(EditorAction("編集設定", EditorGlyph.SETTINGS, { dialog = "settings" }, enabled))
                    Box {
                        EditorIconButton(EditorAction("その他の操作", EditorGlyph.MORE, { more = true }, enabled))
                        DropdownMenu(expanded = more, onDismissRequest = { more = false }) {
                            DropdownMenuItem(text = { Text("範囲再生") }, onClick = {
                                more = false
                                player.seekTo(editor.startMs)
                                player.play()
                                previewSelection = true
                            })
                            DropdownMenuItem(text = { Text("新しい範囲") }, onClick = {
                                more = false
                                toolMode = EditorToolMode.CUT.name
                                viewModel.startNewCutRange()
                            })
                            DropdownMenuItem(text = { Text("元に戻す") }, enabled = state.canUndoEdit, onClick = {
                                more = false
                                viewModel.undoEdit()
                            })
                        }
                    }
                }
                if (state.busy) StatusArea(state, viewModel::cancelProcessing)
                else state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                if (fullscreen) {
                    Dialog(onDismissRequest = { fullscreen = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
                        Box(Modifier.fillMaxSize().background(Color.Black)) {
                            EditorPlayer(player, Modifier.fillMaxSize())
                            Box(Modifier.align(Alignment.TopEnd)) {
                                EditorIconButton(EditorAction("全画面を閉じる", EditorGlyph.FULLSCREEN, { fullscreen = false }))
                            }
                        }
                    }
                    Spacer(Modifier.height(previewHeight.dp))
                } else {
                    Box(Modifier.fillMaxWidth().height(previewHeight.dp).clip(RoundedCornerShape(12.dp))) {
                        EditorPlayer(player, Modifier.fillMaxSize())
                        Box(Modifier.align(Alignment.TopEnd)) {
                            EditorIconButton(EditorAction("全画面表示", EditorGlyph.FULLSCREEN, { fullscreen = true }))
                        }
                    }
                }
                Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "${formatTime(playheadMs)} / ${formatTime(editor.durationMs)}",
                        style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier.weight(1f),
                    )
                    Text("削除 ${editor.cutRanges.size} / 分割 ${editor.splitPointsMs.size}", style = MaterialTheme.typography.labelSmall)
                }
                TrimRangeControls(viewModel, player, editor, playheadMs, state.sceneMarkers, enabled)
                EditorToolbar(
                    listOf(EditorAction("先頭へ", EditorGlyph.START, { jumpTo(0L) }, enabled)) +
                        listOf(-10, -5, -1, 1, 5, 10).map { seconds ->
                            EditorAction(
                                if (seconds < 0) "${abs(seconds)}秒戻る" else "${seconds}秒進む",
                                EditorGlyph.LEFT,
                                { seekBy(seconds * 1_000L) }, enabled,
                                seconds = abs(seconds), forward = seconds > 0,
                            )
                        } + EditorAction("末尾へ", EditorGlyph.END, { jumpTo(editor.durationMs) }, enabled),
                    widthDp,
                    minButtonWidthDp = editorTransportMinWidth(fontScale),
                )
                EditorToolbar(
                    listOf(
                        EditorAction("前のキーフレーム", EditorGlyph.KEY, { jumpKeyframe(false) }, navigationEnabled, forward = false),
                        EditorAction("次のキーフレーム", EditorGlyph.KEY, { jumpKeyframe(true) }, navigationEnabled, forward = true),
                        EditorAction("前のシーン", EditorGlyph.FILM, { jumpSceneCandidate(SceneMarkerKind.SCENE_CHANGE, false) }, navigationEnabled, forward = false),
                        EditorAction("次のシーン", EditorGlyph.FILM, { jumpSceneCandidate(SceneMarkerKind.SCENE_CHANGE, true) }, navigationEnabled, forward = true),
                        EditorAction("前の黒画面", EditorGlyph.BLACK, { jumpSceneCandidate(SceneMarkerKind.BLACK, false) }, navigationEnabled, forward = false),
                        EditorAction("次の黒画面", EditorGlyph.BLACK, { jumpSceneCandidate(SceneMarkerKind.BLACK, true) }, navigationEnabled, forward = true),
                    ),
                    widthDp,
                )
                if (state.sceneSearchBusy || keyframeNavigationBusy) LinearProgressIndicator(Modifier.fillMaxWidth())
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    EditorBoundary(
                        "開始", editor.startMs, EditorGlyph.START, enabled, Modifier.weight(1f),
                        onSet = { pausePreview(); viewModel.setTrimStartAt(player.currentPosition) },
                        onJump = { jumpTo(editor.startMs) },
                    )
                    EditorBoundary(
                        "終了", editor.endMs, EditorGlyph.END, enabled, Modifier.weight(1f),
                        onSet = { pausePreview(); viewModel.setTrimEndAt(player.currentPosition) },
                        onJump = { jumpTo(editor.endMs) },
                    )
                }
                EditorToolbar(
                    listOf(
                        EditorAction("カット範囲モード", EditorGlyph.CUT, { toolMode = EditorToolMode.CUT.name }, enabled, mode == EditorToolMode.CUT),
                        EditorAction("分割点モード", EditorGlyph.SPLIT, { toolMode = EditorToolMode.SPLIT.name }, enabled, mode == EditorToolMode.SPLIT),
                        EditorAction("削除・分割リスト", EditorGlyph.TRASH, { dialog = "ranges" }, enabled),
                        EditorAction("結合する動画を選ぶ", EditorGlyph.LINK, { dialog = "concat" }, enabled),
                        EditorAction("無劣化形式変換", EditorGlyph.CONVERT, { pausePreview(); dialog = "convert" }, enabled),
                    ),
                    widthDp,
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    OutlinedButton(
                        onClick = {
                            if (mode == EditorToolMode.SPLIT) {
                                pausePreview()
                                viewModel.addSplitPoint(player.currentPosition)
                            } else viewModel.addCurrentCutRange()
                        },
                        enabled = enabled && (mode == EditorToolMode.CUT || playheadMs in 1L until editor.durationMs),
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 4.dp),
                    ) {
                        EditorIcon(EditorGlyph.ADD, Modifier.size(18.dp))
                        Text(if (mode == EditorToolMode.SPLIT) "分割点を追加" else if (editor.editingCutIndex != null) "範囲を更新" else "範囲を追加")
                    }
                    Button(
                        onClick = { pausePreview(); dialog = "save" },
                        enabled = enabled && mode.canSave(editor.cutRanges.size, editor.splitPointsMs.size),
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 4.dp),
                    ) {
                        EditorIcon(EditorGlyph.SAVE, Modifier.size(18.dp))
                        Text(if (mode == EditorToolMode.SPLIT) "分割して保存" else "編集結果を保存")
                    }
                }
                AutoTrimEntryButton(editor = editor, enabled = enabled, onOpen = ::pausePreview)
            }
        }
    }

    if (dialog.isNotEmpty()) {
        val saving = dialog == "save"
        val converting = dialog == "convert"
        AlertDialog(
            onDismissRequest = { dialog = "" },
            title = {
                Text(when (dialog) {
                    "info" -> "動画情報"
                    "ranges" -> "編集リスト"
                    "concat" -> "動画を結合"
                    "convert" -> "無劣化形式変換"
                    "save" -> if (mode == EditorToolMode.SPLIT) "分割して保存" else "編集結果を保存"
                    else -> "編集設定"
                })
            },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    when (dialog) {
                        "info" -> {
                            Text(editor.sourceName)
                            Text(state.status)
                            Text("シーン ${state.sceneMarkers.count { it.kind == SceneMarkerKind.SCENE_CHANGE }} / 黒画面 ${state.sceneMarkers.count { it.kind == SceneMarkerKind.BLACK }}")
                            Text("削除範囲は塗りつぶし、選択範囲は両端線、現在位置は中央線。分割点は太線、候補は細線。")
                            Text("時刻を押すと現在位置を設定し、右の矢印で設定済み位置へ移動します。")
                            state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                        }
                        "concat" -> Text("編集内容を自動保存して動画選択画面に戻ります。結合する動画を2本以上選んでください。")
                        "ranges" -> {
                            CutRangeList(
                                editor, enabled, state.canUndoEdit,
                                onSelect = { index ->
                                    editor.cutRanges.getOrNull(index)?.let { range ->
                                        jumpTo(range.startMs)
                                        viewModel.selectCutRange(index)
                                        toolMode = EditorToolMode.CUT.name
                                        dialog = ""
                                    }
                                },
                                onRemove = viewModel::removeCutRange,
                                onClear = viewModel::clearCutRanges,
                                onUndo = viewModel::undoEdit,
                            )
                            Text("分割点 (${editor.splitPointsMs.size})")
                            editor.splitPointsMs.forEach { point ->
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    TextButton(onClick = { jumpTo(point); dialog = "" }, modifier = Modifier.weight(1f)) {
                                        Text(formatTime(point))
                                    }
                                    TextButton(onClick = { viewModel.removeSplitPoint(point) }, enabled = enabled) { Text("解除") }
                                }
                            }
                        }
                        else -> {
                            if (converting) {
                                Text("元動画全編を再エンコードせず変換します。削除範囲・分割点には影響しません。")
                                OutlinedTextField(conversionName, { conversionName = it }, label = { Text("出力ファイル名") }, modifier = Modifier.fillMaxWidth())
                                OutputFormatSelector(conversionFormat, enabled) { format ->
                                    conversionFormatName = format.name
                                    conversionName = OutputFormatPolicy.withSelectedExtension(conversionName, editor.sourceName, format) ?: conversionName
                                }
                            } else {
                                if (!saving || mode == EditorToolMode.CUT) {
                                    CutModeSelector(editor, enabled, viewModel::setCutMode)
                                    OutlinedTextField(outputName, { outputName = it }, label = { Text("出力ファイル名") }, modifier = Modifier.fillMaxWidth())
                                } else {
                                    Text("元動画全編を ${editor.splitPointsMs.size + 1} 本に分割します。キーフレームにより境界が前後する場合があります。")
                                }
                                OutputFormatSelector(outputFormat, enabled) { format ->
                                    outputFormatName = format.name
                                    outputName = OutputFormatPolicy.withSelectedExtension(outputName, editor.sourceName, format) ?: outputName
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = enabled || (!saving && !converting && dialog != "concat"),
                    onClick = {
                        val action = dialog
                        dialog = ""
                        when (action) {
                            "save" -> if (mode == EditorToolMode.SPLIT) viewModel.requestSplitDestination(outputFormat)
                                else viewModel.applyTrim(outputName, outputFormat)
                            "convert" -> viewModel.convertSelected(conversionName, conversionFormat)
                            "concat" -> requestCloseEditor()
                        }
                    },
                ) { Text(if (saving || converting) "保存先を選ぶ" else if (dialog == "concat") "動画選択へ" else "閉じる") }
            },
            dismissButton = {
                if (saving || converting || dialog == "concat") TextButton(onClick = { dialog = "" }) { Text("キャンセル") }
            },
        )
    }
}

@Composable
private fun EditorPlayer(player: ExoPlayer, modifier: Modifier) {
    AndroidView(
        factory = { ctx ->
            PlayerView(ctx).apply {
                this.player = player
                useController = true
                controllerShowTimeoutMs = 0
                showController()
            }
        },
        update = { it.player = player },
        onRelease = { it.player = null },
        modifier = modifier,
    )
}

@Composable
private fun EditorBoundary(
    label: String,
    timeMs: Long,
    glyph: EditorGlyph,
    enabled: Boolean,
    modifier: Modifier,
    onSet: () -> Unit,
    onJump: () -> Unit,
) {
    Row(
        modifier,
        horizontalArrangement = Arrangement.spacedBy(EDITOR_BUTTON_GAP_DP.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TextButton(
            onClick = onSet, enabled = enabled,
            modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .semantics {
                    contentDescription = "${label}位置 ${formatTime(timeMs)} を現在位置に設定"
                },
            contentPadding = androidx.compose.foundation.layout.PaddingValues(2.dp),
        ) {
            EditorIcon(glyph, Modifier.size(18.dp))
            Text(formatTime(timeMs), style = MaterialTheme.typography.labelMedium)
        }
        EditorIconButton(EditorAction("${label}位置へ移動", EditorGlyph.RIGHT, onJump, enabled))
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
    enabled: Boolean,
) {
    val duration = editor.durationMs.coerceAtLeast(1L)
    val startFraction = (editor.startMs.toDouble() / duration).toFloat().coerceIn(0f, 1f)
    val endFraction = (editor.endMs.toDouble() / duration).toFloat().coerceIn(0f, 1f)

    Column(verticalArrangement = Arrangement.spacedBy(0.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            (0..4).forEach { tick ->
                val seconds = (duration / 4 * tick) / 1000
                Text("${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')}", style = MaterialTheme.typography.labelSmall)
            }
        }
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
                if (enabled) {
                    player.pause()
                    player.seekTo(targetMs)
                }
            },
        )
        RangeSlider(
            value = startFraction..endFraction,
            enabled = enabled,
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
    val currentOnSeek by rememberUpdatedState(onSeek)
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
            .height(48.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(placeholder)
            .pointerInput(durationMs) {
                detectTapGestures { offset ->
                    val width = size.width.toFloat().coerceAtLeast(1f)
                    val fraction = (offset.x / width).coerceIn(0f, 1f)
                    val targetMs = (durationMs.toDouble() * fraction.toDouble())
                        .roundToLong()
                        .coerceIn(0L, durationMs)
                    currentOnSeek(targetMs)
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
            drawRect(
                color = selectionColor.copy(alpha = .22f),
                topLeft = Offset(startX, 0f),
                size = Size((endX - startX).coerceAtLeast(0f), size.height),
            )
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
