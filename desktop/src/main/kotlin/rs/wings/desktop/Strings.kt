package rs.wings.desktop

import java.util.ResourceBundle

private val strings = ResourceBundle.getBundle("desktop")

internal fun label(key: String): String = strings.getString(key)
