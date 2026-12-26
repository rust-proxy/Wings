package rs.wings.desktop

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import kotlinx.coroutines.CoroutineDispatcher
import org.jetbrains.compose.resources.StringResource

internal expect val ioDispatcher: CoroutineDispatcher

internal expect fun copyToClipboard(text: String)

internal expect fun formatTimestamp(epochMillis: Long): String

internal expect fun formatByteQuantity(value: Double): String

internal expect fun parentDirectory(path: String): String?

internal expect fun loadLocalizedStrings(
	language: String,
	resources: Map<String, StringResource>,
): Map<String, String>

@Composable
internal expect fun PlatformVerticalScrollbar(
	state: ScrollState,
	modifier: Modifier = Modifier,
)

@Composable
internal expect fun PlatformVerticalScrollbar(
	state: LazyListState,
	modifier: Modifier = Modifier,
)

@Composable
internal expect fun PlatformVerticalScrollbar(
	state: LazyGridState,
	modifier: Modifier = Modifier,
)
