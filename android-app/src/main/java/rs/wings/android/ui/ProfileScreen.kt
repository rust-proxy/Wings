package rs.wings.android.ui

import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.RadioButtonChecked
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.ramcosta.composedestinations.annotation.Destination
import com.ramcosta.composedestinations.annotation.RootGraph
import com.ramcosta.composedestinations.navigation.DestinationsNavigator
import rs.wings.android.R
import rs.wings.android.ui.components.ProfileCard
import rs.wings.android.ui.components.TextInfoDialog
import rs.wings.android.ui.components.VerificationResultCard
import rs.wings.android.ui.components.formatFileSize
import rs.wings.android.ui.components.rememberProfileTransfer
import rs.wings.android.viewmodel.ProfileDownload
import rs.wings.android.viewmodel.ProfileViewModel
import rs.wings.android.viewmodel.Verification
import rs.wings.shared.model.Profile
import rs.wings.shared.model.ProfileType
import java.io.Serializable

internal class ProfileActions(
	val add: () -> Unit,
	val importFrom: (ProfileSource) -> Unit,
	val info: () -> Unit,
	val update: (String) -> Unit,
	val send: (Profile) -> Unit,
)

// Home and Profiles must see the same selections, transfers and pending downloads.
@Composable
internal fun profileViewModel(): ProfileViewModel = viewModel(LocalActivity.current as ComponentActivity)

