package com.poppinzhang.natsuko.processing

internal object LabeledSensitiveFields {
    // OCR may put a word space between any two printed label characters.
    private fun labels(vararg labels: String) = labels.joinToString("|") { label ->
        label.split(' ').joinToString(" +") { word -> word.toCharArray().joinToString(" *") }
    }

    private val names = labels(
        "收件人姓名", "收货人姓名", "收貨人姓名", "收件人", "收货人", "收貨人", "联系人", "聯絡人", "聯繫人", "姓名",
        "recipient name", "recipient", "full name", "contact name", "addressee",
    )
    private val addresses = labels(
        "收件地址", "收货地址", "收貨地址", "送货地址", "送貨地址", "配送地址", "家庭住址", "家庭地址", "居住地址",
        "住宅地址", "详细地址", "詳細地址", "住址", "地址",
        "shipping address", "delivery address", "residential address", "home address", "mailing address", "address",
    )
    private val codes = labels(
        "短信验证码", "簡訊驗證碼", "验证码", "驗證碼", "动态码", "動態碼",
        "verification code", "confirmation code", "one-time code", "one time code", "one-time password", "OTP code", "OTP",
    )
    private val otherFields = labels(
        "联系电话", "聯絡電話", "电话", "電話", "手机", "手機", "邮编", "郵編", "备注", "備註",
        "订单号", "訂單號", "运单号", "運單號", "phone", "tel", "email address", "email", "order number", "tracking number",
    )
    private val field = Regex(
        """(?:(?<name>$names)|(?<address>$addresses)|(?<code>$codes))(?: *: *| +|$)|(?:$otherFields) *: *""",
        RegexOption.IGNORE_CASE,
    )
    private val cells = Regex("""[^;|。\r\n]+""")
    private val unknownField = Regex("""(?:, *|(?<! ) {2,})(?:\p{L}{1,16} +){0,2}\p{L}{1,24} *:|(?<! ) +\p{L}{1,24} *:""")
    private val name = Regex(
        """\p{sc=Han}(?: *(?:[·・] *)?\p{sc=Han}){1,7}|\p{Lu}[\p{L}\p{M}'’-]*(?: +\p{Lu}[\p{L}\p{M}'’-]*){0,3}""",
    )
    // Order summaries often print a phone number immediately after the recipient's name.
    private val followingNumber = Regex(""" *(?:[+(] *)?[0-9]{2}""")
    private val addressPart = Regex(
        """[街路巷弄號号樓楼室村鄉乡鎮镇區区縣县]|\b(?:street|st|road|rd|avenue|ave|lane|ln|drive|dr|boulevard|blvd|court|ct|way|box)\b""",
        RegexOption.IGNORE_CASE,
    )
    private val code = Regex("""[A-Z0-9](?: *[A-Z0-9]){3,7}""")
    private val placeholder = Regex(
        """[请請].*|未填写|未填寫|待填写|待填寫|未提供|暂无|暫無|pending|required|not provided|enter(?: .*)?""",
        RegexOption.IGNORE_CASE,
    )

    /** The returned inclusive UTF-16 offsets refer to the OCR line as received. */
    fun ranges(line: String): List<IntRange> = buildList {
        val text = buildString(line.length) {
            for (ch in line) append(
                when {
                    ch in '！'..'～' -> (ch.code - 0xfee0).toChar()
                    ch.isWhitespace() && ch != '\r' && ch != '\n' -> ' '
                    else -> ch
                },
            )
        }
        for (cell in cells.findAll(text)) {
            val content = cell.value
            var previous: MatchResult? = null
            for (header in field.findAll(content)) {
                val start = header.range.first
                var before = start - 1
                while (before >= 0 && content[before] == ' ') before--
                if (previous == null && before >= 0 && content[before] != ',') continue
                if (start > 0 && content[start].code < 128 &&
                    content[start - 1].isLetterOrDigit()) continue
                previous?.let { valueRange(content, it, start, cell.range.first) }?.let(::add)
                previous = header
            }
            previous?.let { valueRange(content, it, content.length, cell.range.first) }?.let(::add)
        }
    }

    private fun valueRange(content: String, header: MatchResult, end: Int, offset: Int): IntRange? {
        val start = header.range.last + 1
        val fieldValue = content.substring(start, end)
        val isAddress = header.groups["address"] != null
        val stop = unknownField.find(fieldValue)?.range?.first ?: fieldValue.length
        val span = fieldValue.take(stop)
        val value = (if (isAddress) span else span.substringBefore(',').trimEnd(' ', '.')).trimEnd(' ', ',')
        if (value.length !in 1..160 || ':' in value || placeholder.matches(value)) return null
        if (header.groups["name"] != null) {
            val match = name.matchAt(value, 0) ?: return null
            val length = match.value.length
            if (length > 64 || (length < value.length && !followingNumber.matchesAt(value, length))) return null
            return offset + start until offset + start + length
        }
        val valid = when {
            isAddress -> value.length >= 4 && addressPart.containsMatchIn(value) &&
                (value.any { it.isDigit() } || value.any { it.code in 0x3400..0x9fff })
            header.groups["code"] != null -> code.matches(value) && value.any { it in '0'..'9' }
            else -> false
        }
        return if (valid) offset + start until offset + start + value.length else null
    }
}
