/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */

package org.fcitx.fcitx5.android

import org.fcitx.fcitx5.android.data.pinyin.customphrase.PinyinCustomPhrase
import org.junit.Assert
import org.junit.Test

class CustomPhraseParseTest {

    @Test
    fun testParseBasic() {
        val text = """
            ; a comment
            # another comment

            nihao,1=你好
            xiexie,2=谢谢
            beifen,-1=备份
        """.trimIndent()
        Assert.assertEquals(
            listOf(
                PinyinCustomPhrase("nihao", 1, "你好"),
                PinyinCustomPhrase("xiexie", 2, "谢谢"),
                PinyinCustomPhrase("beifen", -1, "备份"),
            ),
            PinyinCustomPhrase.parse(text)
        )
    }

    @Test
    fun testParseSkipsInvalidLines() {
        val text = """
            ,1=missing key
            123,1=digit key
            hao,0=zero order
            hao,=missing order
            hao,999999999999=order overflow
            not a phrase line
            hao,1=好
        """.trimIndent()
        Assert.assertEquals(
            listOf(PinyinCustomPhrase("hao", 1, "好")),
            PinyinCustomPhrase.parse(text)
        )
    }

    @Test
    fun testParseQuotedValue() {
        val text = "shijian,1=\"2026年1月1日 12:00\"\n" +
            "huanxing,1=\"第一行\\n第二行\"\n" +
            "kong,1=\"\""
        Assert.assertEquals(
            listOf(
                PinyinCustomPhrase("shijian", 1, "2026年1月1日 12:00"),
                PinyinCustomPhrase("huanxing", 1, "第一行\n第二行"),
                PinyinCustomPhrase("kong", 1, ""),
            ),
            PinyinCustomPhrase.parse(text)
        )
    }

    @Test
    fun testParseMultilineValue() {
        val text = """
            duohang,1=
            第一行
            第二行
            next,1=下一条
            tail,1=
            末尾没有换行
        """.trimIndent()
        Assert.assertEquals(
            listOf(
                PinyinCustomPhrase("duohang", 1, "第一行\n第二行"),
                PinyinCustomPhrase("next", 1, "下一条"),
                PinyinCustomPhrase("tail", 1, "末尾没有换行"),
            ),
            PinyinCustomPhrase.parse(text)
        )
    }

    @Test
    fun testParseMultilineKeepsCommentLines() {
        val text = "duohang,1=\n# not a comment\n; also content\n"
        Assert.assertEquals(
            listOf(PinyinCustomPhrase("duohang", 1, "# not a comment\n; also content")),
            PinyinCustomPhrase.parse(text)
        )
    }

    @Test
    fun testParseCrlf() {
        val text = "nihao,1=你好\r\nxiexie,1=谢谢\r\n"
        Assert.assertEquals(
            listOf(
                PinyinCustomPhrase("nihao", 1, "你好"),
                PinyinCustomPhrase("xiexie", 1, "谢谢"),
            ),
            PinyinCustomPhrase.parse(text)
        )
    }

    @Test
    fun testParseEmpty() {
        Assert.assertEquals(emptyList<PinyinCustomPhrase>(), PinyinCustomPhrase.parse(""))
        Assert.assertEquals(
            emptyList<PinyinCustomPhrase>(),
            PinyinCustomPhrase.parse("; only a comment\n# another\n\n")
        )
    }

    @Test
    fun testSerializeRoundTrip() {
        val entries = listOf(
            PinyinCustomPhrase("nihao", 1, "你好"),
            PinyinCustomPhrase("beifen", -2, "备份 数据"),
            PinyinCustomPhrase("huanxing", 1, "第一行\n第二行"),
            PinyinCustomPhrase("dynamic", 1, "#\$year年"),
        )
        val text = entries.joinToString("\n") { it.serialize() }
        Assert.assertEquals(entries, PinyinCustomPhrase.parse(text))
    }

    @Test
    fun testNewEntries() {
        val existing = listOf(PinyinCustomPhrase("nihao", 1, "你好"))
        val imported = listOf(
            PinyinCustomPhrase("nihao", 1, "你好"),
            PinyinCustomPhrase("xiexie", 1, "谢谢"),
            PinyinCustomPhrase("xiexie", 1, "谢谢"),
            PinyinCustomPhrase("nihao", -1, "你好"),
        )
        Assert.assertEquals(
            listOf(
                PinyinCustomPhrase("xiexie", 1, "谢谢"),
                PinyinCustomPhrase("nihao", -1, "你好"),
            ),
            PinyinCustomPhrase.newEntries(existing, imported)
        )
    }
}
