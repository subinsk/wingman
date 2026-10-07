package com.wingman.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LeadTimesTest {

    @Test
    fun `defaults follow the spec`() {
        assertEquals(24 * 60, defaultLeadMinutes(TaskKind.EXPIRY, Category.GROCERY))
        assertEquals(3 * 24 * 60, defaultLeadMinutes(TaskKind.BILL, Category.BILLS))
        assertEquals(30 * 24 * 60, defaultLeadMinutes(TaskKind.TASK, Category.DOCUMENTS))
        assertEquals(0, defaultLeadMinutes(TaskKind.TASK, Category.PERSONAL))
    }

    @Test
    fun `documents category wins over kind`() {
        assertEquals(30 * 24 * 60, defaultLeadMinutes(TaskKind.BILL, Category.DOCUMENTS))
    }

    @Test
    fun `lead descriptions`() {
        assertEquals("At due time", describeLead(0))
        assertEquals("1 hour before", describeLead(60))
        assertEquals("2 hours before", describeLead(120))
        assertEquals("1 day before", describeLead(24 * 60))
        assertEquals("3 days before", describeLead(3 * 24 * 60))
        assertEquals("1 week before", describeLead(7 * 24 * 60))
        assertEquals("2 weeks before", describeLead(14 * 24 * 60))
        assertEquals("30 days before", describeLead(30 * 24 * 60))
        assertEquals("45 minutes before", describeLead(45))
    }

    @Test
    fun `every default is one of the form's options`() {
        TaskKind.entries.forEach { kind ->
            Category.entries.forEach { category ->
                assertTrue(defaultLeadMinutes(kind, category) in LEAD_OPTIONS)
            }
        }
        assertEquals(listOf(0, 60, 1440, 2880, 4320, 10080, 43200), LEAD_OPTIONS)
    }
}
