package rs.wings.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import kotlinx.serialization.json.put
import rs.wings.desktop.resources.Res
import rs.wings.desktop.resources.arrow_drop_down
import rs.wings.desktop.resources.folder_open
import rs.wings.desktop.resources.lan
import rs.wings.desktop.resources.more_horiz
import rs.wings.desktop.resources.vpn_lock
import rs.wings.shared.model.MAX_UI_SCALE
import rs.wings.shared.model.MIN_UI_SCALE
import rs.wings.shared.model.Profile
import rs.wings.shared.model.ProfileType
import rs.wings.shared.model.UI_SCALE_STEP
import rs.wings.theme.CatppuccinFlavor
import rs.wings.theme.FlavorSwatch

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
	ScrollableColumn {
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
				val details: @Composable (Modifier) -> Unit = { modifier ->
					Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
						Row(
							Modifier.fillMaxWidth().selectable(item.isActive, enabled = editable, role = Role.RadioButton, onClick = { onSelect(item) }),
							verticalAlignment = Alignment.CenterVertically,
							horizontalArrangement = Arrangement.spacedBy(10.dp),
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
						SelectionContainer {
							Text(description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
						}
					}
				}
				val actions: @Composable () -> Unit = {
					FlowRow(verticalArrangement = Arrangement.Center) {
						TextButton(enabled = editable, onClick = { onVerify(item) }) { Text(label("verify")) }
						TextButton(enabled = editable, onClick = { editing = item }) {
							Text(label(if (remote) "editSubscription" else "rename"))
						}
						if (remote) TextButton(enabled = editable, onClick = { onRefresh(item) }) { Text(label("refresh")) }
						Box {
							var expanded by remember { mutableStateOf(false) }
							IconButton(onClick = { expanded = true }, enabled = editable) {
								DesktopIcon(Res.drawable.more_horiz, label("moreActions"))
							}
							DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
								DropdownMenuItem(
									text = { Text(label("remove"), color = MaterialTheme.colorScheme.error) },
									enabled = editable,
									onClick = {
										expanded = false
										removing = item
									},
								)
							}
						}
					}
				}
				Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerLow) {
					BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
						if (maxWidth >= 580.dp) {
							Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
								details(Modifier.weight(1f))
								actions()
							}
						} else {
							Column {
								details(Modifier.fillMaxWidth())
								actions()
							}
						}
					}
				}
			}
		}
	}
}

@Composable
internal fun SubscriptionDialog(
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
	var advanced by remember { mutableStateOf(item != null) }
	Dialog(onDismissRequest = dismiss) {
		Surface(shape = MaterialTheme.shapes.extraLarge, color = MaterialTheme.colorScheme.surfaceContainerLow) {
			BoxWithConstraints(Modifier.widthIn(max = 460.dp)) {
				val compact = maxHeight < 330.dp
				Column(Modifier.fillMaxWidth().padding(horizontal = if (compact) 12.dp else 22.dp, vertical = if (compact) 4.dp else 16.dp)) {
					Text(label(title), style = if (compact) MaterialTheme.typography.titleMedium else MaterialTheme.typography.titleLarge)
					ScrollableColumn(Modifier.weight(1f, fill = false).padding(top = if (compact) 2.dp else 12.dp)) {
						OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), label = { Text(label("profileName")) }, singleLine = true)
						if (item == null) {
							OutlinedSecureTextField(state = url, modifier = Modifier.fillMaxWidth(), label = { Text(label("subscriptionUrl")) })
							Text(label("trustSubscription"), style = MaterialTheme.typography.bodySmall)
						}
						if (remote) {
							TextButton(onClick = { advanced = !advanced }, enabled = !advanced || (validProxy && ua.length <= 256)) {
								Text(label("advancedOptions"))
								DesktopIcon(Res.drawable.arrow_drop_down, null, Modifier.rotate(if (advanced) 180f else 0f))
							}
							if (advanced) {
								OutlinedTextField(
									ua,
									{ ua = it },
									Modifier.fillMaxWidth(),
									label = { Text(label("userAgent")) },
									singleLine = true,
									isError = ua.length > 256,
								)
								OutlinedTextField(
									proxy,
									{ proxy = it },
									Modifier.fillMaxWidth(),
									label = { Text(label("proxyUrl")) },
									singleLine = true,
									isError = !validProxy,
									supportingText = { Text(label("proxyHint")) },
								)
							}
						}
					}
					Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End)) {
						TextButton(onClick = dismiss) { Text(label("cancel")) }
						Button(
							enabled = editable && validName && (item != null || url.text.isNotBlank()) && validProxy && ua.length <= 256,
							onClick = {
								dismiss()
								submit(name, url.text.toString(), ua, proxy)
							},
						) { Text(label(if (item == null) "add" else "save")) }
					}
				}
			}
		}
	}
}

