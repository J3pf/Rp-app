package dev.j3pf.rp.ui.chat

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SandboxedHtmlPreviewTest {
    @Test
    fun sandboxedHtmlStripsScriptsAndMetaTagsAndInjectsStrictCsp() {
        val doc =
            buildSandboxedHtmlDocument(
                html =
                    "<meta http-equiv=\"refresh\" content=\"0;url=https://evil.example\">" +
                        "<h1>Hola</h1><script>alert(1)</script><script src=\"https://x.test/a.js\">",
                css = "body { color: red; } </style><script>evil()</script>",
            )
        assertTrue(doc.contains("default-src 'none'; base-uri 'none'; form-action 'none';"))
        assertTrue(doc.contains("object-src 'none'; frame-src 'none'; style-src 'unsafe-inline'; img-src data:; font-src data:;"))
        assertTrue(doc.contains("<h1>Hola</h1>"))
        assertFalse(doc.contains("<script"))
        assertFalse(doc.contains("https://evil.example"))
        assertFalse(doc.contains("</style><script>"))
    }

    @Test
    fun sandboxedHtmlCapsOversizedHtmlAndCssBeforeSanitization() {
        val oversizedHtml = "a".repeat(MAX_SANDBOXED_HTML_CHARS + 10_000) + "<script>alert(1)</script>"
        val oversizedCss = "/*x*/".repeat((MAX_SANDBOXED_CSS_CHARS / 5) + 500) + "</style><script>bad()</script>"
        val doc = buildSandboxedHtmlDocument(html = oversizedHtml, css = oversizedCss)
        assertFalse(doc.contains("<script"))
        assertTrue(doc.length <= MAX_SANDBOXED_HTML_CHARS + MAX_SANDBOXED_CSS_CHARS + 2_048)
    }

    @Test
    fun iosContentBlockerRulesAvoidAlternationAndWhitelistAboutAndDataSeparately() {
        val rules = Json.parseToJsonElement(IOS_SANDBOXED_HTML_CONTENT_RULES_JSON).jsonArray
        assertEquals(3, rules.size)
        val filters =
            rules.map { rule ->
                val trigger = rule.jsonObject.getValue("trigger").jsonObject
                trigger.getValue("url-filter").jsonPrimitive.content
            }
        val actions =
            rules.map { rule ->
                val action = rule.jsonObject.getValue("action").jsonObject
                action.getValue("type").jsonPrimitive.content
            }
        for (filter in filters) {
            assertFalse(filter.contains('|'), "WebKit WKContentRuleList rejects regex alternation '|': $filter")
        }
        assertEquals(listOf(".*", "^about:", "^data:"), filters)
        assertEquals(listOf("block", "ignore-previous-rules", "ignore-previous-rules"), actions)

        val fallback = extractSandboxedHtmlPlainText("<style>body{color:red}</style><script>evil()</script><p>Safe text</p>")
        assertEquals("Safe text", fallback)
    }
}
