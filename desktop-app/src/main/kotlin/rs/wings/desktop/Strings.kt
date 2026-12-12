package rs.wings.desktop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.util.Locale
import java.util.ResourceBundle

private var strings by mutableStateOf(ResourceBundle.getBundle("desktop"))

internal fun useLanguage(language: String) {
	val locale =
		when (language) {
			"zh" -> Locale.CHINESE
			"en" -> Locale.ROOT
			else -> Locale.getDefault()
		}
	strings = ResourceBundle.getBundle("desktop", locale)
}

internal fun label(key: String): String = strings.getString(key)

internal val desktopVersion by lazy {
	checkNotNull(DesktopPage::class.java.getResourceAsStream("/wings-version.txt")).bufferedReader().use { it.readText().trim() }
}
