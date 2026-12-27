package com.longzhousz.ami.core

import java.security.MessageDigest

fun digest(value: String): String = digest(value.toByteArray(Charsets.UTF_8))

fun digest(value: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(value).toHexString()
