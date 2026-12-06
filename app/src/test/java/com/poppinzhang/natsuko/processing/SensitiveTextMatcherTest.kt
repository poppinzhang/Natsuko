package com.poppinzhang.natsuko.processing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SensitiveTextMatcherTest {
    private fun matches(line: String, vararg expected: String) = assertEquals(
        expected.toList(), SensitiveTextMatcher.ranges(line).map { line.substring(it) },
    )

    @Test
    fun emailAndPhoneRangesPreserveOriginalOcrOffsets() {
        matches("邮箱：alice.smith+tag ＠ example . org，电话：＋８６ １３８１２３４５６７８。",
            "alice.smith+tag ＠ example . org", "＋８６ １３８１２３４５６７８")
        matches("Call (212) 555-0123 or +44 20 7946 0958.", "(212) 555-0123", "+44 20 7946 0958")
        matches("手机 138 1234 5678", "138 1234 5678")
        matches("Telephone: 2125550123", "2125550123")
        matches("座机 010-55551234", "010-55551234")
        matches("Mobile 090-1234-5678", "090-1234-5678")
        matches("移动 13812345678 13912345678", "13812345678", "13912345678")
        matches("Next 123-45, or 2125550123 at 12:35. Order AB13812345678ZY.")
    }

    @Test
    fun neighboringTimesDatesAndOtherNumbersDoNotHideSensitiveValues() {
        for (line in listOf("12:30 13812345678", "13812345678 10:42", "2024-05-06 13812345678",
            "幸福小区3栋2单元301 13812345678", "1. 13812345678")) {
            matches(line, "13812345678")
        }
        matches("4111 1111 1111 1111 12/27", "4111 1111 1111 1111")
        matches("4111 1111 1111 1111 123", "4111 1111 1111 1111")
        matches("Tel (212) 555-0123 x 12", "(212) 555-0123")
        matches("12:30 11010519491231002X", "11010519491231002X")
    }

    @Test
    fun mainlandCitizenIdRequiresChecksumRegionDateAndSequence() {
        matches("身份证：110105 19491231 002x", "110105 19491231 002x")
        val weights = listOf(7, 9, 10, 5, 8, 4, 2, 1, 6, 3, 7, 9, 10, 5, 8, 4, 2)
        fun withChecksum(first17: String) = first17 + "10X98765432"[first17.indices.sumOf {
            first17[it].digitToInt() * weights[it]
        } % 11]
        matches("ID 110105194912310021")
        matches(withChecksum("11010520230229002"))
        matches(withChecksum("99010519491231002"))
        matches(withChecksum("11010519491231000"))
        matches("身份证 " + withChecksum("11010520240229002"), withChecksum("11010520240229002"))
    }

    @Test
    fun paymentNetworksRequirePrefixLengthAndLuhn() {
        for (example in listOf("4111 1111 1111 1111", "5555-5555-5555-4444", "3782 822463 10005",
            "6011111111111117", "3530111333300000", "6200000000000005")) {
            matches("Card: $example.", example)
        }
        matches("Card: 4111 1111 1111 1112")
        matches("Ref: 0000 0000 0000 0000")
        matches("Ref: 9111111111111110")
        matches("Order: A4111111111111111B")
        matches("2025-02-01, 192.168.10.255, 123456, user@localhost")
    }

    @Test
    fun OCRFragmentationAndEmailBoundaries() {
        matches("电话 1 3 8 1 2 3 4 5 6 7 8", "1 3 8 1 2 3 4 5 6 7 8")
        matches("Send to a . b @ research . example . com, thanks", "a . b @ research . example . com")
        matches("13812345678@example.org", "13812345678@example.org")
        matches("Invalid: id@-example.org, a..b@nowhere, b@.com")
        matches("收件人：李芳，电话：13812345678", "李芳", "13812345678")
        matches("Total 10.99, tracking 20251206120000")
    }

    @Test
    fun emailListMarkersAndFieldLabelsStayOutsideTheAddress() {
        matches("•team@example.org", "team@example.org")
        matches("*team@example.org*", "team@example.org")
        matches("Email address ****23@example.org", "****23@example.org")
        matches("Email ****23@example.org", "****23@example.org")
        matches("Send ****42@example.org", "****42@example.org")
        matches("To *team@example.org", "team@example.org")
        matches("to a*b@example.org", "a*b@example.org")
    }

    @Test
    fun maskedContactsIncludeBothEndsAndKeepOriginalOffsets() {
        matches("邮箱：sky ＊ ＊ ＊ ０２ ＠ sample . example，更换", "sky ＊ ＊ ＊ ０２ ＠ sample . example")
        matches("Email: k•••@mail.example.org | Change", "k•••@mail.example.org")
        matches("手机号码：１３８＊＊＊＊＊＊０７ 更换", "１３８＊＊＊＊＊＊０７")
        matches("手机：+86 137 x x x x 0482 | Edit", "+86 137 x x x x 0482")
        matches("138******07 42", "138******07")
        matches("138****0123@example.org", "138****0123@example.org")
        matches("SN138****0123Z  099****0012  138***23  sku-138****1234")
        matches("Status: *** | ID: AB****1234 | Rating: **** | Host: example.org")
    }

    @Test
    fun isolatedLabeledCellToleratesOcrWordSplitsAndOneRemainingTailDigit() {
        assertTrue(SensitiveTextMatcher.isContactField("sk y *** 04 @ sa mple .org", phone = false))
        assertTrue(SensitiveTextMatcher.isContactField("150 ＊＊＊ ＊＊＊ ０", phone = true))
        assertFalse(SensitiveTextMatcher.isContactField("******", phone = true))
        assertFalse(SensitiveTextMatcher.isContactField("123456", phone = true))
        assertFalse(SensitiveTextMatcher.isContactField("12××4", phone = true))
        assertFalse(SensitiveTextMatcher.isContactField("155****1234Edit", phone = true))
        assertFalse(SensitiveTextMatcher.isContactField("sample.org", phone = false))
    }
}
