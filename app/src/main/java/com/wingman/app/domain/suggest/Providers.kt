package com.wingman.app.domain.suggest

// Names that turn up in Indian bill, card, loan, insurance, plan and appointment messages, with the name a title
// uses. Lists are searched in order, so a more specific name ("Airtel Xstream") sits before a shorter one ("Airtel").

/** A provider as it appears in text ([pattern]) and in titles ([name]). */
internal data class Brand(val name: String, val pattern: Regex)

private fun brand(name: String, pattern: String, ignoreCase: Boolean = true) =
    Brand(name, if (ignoreCase) Regex(pattern, RegexOption.IGNORE_CASE) else Regex(pattern))

/** The first brand in the list that the text mentions. */
internal fun List<Brand>.findIn(text: String): Brand? = firstOrNull { it.pattern.containsMatchIn(text) }

internal val BANKS = listOf(
    brand("HDFC", """\bhdfc\b(?!\s*(?:life|ergo))"""),
    brand("ICICI", """\bicici\b(?!\s*(?:lombard|pru))"""),
    brand("SBI", """\bsbi\b(?!\s*(?:life|general))"""),
    brand("Axis", """\baxis\b(?!\s*max)"""),
    brand("Kotak", """\bkotak\b(?!\s*(?:life|general))"""),
    brand("Amex", """\bamex\b|american\s+express"""),
    brand("IndusInd", """\bindusind\b"""),
    brand("Yes Bank", """\byes\s*bank\b"""),
    brand("RBL", """\brbl\b"""),
    brand("IDFC First", """\bidfc\b"""),
    brand("AU", """\bau\s+(?:small\s+finance|bank|credit\s+card)"""),
    brand("HSBC", """\bhsbc\b"""),
    brand("Standard Chartered", """standard\s+chartered|\bstanchart\b"""),
    brand("Citi", """\bciti(?:bank)?\b"""),
    brand("OneCard", """\bone\s?card\b"""),
    brand("Bank of Baroda", """bank\s+of\s+baroda|\bbob\b"""),
    brand("PNB", """\bpnb\b(?!\s*metlife)|punjab\s+national"""),
    brand("Canara Bank", """\bcanara\b"""),
    brand("Federal Bank", """\bfederal\s+bank\b"""),
)

/** Non-bank lenders; their EMI title has no "loan" ("Pay Bajaj Finance EMI"). */
internal val LENDERS = listOf(
    brand("Bajaj Finance", """\bbajaj\s+fin(?:ance|serv)\b"""),
    brand("Tata Capital", """\btata\s+capital\b"""),
    brand("Home Credit", """\bhome\s+credit\b"""),
    brand("L&T Finance", """\bl\s*&\s*t\s+finance\b|\bltfs\b"""),
    brand("Hero FinCorp", """\bhero\s+fin\s?corp\b"""),
    brand("Muthoot", """\bmuthoot\b"""),
    brand("Mahindra Finance", """\bmahindra\s+finance\b"""),
    brand("Poonawalla Fincorp", """\bpoonawalla\b"""),
    brand("Aditya Birla Finance", """\baditya\s+birla\s+(?:finance|capital)\b"""),
    brand("Shriram Finance", """\bshriram\b"""),
    brand("Fullerton", """\bfullerton\b"""),
)

internal val INSURERS = listOf(
    brand("HDFC Life", """\bhdfc\s*life\b"""),
    brand("HDFC Ergo", """\bhdfc\s*ergo\b"""),
    brand("ICICI Lombard", """\bicici\s*lombard\b"""),
    brand("ICICI Prudential", """\bicici\s*pru(?:dential)?\b"""),
    brand("SBI Life", """\bsbi\s*life\b"""),
    brand("SBI General", """\bsbi\s*general\b"""),
    brand("Star Health", """\bstar\s+health\b"""),
    brand("Max Life", """\b(?:axis\s+)?max\s+life\b"""),
    brand("Bajaj Allianz", """\bbajaj\s+(?:allianz|general)\b"""),
    brand("Tata AIG", """\btata\s*aig\b"""),
    brand("Tata AIA", """\btata\s*aia\b"""),
    brand("Niva Bupa", """\b(?:niva|max)\s+bupa\b"""),
    brand("Care Health", """\bcare\s+health\b|\breligare\s+health\b"""),
    brand("Acko", """\backo\b"""),
    brand("Digit", """\b(?:go\s+)?digit\s+(?:insurance|general|life)\b"""),
    brand("Kotak Life", """\bkotak\s+(?:mahindra\s+)?life\b"""),
    brand("PNB MetLife", """\bpnb\s*metlife\b"""),
    brand("Aditya Birla Health", """\baditya\s+birla\s+health\b"""),
    brand("New India Assurance", """\bnew\s+india\s+assurance\b"""),
    brand("LIC", """\blic\b"""),
)

/** Postpaid / prepaid mobile. "Vi" is matched case-sensitively: lower-case "vi" is not the brand. */
internal val TELECOM = listOf(
    brand("Airtel", """\bairtel\b"""),
    brand("Jio", """\bjio\b"""),
    brand("Vi", """\bVi\b|\bVI\b(?!\s*\d)""", ignoreCase = false),
    brand("Vi", """\bvodafone(?:\s*idea)?\b"""),
    brand("BSNL", """\bbsnl\b"""),
    brand("MTNL", """\bmtnl\b"""),
)

