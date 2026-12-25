package com.receiptdesigner.model

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** Shared by storage, import and export. Unknown keys are errors so typos never pass silently. */
val AppJson = Json { encodeDefaults = false }

/** A template that cannot be used. [message] is safe to show to the user. */
class InvalidTemplateException(message: String, cause: Throwable? = null) : Exception(message, cause)

fun Template.toJson(): String =
    // schemaVersion equals its default, so it must be written explicitly for later migrations.
    JsonObject(
        AppJson.encodeToJsonElement(Template.serializer(), this).jsonObject +
            ("schemaVersion" to JsonPrimitive(schemaVersion)),
    ).toString()

/** Parses, migrates and validates. Throws only [InvalidTemplateException]. */
fun templateFromJson(text: String): Template {
    var version = SCHEMA_VERSION
    val template = try {
        val root = AppJson.parseToJsonElement(text).jsonObject
        version = root["schemaVersion"]?.jsonPrimitive?.int ?: throw InvalidTemplateException("This file has no template version.")
        AppJson.decodeFromJsonElement(Template.serializer(), migrate(root, version))
    } catch (e: InvalidTemplateException) {
        throw e
    } catch (e: IllegalArgumentException) { // includes SerializationException
        throw InvalidTemplateException("This is not a valid receipt template file.", e)
    } catch (e: StackOverflowError) { // absurdly nested JSON
        throw InvalidTemplateException("This is not a valid receipt template file.", e)
    }
    template.problems().firstOrNull()?.let { throw InvalidTemplateException(it) }
    return if (version < 3) template.withFirstMargin() else template
}

/** Upgrades older documents one version at a time. Add a step here when SCHEMA_VERSION grows. */
private fun migrate(root: JsonObject, version: Int): JsonObject {
    if (version > SCHEMA_VERSION) {
        throw InvalidTemplateException("This template was made with a newer version of the app.")
    }
    if (version < 1) throw InvalidTemplateException("This file has an unknown template version.")
    val sized = when (version) {
        1 -> root.withTextDefaults { mapOf("font" to JsonPrimitive("sans"), "sizeDots" to JsonPrimitive(24)) }
        // Left out when it was 34. In the receipt font that was the default look, which is automatic now.
        2 -> root.withTextDefaults { style -> if ("font" in style) mapOf("sizeDots" to JsonPrimitive(34)) else emptyMap() }
        else -> root
    }
    return JsonObject(sized + ("schemaVersion" to JsonPrimitive(SCHEMA_VERSION)))
}

/**
 * Versions 1 and 2 had no margins. A template gets none if it has a drawing that would no longer fit, or a barcode or
 * QR code: how much room those need depends on what is filled in, and without it the receipt cannot be printed.
 */
private fun Template.withFirstMargin(): Template {
    val next = withPaper(paperWidth, DEFAULT_MARGIN) ?: return this
    val spoiled = rows.any { row ->
        row.cells.any { cell ->
            val room = next.columns.subList(cell.column, cell.column + cell.colSpan).sum() -
                cell.style.run { padding.left + padding.right + borders.left + borders.right }
            when (val content = cell.content) {
                is Content.PixelArt -> content.width > room
                is Content.Barcode, is Content.Qr -> true
                else -> room <= 0
            }
        }
    }
    return if (spoiled) this else next
}

/** Writes out what a style left out because it was the default of its version. */
private fun JsonObject.withTextDefaults(defaults: (style: JsonObject) -> Map<String, JsonPrimitive>): JsonObject {
    fun JsonObject.edit(key: String, change: (JsonObject) -> JsonObject) =
        this[key]?.let { list -> JsonObject(this + (key to JsonArray(list.jsonArray.map { change(it.jsonObject) }))) } ?: this
    return edit("rows") { row ->
        row.edit("cells") { cell ->
            val style = cell["style"]?.jsonObject ?: JsonObject(emptyMap())
            JsonObject(cell + ("style" to JsonObject(defaults(style) + style)))
        }
    }
}

@Serializable
private class ContentJson(
    val text: String? = null,
    val image: Content.Image? = null,
    val qr: String? = null,
    val barcode: Content.Barcode? = null,
    val line: Content.Line? = null,
    val pixelArt: Content.PixelArt? = null,
)

object ContentSerializer : KSerializer<Content> {
    private val delegate = ContentJson.serializer()
    override val descriptor: SerialDescriptor = SerialDescriptor("Content", delegate.descriptor)

    override fun serialize(encoder: Encoder, value: Content) = encoder.encodeSerializableValue(
        delegate,
        when (value) {
            Content.Empty -> ContentJson()
            is Content.Text -> ContentJson(text = value.text)
            is Content.Image -> ContentJson(image = value)
            is Content.Qr -> ContentJson(qr = value.value)
            is Content.Barcode -> ContentJson(barcode = value)
            is Content.Line -> ContentJson(line = value)
            is Content.PixelArt -> ContentJson(pixelArt = value)
        },
    )

    override fun deserialize(decoder: Decoder): Content {
        val json = decoder.decodeSerializableValue(delegate)
        val found = listOfNotNull(
            json.text?.let(Content::Text), json.image, json.qr?.let(Content::Qr),
            json.barcode, json.line, json.pixelArt,
        )
        if (found.size > 1) throw SerializationException("A cell can hold only one kind of content.")
        return found.firstOrNull() ?: Content.Empty
    }
}
