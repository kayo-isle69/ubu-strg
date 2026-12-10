package com.ubuntufiles.app.ui.editor

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight

enum class CodeLanguage {
    KOTLIN, JAVA, PYTHON, JAVASCRIPT, JSON, YAML, SHELL, XML, C_LIKE, SQL, MARKDOWN, CONF, PLAIN
}

data class SyntaxPalette(
    val keyword: Color,
    val string: Color,
    val comment: Color,
    val number: Color,
    val annotation: Color,
    val key: Color,
) {
    companion object {
        val Dark = SyntaxPalette(
            keyword = Color(0xFFCF8E6D),
            string = Color(0xFF6AAB73),
            comment = Color(0xFF7A7E85),
            number = Color(0xFF2AACB8),
            annotation = Color(0xFFB3AE60),
            key = Color(0xFF9876AA),
        )
        val Light = SyntaxPalette(
            keyword = Color(0xFF0033B3),
            string = Color(0xFF067D17),
            comment = Color(0xFF8C8C8C),
            number = Color(0xFF1750EB),
            annotation = Color(0xFF9E880D),
            key = Color(0xFF871094),
        )
    }
}

object SyntaxHighlighter {
    private const val MAX_HIGHLIGHT_CHARS = 120_000

    fun detectLanguage(fileName: String): CodeLanguage {
        val lower = fileName.lowercase()
        val ext = lower.substringAfterLast('.', "")
        if (lower in setOf("makefile", "dockerfile", "bashrc", ".bashrc", ".zshrc", ".profile")) {
            return CodeLanguage.SHELL
        }
        return when (ext) {
            "kt", "kts" -> CodeLanguage.KOTLIN
            "java" -> CodeLanguage.JAVA
            "py", "pyi" -> CodeLanguage.PYTHON
            "js", "jsx", "ts", "tsx", "mjs", "cjs" -> CodeLanguage.JAVASCRIPT
            "json", "jsonc" -> CodeLanguage.JSON
            "yaml", "yml" -> CodeLanguage.YAML
            "sh", "bash", "zsh", "fish" -> CodeLanguage.SHELL
            "xml", "html", "htm", "svg", "xhtml" -> CodeLanguage.XML
            "c", "h", "cpp", "hpp", "cc", "rs", "go", "swift", "dart", "cs" -> CodeLanguage.C_LIKE
            "sql" -> CodeLanguage.SQL
            "md", "markdown" -> CodeLanguage.MARKDOWN
            "ini", "conf", "cfg", "toml", "properties", "env", "service" -> CodeLanguage.CONF
            else -> CodeLanguage.PLAIN
        }
    }

    private fun keywordsFor(lang: CodeLanguage): Set<String> = when (lang) {
        CodeLanguage.KOTLIN -> setOf(
            "package", "import", "class", "interface", "object", "fun", "val", "var", "if", "else",
            "when", "for", "while", "do", "return", "break", "continue", "try", "catch", "finally",
            "throw", "true", "false", "null", "is", "in", "as", "private", "protected", "public",
            "internal", "override", "open", "abstract", "sealed", "data", "enum", "companion",
            "suspend", "inline", "lateinit", "by", "this", "super",
        )
        CodeLanguage.JAVA -> setOf(
            "package", "import", "class", "interface", "enum", "extends", "implements", "public",
            "private", "protected", "static", "final", "abstract", "void", "int", "long", "double",
            "boolean", "if", "else", "switch", "case", "for", "while", "return", "new", "try",
            "catch", "finally", "throw", "throws", "true", "false", "null", "this", "super",
        )
        CodeLanguage.PYTHON -> setOf(
            "def", "class", "import", "from", "as", "if", "elif", "else", "for", "while", "break",
            "continue", "return", "yield", "try", "except", "finally", "raise", "with", "lambda",
            "pass", "True", "False", "None", "and", "or", "not", "in", "is", "async", "await",
            "global", "nonlocal", "assert", "del",
        )
        CodeLanguage.JAVASCRIPT -> setOf(
            "function", "const", "let", "var", "class", "extends", "import", "export", "from",
            "default", "if", "else", "switch", "case", "for", "while", "return", "async", "await",
            "try", "catch", "finally", "throw", "new", "this", "true", "false", "null", "undefined",
            "typeof", "interface", "type", "enum", "public", "private",
        )
        CodeLanguage.SHELL -> setOf(
            "if", "then", "else", "elif", "fi", "for", "in", "do", "done", "while", "until", "case",
            "esac", "function", "local", "export", "readonly", "return", "exit", "set", "unset",
            "shift", "trap", "exec", "source", "true", "false",
        )
        CodeLanguage.C_LIKE -> setOf(
            "if", "else", "for", "while", "do", "switch", "case", "return", "break", "continue",
            "struct", "enum", "union", "typedef", "const", "static", "extern", "void", "int", "char",
            "float", "double", "bool", "true", "false", "null", "nullptr", "fn", "let", "mut", "pub",
            "impl", "trait", "match", "use", "mod", "func", "package", "import", "defer", "go",
        )
        CodeLanguage.SQL -> setOf(
            "SELECT", "FROM", "WHERE", "INSERT", "INTO", "VALUES", "UPDATE", "SET", "DELETE",
            "CREATE", "TABLE", "DROP", "ALTER", "JOIN", "LEFT", "RIGHT", "INNER", "ON", "AND",
            "OR", "NOT", "NULL", "ORDER", "BY", "GROUP", "LIMIT", "AS", "DISTINCT", "PRIMARY", "KEY",
        )
        CodeLanguage.JSON -> setOf("true", "false", "null")
        CodeLanguage.YAML -> setOf("true", "false", "null", "yes", "no")
        else -> emptySet()
    }

