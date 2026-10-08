package com.wingman.app.share

import com.wingman.app.ai.MAX_INPUT_CHARS
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SharedTextTest {

    private fun msg(text: String?, subject: String? = null) = sharedMessage(text, subject)?.message

    @Test
    fun `plain text comes through as it is`() {
        assertEquals("pay rent on the 5th", msg("pay rent on the 5th"))
    }

    @Test
    fun `the subject goes in front unless the text already has it`() {
        assertEquals(
            "Electricity bill due 12 Oct: Your bill of ₹1,240 is due.",
            msg("Your bill of ₹1,240 is due.", "Electricity bill due 12 Oct"),
        )
        assertEquals("Dentist on Friday at 4", msg("Dentist on Friday at 4", "dentist on friday"))
        assertEquals("Call the bank", msg(null, "Call the bank"))
        assertEquals("Call the bank", msg("   ", "Call the bank"))
    }

    @Test
    fun `nothing usable is null`() {
        assertNull(msg(null))
        assertNull(msg(""))
        assertNull(msg(" \n\t ", "  "))
        assertNull(msg("\u0000\u0007​‮"))
    }

    @Test
    fun `line breaks and tabs become single spaces`() {
        assertEquals("Buy milk eggs and bread", msg("Buy milk\neggs\r\n\tand   bread\n"))
    }

    @Test
    fun `control and invisible format characters are stripped`() {
        // NUL, bell, escape, a zero-width space, a right-to-left override, a BOM, a private-use character.
        assertEquals("pay rent", msg("pa\u0000y\u0007 \u001Brent​‮﻿"))
        assertEquals("invoice.pdf.exe", msg("invoice‮.pdf.exe"))
    }

    @Test
    fun `emoji survive, including joined ones`() {
        assertEquals("Pick up 🎂 for 👨‍👩‍👧", msg("Pick up 🎂 for 👨‍👩‍👧"))
        assertEquals("नमस्ते, bill bhar diya", msg("नमस्ते, bill bhar diya"))
    }

    @Test
    fun `long text is capped at the chat limit on a word boundary with an ellipsis`() {
        val long = (1..300).joinToString(" ") { "word$it" }
        val out = msg(long)!!
        assertTrue(out.length <= MAX_INPUT_CHARS)
        assertTrue(out.endsWith("…"))
        assertTrue(long.startsWith(out.dropLast(1)))
        assertTrue(long.split(' ').contains(out.dropLast(1).substringAfterLast(' ')))
    }

    @Test
    fun `a cap never splits an emoji`() {
        val text = "a".repeat(MAX_INPUT_CHARS - 2) + "😀😀😀"
        val out = msg(text)!!
        assertTrue(out.length <= MAX_INPUT_CHARS)
        assertTrue(!Character.isHighSurrogate(out[out.length - 2]))
    }

    @Test
    fun `a styled CharSequence is read as its text`() {
        val styled: CharSequence = StringBuilder("Renew passport")
        assertEquals("Renew passport", sharedMessage(styled, null)?.message)
    }
}
