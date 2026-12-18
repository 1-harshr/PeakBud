package com.harsh.peakbud.platform

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject

/*
 * Reading helpers over kotlinx.serialization's JSON tree, with org.json's names and coercions (numbers given as strings
 * are accepted), so region manifests and catalogues validate exactly as before. Missing or mistyped values throw
 * IllegalArgumentException.
 */

fun parseJsonObject(text: String): JsonObject = runCatching { Json.parseToJsonElement(text).jsonObject }
    .getOrElse { throw IllegalArgumentException("Invalid JSON object", it) }
fun parseJsonArray(text: String): JsonArray = runCatching { Json.parseToJsonElement(text).jsonArray }
    .getOrElse { throw IllegalArgumentException("Invalid JSON array", it) }

private fun JsonObject.primitive(key: String): JsonPrimitive =
    (this[key] as? JsonPrimitive)?.takeIf { it !is JsonNull } ?: throw IllegalArgumentException("JSON[\"$key\"] not found.")

fun JsonObject.has(key: String): Boolean = containsKey(key)
fun JsonObject.isNull(key: String): Boolean = this[key] == null || this[key] is JsonNull
fun JsonObject.getString(key: String): String = primitive(key).content
fun JsonObject.getDouble(key: String): Double = primitive(key).content.toDoubleOrNull() ?: throw IllegalArgumentException("JSON[\"$key\"] is not a number.")
fun JsonObject.getLong(key: String): Long = primitive(key).content.let { it.toLongOrNull() ?: it.toDoubleOrNull()?.toLong() } ?: throw IllegalArgumentException("JSON[\"$key\"] is not a number.")
fun JsonObject.getInt(key: String): Int = getLong(key).toInt()
fun JsonObject.getJsonObject(key: String): JsonObject = this[key] as? JsonObject ?: throw IllegalArgumentException("JSON[\"$key\"] is not an object.")
fun JsonObject.getJsonArray(key: String): JsonArray = this[key] as? JsonArray ?: throw IllegalArgumentException("JSON[\"$key\"] is not an array.")
fun JsonObject.optJsonObject(key: String): JsonObject? = this[key] as? JsonObject
fun JsonObject.optString(key: String, fallback: String = ""): String = (this[key] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content ?: fallback
fun JsonObject.optDouble(key: String, fallback: Double): Double = (this[key] as? JsonPrimitive)?.content?.toDoubleOrNull() ?: fallback
fun JsonArray.getJsonObject(index: Int): JsonObject = this[index] as? JsonObject ?: throw IllegalArgumentException("JSON[$index] is not an object.")

private val pretty = Json { prettyPrint = true; prettyPrintIndent = "  " }
/** Indented JSON text, like org.json's toString(2). */
fun JsonElement.toPrettyString(): String = pretty.encodeToString(JsonElement.serializer(), this)
