/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.data.pinyin.customphrase

import org.fcitx.fcitx5.android.core.FcitxUtils
import kotlin.math.absoluteValue

data class PinyinCustomPhrase(
    val key: String,
    val order: Int,
    val value: String
) {
    val enabled: Boolean get() = order > 0

    fun copyEnabled(e: Boolean): PinyinCustomPhrase {
        return copy(order = (if (e) 1 else -1) * order.absoluteValue)
    }

    fun serialize() = "$key,$order=${FcitxUtils.escapeForValue(value)}"

    companion object {

        private data class Header(val key: String, val order: Int, val rawValue: String)

        // Mirrors parseCustomPhraseLine in fcitx5-chinese-addons customphrase.cpp.
        // A line looks like: [a-zA-Z]+,[-][0-9]+=phrase
        private fun parseHeader(line: String): Header? {
            var i = 0
            while (i < line.length && (line[i] in 'a'..'z' || line[i] in 'A'..'Z')) {
                i++
            }
            if (i == 0) return null
            if (i >= line.length || line[i] != ',') return null
            val key = line.substring(0, i)
            i++
            var sign = 1
            if (i < line.length && line[i] == '-') {
                sign = -1
                i++
            }
            val orderStart = i
            while (i < line.length && line[i] in '0'..'9') {
                i++
            }
            if (i == orderStart) return null
            if (i >= line.length || line[i] != '=') return null
            val magnitude = line.substring(orderStart, i).toIntOrNull() ?: return null
            // Zero is invalid value.
            if (magnitude == 0) return null
            return Header(key, magnitude * sign, line.substring(i + 1))
        }

        private fun unescapeValue(raw: String): String {
            if (raw.length < 2 || raw.first() != '"' || raw.last() != '"') {
                return raw
            }
            if (raw.length == 2) return ""
            val unescaped = FcitxUtils.unescapeForValue(raw)
            // Malformed quoted value: keep it as-is, like the native loader.
            return unescaped.ifEmpty { raw }
        }

        /**
         * Parse the content of a `pinyin/customphrase` file.
         *
         * Lines starting with ';' or '#' are comments, unless they belong to a
         * multi-line phrase. A header with an empty value starts a multi-line
         * phrase: following lines that do not parse as a header are appended
         * to the value. Invalid lines outside a multi-line phrase are skipped.
         * Disabled entries (negative order) are kept.
         */
        fun parse(text: String): List<PinyinCustomPhrase> {
            val result = mutableListOf<PinyinCustomPhrase>()
            var multilineIndex = -1

            fun finishMultiline() {
                if (multilineIndex < 0) return
                val current = result[multilineIndex]
                if (current.value.isNotEmpty()) {
                    result[multilineIndex] = current.copy(value = current.value.dropLast(1))
                }
                multilineIndex = -1
            }

            // String.lines() yields a trailing empty string when the text ends
            // with a line terminator, unlike std::getline used by the native
            // loader. Drop that phantom line so it is not mistaken for a
            // multi-line continuation.
            val rawLines = text.lines()
            val lines = if (
                text.isNotEmpty() && rawLines.last().isEmpty() &&
                (text.endsWith('\n') || text.endsWith('\r'))
            ) {
                rawLines.dropLast(1)
            } else {
                rawLines
            }

            for (line in lines) {
                if (multilineIndex < 0 && (line.startsWith(';') || line.startsWith('#'))) {
                    continue
                }
                val header = parseHeader(line)
                if (header != null) {
                    finishMultiline()
                    result.add(
                        PinyinCustomPhrase(
                            header.key,
                            header.order,
                            unescapeValue(header.rawValue)
                        )
                    )
                    if (header.rawValue.isEmpty()) {
                        multilineIndex = result.lastIndex
                    }
                } else if (multilineIndex >= 0) {
                    val current = result[multilineIndex]
                    result[multilineIndex] =
                        current.copy(value = current.value + line + "\n")
                }
            }
            finishMultiline()
            return result
        }

        /**
         * Entries from [imported] that are not already in [existing] and have
         * not appeared earlier in [imported] itself, in file order.
         */
        fun newEntries(
            existing: List<PinyinCustomPhrase>,
            imported: List<PinyinCustomPhrase>
        ): List<PinyinCustomPhrase> {
            val seen = existing.toMutableSet()
            return imported.filter { seen.add(it) }
        }
    }
}
