package io.github.currencortex.music.data.support

import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class DonationChannelTest {
    private val input = DonationInput("6.60", " TX1234 ", "ok")

    @Test fun selectedMethodControlsImageAndSubmission() {
        val info = Json.decodeFromString<DonationInfo>("""{
            "profile":{"username":"demo"}, "noteMax":2, "txnMax":6,
            "recipients":[{"id":"a","name":"Alice","methods":[
                {"id":"wx","name":"WeChat","qrPath":"/donation/qr/a/wx"}]},
                {"id":"b","name":"Bob","methods":[
                {"id":"ali","name":"Alipay","qrPath":"/donation/qr/b/ali"}]}],
            "mine":{"items":[{"id":1,"amount_cents":660,"txn_id":"TX1234","created_at":1,
                "recipient_id":"b","payment_method":"ali"}],"count":1,"totalCents":660}
        }""")
        val channel = info.channels.last()
        assertNull(info.pathFor(null))
        assertNull(info.pathFor(channel.copy(method = info.channels.first().method)))
        assertEquals("/donation/qr/b/ali", info.pathFor(channel))
        assertEquals("Bob · Alipay", info.historyLabel(info.mine.items.single()))
        assertEquals("6.60", donationMoney(info.mine.totalCents))
        assertNull(input.validation(info))
        assertNotNull(input.copy(note = "abc").validation(info))
        assertNotNull(input.copy(transaction = "TX12345").validation(info))
        val body = input.payload(info, channel)
        assertEquals(JsonPrimitive("b"), body["recipientId"])
        assertEquals(JsonPrimitive("ali"), body["paymentMethod"])
        assertEquals(JsonPrimitive("TX1234"), body["txnId"])
        assertFalse(body.getValue("amount").jsonPrimitive.isString)
    }

    @Test fun legacyPayloadOmitsBothIds() {
        val info = Json.decodeFromString<DonationInfo>("""{"profile":{"username":"demo"},"qrPath":"/donation/qr"}""")
        assertEquals("/donation/qr", info.pathFor(null))
        assertEquals(setOf("amount", "txnId", "note"), input.payload(info, null).keys)
        assertNull(info.copy(recipients = emptyList()).pathFor(null))
        assertEquals("", info.historyLabel(DonationRecord(1, 100, null, "ADMIN-1", 1)))
    }

    @Test fun recognizesOnlySupportedSignatures() {
        assertEquals(DonationImage.PNG, DonationImage.detect(byteArrayOf(-119, 80, 78, 71, 13, 10, 26, 10)))
        assertEquals(DonationImage.JPEG, DonationImage.detect(byteArrayOf(-1, -40, -1)))
        assertNull(DonationImage.detect(byteArrayOf(-119, 80)))
    }
}