    private val stringRegex = Regex("""\"(?:\\.|[^\"\\\n])*\"|'(?:\\.|[^'\\\n])*'""")
    private val hashCommentRegex = Regex("""#.*""", RegexOption.MULTILINE)
    private val slashCommentRegex = Regex("""//.*|/\*[\s\S]*?\*/""")
    private val sqlCommentRegex = Regex("""--.*""", RegexOption.MULTILINE)
    private val numberRegex = Regex("""\b0x[0-9a-fA-F]+\b|\b\d+(?:\.\d+)?\b""")
    private val annotationRegex = Regex("""@[A-Za-z_][A-Za-z0-9_]*""")
    private val wordRegex = Regex("""\b[A-Za-z_][A-Za-z0-9_]*\b""")
    private val jsonKeyRegex = Regex("""\"(?:\\.|[^\"\\\n])*\"(?=\s*:)""")
    private val xmlTagRegex = Regex("""</?[A-Za-z0-9_:-]+|/?>""")
    private val mdHeadingRegex = Regex("""^#{1,6}\s.*""", RegexOption.MULTILINE)
    private val confKeyRegex = Regex("""^[A-Za-z0-9_.-]+(?=\s*[=:])""", RegexOption.MULTILINE)

    fun highlight(
        text: String,
        language: CodeLanguage,
        isDark: Boolean,
        searchQuery: String = "",
        searchHighlightBg: Color = Color(0x66FFEB3B),
    ): AnnotatedString {
        if (text.isEmpty()) return AnnotatedString("")
        val palette = if (isDark) SyntaxPalette.Dark else SyntaxPalette.Light

        return buildAnnotatedString {
            append(text)

            if (language != CodeLanguage.PLAIN && text.length <= MAX_HIGHLIGHT_CHARS) {
                val keywords = keywordsFor(language)
                if (keywords.isNotEmpty()) {
                    val caseInsensitive = language == CodeLanguage.SQL
                    for (m in wordRegex.findAll(text)) {
                        val token = if (caseInsensitive) m.value.uppercase() else m.value
                        if (token in keywords) {
                            addStyle(
                                SpanStyle(color = palette.keyword, fontWeight = FontWeight.Medium),
                                m.range.first,
                                m.range.last + 1,
                            )
                        }
                    }
                }

                for (m in numberRegex.findAll(text)) {
                    addStyle(SpanStyle(color = palette.number), m.range.first, m.range.last + 1)
                }

                if (language in setOf(CodeLanguage.KOTLIN, CodeLanguage.JAVA, CodeLanguage.PYTHON)) {
                    for (m in annotationRegex.findAll(text)) {
                        addStyle(SpanStyle(color = palette.annotation), m.range.first, m.range.last + 1)
                    }
                }

                if (language == CodeLanguage.XML) {
                    for (m in xmlTagRegex.findAll(text)) {
                        addStyle(
                            SpanStyle(color = palette.keyword, fontWeight = FontWeight.Medium),
                            m.range.first,
                            m.range.last + 1,
                        )
                    }
                }

                if (language == CodeLanguage.MARKDOWN) {
                    for (m in mdHeadingRegex.findAll(text)) {
                        addStyle(
                            SpanStyle(color = palette.keyword, fontWeight = FontWeight.Bold),
                            m.range.first,
                            m.range.last + 1,
                        )
                    }
                }

                if (language == CodeLanguage.CONF || language == CodeLanguage.YAML) {
                    for (m in confKeyRegex.findAll(text)) {
                        addStyle(SpanStyle(color = palette.key), m.range.first, m.range.last + 1)
                    }
                }

                for (m in stringRegex.findAll(text)) {
                    addStyle(SpanStyle(color = palette.string), m.range.first, m.range.last + 1)
                }

                if (language == CodeLanguage.JSON) {
                    for (m in jsonKeyRegex.findAll(text)) {
                        addStyle(SpanStyle(color = palette.key), m.range.first, m.range.last + 1)
                    }
                }

                val commentRegex = when (language) {
                    CodeLanguage.PYTHON, CodeLanguage.SHELL, CodeLanguage.YAML, CodeLanguage.CONF -> hashCommentRegex
                    CodeLanguage.SQL -> sqlCommentRegex
                    CodeLanguage.KOTLIN, CodeLanguage.JAVA, CodeLanguage.JAVASCRIPT, CodeLanguage.C_LIKE -> slashCommentRegex
                    else -> null
                }
                if (commentRegex != null) {
                    for (m in commentRegex.findAll(text)) {
                        addStyle(SpanStyle(color = palette.comment), m.range.first, m.range.last + 1)
                    }
                }
            }

            if (searchQuery.isNotEmpty()) {
                var idx = text.indexOf(searchQuery, 0, ignoreCase = true)
                var count = 0
                while (idx >= 0 && count < 500) {
                    addStyle(
                        SpanStyle(background = searchHighlightBg),
                        idx,
                        idx + searchQuery.length,
                    )
                    idx = text.indexOf(searchQuery, idx + searchQuery.length, ignoreCase = true)
                    count++
                }
            }
        }
    }
}