@Composable
internal fun rememberProfileActions(vm: ProfileViewModel): ProfileActions {
	val context = LocalContext.current
	val openTransfer = rememberProfileTransfer(vm.transfer) { id -> vm.profiles.firstOrNull { it.id == id } }
	var dialog by rememberSaveable { mutableStateOf<ProfileDialog?>(null) }
	val download = vm.download
	val isDownloading = download is ProfileDownload.Running
	LaunchedEffect(download) {
		if (download is ProfileDownload.Succeeded) {
			val completedDialog = download.profileId?.let(ProfileDialog::Update) ?: ProfileDialog.Remote
			if (dialog == completedDialog) dialog = null
			vm.acknowledgeDownload()
		}
	}

	val launcher =
		rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
			if (uri != null) dialog = ProfileDialog.Name(uri.toString(), vm.displayName(context, uri))
		}

	val importFrom: (ProfileSource) -> Unit = { source ->
		dialog = null
		when (source) {
			ProfileSource.Local -> launcher.launch(arrayOf("*/*"))
			ProfileSource.Remote -> dialog = ProfileDialog.Remote
			ProfileSource.LocalSend -> openTransfer(null)
		}
	}

	if (dialog == ProfileDialog.Source) {
		AlertDialog(
			onDismissRequest = { dialog = null },
			title = { Text(stringResource(R.string.profile_add)) },
			text = { ImportOptions(importFrom, Modifier.verticalScroll(rememberScrollState())) },
			confirmButton = { TextButton(onClick = { dialog = null }) { Text(stringResource(R.string.cancel)) } },
		)
	}

	// Info dialog
	if (dialog == ProfileDialog.Info) {
		TextInfoDialog(
			title = stringResource(R.string.profile_compatibility_title),
			content = stringResource(R.string.profile_compatibility_note),
			onDismiss = { dialog = null },
		)
	}

	// Update profile dialog
	val update = dialog as? ProfileDialog.Update
	vm.profiles.firstOrNull { it.id == update?.id }?.let { profile ->
		val updateUserAgent = rememberSaveable(profile.id) { mutableStateOf(profile.userAgent.orEmpty()) }
		val updateProxyUrl = rememberSaveable(profile.id) { mutableStateOf(profile.proxyUrl.orEmpty()) }
		val configuredProxyUrl = updateProxyUrl.value.trim().takeIf { it.isNotEmpty() }
		val effectiveConfiguredProxyUrl =
			configuredProxyUrl ?: profile.proxyUrl?.trim()?.takeIf { it.isNotEmpty() }
		val session by vm.vpnSession.collectAsStateWithLifecycle()
		val clashProxyUrl = session.localProxyUrl
		AlertDialog(
			onDismissRequest = {
				if (!isDownloading) {
					dialog = null
				}
			},
			title = { Text(stringResource(R.string.profile_update_config)) },
			text = {
				Column(
					verticalArrangement = Arrangement.spacedBy(8.dp),
					modifier = Modifier.verticalScroll(rememberScrollState()),
				) {
					Text(
						text = profile.name,
						style = MaterialTheme.typography.titleSmall,
						fontWeight = FontWeight.Bold,
					)
					if (isDownloading) {
						Text(
							text = stringResource(R.string.profile_downloading),
							style = MaterialTheme.typography.bodyMedium,
							fontWeight = FontWeight.Bold,
							color = MaterialTheme.colorScheme.primary,
						)
						val progress = download.progress
						if (progress != null && progress.total > 0U) {
							val percentage = (progress.downloaded.toFloat() / progress.total.toFloat())
							LinearProgressIndicator(
								progress = { percentage },
								modifier = Modifier.fillMaxWidth(),
							)
							Spacer(modifier = Modifier.height(4.dp))
							Row(
								modifier = Modifier.fillMaxWidth(),
								horizontalArrangement = Arrangement.SpaceBetween,
							) {
								Text(
									text = "${formatFileSize(progress.downloaded.toLong())} / ${formatFileSize(progress.total.toLong())}",
									style = MaterialTheme.typography.bodySmall,
									color = MaterialTheme.colorScheme.onSurfaceVariant,
								)
								Text(
									text = "${(percentage * 100).toInt()}%",
									style = MaterialTheme.typography.bodySmall,
									color = MaterialTheme.colorScheme.primary,
								)
							}
						} else {
							LinearProgressIndicator(
								modifier = Modifier.fillMaxWidth(),
							)
						}
						Spacer(modifier = Modifier.height(8.dp))
					}
					AdvancedOptions(updateUserAgent.value.isNotBlank() || updateProxyUrl.value.isNotBlank()) {
						OutlinedTextField(
							value = updateUserAgent.value,
							onValueChange = { updateUserAgent.value = it },
							label = { Text(stringResource(R.string.profile_ua_label)) },
							placeholder = { Text(stringResource(R.string.profile_ua_placeholder)) },
							singleLine = true,
							modifier = Modifier.fillMaxWidth(),
							enabled = !isDownloading,
						)
						OutlinedTextField(
							value = updateProxyUrl.value,
							onValueChange = { updateProxyUrl.value = it },
							label = { Text(stringResource(R.string.profile_proxy_label)) },
							placeholder = { Text(stringResource(R.string.profile_proxy_placeholder)) },
							singleLine = true,
							modifier = Modifier.fillMaxWidth(),
							enabled = !isDownloading,
						)
					}
					Text(
						text =
							when {
								effectiveConfiguredProxyUrl != null ->
									stringResource(
										R.string.profile_update_proxy_configured,
										effectiveConfiguredProxyUrl,
									)
								clashProxyUrl != null ->
									stringResource(
										R.string.profile_update_proxy_clash,
										clashProxyUrl,
									)
								else -> stringResource(R.string.profile_update_proxy_none)
							},
						style = MaterialTheme.typography.bodySmall,
						color =
							if (effectiveConfiguredProxyUrl != null || clashProxyUrl != null) {
								MaterialTheme.colorScheme.primary
							} else {
								MaterialTheme.colorScheme.onSurfaceVariant
							},
					)
				}
			},
			confirmButton = {
				TextButton(
					onClick = {
						vm.updateRemoteProfile(
							context,
							profile,
							updateUserAgent.value.takeIf { it.isNotBlank() },
							updateProxyUrl.value.takeIf { it.isNotBlank() },
						)
					},
					enabled = !isDownloading,
				) {
					if (isDownloading) {
						CircularProgressIndicator(
							modifier = Modifier.size(16.dp),
							strokeWidth = 2.dp,
						)
					} else {
						Text(stringResource(R.string.profile_update_config))
					}
				}
			},
			dismissButton = {
				TextButton(
					onClick = {
						dialog = null
					},
					enabled = !isDownloading,
				) {
					Text(stringResource(R.string.cancel))
				}
			},
		)
	}

	// Remote profile dialog
	if (dialog == ProfileDialog.Remote) {
		val remoteName = rememberSaveable { mutableStateOf("") }
		val remoteUrl = rememberSaveable { mutableStateOf("") }
		val remoteUserAgent = rememberSaveable { mutableStateOf("") }
		val remoteProxyUrl = rememberSaveable { mutableStateOf("") }
		val remoteAutoUpdate = rememberSaveable { mutableStateOf(false) }
		AlertDialog(
			onDismissRequest = {
				if (!isDownloading) {
					dialog = null
				}
			},
			title = { Text(stringResource(R.string.profile_add_remote)) },
			text = {
				Column(
					verticalArrangement = Arrangement.spacedBy(8.dp),
					modifier = Modifier.verticalScroll(rememberScrollState()),
				) {
					if (isDownloading) {
						Text(
							text = stringResource(R.string.profile_downloading),
							style = MaterialTheme.typography.bodyMedium,
							fontWeight = FontWeight.Bold,
							color = MaterialTheme.colorScheme.primary,
						)
						
						val progress = download.progress
						if (progress != null && progress.total > 0U) {
							// Determinate progress
							val percentage = (progress.downloaded.toFloat() / progress.total.toFloat())
							LinearProgressIndicator(
								progress = { percentage },
								modifier = Modifier.fillMaxWidth(),
							)
							Spacer(modifier = Modifier.height(4.dp))
							Row(
								modifier = Modifier.fillMaxWidth(),
								horizontalArrangement = Arrangement.SpaceBetween,
							) {
								Text(
									text = "${formatFileSize(progress.downloaded.toLong())} / ${formatFileSize(progress.total.toLong())}",
									style = MaterialTheme.typography.bodySmall,
									color = MaterialTheme.colorScheme.onSurfaceVariant,
								)
								Text(
									text = "${(percentage * 100).toInt()}%",
									style = MaterialTheme.typography.bodySmall,
									color = MaterialTheme.colorScheme.primary,
								)
							}
						} else {
							// Indeterminate progress
							LinearProgressIndicator(
								modifier = Modifier.fillMaxWidth(),
							)
						}
						Spacer(modifier = Modifier.height(8.dp))
					}
					
					OutlinedTextField(
						value = remoteName.value,
						onValueChange = { remoteName.value = it },
						label = { Text(stringResource(R.string.profile_config_name)) },
						placeholder = { Text(stringResource(R.string.profile_name_placeholder)) },
						singleLine = true,
						modifier = Modifier.fillMaxWidth(),
						enabled = !isDownloading,
					)
					OutlinedTextField(
						value = remoteUrl.value,
						onValueChange = { remoteUrl.value = it },
						label = { Text(stringResource(R.string.profile_subscription_url)) },
						placeholder = { Text(stringResource(R.string.profile_url_placeholder)) },
						singleLine = true,
						modifier = Modifier.fillMaxWidth(),
						enabled = !isDownloading,
					)
					AdvancedOptions(false) {
						OutlinedTextField(
							value = remoteUserAgent.value,
							onValueChange = { remoteUserAgent.value = it },
							label = { Text(stringResource(R.string.profile_ua_label)) },
							placeholder = { Text(stringResource(R.string.profile_ua_placeholder)) },
							singleLine = true,
							modifier = Modifier.fillMaxWidth(),
							enabled = !isDownloading,
						)
						OutlinedTextField(
							value = remoteProxyUrl.value,
							onValueChange = { remoteProxyUrl.value = it },
							label = { Text(stringResource(R.string.profile_proxy_label)) },
							placeholder = { Text(stringResource(R.string.profile_proxy_placeholder)) },
							singleLine = true,
							modifier = Modifier.fillMaxWidth(),
							enabled = !isDownloading,
						)
					}
					Row(
						verticalAlignment = Alignment.CenterVertically,
						modifier =
							Modifier.clickable(enabled = !isDownloading) {
								remoteAutoUpdate.value = !remoteAutoUpdate.value
							},
					) {
						Icon(
							if (remoteAutoUpdate.value) Icons.Default.RadioButtonChecked else Icons.Default.RadioButtonUnchecked,
							contentDescription = null,
						)
						Spacer(modifier = Modifier.width(8.dp))
						Text(stringResource(R.string.profile_auto_update))
					}
				}
			},
			confirmButton = {
				TextButton(
					onClick = {
						if (remoteName.value.isNotBlank() && remoteUrl.value.isNotBlank()) {
							vm.addRemoteProfile(
								context,
								remoteName.value,
								remoteUrl.value,
								remoteAutoUpdate.value,
								remoteUserAgent.value.takeIf { it.isNotBlank() },
								remoteProxyUrl.value.takeIf { it.isNotBlank() },
							)
						}
					},
					enabled = remoteName.value.isNotBlank() && remoteUrl.value.isNotBlank() && !isDownloading,
				) {
					if (isDownloading) {
						CircularProgressIndicator(
							modifier = Modifier.size(16.dp),
							strokeWidth = 2.dp,
						)
					} else {
						Text(stringResource(R.string.confirm))
					}
				}
			},
			dismissButton = {
				TextButton(
					onClick = {
						dialog = null
					},
					enabled = !isDownloading,
				) {
					Text(stringResource(R.string.cancel))
				}
			},
		)
	}

	// Name input dialog
	(dialog as? ProfileDialog.Name)?.let { file ->
		val profileName = rememberSaveable(file.uri) { mutableStateOf("") }
		AlertDialog(
			onDismissRequest = {
				dialog = null
			},
			title = { Text(stringResource(R.string.profile_enter_config_name)) },
			text = {
				OutlinedTextField(
					value = profileName.value,
					onValueChange = { profileName.value = it },
					label = { Text(stringResource(R.string.profile_config_name)) },
					placeholder = { Text(file.name) },
					singleLine = true,
				)
			},
			confirmButton = {
				TextButton(
					onClick = {
						val name =
							profileName.value.ifBlank {
								file.name.substringBeforeLast('.')
							}
						if (vm.saveFileToAppDirectory(context, Uri.parse(file.uri), name) != null) dialog = null
					},
				) {
					Text(stringResource(R.string.confirm))
				}
			},
			dismissButton = {
				TextButton(
					onClick = {
						dialog = null
					},
				) {
					Text(stringResource(R.string.cancel))
				}
			},
		)
	}

	return ProfileActions(
		add = { dialog = ProfileDialog.Source },
		importFrom = importFrom,
		info = { dialog = ProfileDialog.Info },
		update = { dialog = ProfileDialog.Update(it) },
		send = { openTransfer(it) },
	)
}

