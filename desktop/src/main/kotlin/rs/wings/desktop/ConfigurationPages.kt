package rs.wings.desktop

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import rs.wings.desktop.resources.Res
import rs.wings.desktop.resources.description
import rs.wings.desktop.resources.folder_open
import rs.wings.desktop.resources.lan
import rs.wings.desktop.resources.vpn_lock

@Composable
internal fun ProfilePage(
	name: String?,
	path: String?,
	editable: Boolean,
	onChoose: () -> Unit,
) {
	Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
		PageHeading(DesktopPage.Profile)
		Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerLow) {
			Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
				if (name != null) {
					Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
						DesktopIcon(Res.drawable.description, null, tint = MaterialTheme.colorScheme.primary)
						SelectionContainer { Text(name, style = MaterialTheme.typography.titleMedium) }
					}
					if (path != null) SelectionContainer { Text(path, style = MaterialTheme.typography.bodyMedium) }
				}
				Button(onClick = onChoose, enabled = editable) {
					DesktopIcon(Res.drawable.folder_open, null, Modifier.size(18.dp))
					Spacer(Modifier.width(8.dp))
					Text(label("choose"))
				}
			}
		}
	}
}

@Composable
internal fun SettingsPage(
	tun: Boolean,
	editable: Boolean,
	stopped: Boolean,
	installed: Boolean,
	onMode: (Boolean) -> Unit,
	onManage: (Boolean) -> Unit,
) {
	Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
		PageHeading(DesktopPage.Settings)
		Text(label("mode"), style = MaterialTheme.typography.titleMedium)
		Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerLow) {
			Column(Modifier.selectableGroup()) {
				for (mode in listOf(false, true)) {
					Row(
						Modifier
							.fillMaxWidth()
							.selectable(
								selected = mode == tun,
								enabled = editable,
								role = Role.RadioButton,
								onClick = { onMode(mode) },
							).padding(horizontal = 20.dp, vertical = 16.dp),
						verticalAlignment = Alignment.CenterVertically,
						horizontalArrangement = Arrangement.spacedBy(14.dp),
					) {
						DesktopIcon(if (mode) Res.drawable.vpn_lock else Res.drawable.lan, null, tint = MaterialTheme.colorScheme.secondary)
						Text(label(if (mode) "tun" else "manual"), Modifier.weight(1f))
						RadioButton(selected = mode == tun, enabled = editable, onClick = null)
					}
				}
			}
		}
		if (tun && stopped) {
			FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
				TextButton(onClick = { onManage(true) }, enabled = editable) {
					Text(label(if (installed) "upgradeService" else "installService"))
				}
				if (installed) TextButton(onClick = { onManage(false) }, enabled = editable) { Text(label("removeService")) }
			}
		}
	}
}
