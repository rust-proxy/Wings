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
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import rs.wings.desktop.resources.Res
import rs.wings.desktop.resources.folder_open
import rs.wings.desktop.resources.lan
import rs.wings.desktop.resources.vpn_lock
import rs.wings.shared.model.MAX_UI_SCALE
import rs.wings.shared.model.MIN_UI_SCALE
import rs.wings.shared.model.Profile
import rs.wings.shared.model.ProfileType
import rs.wings.shared.model.UI_SCALE_STEP

@Composable
internal fun ProfilePage(
	items: List<Profile>,
	busy: Boolean,
	onSelect: (Profile) -> Unit,
	onSubscribe: (String, String, String, String) -> Unit,
	onVerify: (Profile) -> Unit,
	onRename: (Profile, String) -> Unit,
	onEdit: (Profile, String, String, String) -> Unit,
	notice: String?,
	onDismissNotice: () -> Unit,
	onRefresh: (Profile) -> Unit,
	onRemove: (Profile) -> Unit,
	editable: Boolean,
	onChoose: () -> Unit,
) {
	Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
		PageHeading(DesktopPage.Profile)
		var adding by remember { mutableStateOf(false) }
		var editing by remember { mutableStateOf<Profile?>(null) }
		var removing by remember { mutableStateOf<Profile?>(null) }
		FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
			Button(onClick = onChoose, enabled = editable) {
				DesktopIcon(Res.drawable.folder_open, null, Modifier.size(18.dp))
				Spacer(Modifier.width(8.dp))
				Text(label("choose"))
			}
			TextButton(onClick = { adding = true }, enabled = editable) { Text(label("subscribe")) }
		}
		if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
		notice?.let { NoticeBar(it, onDismissNotice) }
		if (!busy && items.isEmpty()) {
			Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerLow) {
				Text(label("noProfiles"), Modifier.fillMaxWidth().padding(20.dp))
			}
		}
		if (adding || editing != null) {
			val item = editing
			val dismiss = {
				adding = false
				editing = null
			}
			SubscriptionDialog(item, editable, dismiss) { name, url, ua, proxy ->
				when (item?.type) {
					null -> onSubscribe(name, url, ua, proxy)
					ProfileType.LOCAL -> onRename(item, name)
					ProfileType.REMOTE -> onEdit(item, name, ua, proxy)
				}
			}
		}
		removing?.let { item ->
			AlertDialog(
				onDismissRequest = { removing = null },
				title = { Text(label("removeProfile")) },
				text = { Text(item.name.hideUrls()) },
				confirmButton = {
					TextButton(enabled = editable, onClick = {
						removing = null
						onRemove(item)
					}) { Text(label("remove")) }
				},
				dismissButton = { TextButton(onClick = { removing = null }) { Text(label("cancel")) } },
			)
		}
		items.forEach { item ->
			key(item.id) {
				val remote = item.type == ProfileType.REMOTE
				Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerLow) {
					Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
						Row(
							Modifier.fillMaxWidth().selectable(item.isActive, enabled = editable, role = Role.RadioButton, onClick = { onSelect(item) }),
							verticalAlignment = Alignment.CenterVertically,
							horizontalArrangement = Arrangement.spacedBy(12.dp),
						) {
							RadioButton(selected = item.isActive, enabled = editable, onClick = null)
							Text(item.name.hideUrls(), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
						}
						val type = label(if (remote) "remoteProfile" else "localProfile")
						Text("$type  ·  ${bytes(item.fileSize)}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
						val description =
							if (remote) {
								label("lastUpdated") + " " + item.lastUpdated?.let(::formatTimestamp).orEmpty()
							} else {
								item.filePath
							}
						SelectionContainer { Text(description, style = MaterialTheme.typography.bodyMedium) }
						FlowRow {
							TextButton(enabled = editable, onClick = { onVerify(item) }) { Text(label("verify")) }
							TextButton(enabled = editable, onClick = { editing = item }) {
								Text(label(if (remote) "editSubscription" else "rename"))
							}
							if (remote) TextButton(enabled = editable, onClick = { onRefresh(item) }) { Text(label("refresh")) }
							TextButton(enabled = editable, onClick = { removing = item }) { Text(label("remove")) }
						}
					}
				}
			}
		}
	}
}

