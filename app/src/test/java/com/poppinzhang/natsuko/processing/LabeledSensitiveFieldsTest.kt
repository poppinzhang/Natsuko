package com.poppinzhang.natsuko.processing

import org.junit.Assert.assertEquals
import org.junit.Test

class LabeledSensitiveFieldsTest {
    @Test
    fun retainsOriginalOffsetsAcrossOcrSpacesFullwidthCharactersAndSupplementaryCharacters() {
        assertValues("📦｜收 件 人 姓 名　：　𠮷 小 明　； 驗 證 碼 ： ０ ５ ９ ２", "𠮷 小 明", "０ ５ ９ ２")
        assertValues("F u l l   N a m e:  Anne-Marie O’Neill", "Anne-Marie O’Neill")
    }

    @Test
    fun separatesChineseFieldsAndStopsAtPhoneNumbersOrNotes() {
        assertValues("收 货 人 张 三 收货地址：上海市浦东新区世纪大道100号 电话：13800138000",
            "张 三", "上海市浦东新区世纪大道100号")
        assertValues("收件人：陳美玲收件地址：臺北市中山區南京東路一段12號，備註：管理室代收",
            "陳美玲", "臺北市中山區南京東路一段12號")
        assertValues("订单号：001  收件人：王明", "王明")
        assertValues("姓名：　地址：　验证码：")
        assertValues("姓名：　收件地址")
    }

    @Test
    fun keepsEnglishAddressComponentsAndRecognizesOnlyShortCompleteCodes() {
        assertValues("Recipient: John Smith, Shipping Address: 42 Elm St, Apt 3, Boston | OTP: A9B2K4",
            "John Smith", "42 Elm St, Apt 3, Boston", "A9B2K4")
        assertValues("Verification code 0000", "0000")
        assertValues("OTP: 7654.", "7654")
        assertValues("短信验证码：12345678，五分钟内有效", "12345678")
        assertValues("OTP: 123; OTP: 123456789; OTP: 12345678Z; OTP: PENDING; OTP: 1234-56")
    }

    @Test
    fun ignoresUnlabeledValuesAmbiguousLabelsAndInstructions() {
        listOf(
            "", "　", "王小明 | ４２１０", "42 Elm Street, Boston", "项目名称：测试", "Name: Camera",
            "Filename: Portrait", "IP address: 192.0.2.1", "Email address: person@example.org",
            "请填写收货地址", "请勿向他人提供验证码：123456", "Please enter the full name: Jane Doe",
            "Recipient should sign here", "Verification code is required", "姓名：请输入姓名",
            "Shipping address: pending", "Full name: 12345", "收件人：　； 验证码：　", "姓名：未填写",
            "Full Name: Enter Full Name", "Full name: Not Provided", "OTP:\n1234",
            "姓名：" + "王".repeat(9), "地址：上海市中山路" + "1".repeat(180),
        ).forEach { assertValues(it) }
    }

    @Test
    fun namesRemainVisibleToTheMatcherBesidePhoneNumbers() {
        assertValues("收件人：李芳 13812345678", "李芳")
        assertValues("收货人：张三 138****1234", "张三")
        assertValues("Recipient: John Smith 2125550123", "John Smith")
    }

    @Test
    fun stopsBeforeUnrelatedLabeledFieldsAndHardSeparators() {
        assertValues("Full name: Alice Brown Status: active | Home address: 15 Birch Lane; unpaid",
            "Alice Brown", "15 Birch Lane")
        assertValues("收件人：李芳，已签收。驗證碼：387510", "李芳", "387510")
        assertValues("Address: 10 River Rd, Apt 12, Payment status: paid", "10 River Rd, Apt 12")
    }

    private fun assertValues(line: String, vararg values: String) {
        var from = 0
        val expected = values.map { value ->
            val start = line.indexOf(value, from)
            require(start >= 0)
            from = start + value.length
            start until from
        }
        assertEquals(line, expected, LabeledSensitiveFields.ranges(line))
    }
}
