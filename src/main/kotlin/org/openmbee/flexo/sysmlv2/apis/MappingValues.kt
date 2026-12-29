package org.openmbee.flexo.sysmlv2.apis

import kotlinx.serialization.json.*
import org.openmbee.flexo.sysmlv2.SYSMLV2
import org.openmbee.flexo.sysmlv2.infrastructure.requireValidId

internal const val MAPPING_VALUES = "sysx:mappingValues"

// OpenSysML preserves original ownedMember references when completing an
// attribute value. Accept that specific representation, not arbitrary objects.
internal fun mappingMemberIds(value: JsonObject, path: String): List<String> {
    fun invalid(): Nothing = throw InvalidSysmlSerializationError("Invalid ownedMember mapping at $path")
    val members = value["ownedMember"] as? JsonArray ?: invalid()
    if (value.size != 1) invalid()
    return members.map { item ->
        val reference = item as? JsonObject ?: invalid()
        val id = reference["@id"] as? JsonPrimitive ?: invalid()
        if (reference.size != 1 || !id.isString) invalid()
        requireValidId(id.content, "$path.ownedMember.@id")
        id.content
    }
}

internal fun annotationKey(uri: String): String =
    if (uri == SYSMLV2.ANNOTATION_JSON + MAPPING_VALUES) MAPPING_VALUES
    else uri.substringAfterLast(':')

internal fun withoutDeletedReferences(key: String, data: JsonElement, deleted: Set<String>): JsonElement {
    fun remaining(entries: JsonArray) = JsonArray(entries.filter {
        (it as? JsonObject)?.get("@id")?.jsonPrimitive?.content !in deleted
    })
    return if (key == MAPPING_VALUES && data is JsonObject) {
        buildJsonObject { put("ownedMember", remaining(data.getValue("ownedMember").jsonArray)) }
    } else {
        remaining(data.jsonArray)
    }
}
