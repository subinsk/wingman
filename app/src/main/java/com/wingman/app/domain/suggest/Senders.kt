package com.wingman.app.domain.suggest

/** "AX-AIRTEL", "VM-HDFCBK", "JD-JIOINF-S", "AD-650001": a TRAI/DLT header (2-letter prefix, header, optional suffix). */
private val DLT_HEADER = Regex("""^[A-Za-z]{2}-[A-Za-z0-9]{3,9}(?:-[A-Za-z])?$""")

/** "AIRTEL", "HDFCBK": a header some phones show without its prefix (capitals, with at least one letter). */
private val BARE_HEADER = Regex("""^(?=.*[A-Z])[A-Z0-9]{3,11}$""")

/** "57575", "121", "1909": operator and business short codes. Personal numbers have 7+ digits. */
private val SHORT_CODE = Regex("""^\d{3,6}$""")

/**
 * True for Indian commercial sender ids ("AX-AIRTEL", "VM-HDFCBK", "JD-JIOINF-S", "AD-650001", a bare "HDFCBK") and
 * short codes ("57575", "121"); false for personal numbers ("+919876543210", "9876543210", "5551234"), email
 * addresses and anything else.
 */
fun isBusinessSender(address: String?): Boolean {
    val a = address?.trim().orEmpty()
    if (a.isEmpty() || a.startsWith("+") || '@' in a) return false
    if (DLT_HEADER.matches(a) || BARE_HEADER.matches(a)) return true
    val digits = a.replace(Regex("""[\s\-()]"""), "")
    return SHORT_CODE.matches(digits)
}
