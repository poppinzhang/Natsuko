package com.poppinzhang.natsuko.processing

import java.time.DateTimeException
import java.time.LocalDate

/** All ranges refer to the original OCR line, including punctuation and inter-word spaces. */
internal object SensitiveTextMatcher {
    private const val ATOM = "[a-zA-Z0-9_%+'-]++"
    private const val LABEL = "[a-zA-Z0-9](?:[a-zA-Z0-9-]{0,61}[a-zA-Z0-9])?"
    private val email = Regex(
        """(?<![a-zA-Z0-9_%+.'@-])$ATOM(?: *\. *$ATOM)* *@ *$LABEL(?: *\. *$LABEL)* *\. *[a-zA-Z]{2,63}(?![a-zA-Z0-9_@-])""",
    )
    private val number = Regex("""[+(0-9][0-9 ().-]*[0-9Xx]""")
    private val numericSeparators = Regex("""[ ().-]""")
    private val mobileChina = Regex("""(?:86)?1[3-9][0-9]{9}""")
    private val phoneLabel = Regex(
        """(?:\b(?:phone(?: number)?|mobile|tel(?:ephone)?)|电话|電話|手机|手機) *:? *$""",
        RegexOption.IGNORE_CASE,
    )
    private val dottedQuad = Regex("""(?:[0-9]{1,3} *\. *){3}[0-9]{1,3}""")
    private val northAmerica = Regex("""1?[2-9][0-9]{2}[2-9][0-9]{6}""")
    private val eastAsiaMobile = Regex("""0(?:[789]0|10)[0-9]{8}""")
    private val chinaLandline = Regex("""0[1-9][0-9]{1,2}[- ][0-9]{7,8}""")
    private val idFormat = Regex("""[1-9][0-9]{16}[0-9X]""")
    private val provinces = setOf(
        "11", "12", "13", "14", "15", "21", "22", "23", "31", "32", "33", "34", "35",
        "36", "37", "41", "42", "43", "44", "45", "46", "50", "51", "52", "53", "54",
        "61", "62", "63", "64", "65", "71", "81", "82",
    )
    private val idWeights = intArrayOf(7, 9, 10, 5, 8, 4, 2, 1, 6, 3, 7, 9, 10, 5, 8, 4, 2)

    fun ranges(line: String): List<IntRange> {
        val text = buildString(line.length) {
            for (ch in line) append(
                when {
                    ch in '！'..'～' -> (ch.code - 0xfee0).toChar()
                    ch in "‐‑‒–—−" -> '-'
                    ch.isWhitespace() -> ' '
                    else -> ch
                },
            )
        }
        val emails = email.findAll(text).map { it.range }.toList()
        val matches = emails.toMutableList()
        for (run in number.findAll(text)) {
            val prefix = text.substring(maxOf(0, run.range.first - 24), run.range.first)
            for (range in numberRanges(run.value, run.range.first, phoneLabel.containsMatchIn(prefix))) {
                if (text.getOrNull(range.first - 1).isIdentifierChar() || text.getOrNull(range.last + 1).isIdentifierChar()) continue
                if (emails.none { it.first <= range.last && it.last >= range.first }) matches += range
            }
        }
        matches += LabeledSensitiveFields.ranges(line)
        return matches.distinct().sortedBy { it.first }
    }

    // OCR inserts spaces inside identifiers and between adjacent fields. Try the longest
    // complete identifier at each token boundary, then continue past dates or other numbers.
    private fun numberRanges(run: String, offset: Int, labeledPhone: Boolean): List<IntRange> = buildList {
        var start = 0
        while (start < run.length) {
            val end = (minOf(start + 40, run.length) downTo start + 8).firstOrNull { end ->
                (end == run.length || run[end] == ' ') && run[end - 1] != ' ' &&
                    isSensitiveNumber(run.substring(start, end), labeledPhone && start == 0)
            }
            if (end != null) {
                add(offset + start until offset + end)
                start = end
            } else {
                while (start < run.length && run[start] != ' ') start++
            }
            while (start < run.length && run[start] == ' ') start++
        }
    }

    private fun isSensitiveNumber(value: String, labeledPhone: Boolean): Boolean {
        if (dottedQuad.matches(value)) return false
        val compact = value.replace(numericSeparators, "").uppercase()
        if (compact.startsWith('+')) {
            val digits = compact.substring(1)
            return digits.length in 8..15 && digits.first() in '1'..'9' &&
                digits.all { it in '0'..'9' } && digits.any { it != digits.first() }
        }
        if (validCitizenId(compact)) return true
        if (compact.isEmpty() || !compact.all { it in '0'..'9' } || compact.all { it == compact.first() }) return false
        return mobileChina.matches(compact) || eastAsiaMobile.matches(compact) ||
            chinaLandline.matches(value) ||
            (northAmerica.matches(compact) && (labeledPhone || value.any { it in "().- " } || compact.startsWith('1'))) ||
            validPaymentCard(compact)
    }

    private fun validCitizenId(value: String): Boolean {
        if (!idFormat.matches(value) || value.take(2) !in provinces || value.substring(14, 17) == "000") return false
        val year = value.substring(6, 10).toInt()
        if (year !in 1800..2099) return false
        try {
            LocalDate.of(year, value.substring(10, 12).toInt(), value.substring(12, 14).toInt())
        } catch (_: DateTimeException) {
            return false
        }
        val sum = idWeights.indices.sumOf { value[it].digitToInt() * idWeights[it] }
        return value.last() == "10X98765432"[sum % 11]
    }

    private fun validPaymentCard(digits: String): Boolean {
        if (digits.length !in 13..19) return false
        val prefix = digits.take(4).toInt()
        val supported = when {
            digits.startsWith('4') -> digits.length in setOf(13, 16, 19)
            prefix in 5100..5599 || prefix in 2221..2720 -> digits.length == 16
            prefix in 3400..3499 || prefix in 3700..3799 -> digits.length == 15
            prefix in 6200..6299 || prefix == 6011 || prefix in 6440..6599 || prefix in 3528..3589 ->
                digits.length in 16..19
            else -> false
        }
        if (!supported) return false
        var sum = 0
        for ((index, char) in digits.reversed().withIndex()) {
            val doubled = char.digitToInt() * if (index % 2 == 1) 2 else 1
            sum += if (doubled > 9) doubled - 9 else doubled
        }
        return sum % 10 == 0
    }

    private fun Char?.isIdentifierChar(): Boolean =
        this != null && (this in 'a'..'z' || this in 'A'..'Z' || this in '0'..'9' || this == '_')
}
