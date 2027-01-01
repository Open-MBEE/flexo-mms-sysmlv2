package org.openmbee.flexo.sysmlv2

import io.kotest.assertions.ktor.client.shouldHaveStatus
import io.kotest.matchers.shouldBe
import io.ktor.http.HttpStatusCode
import kotlinx.serialization.json.Json
import org.openmbee.flexo.sysmlv2.util.*

/** OpenSysML carries the original reference list alongside completed properties. */
class MappingValuesTest : ProjectAny() {
    private val first = "ba180001-0000-4000-8000-000000000001"
    private val second = "ba180001-0000-4000-8000-000000000002"
    private val usage = "ba180001-0000-4000-8000-000000000003"

    private fun change(key: String, mapping: String) = """
        {"@type":"DataVersion","identity":{"@id":"$usage"},
          "payload":{"@type":"AttributeUsage","$key":$mapping}}
    """.trimIndent()

    init {
        "mapping values keep their namespace, order and references across commits" {
            testApplication {
                val mapping = """{"ownedMember":[{"@id":"$second"},{"@id":"$first"}]}"""
                val saved = commitChanges(demoProjectId, """
                    {"change":[
                      {"@type":"DataVersion","identity":{"@id":"$first"},"payload":{"@type":"Multiplicity"}},
                      {"@type":"DataVersion","identity":{"@id":"$second"},"payload":{"@type":"Multiplicity"}},
                      ${change("sysx:mappingValues", mapping)}
                    ]}
                """.trimIndent()).atId()
                val element = getElement(demoProjectId, saved, usage).bodyAsJsonObject()
                element["sysx:mappingValues"] shouldBe Json.parseToJsonElement(mapping)
                element.containsKey("mappingValues") shouldBe false

                val deleted = commitChanges(demoProjectId, """
                    {"change":[{"@type":"DataVersion","identity":{"@id":"$first"},"payload":null}]}
                """.trimIndent()).atId()
                val remaining = getElement(demoProjectId, deleted, usage).bodyAsJsonObject()
                remaining["sysx:mappingValues"] shouldBe Json.parseToJsonElement(
                    """{"ownedMember":[{"@id":"$second"}]}"""
                )
                getElement(demoProjectId, saved, usage).bodyAsJsonObject() shouldBe element
            }
        }

        "reject malformed mappings and ordinary non-reference objects" {
            testApplication {
                for ((key, mapping) in listOf(
                    "sysx:mappingValues" to """{"ownedMember":false}""",
                    "sysx:mappingValues" to """{"ownedMember":[{"@id":"$first","name":"unexpected"}]}""",
                    "sysx:mappingValues" to """{"ownedMember":[{"@id":3}]}""",
                    "sysx:mappingValues" to """{"ownedMember":[null]}""",
                    "sysx:mappingValues" to """{"ownedMember":[{"@id":"invalid id"}]}""",
                    "sysx:mappingValues" to """{"ownedMember":[{"@id":"$first"}],"other":false}""",
                    "other" to """{"ownedMember":[{"@id":"$second"}]}"""
                )) {
                    commitChanges(demoProjectId, """{"change":[${change(key, mapping)}]}""") shouldHaveStatus HttpStatusCode.BadRequest
                }
            }
        }

        "reject a reference to an element deleted in the same commit" {
            testApplication {
                val mapping = """{"ownedMember":[{"@id":"$first"}]}"""
                commitChanges(demoProjectId, """
                    {"change":[
                      {"@type":"DataVersion","identity":{"@id":"$first"},"payload":null},
                      ${change("sysx:mappingValues", mapping)}
                    ]}
                """.trimIndent()) shouldHaveStatus HttpStatusCode.BadRequest
            }
        }
    }
}
