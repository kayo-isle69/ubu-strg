package com.ubuntufiles.app

import com.ubuntufiles.app.ui.editor.CodeLanguage
import com.ubuntufiles.app.ui.editor.SyntaxHighlighter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SyntaxHighlighterTest {

    @Test
    fun detectsLanguagesByExtensionAndName() {
        assertEquals(CodeLanguage.KOTLIN, SyntaxHighlighter.detectLanguage("MainActivity.kt"))
        assertEquals(CodeLanguage.PYTHON, SyntaxHighlighter.detectLanguage("server.py"))
        assertEquals(CodeLanguage.JSON, SyntaxHighlighter.detectLanguage("config.json"))
        assertEquals(CodeLanguage.SHELL, SyntaxHighlighter.detectLanguage(".bashrc"))
        assertEquals(CodeLanguage.PLAIN, SyntaxHighlighter.detectLanguage("README"))
    }

    @Test
    fun highlightsKeywordsStringsAndSearchMatches() {
        val code = "fun greet() = \"hello\" // comment"
        val styled = SyntaxHighlighter.highlight(
            text = code,
            language = CodeLanguage.KOTLIN,
            isDark = true,
            searchQuery = "hello",
        )
        assertEquals(code, styled.text)
        assertTrue(styled.spanStyles.isNotEmpty())
    }
}
