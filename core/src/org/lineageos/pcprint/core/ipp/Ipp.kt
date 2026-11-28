package org.lineageos.pcprint.core.ipp

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.BufferUnderflowException

/** IPP/2.0 (RFC 8010, RFC 8011) delimiter and value tags. */
object IppTag {
    const val OPERATION = 0x01
    const val JOB = 0x02
    const val END = 0x03
    const val PRINTER = 0x04
    const val UNSUPPORTED = 0x05

    const val UNSUPPORTED_VALUE = 0x10
    const val UNKNOWN = 0x12
    const val NO_VALUE = 0x13
    const val INTEGER = 0x21
    const val BOOLEAN = 0x22
    const val ENUM = 0x23
    const val OCTET_STRING = 0x30
    const val DATE_TIME = 0x31
    const val RESOLUTION = 0x32
    const val RANGE = 0x33
    const val BEGIN_COLLECTION = 0x34
    const val TEXT_WITH_LANGUAGE = 0x35
    const val NAME_WITH_LANGUAGE = 0x36
    const val END_COLLECTION = 0x37
    const val TEXT = 0x41
    const val NAME = 0x42
    const val KEYWORD = 0x44
    const val URI = 0x45
    const val URI_SCHEME = 0x46
    const val CHARSET = 0x47
    const val LANGUAGE = 0x48
    const val MIME_TYPE = 0x49
    const val MEMBER_NAME = 0x4A
    const val EXTENSION = 0x7F

    fun isDelimiter(tag: Int): Boolean = tag in 0x00..0x0F

    val STRING_TAGS = setOf(TEXT, NAME, KEYWORD, URI, URI_SCHEME, CHARSET, LANGUAGE, MIME_TYPE, MEMBER_NAME)
}

/** IPP operation ids and status codes this app uses. */
object IppOperation {
    const val PRINT_JOB = 0x0002
    const val VALIDATE_JOB = 0x0004
    const val CANCEL_JOB = 0x0008
    const val GET_JOB_ATTRIBUTES = 0x0009
    const val GET_JOBS = 0x000A
    const val GET_PRINTER_ATTRIBUTES = 0x000B
}

object IppStatus {
    const val OK = 0x0000
    const val CLIENT_ERROR_NOT_AUTHORIZED = 0x0403
    const val CLIENT_ERROR_NOT_POSSIBLE = 0x0404
    const val CLIENT_ERROR_NOT_FOUND = 0x0406
    const val CLIENT_ERROR_DOCUMENT_FORMAT_NOT_SUPPORTED = 0x040A
    const val SERVER_ERROR_BUSY = 0x0507
    const val SERVER_ERROR_NOT_ACCEPTING_JOBS = 0x0506

    fun isSuccess(status: Int): Boolean = status in 0x0000..0x00FF
}

sealed interface IppValue {
    data class Integer(val value: Int) : IppValue

    data class Bool(val value: Boolean) : IppValue

    data class Text(val value: String) : IppValue

    class Octets(val bytes: ByteArray) : IppValue

    data class Resolution(val x: Int, val y: Int, val units: Int) : IppValue {
        val dpi: Int get() = if (units == UNITS_DPCM) (x * 254 + 50) / 100 else x

        companion object {
            const val UNITS_DPI = 3
            const val UNITS_DPCM = 4
        }
    }

    data class Range(val low: Int, val high: Int) : IppValue

    data class Collection(val members: List<IppAttribute>) : IppValue {
        operator fun get(name: String): IppAttribute? = members.firstOrNull { it.name == name }
    }

    /** unsupported, unknown or no-value. */
    data class OutOfBand(val tag: Int) : IppValue
}

data class IppAttribute(val tag: Int, val name: String, val values: List<IppValue>) {
    val text: String? get() = (values.firstOrNull() as? IppValue.Text)?.value
    val texts: List<String> get() = values.filterIsInstance<IppValue.Text>().map { it.value }
    val int: Int? get() = (values.firstOrNull() as? IppValue.Integer)?.value
    val ints: List<Int> get() = values.filterIsInstance<IppValue.Integer>().map { it.value }
    val bool: Boolean? get() = (values.firstOrNull() as? IppValue.Bool)?.value
    val collections: List<IppValue.Collection> get() = values.filterIsInstance<IppValue.Collection>()
}

data class IppGroup(val tag: Int, val attributes: List<IppAttribute>) {
    operator fun get(name: String): IppAttribute? = attributes.firstOrNull { it.name == name }
}