@Destination<RootGraph>()
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProfileScreen(
	navigator: DestinationsNavigator,
	modifier: Modifier = Modifier,
	vm: ProfileViewModel = profileViewModel(),
) {
	val actions = rememberProfileActions(vm)
	val context = LocalContext.current
	Scaffold(
		modifier = modifier,
		topBar = {
			TopAppBar(
				title = { Text(stringResource(R.string.profile_title)) },
				windowInsets = WindowInsets(),
				actions = {
					IconButton(onClick = actions.info) {
						Icon(
							imageVector = Icons.Filled.Info,
							contentDescription = stringResource(R.string.profile_compatibility_title),
						)
					}
				},
			)
		},
	) { padding ->
		Column(
			modifier =
				Modifier
					.fillMaxSize()
					.padding(padding)
					.verticalScroll(rememberScrollState())
					.padding(horizontal = 16.dp, vertical = 8.dp),
			verticalArrangement = Arrangement.spacedBy(16.dp),
		) {
			if (vm.profiles.isEmpty()) {
				FirstProfile(actions.importFrom)
			} else {
				FilledTonalButton(onClick = actions.add, modifier = Modifier.fillMaxWidth()) {
					Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(20.dp))
					Spacer(modifier = Modifier.width(8.dp))
					Text(stringResource(R.string.profile_add))
				}
				Text(stringResource(R.string.profile_all_profiles, vm.profiles.size), style = MaterialTheme.typography.titleMedium)
			}
			vm.profiles.sortedByDescending { it.isActive }.forEach { profile ->
				key(profile.id) {
					ProfileCard(
						profile = profile,
						onSend = { actions.send(profile) },
						onActivate = { vm.activateProfile(context, profile) },
						onDelete = { vm.deleteProfile(context, profile) },
						onRename = { name -> vm.renameProfile(context, profile, name) },
						onUpdate = if (profile.type == ProfileType.REMOTE) ({ actions.update(profile.id) }) else null,
						onVerify = vm::verifyCurrentConfig,
						isVerifying = vm.verification == Verification.Checking,
						modifier = Modifier.fillMaxWidth(),
					)
					if (profile.isActive) {
						(vm.verification as? Verification.Result)?.let { result ->
							VerificationResultCard(result, vm::clearVerificationResult, Modifier.fillMaxWidth())
						}
					}
				}
			}
		}
	}
}