@Composable
private fun SubscriptionDialog(
	item: Profile?,
	editable: Boolean,
	dismiss: () -> Unit,
	submit: (String, String, String, String) -> Unit,
) {
	val remote = item?.type != ProfileType.LOCAL
	val title =
		when {
			item == null -> "subscribe"
			remote -> "editSubscription"
			else -> "rename"
		}
	var name by remember { mutableStateOf(item?.name.orEmpty()) }
	var ua by remember { mutableStateOf(item?.userAgent.orEmpty()) }
	var proxy by remember { mutableStateOf(item?.proxyUrl.orEmpty()) }
	val validProxy = remember(proxy) { runCatching { sanitizeProxyUrl(proxy) }.isSuccess }
	val url = remember { TextFieldState() }
	val validName = name.isNotBlank() && name.length <= 128
	AlertDialog(
		onDismissRequest = dismiss,
		title = { Text(label(title)) },
		text = {
			Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
				OutlinedTextField(name, { name = it }, label = { Text(label("profileName")) }, singleLine = true)
				if (item == null) {
					OutlinedSecureTextField(state = url, label = { Text(label("subscriptionUrl")) })
					Text(label("trustSubscription"), style = MaterialTheme.typography.bodySmall)
				}
				if (remote) {
					OutlinedTextField(ua, { ua = it }, label = { Text(label("userAgent")) }, singleLine = true, isError = ua.length > 256)
					OutlinedTextField(
						proxy,
						{ proxy = it },
						label = { Text(label("proxyUrl")) },
						singleLine = true,
						isError = !validProxy,
						supportingText = { Text(label("proxyHint")) },
					)
				}
			}
		},
		confirmButton = {
			TextButton(
				enabled = editable && validName && (item != null || url.text.isNotBlank()) && validProxy && ua.length <= 256,
				onClick = {
					dismiss()
					submit(name, url.text.toString(), ua, proxy)
				},
			) { Text(label(if (item == null) "add" else "save")) }
		},
		dismissButton = { TextButton(onClick = dismiss) { Text(label("cancel")) } },
	)
}

internal class Appearance(
	private val prefs: DesktopPreferences,
) {
	var theme by mutableStateOf(prefs.getString("theme", "system"))
		private set
	var scale by mutableStateOf(prefs.getInt("scale", 100).coerceIn(MIN_UI_SCALE, MAX_UI_SCALE))
		private set

	var language by mutableStateOf(prefs.getString("language", "system"))
		private set
	val gpuRenderingAtStartup = prefs.getBoolean("gpuRendering", true)
	var gpuRendering by mutableStateOf(gpuRenderingAtStartup)
		private set

	init {
		useLanguage(language)
	}

	fun chooseLanguage(value: String) {
		language = value
		useLanguage(value)
		prefs.putString("language", value)
	}

	fun chooseTheme(value: String) {
		theme = value
		prefs.putString("theme", value)
	}

	fun chooseGpuRendering(enabled: Boolean) {
		gpuRendering = enabled
		prefs.putBoolean("gpuRendering", enabled)
	}

	fun resize(value: Int) {
		scale = value.coerceIn(MIN_UI_SCALE, MAX_UI_SCALE)
		prefs.putInt("scale", scale)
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
	appearance: Appearance,
	gpuAccelerated: Boolean? = null,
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
		Text(label("theme"), style = MaterialTheme.typography.titleMedium)
		FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
			for (theme in listOf("system", "light", "dark")) {
				FilterChip(selected = appearance.theme == theme, onClick = { appearance.chooseTheme(theme) }, label = { Text(label(theme)) })
			}
		}
		if (gpuAccelerated != null) {
			GpuRenderingSetting(appearance, gpuAccelerated)
		}
		Text(label("language"), style = MaterialTheme.typography.titleMedium)
		FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
			for (code in listOf("system", "zh", "en")) {
				FilterChip(selected = appearance.language == code, onClick = { appearance.chooseLanguage(code) }, label = { Text(label(code)) })
			}
		}
		FlowRow(verticalArrangement = Arrangement.Center) {
			Text(label("scale"), Modifier.padding(vertical = 12.dp), style = MaterialTheme.typography.titleMedium)
			TextButton(enabled = appearance.scale > MIN_UI_SCALE, onClick = { appearance.resize(appearance.scale - UI_SCALE_STEP) }) { Text("−") }
			TextButton(onClick = { appearance.resize(100) }) { Text("${appearance.scale}%") }
			TextButton(enabled = appearance.scale < MAX_UI_SCALE, onClick = { appearance.resize(appearance.scale + UI_SCALE_STEP) }) { Text("+") }
		}
		Text(label("about"), style = MaterialTheme.typography.titleMedium)
		SelectionContainer { Text("${label("version")} $desktopVersion") }
	}
}

@Composable
private fun GpuRenderingSetting(
	appearance: Appearance,
	gpuAccelerated: Boolean,
) {
	val status =
		when {
			appearance.gpuRendering != appearance.gpuRenderingAtStartup -> "renderingRestart"
			gpuAccelerated -> "renderingGpu"
			appearance.gpuRendering -> "renderingFallback"
			else -> "renderingCpu"
		}
	Row(
		Modifier
			.fillMaxWidth()
			.toggleable(value = appearance.gpuRendering, role = Role.Switch, onValueChange = appearance::chooseGpuRendering)
			.padding(vertical = 4.dp),
		verticalAlignment = Alignment.CenterVertically,
		horizontalArrangement = Arrangement.spacedBy(16.dp),
	) {
		Column(Modifier.weight(1f)) {
			Text(label("gpuRendering"), style = MaterialTheme.typography.titleMedium)
			Text(label(status), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
		}
		Switch(checked = appearance.gpuRendering, onCheckedChange = null)
	}
}
