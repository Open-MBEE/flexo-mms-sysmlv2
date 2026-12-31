package org.openmbee.flexo.sysmlv2

import io.kotest.assertions.ktor.client.shouldHaveStatus
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.string.shouldNotBeBlank
import io.ktor.client.request.*
import io.ktor.http.*
import kotlinx.serialization.json.jsonPrimitive
import org.openmbee.flexo.sysmlv2.util.*

class ConditionalCommitTest : ProjectAny() {
    private val payload = """
        {"change":[{"@type":"DataVersion",
        "identity":{"@id":"11111111-1111-4111-8111-111111111111"},
        "payload":{"@type":"PartDefinition","name":"Panel"}}]}
    """.trimIndent()

    init {
        "disabled deployments neither advertise nor silently ignore If-Match" {
            testApplication {
                val branch = getProject(demoProjectId).bodyAsJsonObject().nestedAtId("defaultBranch")
                val before = getBranch(demoProjectId, branch)
                before.headers["Flexo-Branch-Precondition"] shouldBe null
                httpPost("/projects/$demoProjectId/commits?branchId=$branch") {
                    header(HttpHeaders.IfMatch, "\"expected\"")
                    setJsonBody(payload)
                } shouldHaveStatus HttpStatusCode.BadRequest
                getBranch(demoProjectId, branch).bodyAsJsonObject().nestedAtId("head") shouldBe
                    before.bodyAsJsonObject().nestedAtId("head")
            }
        }

        for (enabled in listOf(false, true)) {
            "invalid conditions return a JSON 400 to text clients with conditionalCommits=$enabled" {
                testApplication(mapOf("flexo.conditionalCommits" to enabled.toString())) {
                    val branch = getProject(demoProjectId).bodyAsJsonObject().nestedAtId("defaultBranch")
                    val before = getBranch(demoProjectId, branch).bodyAsJsonObject().nestedAtId("head")
                    val response = httpPost("/projects/$demoProjectId/commits?branchId=$branch") {
                        accept(ContentType.Text.Plain)
                        header(HttpHeaders.IfMatch, if (enabled) "*" else "\"expected\"")
                        setJsonBody(payload)
                    }
                    response shouldHaveStatus HttpStatusCode.BadRequest
                    response.contentType()?.withoutParameters() shouldBe ContentType.Application.Json
                    val error = response.bodyAsJsonObject()
                    error["@type"]!!.jsonPrimitive.content shouldBe "Error"
                    error["description"]!!.jsonPrimitive.content.shouldNotBeBlank()
                    getBranch(demoProjectId, branch).bodyAsJsonObject().nestedAtId("head") shouldBe before
                }
            }
        }

        for (replace in listOf(false, true)) {
            "a stale If-Match cannot move the branch with replace=$replace" {
                testApplication(mapOf("flexo.conditionalCommits" to "true")) {
                    val branch = getProject(demoProjectId).bodyAsJsonObject().nestedAtId("defaultBranch")
                    val before = getBranch(demoProjectId, branch)
                    before.headers["Flexo-Branch-Precondition"] shouldBe "if-match"
                    val tag = before.headers[HttpHeaders.ETag]!!
                    tag.matches(Regex("\"[a-zA-Z0-9_:-]+\"")) shouldBe true
                    val path = "/projects/$demoProjectId/commits?branchId=$branch&replace=$replace"
                    val first = httpPost(path) { setJsonBody(payload) }
                    first shouldHaveStatus HttpStatusCode.OK
                    val saved = first.atId()
                    val after = getBranch(demoProjectId, branch)
                    after.bodyAsJsonObject().nestedAtId("head") shouldBe saved
                    after.headers[HttpHeaders.ETag] shouldNotBe tag
                    val rejected = httpPost(path) {
                        header(HttpHeaders.IfMatch, tag)
                        setJsonBody(payload.replace("Panel", "Door"))
                    }
                    rejected shouldHaveStatus HttpStatusCode.PreconditionFailed
                    val current = getBranch(demoProjectId, branch)
                    current.bodyAsJsonObject().nestedAtId("head") shouldBe saved
                    current.headers[HttpHeaders.ETag] shouldBe after.headers[HttpHeaders.ETag]
                }
            }
        }

        "reject ambiguous branch and validator inputs before writing" {
            testApplication(mapOf("flexo.conditionalCommits" to "true")) {
                val branch = getProject(demoProjectId).bodyAsJsonObject().nestedAtId("defaultBranch")
                val before = getBranch(demoProjectId, branch).bodyAsJsonObject().nestedAtId("head")
                val path = "/projects/$demoProjectId/commits"
                for (value in listOf("*", "W/\"weak\"", "plain", "\"one\", \"two\"")) {
                    httpPost("$path?branchId=$branch") {
                        header(HttpHeaders.IfMatch, value)
                        setJsonBody(payload)
                    } shouldHaveStatus HttpStatusCode.BadRequest
                }
                for (suffix in listOf("", "?branchId=$branch&branchId=$branch")) {
                    httpPost(path + suffix) {
                        header(HttpHeaders.IfMatch, "\"expected\"")
                        setJsonBody(payload)
                    } shouldHaveStatus HttpStatusCode.BadRequest
                }
                getBranch(demoProjectId, branch).bodyAsJsonObject().nestedAtId("head") shouldBe before
            }
        }
    }
}
