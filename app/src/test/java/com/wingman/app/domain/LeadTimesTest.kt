package com.wingman.app.domain

import org.junit.Assert.assertEquals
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
}
