package app.grocerylist.data

import java.nio.ByteBuffer
import app.grocerylist.shared.safeText
import java.nio.charset.CodingErrorAction

/** One item of a list file. [stock] is the true total, which can be below 0. */
data class ItemData(val name: String, val unit: String?, val toBuy: Boolean, val buyNumber: Long?, val stock: Long)

data class CategoryData(val name: String, val items: List<ItemData>)

data class ListData(val name: String, val categories: List<CategoryData>)

/**
 * The JSON file for one list, the template, or a backup of all lists (spec 5). Holds names, order, to-buy,
 * buy numbers and stock only: no ids, keys, members, relays or invitations.
 *
 * The file can come from anybody, so reading is strict: any problem refuses the whole file and nothing is
 * returned half read. Pure Kotlin (no org.json), so the rules run on the JVM.
 */
sealed interface ListFile {
    data class One(val list: ListData) : ListFile
    data class Template(val names: List<String>) : ListFile
    data class Backup(val template: List<String>, val lists: List<ListData>) : ListFile

    enum class Problem { TOO_LARGE, NOT_TEXT, NOT_JSON, NOT_THIS_FORMAT, NEWER_VERSION, BAD_VERSION, UNKNOWN_KIND, BAD_SHAPE, BAD_TEXT, BAD_NUMBER }