internal val DTH = listOf(
    brand("Airtel DTH", """\bairtel\s*(?:digital\s*tv|dth)\b"""),
    brand("Tata Play", """\btata\s*(?:play|sky)\b"""),
    brand("Dish TV", """\bdish\s*tv\b"""),
    brand("d2h", """\b(?:videocon\s*)?d2h\b"""),
    brand("Sun Direct", """\bsun\s*direct\b"""),
)

internal val BROADBAND = listOf(
    brand("JioFiber", """\bjio\s*(?:fiber|fibre|airfiber)\b"""),
    brand("Airtel Xstream", """\bairtel\s*(?:xstream|broadband|fiber|fibre)\b"""),
    brand("ACT Fibernet", """\bact\s*fibernet\b"""),
    brand("Hathway", """\bhathway\b"""),
    brand("Excitel", """\bexcitel\b"""),
    brand("BSNL Fiber", """\bbsnl\s*(?:fiber|fibre|ftth|bharat\s+fiber|broadband)\b"""),
)

internal val SUBSCRIPTIONS = listOf(
    brand("Netflix", """\bnetflix\b"""),
    brand("Amazon Prime", """\bamazon\s+prime\b|\bprime\s+(?:video|membership)\b"""),
    brand("JioHotstar", """\bjio\s*hotstar\b"""),
    brand("Disney+ Hotstar", """\bdisney\s*\+?\s*hotstar\b|\bhotstar\b"""),
    brand("Spotify", """\bspotify\b"""),
    brand("YouTube Premium", """\byoutube\s+(?:premium|music)\b"""),
    brand("SonyLIV", """\bsony\s*liv\b"""),
    brand("ZEE5", """\bzee\s*5\b"""),
    brand("Apple Music", """\bapple\s+music\b"""),
    brand("Apple TV+", """\bapple\s+tv\b"""),
    brand("iCloud+", """\bicloud\b"""),
    brand("Google One", """\bgoogle\s+one\b"""),
    brand("Microsoft 365", """\b(?:microsoft|office)\s+365\b"""),
    brand("Swiggy One", """\bswiggy\s+one\b"""),
    brand("Zomato Gold", """\bzomato\s+gold\b"""),
    brand("Times Prime", """\btimes\s+prime\b"""),
    brand("Audible", """\baudible\b"""),
    brand("Kindle Unlimited", """\bkindle\s+unlimited\b"""),
    brand("LinkedIn Premium", """\blinkedin\s+premium\b"""),
)

/** Electricity boards and companies, and plain words for the bill. */
internal val ELECTRICITY = Regex(
    """\b(?:bescom|msedcl|mahavitaran|mseb|tata\s+power|adani\s+electricity|bses|tneb|tangedco|tnpdcl|kseb|kseb\s*l|cesc|uppcl|""" +
        """torrent\s+power|pspcl|apspdcl|apepdcl|tsspdcl|tgspdcl|wbsedcl|jvvnl|avvnl|jdvvnl|dhbvn|uhbvn|mppkvvcl|mpez|mpcz|""" +
        """tpcodl|tpddl|cesu|hescom|gescom|mescom|cescom|noida\s+power|npcl|best\s+undertaking|electricity|""" +
        """power\s+bill|energy\s+bill|electric\s+bill)\b""",
    RegexOption.IGNORE_CASE,
)

internal val WATER = Regex(
    """\b(?:water\s+(?:bill|charges|tax|supply)|bwssb|hmwssb|delhi\s+jal\s+board|jal\s+board|djb|water)\b""",
    RegexOption.IGNORE_CASE,
)

internal val GAS = Regex(
    """\b(?:igl|indraprastha\s+gas|mgl|mahanagar\s+gas|gujarat\s+gas|adani\s+(?:total\s+)?gas|gail\s+gas|""" +
        """piped\s+(?:natural\s+)?gas|png\s+bill|gas\s+bill)\b""",
    RegexOption.IGNORE_CASE,
)

internal val BROADBAND_WORDS = Regex("""\b(?:broadband|internet\s+bill|fiber\s+bill|fibre\s+bill|ftth)\b""", RegexOption.IGNORE_CASE)

/** Labs, hospitals and health apps: an appointment with one of these is a HEALTH task. */
internal val HEALTH_PROVIDERS = listOf(
    brand("Thyrocare", """\bthyrocare\b"""),
    brand("Dr Lal PathLabs", """\b(?:dr\.?\s*)?lal\s*path\s*labs?\b"""),
    brand("Metropolis", """\bmetropolis\b"""),
    brand("Redcliffe", """\bredcliffe\b"""),
    brand("Healthians", """\bhealthians\b"""),
    brand("Tata 1mg", """\b(?:tata\s+)?1mg\b"""),
    brand("PharmEasy", """\bpharm\s?easy\b"""),
    brand("Practo", """\bpracto\b"""),
    brand("Apollo", """\bapollo\b"""),
    brand("Fortis", """\bfortis\b"""),
    brand("Manipal", """\bmanipal\s+hospitals?\b"""),
    brand("Max Healthcare", """\bmax\s+(?:healthcare|hospital)\b"""),
    brand("Narayana Health", """\bnarayana\s+(?:health|hospital)\b"""),
    brand("Medanta", """\bmedanta\b"""),
    brand("Aster", """\baster\s+(?:dm|hospital|clinic|cmi)\b"""),
    brand("Cloudnine", """\bcloudnine\b"""),
)