private sealed interface ProfileDialog : Serializable {
	data object Source : ProfileDialog

	data class Name(
		val uri: String,
		val name: String,
	) : ProfileDialog

	data object Remote : ProfileDialog

	data class Update(
		val id: String,
	) : ProfileDialog

	data object Info : ProfileDialog
}

internal enum class ProfileSource(
	val label: Int,
	val description: Int,
	val icon: ImageVector,
) {
	Local(R.string.profile_local_config, R.string.profile_local_description, Icons.Default.FolderOpen),
	Remote(R.string.profile_remote_config, R.string.profile_remote_description, Icons.Default.CloudDownload),
	LocalSend(R.string.lan_receive, R.string.profile_receive_description, Icons.Default.Download),
}

@Composable
private fun AdvancedOptions(
	initiallyExpanded: Boolean,
	content: @Composable () -> Unit,
) {
	var expanded by rememberSaveable { mutableStateOf(initiallyExpanded) }
	TextButton(onClick = { expanded = !expanded }) {
		Text(stringResource(R.string.advanced_options))
		Icon(if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore, null)
	}
	if (expanded) content()
}

@Composable
internal fun FirstProfile(onImport: (ProfileSource) -> Unit) {
	Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
		val scheme = MaterialTheme.colorScheme
		Surface(shape = MaterialTheme.shapes.extraLarge, color = scheme.primaryContainer) {
			Row(
				Modifier.fillMaxWidth().padding(24.dp),
				verticalAlignment = Alignment.CenterVertically,
				horizontalArrangement = Arrangement.spacedBy(12.dp),
			) {
				Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
					Text(stringResource(R.string.first_profile), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
					Text(stringResource(R.string.first_profile_hint), style = MaterialTheme.typography.bodyMedium)
				}
				Icon(Icons.Default.FolderOpen, null, Modifier.size(40.dp))
			}
		}
		Text(
			stringResource(R.string.choose_source),
			style = MaterialTheme.typography.titleMedium,
			modifier = Modifier.padding(start = 4.dp, top = 8.dp),
		)
		Surface(shape = MaterialTheme.shapes.large, color = scheme.surfaceContainer) {
			ImportOptions(onImport)
		}
	}
}

@Composable
private fun ImportOptions(
	onImport: (ProfileSource) -> Unit,
	modifier: Modifier = Modifier,
) {
	Column(modifier) {
		ProfileSource.entries.forEachIndexed { index, option ->
			if (index > 0) HorizontalDivider(Modifier.padding(start = 56.dp))
			Row(
				modifier = Modifier.fillMaxWidth().clickable { onImport(option) }.padding(16.dp),
				horizontalArrangement = Arrangement.spacedBy(14.dp),
				verticalAlignment = Alignment.CenterVertically,
			) {
				Icon(option.icon, null, tint = MaterialTheme.colorScheme.primary)
				Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
					Text(stringResource(option.label), style = MaterialTheme.typography.titleSmall)
					Text(
						stringResource(option.description),
						style = MaterialTheme.typography.bodySmall,
						color = MaterialTheme.colorScheme.onSurfaceVariant,
					)
				}
				Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(18.dp))
			}
		}
	}
}