    companion object {
        const val FORMAT = "grocery-list"
        const val VERSION = 1L
        const val MAX_BYTES = 10 * 1024 * 1024
        /** Buy numbers and stock, in the file and in the writer. A stock is a sum, so it can pass 999,999,999. */
        const val MAX_NUMBER = 1_000_000_000_000L
        const val MAX_UNIT = 20
        const val MAX_NAME = ListNames.MAX
        private const val MAX_DEPTH = 8

        fun encode(file: ListFile): String {
            val tree: Map<String, Any?> = when (val file = file.clean()) {
                is One -> header("list") + listTree(file.list)
                is Template -> header("template") + mapOf("names" to file.names)
                is Backup -> header("backup") + mapOf(
                    "template" to file.template,
                    "lists" to file.lists.map { listTree(it) },
                )
            }
            return StringBuilder().also { writeValue(it, tree) }.toString()
        }

        /** Whether [bytes] read back as [file] (after [clean]). Used before a file is shared. */
        fun readsBack(file: ListFile, bytes: ByteArray): Boolean = (read(bytes) as? ReadResult.Ok)?.file == file.clean()

        /** Reads [bytes]. Never throws: every problem is a [ReadResult.Refused]. */
        fun read(bytes: ByteArray): ReadResult {
            if (bytes.size > MAX_BYTES) return ReadResult.Refused(Problem.TOO_LARGE)
            val text = try {
                Charsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes)).toString()
            } catch (e: java.nio.charset.CharacterCodingException) {
                return ReadResult.Refused(Problem.NOT_TEXT)
            }
            return try {
                ReadResult.Ok(readTree(JsonParser(text).document()))
            } catch (e: Refuse) {
                ReadResult.Refused(e.problem)
            } catch (e: RuntimeException) {
                ReadResult.Refused(Problem.BAD_SHAPE)
            }
        }

        private fun header(kind: String): Map<String, Any?> =
            mapOf("format" to FORMAT, "version" to VERSION, "kind" to kind)

        private fun listTree(list: ListData): Map<String, Any?> = mapOf(
            "name" to list.name,
            "categories" to list.categories.map { c ->
                mapOf(
                    "name" to c.name,
                    "items" to c.items.map { i ->
                        mapOf("name" to i.name, "unit" to i.unit, "toBuy" to i.toBuy, "buyNumber" to i.buyNumber, "stock" to i.stock)
                    },
                )
            },
        )

        private fun readTree(root: Any?): ListFile {
            val top = root as? Map<*, *> ?: throw Refuse(Problem.BAD_SHAPE)
            if (top["format"] != FORMAT) throw Refuse(Problem.NOT_THIS_FORMAT)
            val version = top["version"] as? JsonInt ?: throw Refuse(Problem.BAD_VERSION)
            if (version.value > VERSION) throw Refuse(Problem.NEWER_VERSION)
            if (version.value != VERSION) throw Refuse(Problem.BAD_VERSION)
            return when (top["kind"]) {
                "list" -> {
                    keys(top, "format", "version", "kind", "name", "categories")
                    ListFile.One(readList(top))
                }
                "template" -> {
                    keys(top, "format", "version", "kind", "names")
                    ListFile.Template(names(top["names"]))
                }
                "backup" -> {
                    keys(top, "format", "version", "kind", "template", "lists")
                    ListFile.Backup(names(top["template"]), array(top["lists"]).map { entry ->
                        obj(entry).also { keys(it, "name", "categories") }.let { readList(it) }
                    })
                }
                else -> throw Refuse(Problem.UNKNOWN_KIND)
            }
        }

        /** The keys of the map are checked by the caller: the top level of a list file has the header keys too. */
        private fun readList(map: Map<*, *>): ListData {
            return ListData(
                name = text(map["name"], MAX_NAME),
                categories = array(map["categories"]).map { c ->
                    val cat = obj(c)
                    keys(cat, "name", "items")
                    CategoryData(
                        name = text(cat["name"], MAX_NAME),
                        items = array(cat["items"]).map { readItem(obj(it)) },
                    )
                },
            )
        }

        private fun readItem(map: Map<*, *>): ItemData {
            keys(map, "name", "unit", "toBuy", "buyNumber", "stock")
            val unit = map["unit"]
            return ItemData(
                name = text(map["name"], MAX_NAME),
                unit = if (unit == JsonNull || (unit is String && !showsSomething(unit))) null else text(unit, MAX_UNIT),
                toBuy = map["toBuy"] as? Boolean ?: throw Refuse(Problem.BAD_SHAPE),
                buyNumber = map["buyNumber"].let { if (it == JsonNull) null else number(it, 0L, MAX_NUMBER) },
                stock = number(map["stock"], -MAX_NUMBER, MAX_NUMBER),
            )
        }

        private fun names(v: Any?): List<String> = array(v).map { text(it, MAX_NAME) }

        /** A text that shows something: at least one character that is neither white space nor a control character. */
        fun showsSomething(s: String): Boolean = s.any { !it.isWhitespace() && !it.isISOControl() }

        private fun obj(v: Any?): Map<*, *> = v as? Map<*, *> ?: throw Refuse(Problem.BAD_SHAPE)

        private fun array(v: Any?): List<Any?> = v as? List<*> ?: throw Refuse(Problem.BAD_SHAPE)

        /** Exactly these keys: a missing or an extra key refuses the file. */
        private fun keys(map: Map<*, *>, vararg allowed: String) {
            if (map.keys.size != allowed.size || !map.keys.all { it in allowed }) throw Refuse(Problem.BAD_SHAPE)
        }

        /** Text checked after [safeText]: at most [max] UTF-16 units (the editors' count), and showing something. Kept as it is. */
        private fun text(v: Any?, max: Int): String {
            val s = safeText(v as? String ?: throw Refuse(Problem.BAD_SHAPE))
            if (!showsSomething(s) || s.length > max) throw Refuse(Problem.BAD_TEXT)
            return s
        }

        private fun number(v: Any?, min: Long, max: Long): Long {
            if (v is JsonFloat) throw Refuse(Problem.BAD_NUMBER)
            val n = v as? JsonInt ?: throw Refuse(Problem.BAD_SHAPE)
            if (n.value < min || n.value > max) throw Refuse(Problem.BAD_NUMBER)
            return n.value
        }

        private fun writeValue(out: StringBuilder, v: Any?) {
            when (v) {
                null, JsonNull -> out.append("null")
                is Boolean -> out.append(v)
                is Long -> out.append(v)
                is Int -> out.append(v)
                is String -> writeString(out, v)
                is Map<*, *> -> {
                    out.append('{')
                    v.entries.forEachIndexed { i, (k, value) ->
                        if (i > 0) out.append(',')
                        writeString(out, k as String)
                        out.append(':')
                        writeValue(out, value)
                    }
                    out.append('}')
                }
                is List<*> -> {
                    out.append('[')
                    v.forEachIndexed { i, value ->
                        if (i > 0) out.append(',')
                        writeValue(out, value)
                    }
                    out.append(']')
                }
                else -> error("cannot write ${v::class.simpleName}")
            }
        }

        private fun writeString(out: StringBuilder, s: String) {
            out.append('"')
            for (c in s) {
                when {
                    c == '"' -> out.append("\\\"")
                    c == '\\' -> out.append("\\\\")
                    c == '\n' -> out.append("\\n")
                    c == '\r' -> out.append("\\r")
                    c == '\t' -> out.append("\\t")
                    c == '\b' -> out.append("\\b")
                    c == '\u000C' -> out.append("\\f")
                    c < ' ' -> out.append("\\u%04x".format(c.code))
                    else -> out.append(c)
                }
            }
            out.append('"')
        }
    }
}

