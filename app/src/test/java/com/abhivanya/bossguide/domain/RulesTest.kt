package com.abhivanya.bossguide.domain

import com.abhivanya.bossguide.work.Schedule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class RulesTest {
    private val now = 1_800_000_000_000L
    private fun job(id: String = "a", block: Job.() -> Job = { this }) = Job(id = id, sheetKey = "k", company = "Acme", role = "Dev", emailsRaw = "hr@acme.com").block()
    private val apply = listOf("Not Applied")

    // ---- send guard: never the same email twice ----

    @Test fun applyAllowedForFreshJob() {
        assertNull(sendBlock(SendKind.APPLY, job(), apply, 2, now, false, emptyList()))
    }

    @Test fun applyBlockedOnceApplied() {
        assertNotNull(sendBlock(SendKind.APPLY, job { copy(appliedAt = now - 1000) }, apply, 2, now, false, emptyList()))
    }

    @Test fun applyBlockedWhenTwinRowApplied() {
        val twin = job("b") { copy(appliedAt = now - 1000) }
        assertNotNull(sendBlock(SendKind.APPLY, job(), apply, 2, now, false, listOf(twin)))
    }

    @Test fun unfinishedSendNeedsExplicitRetry() {
        val stuck = job { copy(sendingAt = now - SENDING_WINDOW_MS - 1) }
        assertNotNull(sendBlock(SendKind.APPLY, stuck, apply, 2, now, false, emptyList()))
        assertNull(sendBlock(SendKind.APPLY, stuck, apply, 2, now, true, emptyList()))
    }

    @Test fun sendInProgressBlocksEvenWithRetry() {
        assertNotNull(sendBlock(SendKind.APPLY, job { copy(sendingAt = now - 1000) }, apply, 2, now, true, emptyList()))
    }

    @Test fun followUpLimitAndGap() {
        assertNotNull(sendBlock(SendKind.FOLLOW_UP, job { copy(followUpCount = 2) }, apply, 2, now, false, emptyList()))
        assertNotNull(sendBlock(SendKind.FOLLOW_UP, job { copy(lastEmailAt = now - 1000) }, apply, 2, now, false, emptyList()))
        assertNull(sendBlock(SendKind.FOLLOW_UP, job { copy(lastEmailAt = now - FOLLOW_GAP_MS - 1) }, apply, 2, now, false, emptyList()))
    }

    // ---- follow-up gate ----

    @Test fun followUpOpensAfterWait() {
        val config = AppConfig()
        val applied = job { copy(status = "Applied", appliedAt = now - 10L * 86_400_000) }
        assertTrue(followGateFor(applied, config, now).ready)
        val recent = job { copy(status = "Applied", appliedAt = now - 86_400_000) }
        val gate = followGateFor(recent, config, now)
        assertFalse(gate.ready)
        assertTrue(gate.quiet)
    }

    @Test fun noFollowUpAfterReply() {
        val replied = job { copy(status = "Interview", appliedAt = now - 10L * 86_400_000) }
        assertFalse(followGateFor(replied, AppConfig(), now).ready)
    }

    // ---- identity ----

    @Test fun jobUrlDropsTrackingAndWww() {
        assertEquals("acme.com/jobs/1", normalizeJobUrl("https://www.acme.com/jobs/1/?utm_source=x&ref=y"))
        assertEquals("acme.com/jobs/1?id=2", normalizeJobUrl("acme.com/jobs/1?id=2&utm_medium=z"))
    }

    @Test fun samePostingByLinkOrName() {
        assertTrue(samePosting(job { copy(applyLink = "acme.com/j/1") }, job("b") { copy(applyLink = "https://www.acme.com/j/1?utm_x=1") }))
        assertTrue(samePosting(job(), job("b") { copy(company = " acme ", role = "dev") }))
        assertFalse(samePosting(job { copy(applyLink = "acme.com/j/1") }, job("b")))
    }

    // ---- letters ----

    @Test fun greetingRules() {
        assertEquals("Sir/Ma'am", greetingName("", "a@x.com, b@x.com"))
        assertEquals("HR Team", greetingName("", "hr@acme.com"))
        assertEquals("Priya", greetingName("Priya", "priya@acme.com"))
    }

    @Test fun templateFallbackAndPolish() {
        assertEquals("Hi Sir/Ma'am, I want the Dev role.", renderTemplate("Hi {{contactName|Sir/Ma'am}}, I want the {{role}} role at {{company}}.", mapOf("role" to "Dev")))
    }

    @Test fun emailsParsed() {
        assertEquals(listOf("ada@x.com", "jobs@x.com"), parseEmails("Ada <Ada@x.com>; jobs@x.com, not-an-email, ada@x.com"))
    }

    // ---- filters ----

    @Test fun salaryUnits() {
        assertEquals(SalarySpan(1_200_000.0, 1_800_000.0), parseSalary("12-18 LPA"))
        assertEquals(SalarySpan(12_000_000.0, 12_000_000.0), parseSalary("1.2 Cr"))
        assertEquals(SalarySpan(null, null), parseSalary("Not disclosed"))
    }

    @Test fun filtersHoldOutOfRange() {
        val filters = FilterConfig(enabled = true, locations = listOf("Remote"), salaryMin = 1_000_000.0)
        assertTrue(sendDecision("Bengaluru", mapOf("work_mode" to "Remote", "salary" to "15 LPA"), filters).ok)
        assertFalse(sendDecision("Pune", mapOf("salary" to "15 LPA"), filters).ok)
        assertFalse(sendDecision("Remote", mapOf("salary" to "5 LPA"), filters).ok)
    }

    // ---- sheet ----

    @Test fun columnLetters() {
        assertEquals("A", columnLetter(0))
        assertEquals("Z", columnLetter(25))
        assertEquals("AA", columnLetter(26))
        assertEquals("BA", columnLetter(52))
    }

    @Test fun spreadsheetIdFromLink() {
        assertEquals("1AbC-d_9", normalizeSpreadsheetId("https://docs.google.com/spreadsheets/d/1AbC-d_9/edit#gid=0"))
        assertEquals("plainId", normalizeSpreadsheetId(" plainId "))
    }

    // ---- config: the web desk's settings JSON reads as is ----

    @Test fun parsesWebDeskSettings() {
        val config = AppConfig.parse(
            """{"sheet":{"spreadsheetId":"abc","sheetName":"Leads","headerRow":2},"email":{"transport":"smtp","host":"smtp.x.com","port":587,"secure":false,"user":"u"},"unknownField":1}""",
        )
        assertEquals("abc", config.sheet.spreadsheetId)
        assertEquals(2, config.sheet.headerRow)
        assertEquals(Transport.SMTP, config.email.transport)
        assertEquals(DEFAULT_STATUSES, config.statuses.options)
        assertEquals(config, AppConfig.parse(config.encode()))
    }

    // ---- schedule ----

    private fun at(hour: Int, minute: Int): Long =
        ZonedDateTime.of(2026, 12, 14, hour, minute, 0, 0, ZoneId.of("Asia/Kolkata")).toInstant().toEpochMilli() // a Monday

    @Test fun dueSlotRules() {
        val s = ScheduleConfig(enabled = true, days = listOf(1), hour = 9, minute = 0, catchUp = false)
        assertNull(Schedule.dueSlot(s, at(8, 59)))
        assertEquals("2026-12-14-9-0", Schedule.dueSlot(s, at(9, 5)))
        assertNull(Schedule.dueSlot(s, at(12, 0)))
        assertNotNull(Schedule.dueSlot(s.copy(catchUp = true), at(12, 0)))
        assertNull(Schedule.dueSlot(s.copy(lastRunSlot = "2026-12-14-9-0"), at(9, 5)))
        assertNull(Schedule.dueSlot(s.copy(days = listOf(2)), at(9, 5)))
    }

    // ---- shared posts ----

    @Test fun guessesFromPost() {
        val g = guessFromPost("", "We're hiring! Frontend Developer at Acme Corp\nLocation: Bengaluru\nSend your CV to careers@acme.io\nhttps://acme.io/jobs/42")
        assertEquals("careers@acme.io", g.emails)
        assertEquals("https://acme.io/jobs/42", g.applyLink)
        assertTrue(g.role.contains("Frontend Developer"))
    }
}
