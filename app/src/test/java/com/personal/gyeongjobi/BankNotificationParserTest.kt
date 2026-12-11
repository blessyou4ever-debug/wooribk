package com.personal.gyeongjobi

import com.personal.gyeongjobi.data.FilterConfig
import com.personal.gyeongjobi.data.RecordStatus
import com.personal.gyeongjobi.parser.AdditionalBank
import com.personal.gyeongjobi.parser.BankNotificationParser
import com.personal.gyeongjobi.parser.ParseOutcome
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class BankNotificationParserTest {
    private val posted = Instant.parse("2026-12-11T15:01:02Z").toEpochMilli()
    private val allowed = FilterConfig(setOf(50_000L), emptySet())

    private fun parse(
        title: String = "송금 완료",
        body: String = "받는 분: 홍길동\n이체 금액: 50,000원",
        bank: AdditionalBank = AdditionalBank.KB,
        postedAtMillis: Long = posted
    ) = BankNotificationParser.parse(bank, title, body, postedAtMillis, allowed)

    @Test fun exactBankPackagesOnly() {
        assertEquals(AdditionalBank.KAKAO, AdditionalBank.fromPackage("com.kakaobank.channel"))
        assertEquals(AdditionalBank.KB, AdditionalBank.fromPackage("com.kbstar.kbbank"))
        assertEquals(AdditionalBank.SHINHAN, AdditionalBank.fromPackage("com.shinhan.sbanking"))
        assertEquals(AdditionalBank.KBANK, AdditionalBank.fromPackage("com.kbankwith.smartbank"))
        assertNull(AdditionalBank.fromPackage("com.kbstar.kbbank.fake"))
        assertNull(AdditionalBank.fromPackage("com.wooribank.smart.npib"))
        assertNull(AdditionalBank.fromPackage("viva.republica.toss"))
    }

    @Test fun explicitFieldsCreatePendingCandidateForEachBank() {
        AdditionalBank.entries.forEach { bank ->
            val row = (parse(bank = bank) as ParseOutcome.Matched).entity
            assertEquals(50_000L, row.amount)
            assertEquals("홍길동", row.recipientName)
            assertEquals(RecordStatus.PENDING, row.status)
            assertEquals("2026-12-12", row.transactionDate)
            assertEquals("00:01:02", row.transactionTime)
            assertTrue(row.rawDescription.startsWith(bank.displayName))
            assertEquals("수취 은행 미표기", row.bankName)
        }
    }

    @Test fun sentenceVariantAndRepeatedTitleAreHandled() {
        val text = "홍길동님께 50000원을 이체했어요."
        val row = (parse(title = text, body = text) as ParseOutcome.Matched).entity
        assertEquals(50_000L, row.amount)
    }

    @Test fun ambiguousUnsupportedAndIncomingAreNotSaved() {
        listOf(
            "받는 분: 홍길동\n이체 금액: 50,000원\n입금",
            "받는 분: 홍길동\n이체 금액: 50,000원\n이체 예약",
            "받는 분: 홍길동\n이체 금액: 50,000원\n송금 실패",
            "받는 분: 홍길동\n이체 금액: 50,000원\n카드 승인",
            "받는 분: 한빛병원\n이체 금액: 50,000원",
            "받는 분: 홍*동\n이체 금액: 50,000원",
            "받는 분: 홍길동\n받는 사람: 박가람\n이체 금액: 50,000원",
            "받는 분: 홍길동\n이체 금액: 50,000원\n출금 금액: 80,000원",
            "받는 분: 홍길동\n이체 금액: 5,00,00원",
            "받는 분: 홍길동\n이체 금액: 53,000원",
            "받는 분: 홍길동\n잔액: 50,000원",
            "출금 50,000원\n홍길동"
        ).forEach { assertTrue(parse(body = it) is ParseOutcome.Ignored) }
        assertTrue(parse(title = "입출금 안내") is ParseOutcome.Ignored)
        assertTrue(parse(postedAtMillis = -1) is ParseOutcome.Ignored)
    }

    @Test fun extraPushDetailsAreNotPersistedAndKeysStayBankScoped() {
        val body = "받는 분: 홍길동\n송금 금액: 50,000원\n계좌: 123-***\n잔액: 123,456원"
        val first = (parse(body = body) as ParseOutcome.Matched).entity
        val duplicate = (parse(body = body) as ParseOutcome.Matched).entity
        val differentBank = (parse(body = body, bank = AdditionalBank.KAKAO) as ParseOutcome.Matched).entity
        assertEquals(first.dedupKey, duplicate.dedupKey)
        assertNotEquals(first.dedupKey, differentBank.dedupKey)
        assertEquals("", first.rawNotificationText)
        assertEquals("", first.accountNumber)
        assertNull(first.balanceAfter)
    }
}
