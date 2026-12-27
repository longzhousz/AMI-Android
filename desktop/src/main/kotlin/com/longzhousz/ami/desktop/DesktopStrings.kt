package com.longzhousz.ami.desktop

import java.util.ResourceBundle

private val strings = ResourceBundle.getBundle("Desktop")

internal fun desktopText(key: String): String = strings.getString(key)
