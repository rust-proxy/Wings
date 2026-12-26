package rs.wings.android.theme

import android.content.SharedPreferences
import rs.wings.android.R
import rs.wings.theme.CatppuccinFlavor

internal const val DARK_FLAVOR_KEY = "catppuccin_dark_flavor"
internal const val THEME_KEY = "color_theme"

internal enum class AppTheme(
	val label: Int,
) {
	MATERIAL_YOU(R.string.theme_material_you),
	CATPPUCCIN(R.string.theme_catppuccin),
	;

	companion object {
		fun fromSetting(value: String?): AppTheme = entries.find { it.name == value } ?: MATERIAL_YOU
	}
}

internal fun SharedPreferences.appTheme() = AppTheme.fromSetting(getString(THEME_KEY, null))

internal fun SharedPreferences.darkFlavor() = CatppuccinFlavor.darkFromSetting(getString(DARK_FLAVOR_KEY, null))