internal class Appearance(
	private val prefs: DesktopPreferences,
) {
	var palette by mutableStateOf(DesktopPalette.fromSetting(prefs.getStringOrNull("palette")))
		private set
	var darkFlavor by mutableStateOf(CatppuccinFlavor.darkFromSetting(prefs.getStringOrNull("catppuccinDarkFlavor")))
		private set
	var accent by mutableStateOf(wingsPurple)
		private set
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

	suspend fun refreshAccent() {
		accent = systemAccentColor() ?: wingsPurple
	}

	fun choosePalette(value: DesktopPalette) {
		palette = value
		prefs.putString("palette", value.name)
	}

	fun chooseFlavor(flavor: CatppuccinFlavor) {
		if (flavor.dark) darkFlavor = flavor
		theme = if (flavor.dark) "dark" else "light"
		prefs.edit {
			if (flavor.dark) put("catppuccinDarkFlavor", flavor.name)
			put("theme", theme)
		}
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

internal data class RendererInfo(
	val name: String,
	val accelerated: Boolean,
)

@Composable
internal fun SettingsPage(
	tun: Boolean,
	editable: Boolean,
	stopped: Boolean,
	installed: Boolean,
	onMode: (Boolean) -> Unit,
	onManage: (Boolean) -> Unit,
	appearance: Appearance,
	renderer: RendererInfo? = null,
) {
	ScrollableColumn {
		PageHeading(DesktopPage.Settings)
		SettingsGroup("networkSettings") {
			SettingRow("mode") {
				FlowRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
					for (mode in listOf(false, true)) {
						FilterChip(
							selected = mode == tun,
							enabled = editable,
							onClick = { onMode(mode) },
							leadingIcon = { DesktopIcon(if (mode) Res.drawable.vpn_lock else Res.drawable.lan, null, Modifier.size(18.dp)) },
							label = { Text(label(if (mode) "tun" else "manual")) },
						)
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
		SettingsGroup("theme") {
			SettingRow("colorTheme") {
				PaletteChoices(appearance)
			}
			if (appearance.palette == DesktopPalette.CATPPUCCIN) {
				SettingRow(
					"catppuccinFlavor",
					minRowWidth = 690.dp,
					detail = if (appearance.theme == "system") "Latte / ${appearance.darkFlavor.title}" else null,
				) {
					FlavorChoices(appearance)
				}
			} else {
				SettingRow("colorMode") {
					SettingChoices(listOf("system", "light", "dark"), appearance.theme, appearance::chooseTheme)
				}
			}
			SettingRow("language") {
				SettingChoices(listOf("system", "zh", "en"), appearance.language, appearance::chooseLanguage)
			}
			SettingRow("scale") {
				Row(verticalAlignment = Alignment.CenterVertically) {
					TextButton(enabled = appearance.scale > MIN_UI_SCALE, onClick = { appearance.resize(appearance.scale - UI_SCALE_STEP) }) {
						Text("−")
					}
					TextButton(onClick = { appearance.resize(100) }) { Text("${appearance.scale}%") }
					TextButton(enabled = appearance.scale < MAX_UI_SCALE, onClick = { appearance.resize(appearance.scale + UI_SCALE_STEP) }) {
						Text("+")
					}
				}
			}
		}
		if (renderer != null) {
			SettingsGroup("performance") {
				GpuRenderingSetting(appearance, renderer)
			}
		}
		SettingsGroup("about") {
			SelectionContainer { Text("${label("version")} $desktopVersion", Modifier.padding(vertical = 8.dp)) }
		}
	}
}

@Composable
private fun SettingsGroup(
	title: String,
	content: @Composable () -> Unit,
) {
	Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
		Text(label(title), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
		Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, shape = MaterialTheme.shapes.large) {
			Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 6.dp)) { content() }
		}
	}
}

@Composable
private fun SettingRow(
	title: String,
	minRowWidth: Dp = 440.dp,
	detail: String? = null,
	control: @Composable () -> Unit,
) {
	val heading = @Composable { modifier: Modifier ->
		Column(modifier) {
			Text(label(title), style = MaterialTheme.typography.bodyMedium)
			if (detail != null) Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
		}
	}
	BoxWithConstraints(Modifier.fillMaxWidth()) {
		if (maxWidth >= minRowWidth) {
			Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
				heading(Modifier.weight(1f))
				control()
			}
		} else {
			Column(Modifier.padding(top = 8.dp)) {
				heading(Modifier)
				control()
			}
		}
	}
}

@Composable
private fun PaletteChoices(appearance: Appearance) {
	FlowRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
		for (option in DesktopPalette.entries) {
			val scheme = appearance.colors(option)
			FilterChip(
				selected = appearance.palette == option,
				onClick = { appearance.choosePalette(option) },
				leadingIcon = {
					Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
						for (color in listOf(scheme.primary, scheme.secondary, scheme.tertiary)) {
							Spacer(Modifier.size(10.dp).background(color, CircleShape))
						}
					}
				},
				label = { Text(option.title) },
			)
		}
	}
}

@Composable
private fun FlavorChoices(appearance: Appearance) {
	val selected =
		when (appearance.theme) {
			"light" -> CatppuccinFlavor.LATTE
			"dark" -> appearance.darkFlavor
			else -> null
		}
	FlowRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
		FilterChip(
			selected = selected == null,
			onClick = { appearance.chooseTheme("system") },
			label = { Text(label("system")) },
		)
		for (flavor in CatppuccinFlavor.entries) {
			FilterChip(
				selected = selected == flavor,
				onClick = { appearance.chooseFlavor(flavor) },
				leadingIcon = { FlavorSwatch(flavor) },
				label = { Text(flavor.title) },
			)
		}
	}
}

@Composable
private fun SettingChoices(
	keys: List<String>,
	selected: String,
	onSelect: (String) -> Unit,
) {
	FlowRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
		for (key in keys) {
			FilterChip(selected = selected == key, onClick = { onSelect(key) }, label = { Text(label(key)) })
		}
	}
}

@Composable
private fun GpuRenderingSetting(
	appearance: Appearance,
	renderer: RendererInfo,
) {
	val status =
		when {
			appearance.gpuRendering != appearance.gpuRenderingAtStartup -> label("renderingRestart")
			!renderer.accelerated && appearance.gpuRendering -> label("renderingFallback")
			else -> "${label("renderingBackend")} · ${renderer.name}"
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
			Text(label("gpuRendering"), style = MaterialTheme.typography.bodyMedium)
			Text(status, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
		}
		Switch(checked = appearance.gpuRendering, onCheckedChange = null)
	}
}
