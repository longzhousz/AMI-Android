package com.longzhousz.ami.core

import java.text.Collator
import java.text.Normalizer
import java.util.Locale

internal actual fun albumTitleComparator(): Comparator<String> {
    val collator = Collator.getInstance(Locale.CHINA)
    return Comparator(collator::compare)
}

internal actual fun normalizeNfkc(value: String): String = Normalizer.normalize(value, Normalizer.Form.NFKC)
