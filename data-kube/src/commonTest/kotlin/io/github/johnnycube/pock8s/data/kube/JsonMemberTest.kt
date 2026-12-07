package io.github.johnnycube.pock8s.data.kube

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class JsonMemberTest {
    private fun member(text: String, name: String = "components"): String? {
        val bytes = text.encodeToByteArray()
        return JsonMember.find(bytes, name)?.let { bytes.decodeToString(it.first, it.last + 1) }
    }

    @Test
    fun aMemberIsFoundWhereverItStands() {
        assertEquals("""{"schemas":{}}""", member("""{"components":{"schemas":{}},"paths":{}}"""))
        assertEquals("""{"schemas":{}}""", member("""{"openapi":"3.0.0","paths":{"/a":[1,{"b":2}]},"components":{"schemas":{}}}"""))
        assertEquals("""{"a":1}""", member(" {\n \"info\" : {\"title\":\"x\"} ,\n\t\"components\" :\r\n {\"a\":1}\n}\n"))
        assertEquals("7", member("""{"components":7}"""))
        assertEquals("true", member("""{"components":true,"x":1}"""))
        assertEquals("\"text\"", member("""{"a":null,"components":"text"}"""))
    }

    /** Only a member of the document itself counts, and what a string holds is text, whatever it looks like. */
    @Test
    fun bracketsQuotesAndTheNameInsideOtherValuesDoNotConfuseIt() {
        val nested = """{"paths":{"components":{"wrong":1},"s":"}]\"components\":{"},"x":"a\\","components":{"right":"é ü \" }"}}"""
        assertEquals("""{"right":"é ü \" }"}""", member(nested))
        assertNull(member("""{"paths":{"components":{}}}"""))
        assertNull(member("""{"component":1,"componentsX":2}"""))
    }

    /** A member of an object inside the document, found from where that object starts; its end ends the search. */
    @Test
    fun aMemberOfANestedObjectIsFoundFromWhereItStarts() {
        val text = """{"paths":{"schemas":0},"components":{"securitySchemes":{"schemas":1},"schemas":{"a":2}},"schemas":3}"""
        val bytes = text.encodeToByteArray()
        val components = assertNotNull(JsonMember.find(bytes, "components"))
        val schemas = assertNotNull(JsonMember.find(bytes, "schemas", from = components.first))
        assertEquals("""{"a":2}""", bytes.decodeToString(schemas.first, schemas.last + 1))
        val empty = """{"components":{"securitySchemes":{}},"schemas":3}""".encodeToByteArray()
        assertNull(JsonMember.find(empty, "schemas", from = assertNotNull(JsonMember.find(empty, "components")).first))
    }

    @Test
    fun whatIsNotAnObjectOrEndsEarlyHasNoMember() {
        assertNull(member(""))
        assertNull(member("[]"))
        assertNull(member("""["components"]"""))
        assertNull(member("{}"))
        assertNull(member("""{"components":"""))
        assertNull(member("""{"components":{"schemas":{"""))
        assertNull(member("""{"paths":"never closed, "components":{}}"""))
        assertNull(member("""{"components" {}}"""))
        assertNull(member("""{"a":1,"""))
        assertNull(member("{\"a\":\"x\\"))
    }
}
