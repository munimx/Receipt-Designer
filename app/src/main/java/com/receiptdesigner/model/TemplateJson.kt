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
    val template = try {
        val root = AppJson.parseToJsonElement(text).jsonObject
        AppJson.decodeFromJsonElement(Template.serializer(), migrate(root))
    } catch (e: InvalidTemplateException) {
        throw e
    } catch (e: IllegalArgumentException) { // includes SerializationException
        throw InvalidTemplateException("This is not a valid receipt template file.", e)
    } catch (e: StackOverflowError) { // absurdly nested JSON
        throw InvalidTemplateException("This is not a valid receipt template file.", e)
    }
    template.problems().firstOrNull()?.let { throw InvalidTemplateException(it) }
    return template
}

/** Upgrades older documents one version at a time. Add a step here when SCHEMA_VERSION grows. */
private fun migrate(root: JsonObject): JsonObject {
    val version = root["schemaVersion"]?.jsonPrimitive?.int
        ?: throw InvalidTemplateException("This file has no template version.")
    if (version > SCHEMA_VERSION) {
        throw InvalidTemplateException("This template was made with a newer version of the app.")
    }
    if (version < 1) throw InvalidTemplateException("This file has an unknown template version.")
    return if (version < 2) withOldTextDefaults(root) else root
}

/** Version 1 left out the font and size when they were sans and 24, which are no longer the defaults. */
private fun withOldTextDefaults(root: JsonObject): JsonObject {
    fun JsonObject.edit(key: String, change: (JsonObject) -> JsonObject) =
        this[key]?.let { list -> JsonObject(this + (key to JsonArray(list.jsonArray.map { change(it.jsonObject) }))) } ?: this
    val old = mapOf("font" to JsonPrimitive("sans"), "sizeDots" to JsonPrimitive(24))
    return JsonObject(root + ("schemaVersion" to JsonPrimitive(2))).edit("rows") { row ->
        row.edit("cells") { cell -> JsonObject(cell + ("style" to JsonObject(old + cell["style"]?.jsonObject.orEmpty()))) }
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