/** A request (code = operation) or a response (code = status). */
data class IppMessage(val code: Int, val requestId: Int, val groups: List<IppGroup>, val version: Int = 0x0200) {
    fun group(tag: Int): IppGroup? = groups.firstOrNull { it.tag == tag }

    fun groupsOf(tag: Int): List<IppGroup> = groups.filter { it.tag == tag }
}

/** Builds the groups of a request in order. */
class IppBuilder(private val code: Int, private val requestId: Int) {
    private val groups = mutableListOf<IppGroup>()
    private var current: MutableList<IppAttribute>? = null

    fun group(tag: Int): IppBuilder {
        val list = mutableListOf<IppAttribute>()
        groups += IppGroup(tag, list)
        current = list
        return this
    }

    fun add(tag: Int, name: String, vararg values: IppValue): IppBuilder {
        val list = current ?: throw IllegalStateException("no group")
        list += IppAttribute(tag, name, values.toList())
        return this
    }

    fun text(tag: Int, name: String, vararg values: String): IppBuilder =
        add(tag, name, *values.map { IppValue.Text(it) }.toTypedArray())

    fun keyword(name: String, vararg values: String) = text(IppTag.KEYWORD, name, *values)

    fun name(name: String, value: String) = text(IppTag.NAME, name, value)

    fun uri(name: String, value: String) = text(IppTag.URI, name, value)

    fun mime(name: String, value: String) = text(IppTag.MIME_TYPE, name, value)

    fun integer(name: String, value: Int) = add(IppTag.INTEGER, name, IppValue.Integer(value))

    fun enumValue(name: String, value: Int) = add(IppTag.ENUM, name, IppValue.Integer(value))

    fun bool(name: String, value: Boolean) = add(IppTag.BOOLEAN, name, IppValue.Bool(value))

    fun resolution(name: String, value: IppValue.Resolution) = add(IppTag.RESOLUTION, name, value)

    fun collection(name: String, value: IppValue.Collection) = add(IppTag.BEGIN_COLLECTION, name, value)

    /** attributes-charset and attributes-natural-language, first in every request. */
    fun operationStart(language: String): IppBuilder =
        group(IppTag.OPERATION).text(IppTag.CHARSET, "attributes-charset", "utf-8")
            .text(IppTag.LANGUAGE, "attributes-natural-language", language)

    fun build(): IppMessage = IppMessage(code, requestId, groups.toList())
}

object IppCodec {
    fun encode(message: IppMessage): ByteArray {
        val bytes = ByteArrayOutputStream()
        val out = DataOutputStream(bytes)
        out.writeShort(message.version)
        out.writeShort(message.code)
        out.writeInt(message.requestId)
        message.groups.forEach { group ->
            out.writeByte(group.tag)
            group.attributes.forEach { writeAttribute(out, it) }
        }
        out.writeByte(IppTag.END)
        return bytes.toByteArray()
    }

    private fun writeAttribute(out: DataOutputStream, attribute: IppAttribute) {
        attribute.values.forEachIndexed { index, value ->
            writeValue(out, attribute.tag, if (index == 0) attribute.name else "", value)
        }
    }

    private fun writeValue(out: DataOutputStream, tag: Int, name: String, value: IppValue) {
        val valueTag = (value as? IppValue.OutOfBand)?.tag ?: tag
        out.writeByte(valueTag)
        writeString(out, name)
        when (value) {
            is IppValue.Collection -> writeCollection(out, value)
            else -> writeBytes(out, valueBytes(value))
        }
    }

    private fun writeCollection(out: DataOutputStream, value: IppValue.Collection) {
        out.writeShort(0)
        value.members.forEach { member ->
            out.writeByte(IppTag.MEMBER_NAME)
            out.writeShort(0)
            writeString(out, member.name)
            member.values.forEach { writeValue(out, member.tag, "", it) }
        }
        out.writeByte(IppTag.END_COLLECTION)
        out.writeShort(0)
        out.writeShort(0)
    }

    private fun valueBytes(value: IppValue): ByteArray = when (value) {
        is IppValue.Integer -> ByteBuffer.allocate(4).putInt(value.value).array()
        is IppValue.Bool -> byteArrayOf(if (value.value) 1 else 0)
        is IppValue.Text -> value.value.toByteArray(Charsets.UTF_8)
        is IppValue.Octets -> value.bytes
        is IppValue.Resolution -> ByteBuffer.allocate(9).putInt(value.x).putInt(value.y).put(value.units.toByte()).array()
        is IppValue.Range -> ByteBuffer.allocate(8).putInt(value.low).putInt(value.high).array()
        is IppValue.OutOfBand -> ByteArray(0)
        is IppValue.Collection -> ByteArray(0)
    }

