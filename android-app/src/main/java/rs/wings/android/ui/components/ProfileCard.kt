package rs.wings.android.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import rs.wings.android.R
import rs.wings.android.formatSize
import rs.wings.android.viewmodel.Verification
import rs.wings.shared.model.Profile
import rs.wings.shared.model.ProfileType
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private enum class ProfileCardMenu { Actions, Rename }

@Composable
fun ProfileCard(
	profile: Profile,
	onSend: () -> Unit,
	onActivate: () -> Unit,
	onDelete: () -> Unit,
	onRename: (String) -> Unit,
	onVerify: () -> Unit,
	isVerifying: Boolean,
	modifier: Modifier = Modifier,
	onUpdate: (() -> Unit)? = null,
) {
	val menu = remember { mutableStateOf<ProfileCardMenu?>(null) }
	val newName = remember { mutableStateOf(profile.name) }
	val dateFormat = remember { SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()) }
	
	if (menu.value == ProfileCardMenu.Rename) {
		AlertDialog(
			onDismissRequest = {
				menu.value = null
				newName.value = profile.name
			},
			title = { Text(stringResource(R.string.profile_rename)) },
			text = {
				OutlinedTextField(
					value = newName.value,
					onValueChange = { newName.value = it },
					label = { Text(stringResource(R.string.profile_config_name)) },
					singleLine = true,
				)
			},
			confirmButton = {
				TextButton(
					onClick = {
						if (newName.value.isNotBlank()) {
							onRename(newName.value)
							menu.value = null
						}
					},
				) {
					Text(stringResource(R.string.confirm))
				}
			},
			dismissButton = {
				TextButton(
					onClick = {
						menu.value = null
						newName.value = profile.name
					},
				) {
					Text(stringResource(R.string.cancel))
				}
			},
		)
	}
	
	val scheme = MaterialTheme.colorScheme
	Card(
		modifier = if (profile.isActive) modifier else modifier.clickable(onClick = onActivate),
		shape = MaterialTheme.shapes.large,
		colors = CardDefaults.cardColors(containerColor = if (profile.isActive) scheme.primaryContainer else scheme.surfaceContainer),
	) {
		Row(
			modifier = Modifier.padding(start = 16.dp, end = 8.dp, top = 14.dp, bottom = 14.dp),
			verticalAlignment = Alignment.CenterVertically,
		) {
			Icon(
				if (profile.isActive) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked,
				contentDescription = null,
				tint = if (profile.isActive) scheme.onPrimaryContainer else scheme.outline,
			)
			Spacer(Modifier.width(12.dp))
			Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
				val source = if (profile.type == ProfileType.REMOTE) R.string.profile_remote_config else R.string.profile_local_config
				val status = if (profile.isActive) stringResource(R.string.profile_active_config) + " · " else ""
				Text(status + stringResource(source), style = MaterialTheme.typography.labelMedium)
				Text(profile.name, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
				val date = dateFormat.format(Date(profile.lastUpdated ?: profile.createdAt))
				Text(
					formatFileSize(profile.fileSize) + " · " + date,
					style = MaterialTheme.typography.bodySmall,
					color = if (profile.isActive) scheme.onPrimaryContainer else scheme.onSurfaceVariant,
				)
			}
			Box {
				IconButton(onClick = { menu.value = ProfileCardMenu.Actions }) {
					Icon(
						Icons.Default.MoreVert,
						contentDescription = stringResource(R.string.action_more),
					)
				}
				
				DropdownMenu(
					expanded = menu.value == ProfileCardMenu.Actions,
					onDismissRequest = { menu.value = null },
				) {
					DropdownMenuItem(
						text = { Text(stringResource(R.string.lan_send)) },
						onClick = {
							menu.value = null
							onSend()
						},
						leadingIcon = {
							Icon(Icons.Default.Share, contentDescription = null)
						},
					)
					if (!profile.isActive) {
						DropdownMenuItem(
							text = { Text(stringResource(R.string.profile_set_active)) },
							onClick = {
								onActivate()
								menu.value = null
							},
							leadingIcon = {
								Icon(Icons.Default.CheckCircle, contentDescription = null)
							},
						)
					}
					if (profile.type == rs.wings.shared.model.ProfileType.REMOTE && onUpdate != null) {
						DropdownMenuItem(
							text = { Text(stringResource(R.string.profile_update_config)) },
							onClick = {
								onUpdate()
								menu.value = null
							},
							leadingIcon = {
								Icon(Icons.Default.Refresh, contentDescription = null)
							},
						)
					}
					DropdownMenuItem(
						text = { Text(stringResource(R.string.profile_rename)) },
						onClick = {
							newName.value = profile.name
							menu.value = ProfileCardMenu.Rename
						},
						leadingIcon = {
							Icon(Icons.Default.Edit, contentDescription = null)
						},
					)
					DropdownMenuItem(
						text = { Text(stringResource(R.string.profile_delete)) },
						onClick = {
							onDelete()
							menu.value = null
						},
						leadingIcon = {
							Icon(
								Icons.Default.Delete,
								contentDescription = null,
								tint = MaterialTheme.colorScheme.error,
							)
						},
					)
				}
			}
		}
		if (profile.isActive) {
			FilledTonalButton(
				onClick = onVerify,
				modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
				enabled = !isVerifying,
			) {
				if (isVerifying) {
					CircularProgressIndicator(
						modifier = Modifier.size(16.dp),
						color = MaterialTheme.colorScheme.onSecondaryContainer,
						strokeWidth = 2.dp,
					)
					Spacer(modifier = Modifier.width(8.dp))
					Text(stringResource(R.string.verifying))
				} else {
					Icon(
						Icons.Default.VerifiedUser,
						contentDescription = null,
						modifier = Modifier.size(16.dp),
					)
					Spacer(modifier = Modifier.width(8.dp))
					Text(stringResource(R.string.profile_verify_btn))
				}
			}
		}
	}
}

