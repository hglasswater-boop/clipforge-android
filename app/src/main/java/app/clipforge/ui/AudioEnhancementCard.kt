package app.clipforge.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.clipforge.AudioEnhancementSettings
import app.clipforge.media.DeepFilterNetStrength

@Composable
internal fun AudioEnhancementCard(
    enabled: Boolean,
    onPreview: (AudioEnhancementSettings) -> Unit,
    onSettingsChanged: () -> Unit,
    onSave: (AudioEnhancementSettings) -> Unit,
) {
    var strength by rememberSaveable { mutableStateOf(DeepFilterNetStrength.MEDIUM) }
    var clarifyVoice by rememberSaveable { mutableStateOf(false) }
    var normalizeVolume by rememberSaveable { mutableStateOf(false) }
    val settings = AudioEnhancementSettings(strength, clarifyVoice, normalizeVolume)

    Card(Modifier.fillMaxWidth()) {
        Column(
            Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("AI音声補正", style = MaterialTheme.typography.titleMedium)
            Text("ノイズ低減の強さ", style = MaterialTheme.typography.labelLarge)
            Text("音楽や環境音も小さくなる場合があります", style = MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DeepFilterNetStrength.entries.forEach { level ->
                    FilterChip(
                        selected = strength == level,
                        onClick = {
                            strength = level
                            onSettingsChanged()
                        },
                        label = { Text(level.label) },
                        enabled = enabled,
                    )
                }
            }
            AudioOption(
                label = "声を聞き取りやすくする",
                checked = clarifyVoice,
                enabled = enabled,
                onCheckedChange = {
                    clarifyVoice = it
                    onSettingsChanged()
                },
            )
            AudioOption(
                label = "音量を均一化する",
                checked = normalizeVolume,
                enabled = enabled,
                onCheckedChange = {
                    normalizeVolume = it
                    onSettingsChanged()
                },
            )
            OutlinedButton(onClick = { onPreview(settings) }, enabled = enabled) {
                Text("冒頭10秒を聴き比べる")
            }
            Button(onClick = { onSave(settings) }, enabled = enabled) {
                Text("音声を補正して保存")
            }
        }
    }
}

@Composable
private fun AudioOption(
    label: String,
    checked: Boolean,
    enabled: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onCheckedChange),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(label, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = null, enabled = enabled)
    }
}

private val DeepFilterNetStrength.label: String
    get() = when (this) {
        DeepFilterNetStrength.LOW -> "弱"
        DeepFilterNetStrength.MEDIUM -> "中"
        DeepFilterNetStrength.HIGH -> "強"
    }