/** Writer rules (the reader's rules, so the reader accepts what is written): the text cut to [max] units without splitting a character, then "?" or null when nothing shows. */
private fun fileText(raw: String, max: Int): String? {
    val s = safeText(raw)
    val cut = if (s.length <= max) s else s.substring(0, if (s[max - 1].isHighSurrogate()) max - 1 else max)
    return cut.takeIf { ListFile.showsSomething(it) }
}

/** A list, cleaned the way the writer writes it: names "?" when blank, long ones cut, numbers limited to [ListFile.MAX_NUMBER]. */
fun ListData.clean(): ListData = ListData(
    name = fileText(name, ListFile.MAX_NAME) ?: "?",
    categories = categories.map { c ->
        CategoryData(
            name = fileText(c.name, ListFile.MAX_NAME) ?: "?",
            items = c.items.map { i ->
                ItemData(
                    name = fileText(i.name, ListFile.MAX_NAME) ?: "?",
                    unit = i.unit?.let { fileText(it, ListFile.MAX_UNIT) },
                    toBuy = i.toBuy,
                    buyNumber = i.buyNumber?.coerceIn(-ListFile.MAX_NUMBER, ListFile.MAX_NUMBER),
                    stock = i.stock.coerceIn(-ListFile.MAX_NUMBER, ListFile.MAX_NUMBER),
                )
            },
        )
    },
)

/** The file as the writer writes it. [ListFile.encode] and [ListFile.readsBack] use it. */
fun ListFile.clean(): ListFile = when (this) {
    is ListFile.One -> ListFile.One(list.clean())
    is ListFile.Template -> ListFile.Template(names.map { fileText(it, ListFile.MAX_NAME) ?: "?" })
    is ListFile.Backup -> ListFile.Backup(
        template.map { fileText(it, ListFile.MAX_NAME) ?: "?" },
        lists.map { it.clean() },
    )
}

sealed interface ReadResult {
    data class Ok(val file: ListFile) : ReadResult
    data class Refused(val problem: ListFile.Problem) : ReadResult
}

private class Refuse(val problem: ListFile.Problem) : RuntimeException() {
    override fun fillInStackTrace(): Throwable = this
}

/** A JSON integer token (no fraction, no exponent). Other numbers are kept as [JsonFloat] and refused by the schema. */
private class JsonInt(val value: Long)

private class JsonFloat

private object JsonNull

/**
 * Strict JSON (RFC 8259): one value, only space, tab, CR and LF as white space, no duplicate keys, no lone
 * surrogate escapes, no raw control characters in strings, nesting at most [MAX_DEPTH].
 */
private class JsonParser(private val s: String) {
    private var i = 0

    fun document(): Any? {
        skipSpace()
        val v = value(0)
        skipSpace()
        if (i != s.length) fail()
        return v
    }

    private fun value(depth: Int): Any? {
        if (depth > MAX_DEPTH || i >= s.length) fail()
        return when (s[i]) {
            '{' -> obj(depth + 1)
            '[' -> arr(depth + 1)
            '"' -> str()
            't' -> literal("true", true)
            'f' -> literal("false", false)
            'n' -> literal("null", JsonNull)
            else -> num()
        }
    }