@Composable
fun VerificationResultCard(
	result: Verification.Result,
	onDismiss: () -> Unit,
	modifier: Modifier = Modifier,
) {
	val isValid = result is Verification.Result.Valid
	var expanded by remember(result) { mutableStateOf(false) }
	var truncated by remember(result) { mutableStateOf(false) }
	
	ElevatedCard(
		modifier = modifier,
		colors =
			CardDefaults.elevatedCardColors(
				containerColor =
					if (isValid) {
						MaterialTheme.colorScheme.tertiaryContainer
					} else {
						MaterialTheme.colorScheme.errorContainer
					},
			),
	) {
		Row(
			modifier = Modifier.padding(16.dp),
			verticalAlignment = Alignment.Top,
		) {
			Icon(
				if (isValid) Icons.Default.CheckCircle else Icons.Default.Error,
				contentDescription = null,
				tint =
					if (isValid) {
						MaterialTheme.colorScheme.tertiary
					} else {
						MaterialTheme.colorScheme.error
					},
				modifier = Modifier.size(24.dp),
			)
			Spacer(modifier = Modifier.width(12.dp))
			Column(
				modifier = Modifier.weight(1f),
			) {
				Text(
					text = stringResource(R.string.validation_result),
					style = MaterialTheme.typography.labelMedium,
					color =
						if (isValid) {
							MaterialTheme.colorScheme.onTertiaryContainer
						} else {
							MaterialTheme.colorScheme.onErrorContainer
						},
				)
				Spacer(modifier = Modifier.height(4.dp))
				Text(
					text =
						when (result) {
							Verification.Result.MissingProfile -> stringResource(R.string.profile_not_found)
							is Verification.Result.Valid -> stringResource(R.string.profile_verify_valid, result.detail)
							is Verification.Result.Invalid -> stringResource(R.string.profile_verify_failed, result.detail)
						},
					style = MaterialTheme.typography.bodySmall,
					color =
						if (isValid) {
							MaterialTheme.colorScheme.onTertiaryContainer
						} else {
							MaterialTheme.colorScheme.onErrorContainer
						},
					fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
					maxLines = if (expanded) Int.MAX_VALUE else 3,
					onTextLayout = { if (!expanded) truncated = it.hasVisualOverflow },
					overflow = TextOverflow.Ellipsis,
				)
				if (expanded || truncated) {
					TextButton(onClick = { expanded = !expanded }) {
						Text(stringResource(if (expanded) R.string.collapse else R.string.expand))
					}
				}
			}
			IconButton(
				onClick = onDismiss,
			) {
				Icon(
					Icons.Default.Close,
					contentDescription = stringResource(R.string.dismiss),
					tint =
						if (isValid) {
							MaterialTheme.colorScheme.onTertiaryContainer
						} else {
							MaterialTheme.colorScheme.onErrorContainer
						},
					modifier = Modifier.size(20.dp),
				)
			}
		}
	}
}

fun formatFileSize(size: Long): String = formatSize(size)
