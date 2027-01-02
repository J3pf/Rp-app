package dev.j3pf.rp.protocol

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * El campo `text` de `user.message` viaja en claro (v1) o sellado (v2), y el formato tiene que ser
 * exactamente el del contrato: una cadena, o `{s,k,n,c}`.
 */
class TextOrSealedTest {
    private fun message(text: TextOrSealed) = UserMessage(agentId = "m:s", clientMsgId = "c1", text = text)

    @Test
    fun `clear text serializes as a plain string so v1 readers keep working`() {
        val json = RpJson.encodeToJsonElement(UserMessage.serializer(), message(TextOrSealed.Clear("hola")))
        assertEquals("""{"agentId":"m:s","clientMsgId":"c1","text":"hola","attachments":[],"delivery":"auto","method":"auto","asCommand":false}""", json.toString())
    }

    @Test
    fun `sealed text serializes as the contract object and round-trips`() {
        val sealed = TextOrSealed.Sealed("qLNV4haRjb3tLsm-JOmlOP", "c69doD8UT9YLwPid", "TXbsXcn2ZbJ_g03e_pjYxrShu_52QJts2a1cFi-qP13USGGIOCw")
        val json = RpJson.encodeToJsonElement(UserMessage.serializer(), message(sealed))
        assertTrue(json.toString().contains(""""s":1"""), json.toString())
        assertTrue(json.toString().contains(""""k":"qLNV4haRjb3tLsm-JOmlOP""""), json.toString())

        val back = RpJson.decodeFromJsonElement(UserMessage.serializer(), json)
        assertEquals(sealed, back.text)
        assertEquals(null, back.text.clearText)
    }

    @Test
    fun `a sealed field on the wire is readable by the model even without a resolver`() {
        val body =
            """{"agentId":"m:s","clientMsgId":"c1","text":{"s":1,"k":"qLNV4haRjb3tLsm-JOmlOP","n":"c69doD8UT9YLwPid","c":"TXbsXcn2ZbJ_g03e_pjYxrShu_52QJts2a1cFi-qP13USGGIOCw"}}"""
        val decoded = RpJson.decodeFromString(UserMessage.serializer(), body)
        assertTrue(decoded.text is TextOrSealed.Sealed)
    }

    @Test
    fun `an envelope with a sealed body stays parseable and is unsealed by the resolver`() {
        val raw =
            """{"v":1,"t":"prompt.open","d":{"promptId":"P1","title":{"s":1,"k":"k","n":"n","c":"c"}}}"""
        val env = Envelope.parse(raw)
        assertEquals("prompt.open", env.t)

        ContentCodec.unseal = { _, body, _ ->
            kotlinx.serialization.json.buildJsonObject {
                body.forEach { (k, v) -> put(k, v) }
                put("title", kotlinx.serialization.json.JsonPrimitive("abierto"))
            }
        }
        try {
            val opened = Envelope.parse(raw)
            assertEquals("""{"promptId":"P1","title":"abierto"}""", opened.d.toString())
        } finally {
            ContentCodec.unseal = null
        }
    }

    @Test
    fun `prompt answer and questionnaire text serialize as plain string or sealed object`() {
        val sealed = TextOrSealed.Sealed("qLNV4haRjb3tLsm-JOmlOP", "c69doD8UT9YLwPid", "TXbsXcn2ZbJ_g03e_pjYxrShu_52QJts2a1cFi-qP13USGGIOCw")

        val clearReq = AnswerPromptRequest(Answer.text("motivo"))
        assertEquals("""{"answer":{"text":"motivo"}}""", RpJson.encodeToString(AnswerPromptRequest.serializer(), clearReq))

        val sealedReq = AnswerPromptRequest(Answer(optionIds = listOf("deny"), text = sealed))
        val sealedJson = RpJson.encodeToString(AnswerPromptRequest.serializer(), sealedReq)
        assertTrue(sealedJson.contains(""""optionIds":["deny"]"""))
        assertTrue(sealedJson.contains(""""s":1"""))
        assertEquals(sealedReq, RpJson.decodeFromString(AnswerPromptRequest.serializer(), sealedJson))

        val wsReq =
            PromptAnswerRequest(
                promptId = "P-Q",
                answer =
                    Answer.questionnaire(
                        listOf(
                            QuestionAnswer(0, optionIds = listOf("a")),
                            QuestionAnswer(1, text = sealed),
                        ),
                    ),
            )
        val wsJson = RpJson.encodeToString(PromptAnswerRequest.serializer(), wsReq)
        assertEquals(wsReq, RpJson.decodeFromString(PromptAnswerRequest.serializer(), wsJson))
    }
}