    private fun obj(depth: Int): Map<String, Any?> {
        i++
        val map = LinkedHashMap<String, Any?>()
        skipSpace()
        if (peek() == '}') {
            i++
            return map
        }
        while (true) {
            skipSpace()
            if (peek() != '"') fail()
            val key = str()
            skipSpace()
            if (peek() != ':') fail()
            i++
            skipSpace()
            if (map.containsKey(key)) fail()
            map[key] = value(depth)
            skipSpace()
            when (peek()) {
                ',' -> i++
                '}' -> {
                    i++
                    return map
                }
                else -> fail()
            }
        }
    }

    private fun arr(depth: Int): List<Any?> {
        i++
        val list = ArrayList<Any?>()
        skipSpace()
        if (peek() == ']') {
            i++
            return list
        }
        while (true) {
            skipSpace()
            list.add(value(depth))
            skipSpace()
            when (peek()) {
                ',' -> i++
                ']' -> {
                    i++
                    return list
                }
                else -> fail()
            }
        }
    }

    private fun str(): String {
        i++
        val out = StringBuilder()
        while (true) {
            if (i >= s.length) fail()
            val c = s[i]
            when {
                c == '"' -> {
                    i++
                    return out.toString()
                }
                c < ' ' -> fail()
                c == '\\' -> {
                    i++
                    if (i >= s.length) fail()
                    when (s[i]) {
                        '"' -> out.append('"')
                        '\\' -> out.append('\\')
                        '/' -> out.append('/')
                        'b' -> out.append('\b')
                        'f' -> out.append('\u000C')
                        'n' -> out.append('\n')
                        'r' -> out.append('\r')
                        't' -> out.append('\t')
                        'u' -> {
                            val unit = hex4(i + 1)
                            i += 4
                            when {
                                unit in 0xD800..0xDBFF -> {
                                    if (i + 2 >= s.length || s[i + 1] != '\\' || s[i + 2] != 'u') fail()
                                    val low = hex4(i + 3)
                                    if (low !in 0xDC00..0xDFFF) fail()
                                    i += 6
                                    out.append(unit.toChar()).append(low.toChar())
                                }
                                unit in 0xDC00..0xDFFF -> fail()
                                else -> out.append(unit.toChar())
                            }
                        }
                        else -> fail()
                    }
                    i++
                }
                else -> {
                    out.append(c)
                    i++
                }
            }
        }
    }

    private fun hex4(from: Int): Int {
        if (from + 4 > s.length) fail()
        var n = 0
        for (k in from until from + 4) {
            val d = Character.digit(s[k], 16)
            if (d < 0 || s[k].code > 127) fail()
            n = n * 16 + d
        }
        return n
    }

    private fun num(): Any {
        val start = i
        if (peek() == '-') i++
        if (peek() == '0') {
            i++
        } else if (peek() in '1'..'9') {
            while (peek() in '0'..'9') i++
        } else {
            fail()
        }
        var integer = true
        if (peek() == '.') {
            integer = false
            i++
            if (peek() !in '0'..'9') fail()
            while (peek() in '0'..'9') i++
        }
        if (peek() == 'e' || peek() == 'E') {
            integer = false
            i++
            if (peek() == '+' || peek() == '-') i++
            if (peek() !in '0'..'9') fail()
            while (peek() in '0'..'9') i++
        }
        if (!integer) return JsonFloat()
        return JsonInt(s.substring(start, i).toLongOrNull() ?: return JsonFloat())
    }

    private fun literal(word: String, v: Any): Any {
        if (!s.startsWith(word, i)) fail()
        i += word.length
        return v
    }

    private fun skipSpace() {
        while (i < s.length && (s[i] == ' ' || s[i] == '\t' || s[i] == '\n' || s[i] == '\r')) i++
    }

    /** The next character, or NUL at the end (never a valid token). */
    private fun peek(): Char = if (i < s.length) s[i] else '\u0000'

    private fun fail(): Nothing = throw Refuse(ListFile.Problem.NOT_JSON)

    private companion object {
        const val MAX_DEPTH = 8
    }
}