    private fun writeString(out: DataOutputStream, text: String) = writeBytes(out, text.toByteArray(Charsets.UTF_8))

    private fun writeBytes(out: DataOutputStream, bytes: ByteArray) {
        out.writeShort(bytes.size)
        out.write(bytes)
    }

    // Decoding.

    fun decode(data: ByteArray): IppMessage = try {
        decodeBuffer(ByteBuffer.wrap(data))
    } catch (e: BufferUnderflowException) {
        throw IOException("truncated IPP message", e)
    }

    private fun decodeBuffer(buf: ByteBuffer): IppMessage {
        val version = buf.short.toInt() and 0xffff
        val code = buf.short.toInt() and 0xffff
        val requestId = buf.int
        val groups = mutableListOf<IppGroup>()
        var tag = buf.get().toInt() and 0xff
        while (tag != IppTag.END) {
            if (!IppTag.isDelimiter(tag)) throw IOException("expected a group tag")
            val (attributes, next) = readGroup(buf)
            groups += IppGroup(tag, attributes)
            tag = next
        }
        return IppMessage(code, requestId, groups, version)
    }

    /** The group's attributes and the delimiter tag that ends it. */
    private fun readGroup(buf: ByteBuffer): Pair<List<IppAttribute>, Int> {
        val attributes = mutableListOf<IppAttribute>()
        while (true) {
            val tag = buf.get().toInt() and 0xff
            if (IppTag.isDelimiter(tag)) return attributes to tag
            val name = readString(buf)
            val value = readValue(buf, tag)
            if (name.isEmpty() && attributes.isNotEmpty()) {
                val last = attributes.removeAt(attributes.size - 1)
                attributes += last.copy(values = last.values + value)
            } else {
                attributes += IppAttribute(tag, name, listOf(value))
            }
        }
    }

    private fun readValue(buf: ByteBuffer, tag: Int): IppValue {
        if (tag == IppTag.BEGIN_COLLECTION) {
            readBytes(buf)
            return readCollection(buf)
        }
        val bytes = readBytes(buf)
        return toValue(tag, bytes)
    }

    private fun readCollection(buf: ByteBuffer): IppValue.Collection {
        val members = mutableListOf<IppAttribute>()
        while (true) {
            val tag = buf.get().toInt() and 0xff
            readString(buf)
            if (tag == IppTag.END_COLLECTION) {
                readBytes(buf)
                return IppValue.Collection(members)
            }
            if (tag == IppTag.MEMBER_NAME) {
                members += IppAttribute(0, readString(buf), emptyList())
                continue
            }
            val value = readValue(buf, tag)
            val last = members.removeLastOrNull() ?: throw IOException("collection value without a member name")
            members += last.copy(tag = if (last.values.isEmpty()) tag else last.tag, values = last.values + value)
        }
    }

    private fun toValue(tag: Int, bytes: ByteArray): IppValue {
        if (tag in 0x10..0x1F) return IppValue.OutOfBand(tag)
        if (tag in IppTag.STRING_TAGS) return IppValue.Text(String(bytes, Charsets.UTF_8))
        val decoder = DECODERS[tag] ?: return IppValue.Octets(bytes)
        return decoder(ByteBuffer.wrap(bytes))
    }

    private val DECODERS: Map<Int, (ByteBuffer) -> IppValue> = mapOf(
        IppTag.INTEGER to { b -> IppValue.Integer(b.int) },
        IppTag.ENUM to { b -> IppValue.Integer(b.int) },
        IppTag.BOOLEAN to { b -> IppValue.Bool(b.get().toInt() != 0) },
        IppTag.RESOLUTION to { b -> IppValue.Resolution(b.int, b.int, b.get().toInt()) },
        IppTag.RANGE to { b -> IppValue.Range(b.int, b.int) },
        IppTag.TEXT_WITH_LANGUAGE to ::readWithLanguage,
        IppTag.NAME_WITH_LANGUAGE to ::readWithLanguage,
    )

    private fun readWithLanguage(b: ByteBuffer): IppValue {
        readBytes(b)
        return IppValue.Text(String(readBytes(b), Charsets.UTF_8))
    }

    private fun readString(buf: ByteBuffer): String = String(readBytes(buf), Charsets.UTF_8)

    private fun readBytes(buf: ByteBuffer): ByteArray {
        val length = buf.short.toInt() and 0xffff
        val bytes = ByteArray(length)
        buf.get(bytes)
        return bytes
    }
}
