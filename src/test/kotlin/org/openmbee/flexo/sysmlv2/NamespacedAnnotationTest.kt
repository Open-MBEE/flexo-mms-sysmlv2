package org.openmbee.flexo.sysmlv2

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import kotlinx.serialization.json.Json
import org.apache.jena.rdf.model.ModelFactory
import org.apache.jena.vocabulary.RDF
import org.openmbee.flexo.sysmlv2.apis.annotationKey
import org.openmbee.flexo.sysmlv2.apis.extractModelElementToJson

class NamespacedAnnotationTest : StringSpec({
    "only the annotation namespace is removed from property names" {
        for (key in listOf("ownedMember", "sysx:mappingValues", "sysx:completedProperties", "x:multi:flags")) {
            annotationKey(SYSMLV2.annotationJson(key).uri) shouldBe key
        }
    }

    "an array annotation preserves the full property key, order and singleton shape" {
        val model = ModelFactory.createDefaultModel()
        val element = SYSMLV2.element("chain")
        model.add(element, RDF.type, SYSMLV2.type("FeatureChaining"))
        val values = mapOf(
            "sysx:completedProperties" to """["isLibraryElement"]""",
            "completedProperties" to """["local"]""",
            "x:multi:flags" to """["b","a"]""",
            "sysx:mappingValues" to """{"ownedMember":[]}""",
        )
        for ((key, encoded) in values) {
            model.add(element, SYSMLV2.annotationJson(key), encoded)
        }
        model.add(element, SYSMLV2.prop("sysx:completedProperties"), "isLibraryElement")
        model.add(element, SYSMLV2.prop("x:multi:flags"), "a")
        model.add(element, SYSMLV2.prop("x:multi:flags"), "b")
        val actual = FlexoModelHandler(model, DEFAULT_PREFIX_MAPPING).extractModelElementToJson(element.uri)
        actual.keys shouldBe values.keys + setOf("@type", "@id")
        for ((key, encoded) in values) {
            actual[key] shouldBe Json.parseToJsonElement(encoded)
        }
    }
})
