cat << 'EOF' > app/src/main/java/com/worldsafe/app/MainActivity.kt
package com.worldsafe.app

import android.content.ActivityNotFoundException
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.text.InputFilter
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.AppCompatButton
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import java.net.URL
import java.security.MessageDigest
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private enum class ScanMode(val maxMainLen: Int) { LINK(2048), SMS(2000), PHONE(30) }
    private enum class VerdictLevel { SAFE, UNVERIFIED, SUSPICIOUS, DANGER }

    private data class ScanResult(
        val score: Int,
        val level: VerdictLevel,
        val badge: String,
        val summary: String,
        val previewLabel: String? = null,
        val previewValue: String? = null,
        val rules: List<String> = emptyList(),
        val showHelpline: Boolean = false
    )

    companion object {
        private const val PREFS_NAME = "world_safe_prefs"
        private const val KEY_REPORTED_HASHES = "reported_phone_hashes"

        private const val STATE_MODE = "state_mode"
        private const val STATE_MAIN = "state_main"
        private const val STATE_EXTRA = "state_extra"
        private const val STATE_HAS_RESULT = "state_has_result"
        private const val STATE_SCORE = "state_score"
        private const val STATE_LEVEL = "state_level"
        private const val STATE_BADGE = "state_badge"
        private const val STATE_SUMMARY = "state_summary"
        private const val STATE_PREVIEW_LABEL = "state_preview_label"
        private const val STATE_PREVIEW_VALUE = "state_preview_value"
        private const val STATE_RULES = "state_rules"
        private const val STATE_HELPLINE = "state_helpline"
        private const val STATE_LAST_PHONE_HASH = "state_last_phone_hash"

        private const val COL_NAVY_BG = "#0A1628"
        private const val COL_NAVY_CARD = "#13233A"
        private const val COL_NAVY_INPUT = "#0D1D33"
        private const val COL_NAVY_BORDER = "#243B5E"
        private const val COL_BLUE_PRIMARY = "#2563EB"
        private const val COL_BLUE_BADGE_BG = "#172E54"
        private const val COL_TEXT_PRIMARY = "#F8FAFC"
        private const val COL_TEXT_SECONDARY = "#94A3B8"
        private const val COL_TEXT_MUTED = "#64748B"

        private val OFFICIAL_ROOT_DOMAINS = setOf(
            "sbi.co.in", "onlinesbi.sbi", "hdfcbank.com", "icicibank.com",
            "axisbank.com", "kotak.com", "pnbindia.in", "bankofbaroda.in",
            "paytm.com", "phonepe.com", "npci.org.in", "bhimupi.org.in",
            "rbi.org.in", "parivahan.gov.in", "uidai.gov.in", "incometax.gov.in",
            "cybercrime.gov.in", "indiapost.gov.in", "irctc.co.in",
            "amazon.in", "amazon.com", "flipkart.com",
            "google.com", "google.co.in", "gemini.google", "youtube.com",
            "github.com", "microsoft.com", "apple.com", "whatsapp.com",
            "instagram.com", "wikipedia.org"
        )

        private val SHARED_HOSTING_SUBDOMAINS = setOf(
            "sites.google.com", "docs.google.com", "drive.google.com",
            "script.google.com", "storage.googleapis.com"
        )
        private val SHORTENER_DOMAINS = setOf(
            "bit.ly", "tinyurl.com", "t.co", "goo.gl", "rb.gy",
            "cutt.ly", "is.gd", "shorturl.at", "forms.gle", "tiny.cc"
        )
        private val APP_WRAPPER_DOMAINS = setOf(
            "onelink.me", "app.link", "page.link", "smart.link"
        )
        private val FREE_HOST_DOMAINS = setOf(
            "blogspot.com", "wordpress.com", "vercel.app", "netlify.app",
            "firebaseapp.com", "web.app", "ngrok.io", "ngrok-free.app",
            "trycloudflare.com", "glitch.me", "weebly.com", "wixsite.com"
        )
        private val SUSPICIOUS_TLDS = setOf(
            ".xyz", ".top", ".vip", ".icu", ".click", ".buzz",
            ".site", ".online", ".shop", ".club", ".tk", ".ml", ".ga", ".cf", ".work"
        )
        private val LONG_BRAND_KEYWORDS = listOf(
            "amazon", "flipkart", "hdfcbank", "icicibank", "axisbank",
            "kotakbank", "paytm", "phonepe", "googlepay", "parivahan",
            "incometax", "aadhaar", "uidai", "indiapost", "bluedart",
            "delhivery", "fedex", "whatsapp", "netflix", "spotify",
            "instagram", "facebook", "telegram", "npci", "bhimupi", "myntra"
        )

        private val SHORT_BRAND_EXACT = Regex("""(^|[.-])(sbi|rbi|jio|pnb|bob|lic|dot|trai|cbi|gpay)([.-]|$)""")
        private val SHORT_BRAND_COMBO = Regex("""(^|[.-])(sbi|rbi|jio|pnb|lic|gpay)(kyc|update|login|verify|bank|offer|reward|bill|pay|care|help|support|refund|app|card|online|pan)""")
        private val UNSAFE_SCHEME = Regex("""^(?:javascript|data|vbscript|file|intent|content|ftp|blob|about):""", RegexOption.IGNORE_CASE)
        private val HAS_SCHEME = Regex("""^[a-zA-Z][a-zA-Z0-9+.-]*://""")
        private val EXTRACT_URL = Regex("""https?://\S+""", RegexOption.IGNORE_CASE)
        private val DANGEROUS_EXT = Regex("""\.(?:apk|exe|scr|zip|bat|msi|vbs|cmd)(?:$|[/?#])""", RegexOption.IGNORE_CASE)
        private val IPV4_REGEX = Regex("""^(?:\d{1,3}\.){3}\d{1,3}$""")
        private val IPV6_REGEX = Regex("""^\[[0-9a-fA-F:]+\]$""")
        private val OBFUSCATED_IP = Regex("""^(?:0x[0-9a-f]+|\d{7,})$""", RegexOption.IGNORE_CASE)
        private val URL_PATH_KEYWORDS = Regex("""(kyc|verify|update|login|signin|secure|reward|cashback|offer|refund|challan|claim|bonus|prize|winner|blocked|suspended|wallet|otp|pin|account)""")

        private val SMS_FEAR = Regex(
            """(a/c\s*blocked|account\s*(?:blocked|freeze|frozen|suspended)|kyc\s*(?:expired|suspended|update|pending)|pan\s*(?:update|blocked|link)|disconnected?\s*tonight|electricity\s*(?:bill|cut|disconnect)|unpaid\s*bill|e-?challan|pending\s*(?:fine|challan)|parivahan|digital\s*arrest|arrest\s*warrant|parcel\s*seized|fedex|dhl|customs|narcotics|drugs|cbi|police\s*case|legal\s*notice|emi\s*overdue|loan\s*recovery|collection\s*agent|within\s*24\s*hours|sim\s*(?:block|deactivate)|urgent|immediately)""",
            RegexOption.IGNORE_CASE
        )
        private val SMS_GREED = Regex(
            """(part[\s-]*time\s*job|work\s*from\s*home|like\s*youtube|subscribe\s*(?:and|&)\s*earn|telegram\s*task|prepaid\s*task|vip\s*task|scratch\s*card|lottery|you\s*(?:have\s*)?won|claim\s*(?:your\s*)?reward|cashback|refund\s*failed|enter\s*upi\s*pin|scan\s*to\s*receive|double\s*(?:your\s*)?money|guaranteed\s*(?:profit|return)|google\s*maps?\s*review|daily\s*income|no\s*experience\s*needed)""",
            RegexOption.IGNORE_CASE
        )
        private val SMS_DAILY_EARN = Regex("""earn\s*(?:rs\.?|inr|₹)?\s*\d[\d,\s-]*(?:daily|per\s*day|/day|every\s*day)""", RegexOption.IGNORE_CASE)
        private val SMS_UPI_SCAM = Regex("""(pay\s*to\s*(?:agent\s*)?upi|send\s*(?:to|on)\s*upi|personal\s*upi|upi\s*pin\s*(?:to\s*)?receive)""", RegexOption.IGNORE_CASE)
        private val SMS_CONTACT = Regex("""(https?://|www\.|bit\.ly|tinyurl\.com|t\.me/|\b[6-9]\d{9}\b|\+\d{10,14}|[\w.+-]+@[a-z]{2,}|\.apk\b)""", RegexOption.IGNORE_CASE)
        private val DLT_HEADER = Regex("""^[A-Z]{2}-[A-Z0-9]{4,8}$""")

        private val HIGH_RISK_INTL = Regex("""^(?:92|62|84|234|855|95|856|254)""")
        private val PHONE_AUTH = Regex("""(bank|rbi|sbi|hdfc|icici|axis|paytm|phonepe|govt|government|customs|police|cbi|trai|dot|fedex|dhl|digital\s*arrest|courier|kyc|loan|recovery|electricity|challan)""", RegexOption.IGNORE_CASE)
        private val PHONE_JOB = Regex("""(job|part[\s-]*time|task|telegram|crypto|invest|trading|profit|upi|pin|otp|refund|reward|whatsapp)""", RegexOption.IGNORE_CASE)
    }

    private var currentMode = ScanMode.LINK
    private var lastResult: ScanResult? = null
    private var lastPhoneHash: String? = null

    private lateinit var tabLink: TextView
    private lateinit var tabSms: TextView
    private lateinit var tabPhone: TextView
    private lateinit var tvMainLabel: TextView
    private lateinit var etMainInput: EditText
    private lateinit var tvExtraLabel: TextView
    private lateinit var etExtraInput: EditText
    private lateinit var chipRow: LinearLayout
    private lateinit var cardResult: LinearLayout
    private lateinit var tvStatusBadge: TextView
    private lateinit var tvRiskScore: TextView
    private lateinit var barFill: View
    private lateinit var barEmpty: View
    private lateinit var tvSummary: TextView
    private lateinit var previewBox: LinearLayout
    private lateinit var tvPreviewLabel: TextView
    private lateinit var tvPreviewValue: TextView
    private lateinit var tvRulesHeader: TextView
    private lateinit var tvRules: TextView
    private lateinit var btnReportPhone: AppCompatButton
    private lateinit var btnCall1930: AppCompatButton

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        applyNavyBars()
        setContentView(buildUi())

        if (savedInstanceState != null) {
            val mode = ScanMode.values().find { it.name == savedInstanceState.getString(STATE_MODE) } ?: ScanMode.LINK
            applyMode(mode, false)
            etMainInput.setText(savedInstanceState.getString(STATE_MAIN).orEmpty())
            etExtraInput.setText(savedInstanceState.getString(STATE_EXTRA).orEmpty())
            lastPhoneHash = savedInstanceState.getString(STATE_LAST_PHONE_HASH)
            if (savedInstanceState.getBoolean(STATE_HAS_RESULT, false)) {
                val lvl = VerdictLevel.values().find { it.name == savedInstanceState.getString(STATE_LEVEL) } ?: VerdictLevel.UNVERIFIED
                renderResult(
                    ScanResult(
                        savedInstanceState.getInt(STATE_SCORE, 0),
                        lvl,
                        savedInstanceState.getString(STATE_BADGE).orEmpty(),
                        savedInstanceState.getString(STATE_SUMMARY).orEmpty(),
                        savedInstanceState.getString(STATE_PREVIEW_LABEL),
                        savedInstanceState.getString(STATE_PREVIEW_VALUE),
                        savedInstanceState.getStringArrayList(STATE_RULES).orEmpty(),
                        savedInstanceState.getBoolean(STATE_HELPLINE, false)
                    )
                )
            }
        } else {
            applyMode(ScanMode.LINK, true)
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(STATE_MODE, currentMode.name)
        outState.putString(STATE_MAIN, etMainInput.text?.toString().orEmpty())
        outState.putString(STATE_EXTRA, etExtraInput.text?.toString().orEmpty())
        outState.putString(STATE_LAST_PHONE_HASH, lastPhoneHash)
        lastResult?.let {
            outState.putBoolean(STATE_HAS_RESULT, true)
            outState.putInt(STATE_SCORE, it.score)
            outState.putString(STATE_LEVEL, it.level.name)
            outState.putString(STATE_BADGE, it.badge)
            outState.putString(STATE_SUMMARY, it.summary)
            outState.putString(STATE_PREVIEW_LABEL, it.previewLabel)
            outState.putString(STATE_PREVIEW_VALUE, it.previewValue)
            outState.putStringArrayList(STATE_RULES, ArrayList(it.rules))
            outState.putBoolean(STATE_HELPLINE, it.showHelpline)
        }
    }

    @Suppress("DEPRECATION")
    private fun applyNavyBars() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = Color.parseColor(COL_NAVY_BG)
        window.navigationBarColor = Color.parseColor(COL_NAVY_BG)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }
    }

    private fun buildUi(): ScrollView {
        val scroll = ScrollView(this).apply {
            setBackgroundColor(Color.parseColor(COL_NAVY_BG))
            isFillViewport = true
            clipToPadding = false
        }
        ViewCompat.setOnApplyWindowInsetsListener(scroll) { v, insets ->
            val b = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime())
            v.setPadding(b.left, b.top, b.right, b.bottom)
            insets
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(20), dp(18), dp(28))
        }

        val brandRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = lp(MATCH, WRAP, bottom = 18)
        }
        val brandCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, WRAP, 1f)
        }
        brandCol.addView(tv("WORLD SAFE", 24f, COL_TEXT_PRIMARY, true))
        brandCol.addView(tv("Stay Alert. Stay Safe.", 13f, COL_TEXT_SECONDARY))
        val pill = tv("On-Device Shield", 11f, "#93C5FD", true).apply {
            background = box(COL_BLUE_BADGE_BG, "#3B82F6", 20, 1)
            setPadding(dp(12), dp(6), dp(12), dp(6))
        }
        brandRow.addView(brandCol)
        brandRow.addView(pill)

        val tabBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = box(COL_NAVY_CARD, COL_NAVY_BORDER, 14, 1)
            setPadding(dp(4), dp(4), dp(4), dp(4))
            layoutParams = lp(MATCH, WRAP, bottom = 16)
        }
        tabLink = tab("Link") { if (currentMode != ScanMode.LINK) applyMode(ScanMode.LINK, true) }
        tabSms = tab("SMS / WA") { if (currentMode != ScanMode.SMS) applyMode(ScanMode.SMS, true) }
        tabPhone = tab("Phone") { if (currentMode != ScanMode.PHONE) applyMode(ScanMode.PHONE, true) }
        tabBar.addView(tabLink); tabBar.addView(tabSms); tabBar.addView(tabPhone)

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = box(COL_NAVY_CARD, COL_NAVY_BORDER, 16, 1)
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }
        val labelRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = lp(MATCH, WRAP, bottom = 8)
        }
        tvMainLabel = tv("", 13f, "#CBD5E1", true).apply {
            layoutParams = LinearLayout.LayoutParams(0, WRAP, 1f)
        }
        labelRow.addView(tvMainLabel)
        labelRow.addView(miniBtn("Paste") { pasteClipboard() })
        labelRow.addView(miniBtn("Clear") { clearAll() }.apply {
            layoutParams = lp(WRAP, WRAP, left = 6)
        })

        etMainInput = EditText(this).apply {
            textSize = 15f
            setTextColor(Color.parseColor(COL_TEXT_PRIMARY))
            setHintTextColor(Color.parseColor(COL_TEXT_MUTED))
            background = box(COL_NAVY_INPUT, COL_NAVY_BORDER, 12, 1)
            setPadding(dp(14), dp(12), dp(14), dp(12))
            layoutParams = lp(MATCH, WRAP)
        }
        tvExtraLabel = tv("", 13f, "#CBD5E1", true).apply {
            visibility = View.GONE
            setPadding(0, dp(12), 0, dp(6))
        }
        etExtraInput = EditText(this).apply {
            maxLines = 3; textSize = 14f; visibility = View.GONE
            setTextColor(Color.parseColor(COL_TEXT_PRIMARY))
            setHintTextColor(Color.parseColor(COL_TEXT_MUTED))
            background = box(COL_NAVY_INPUT, COL_NAVY_BORDER, 12, 1)
            setPadding(dp(14), dp(12), dp(14), dp(12))
            layoutParams = lp(MATCH, WRAP)
        }

        val chipScroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        chipRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        chipScroll.addView(chipRow)

        val btnScan = AppCompatButton(this).apply {
            text = "Scan Now"; textSize = 16f; isAllCaps = false
            setTextColor(Color.WHITE); setTypeface(null, Typeface.BOLD)
            background = box(COL_BLUE_PRIMARY, "#3B82F6", 12, 1)
            layoutParams = lp(MATCH, dp(50), top = 16)
            setOnClickListener { performScan() }
        }

        card.addView(labelRow)
        card.addView(etMainInput)
        card.addView(tvExtraLabel)
        card.addView(etExtraInput)
        card.addView(tv("Quick Test Samples:", 12f, COL_TEXT_SECONDARY).apply { setPadding(0, dp(14), 0, dp(8)) })
        card.addView(chipScroll)
        card.addView(btnScan)

        // Result card
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        tvStatusBadge = tv("", 16f, COL_TEXT_PRIMARY, true).apply {
            setPadding(0, 0, dp(8), 0)
            layoutParams = LinearLayout.LayoutParams(0, WRAP, 1f)
        }
        tvRiskScore = tv("", 13f, COL_TEXT_PRIMARY, true).apply {
            background = box("#1E293B", "#475569", 8, 1)
            setPadding(dp(10), dp(4), dp(10), dp(4))
        }
        header.addView(tvStatusBadge); header.addView(tvRiskScore)

        val track = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; weightSum = 100f
            background = box("#1E293B", "#334155", 6, 0)
            layoutParams = lp(MATCH, dp(8), top = 12)
        }
        barFill = View(this); barEmpty = View(this)
        track.addView(barFill); track.addView(barEmpty)

        val mLabels = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = lp(MATCH, WRAP, top = 4)
        }
        mLabels.addView(tv("0 Safe", 10f, COL_TEXT_SECONDARY).apply { gravity = Gravity.START; layoutParams = LinearLayout.LayoutParams(0, WRAP, 1f) })
        mLabels.addView(tv("45 Suspicious", 10f, COL_TEXT_SECONDARY).apply { gravity = Gravity.CENTER; layoutParams = LinearLayout.LayoutParams(0, WRAP, 1f) })
        mLabels.addView(tv("80+ Danger", 10f, COL_TEXT_SECONDARY).apply { gravity = Gravity.END; layoutParams = LinearLayout.LayoutParams(0, WRAP, 1f) })

        tvSummary = tv("", 14f, "#E2E8F0").apply {
            setPadding(0, dp(12), 0, 0)
            setLineSpacing(dp(2).toFloat(), 1f)
        }

        previewBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; visibility = View.GONE
            background = box(COL_NAVY_INPUT, COL_NAVY_BORDER, 10, 1)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            layoutParams = lp(MATCH, WRAP, top = 12)
        }
        tvPreviewLabel = tv("", 11f, COL_TEXT_SECONDARY, true)
        tvPreviewValue = tv("", 13f, "#E2E8F0").apply { setPadding(0, dp(3), 0, 0) }
        previewBox.addView(tvPreviewLabel); previewBox.addView(tvPreviewValue)

        tvRulesHeader = tv("Detection Details:", 13f, COL_TEXT_PRIMARY, true).apply {
            visibility = View.GONE; setPadding(0, dp(14), 0, 0)
        }
        tvRules = tv("", 13f, "#CBD5E1").apply {
            visibility = View.GONE; setPadding(0, dp(4), 0, 0); setLineSpacing(dp(3).toFloat(), 1f)
        }

        btnReportPhone = AppCompatButton(this).apply {
            text = "Report This Number"; isAllCaps = false; visibility = View.GONE
            setTextColor(Color.parseColor("#FDE68A")); setTypeface(null, Typeface.BOLD)
            background = box("#3B2F0B", "#D97706", 10, 1)
            layoutParams = lp(MATCH, dp(46), top = 12)
            setOnClickListener { togglePhoneReport() }
        }
        btnCall1930 = AppCompatButton(this).apply {
            text = "Call 1930 Cyber Helpline"; isAllCaps = false; visibility = View.GONE
            setTextColor(Color.WHITE); setTypeface(null, Typeface.BOLD)
            background = box("#DC2626", "#EF4444", 10, 1)
            layoutParams = lp(MATCH, dp(48), top = 12)
            setOnClickListener { dial1930() }
        }

        cardResult = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; visibility = View.GONE
            setPadding(dp(16), dp(16), dp(16), dp(16))
            layoutParams = lp(MATCH, WRAP, top = 16)
            addView(header); addView(track); addView(mLabels); addView(tvSummary)
            addView(previewBox); addView(tvRulesHeader); addView(tvRules)
            addView(btnReportPhone); addView(btnCall1930)
        }

        val privacyNote = tv(
            "Privacy: Scans run directly on this device. Raw URLs, messages, and phone numbers are not uploaded or stored externally.",
            12f, COL_TEXT_SECONDARY
        ).apply { gravity = Gravity.CENTER; setPadding(dp(8), dp(20), dp(8), 0) }
        val privacyLink = tv("View Privacy Policy", 12f, "#60A5FA", true).apply {
            gravity = Gravity.CENTER; setPadding(dp(8), dp(6), dp(8), 0)
            setOnClickListener { showPrivacyDialog() }
        }

        root.addView(brandRow); root.addView(tabBar); root.addView(card)
        root.addView(cardResult); root.addView(privacyNote); root.addView(privacyLink)
        scroll.addView(root)
        return scroll
    }

    private fun applyMode(mode: ScanMode, clear: Boolean) {
        currentMode = mode
        listOf(tabLink to ScanMode.LINK, tabSms to ScanMode.SMS, tabPhone to ScanMode.PHONE).forEach { (v, m) ->
            if (m == mode) {
                v.setTextColor(Color.WHITE)
                v.background = box(COL_BLUE_PRIMARY, COL_BLUE_PRIMARY, 10, 0)
            } else {
                v.setTextColor(Color.parseColor(COL_TEXT_SECONDARY))
                v.background = null
            }
        }
        etMainInput.error = null
        if (clear) clearAll()

        when (mode) {
            ScanMode.LINK -> {
                tvMainLabel.text = "Website URL or Link"
                etMainInput.hint = "Paste the URL in this box (e.g. https://sbi.co.in)"
                etMainInput.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI or InputType.TYPE_TEXT_FLAG_MULTI_LINE
                etMainInput.minLines = 2; etMainInput.maxLines = 4
                etMainInput.gravity = Gravity.TOP or Gravity.START
                tvExtraLabel.visibility = View.GONE; etExtraInput.visibility = View.GONE
                setChips(listOf(
                    Triple("Safe SBI", "https://sbi.co.in", ""),
                    Triple("Fake KYC .xyz", "http://sbi-kyc-update.xyz/login", ""),
                    Triple("Malware .apk", "https://rto-challan-pay.com/Challan.apk", ""),
                    Triple("Short Link", "https://bit.ly/3xY9z", ""),
                    Triple("Lookalike", "https://amaz0n-offer.top", "")
                ))
            }
            ScanMode.SMS -> {
                tvMainLabel.text = "SMS or WhatsApp Message"
                etMainInput.hint = "Paste the suspicious SMS or WhatsApp message here"
                etMainInput.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
                etMainInput.minLines = 3; etMainInput.maxLines = 5
                etMainInput.gravity = Gravity.TOP or Gravity.START
                tvExtraLabel.text = "Sender ID (optional)"; tvExtraLabel.visibility = View.VISIBLE
                etExtraInput.hint = "e.g. VM-HDFCBK (not carrier-verified)"
                etExtraInput.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
                etExtraInput.filters = arrayOf(InputFilter.LengthFilter(30))
                etExtraInput.visibility = View.VISIBLE
                setChips(listOf(
                    Triple("Job Scam", "Part-time job offer! Like YouTube videos and earn Rs 3000 daily from home.", ""),
                    Triple("Bank KYC", "URGENT: Your SBI a/c blocked within 24 hours. Update KYC at http://sbi-kyc.xyz", "9876543210"),
                    Triple("Safe Text", "Hey, let's meet at 5 PM today near the library.", "")
                ))
            }
            ScanMode.PHONE -> {
                tvMainLabel.text = "Phone Number"
                etMainInput.hint = "Enter phone number (e.g. +91 9876543210)"
                etMainInput.inputType = InputType.TYPE_CLASS_PHONE
                etMainInput.minLines = 1; etMainInput.maxLines = 1
                etMainInput.gravity = Gravity.CENTER_VERTICAL or Gravity.START
                tvExtraLabel.text = "Call or Message Context (optional)"; tvExtraLabel.visibility = View.VISIBLE
                etExtraInput.hint = "e.g. Claiming to be RBI, police, or courier"
                etExtraInput.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
                etExtraInput.filters = arrayOf(InputFilter.LengthFilter(500))
                etExtraInput.visibility = View.VISIBLE
                setChips(listOf(
                    Triple("Fake Police", "+91 9876543210", "Claiming to be CBI digital arrest customs officer"),
                    Triple("Intl Job", "+92 3001234567", "WhatsApp part-time crypto task job offer"),
                    Triple("Unknown +91", "9392594175", "")
                ))
            }
        }
        etMainInput.filters = arrayOf(InputFilter.LengthFilter(mode.maxMainLen))
    }

    private fun setChips(items: List<Triple<String, String, String>>) {
        chipRow.removeAllViews()
        items.forEachIndexed { idx, (label, main, extra) ->
            val chip = tv(label, 12f, "#CBD5E1", true).apply {
                background = box(COL_NAVY_INPUT, "#334E78", 18, 1)
                setPadding(dp(12), dp(7), dp(12), dp(7))
                layoutParams = lp(WRAP, WRAP, left = if (idx > 0) 8 else 0)
                setOnClickListener {
                    etMainInput.setText(main); etMainInput.setSelection(main.length)
                    etExtraInput.setText(extra); performScan()
                }
            }
            chipRow.addView(chip)
        }
    }

    private fun pasteClipboard() {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        val txt = cm?.primaryClip?.getItemAt(0)?.coerceToText(this)?.toString()?.trim().orEmpty()
        if (txt.isEmpty()) { toast("Clipboard is empty."); return }
        etMainInput.setText(txt); etMainInput.setSelection(txt.length); etMainInput.error = null
    }

    private fun clearAll() {
        lastResult = null; lastPhoneHash = null
        etMainInput.setText(""); etExtraInput.setText(""); etMainInput.error = null
        cardResult.visibility = View.GONE
    }

    private fun performScan() {
        val main = etMainInput.text?.toString()?.trim().orEmpty()
        val extra = etExtraInput.text?.toString()?.trim().orEmpty()
        if (main.isEmpty()) {
            etMainInput.error = when (currentMode) {
                ScanMode.LINK -> "Please paste a URL first."
                ScanMode.SMS -> "Please paste a message first."
                ScanMode.PHONE -> "Please enter a phone number first."
            }
            return
        }
        val res = when (currentMode) {
            ScanMode.LINK -> scanUrl(main)
            ScanMode.SMS -> scanSms(main, extra)
            ScanMode.PHONE -> scanPhone(main, extra)
        } ?: return
        renderResult(res)
    }

    private fun scanUrl(raw: String): ScanResult? {
        lastPhoneHash = null
        val compact = raw.replace("\n", " ").replace("\r", " ").trim()
        val cleaned = (EXTRACT_URL.find(compact)?.value ?: compact).trimEnd('.', ',', ';', ')', ']', '>', '"', '\'')

        if (UNSAFE_SCHEME.containsMatchIn(cleaned)) {
            return ScanResult(100, VerdictLevel.DANGER, "DANGEROUS — BLOCKED LINK",
                "This link uses a dangerous scheme. Do not open it.",
                "SCANNED LINK (NON-CLICKABLE)", cleaned,
                listOf("Blocked unsafe link scheme (javascript / data / file / intent)"), true)
        }

        val isHttp = cleaned.lowercase(Locale.ROOT).startsWith("http://")
        val hasScheme = HAS_SCHEME.containsMatchIn(cleaned)
        val candidate = (if (hasScheme) cleaned else "https://$cleaned").replace(" ", "%20")
        val parsed = try { URL(candidate) } catch (_: Exception) {
            etMainInput.error = "Please enter a valid web link."; return null
        }

        val host = parsed.host.lowercase(Locale.ROOT).trimEnd('.')
        val pathQ = ((parsed.path ?: "") + " " + (parsed.query ?: "")).lowercase(Locale.ROOT)
        if (host.isEmpty() || (!host.contains('.') && !IPV4_REGEX.matches(host) && !IPV6_REGEX.matches(host) && !OBFUSCATED_IP.matches(host))) {
            etMainInput.error = "Please enter a valid domain or URL (e.g. https://sbi.co.in)."; return null
        }

        val shown = if (!parsed.userInfo.isNullOrEmpty()) candidate.replace(parsed.userInfo!!, "***") else candidate
        if (!parsed.userInfo.isNullOrEmpty()) {
            return ScanResult(100, VerdictLevel.DANGER, "DANGEROUS — LIKELY SCAM",
                "This link uses an '@' symbol trick to hide the real site. Do not open it.",
                "SCANNED URL (NON-CLICKABLE)", shown, listOf("URL '@' impersonation trick detected"), true)
        }
        if (DANGEROUS_EXT.containsMatchIn(parsed.path ?: "")) {
            return ScanResult(100, VerdictLevel.DANGER, "DANGEROUS — MALWARE FILE",
                "This link downloads an app or executable file (.apk/.exe/.zip/.scr). Do not install unknown files sent via links.",
                "SCANNED URL (NON-CLICKABLE)", shown, listOf("Direct high-risk file download detected"), true)
        }
        if (IPV4_REGEX.matches(host) || IPV6_REGEX.matches(host) || OBFUSCATED_IP.matches(host)) {
            return ScanResult(100, VerdictLevel.DANGER, "DANGEROUS — LIKELY SCAM",
                "Real banks and companies generally do not send login links using raw IP addresses.",
                "SCANNED URL (NON-CLICKABLE)", shown, listOf("Direct IP address used instead of a domain name"), true)
        }

        val sharedSub = SHARED_HOSTING_SUBDOMAINS.any { host == it || host.endsWith(".$it") }
        val isGov = host.endsWith(".gov.in") || host.endsWith(".nic.in")
        val isOfficial = !sharedSub && (isGov || OFFICIAL_ROOT_DOMAINS.any { host == it || host.endsWith(".$it") })

        if (isOfficial && !isHttp) {
            val r = mutableListOf("Matches official verified domain list ($host)")
            if (!hasScheme) r.add("Tip: Confirm the HTTPS padlock in your browser")
            if (host.startsWith("share.")) r.add("Note: Shared content link — still verify any links inside the page")
            return ScanResult(0, VerdictLevel.SAFE, "SAFE — OFFICIAL SITE",
                "Safe: This link belongs to an official verified domain over HTTPS. No scam patterns detected.",
                "VERIFIED DOMAIN (NON-CLICKABLE)", host, r, false)
        }

        var score = 0
        val rules = mutableListOf<String>()
        if (host.contains("xn--")) { score += 55; rules.add("Punycode domain (xn--) may mimic a real brand (+55)") }
        if (SHORTENER_DOMAINS.any { host == it || host.endsWith(".$it") }) { score += 50; rules.add("URL shortener hides the real destination (+50)") }
        if (APP_WRAPPER_DOMAINS.any { host == it || host.endsWith(".$it") }) { score += 45; rules.add("App redirect link ($host) hides final destination (+45)") }
        if (FREE_HOST_DOMAINS.any { host == it || host.endsWith(".$it") } || sharedSub) { score += 45; rules.add("Free hosting platform frequently abused for phishing (+45)") }

        val variants = leetVariants(host)
        val longHit = LONG_BRAND_KEYWORDS.firstOrNull { b -> variants.any { it.contains(b) } }
        val shortHit = variants.any { SHORT_BRAND_EXACT.containsMatchIn(it) || SHORT_BRAND_COMBO.containsMatchIn(it) }
        if ((longHit != null || shortHit) && !isOfficial) {
            score += 60
            rules.add("Possible lookalike of ${longHit?.uppercase(Locale.ROOT) ?: "popular brand/agency"} on unofficial domain (+60)")
        }
        SUSPICIOUS_TLDS.firstOrNull { host.endsWith(it) }?.let { score += 35; rules.add("High-risk cheap domain extension ($it) (+35)") }
        if (host.count { it == '.' } > 3) { score += 25; rules.add("Too many subdomains — possible subdomain trap (+25)") }
        if (isHttp) { score += 20; rules.add("Unencrypted HTTP link — missing HTTPS (+20)") }
        if (URL_PATH_KEYWORDS.containsMatchIn(pathQ) && !isOfficial) { score += 15; rules.add("Sensitive phishing keywords in link path (+15)") }

        return fromScore(score.coerceIn(0, 100), rules, "SCANNED URL (NON-CLICKABLE)", shown, ScanMode.LINK)
    }

    private fun scanSms(msg: String, sender: String): ScanResult {
        lastPhoneHash = null
        var score = 0
        val rules = mutableListOf<String>()
        var hit = false
        if (SMS_FEAR.containsMatchIn(msg)) { score += 35; hit = true; rules.add("Urgency or fear trigger detected (+35)") }
        if (SMS_GREED.containsMatchIn(msg)) { score += 40; hit = true; rules.add("Job, task, reward, or refund lure detected (+40)") }
        if (SMS_DAILY_EARN.containsMatchIn(msg)) { score += 40; hit = true; rules.add("Unrealistic daily earning promise detected (+40)") }
        if (SMS_UPI_SCAM.containsMatchIn(msg)) { score += 55; hit = true; rules.add("Suspicious UPI payment or PIN request detected (+55)") }
        val lower = msg.lowercase(Locale.ROOT)
        if (lower.contains("from home") && lower.contains("job")) { score += 15; rules.add("Work-from-home job pattern detected (+15)") }
        if (hit && SMS_CONTACT.containsMatchIn(msg)) { score += 35; rules.add("Combo alert: Threat/lure combined with link, number, or UPI ID (+35)") }
        if (sender.isNotEmpty()) {
            val s = sender.uppercase(Locale.ROOT)
            if (DLT_HEADER.matches(s)) rules.add("Note: '$s' matches DLT format, but manual input is not carrier-verified")
            else { score += 15; rules.add("Sender ID is not a standard official DLT header (+15)") }
        }
        return fromScore(score.coerceIn(0, 100), rules, null, null, ScanMode.SMS)
    }

    private fun scanPhone(raw: String, ctx: String): ScanResult? {
        val norm = normalizeDigits(raw) ?: run {
            etMainInput.error = "Please enter a valid phone number (8–15 digits)."; return null
        }
        val hash = sha256(norm)
        lastPhoneHash = hash
        if (reportedHashes().contains(hash)) {
            return ScanResult(100, VerdictLevel.DANGER, "DANGEROUS — REPORTED SCAM",
                "This number is in your local report list. Do not answer or send money.",
                "PRIVACY SHA-256 HASH", "${hash.take(20)}… (plain number not stored)",
                listOf("Matched locally reported scam number hash"), true)
        }
        var score = 0
        val rules = mutableListOf<String>()
        val isIndian = norm.length == 12 && norm.startsWith("91") && norm[2] in '6'..'9'
        if (HIGH_RISK_INTL.containsMatchIn(norm)) {
            score += 30; rules.add("International prefix often seen in scam calls (+30)")
            if (PHONE_JOB.containsMatchIn(ctx)) { score += 55; rules.add("International code with job/crypto/UPI context (+55)") }
        } else if (!norm.startsWith("91") && norm.length >= 10) {
            score += 20; rules.add("Unknown foreign country code — be cautious (+20)")
        }
        if (isIndian && PHONE_AUTH.containsMatchIn(ctx)) {
            score += 75; rules.add("Personal 10-digit number impersonating bank, police, or agency (+75)")
            if (SMS_FEAR.containsMatchIn(ctx)) { score += 20; rules.add("Urgent threat or Digital Arrest language detected (+20)") }
        } else if (isIndian && PHONE_JOB.containsMatchIn(ctx)) {
            score += 55; rules.add("Personal number pitching job, task, crypto, or UPI offer (+55)")
        }
        return fromScore(score.coerceIn(0, 100), rules, "PRIVACY SHA-256 HASH", "${hash.take(20)}… (plain number not stored)", ScanMode.PHONE)
    }

    private fun fromScore(score: Int, rules: List<String>, pLabel: String?, pVal: String?, mode: ScanMode): ScanResult = when {
        score >= 80 -> ScanResult(score, VerdictLevel.DANGER, "DANGEROUS — LIKELY SCAM",
            when (mode) {
                ScanMode.LINK -> "Unsafe: High-risk scam signals detected. Do not open this link or enter details."
                ScanMode.SMS -> "Unsafe: Strong scam pattern detected. Do not click links, share OTP, or send money."
                ScanMode.PHONE -> "Unsafe: Likely scam impersonation. Official agencies do not arrest or demand money on calls."
            }, pLabel, pVal, rules, true)
        score >= 45 -> ScanResult(score, VerdictLevel.SUSPICIOUS, "SUSPICIOUS — BE CAREFUL",
            "Caution: Warning signals found. Verify through an official app or website before acting.",
            pLabel, pVal, rules, false)
        else -> ScanResult(score, VerdictLevel.UNVERIFIED, "NO THREAT FOUND",
            when (mode) {
                ScanMode.LINK -> "No strong scam signals found, but this site is not on our verified official list. Double-check the spelling."
                ScanMode.SMS -> "No known scam keywords detected. Still be cautious with unfamiliar links or OTP requests."
                ScanMode.PHONE -> "Not reported on this device. Unknown numbers can still be scammers — verify identity first."
            }, pLabel, pVal, rules, false)
    }

    private fun renderResult(res: ScanResult) {
        lastResult = res
        val (bg, border, accent) = when (res.level) {
            VerdictLevel.SAFE -> Triple("#062D24", "#10B981", "#34D399")
            VerdictLevel.UNVERIFIED -> Triple("#13233A", "#3B82F6", "#60A5FA")
            VerdictLevel.SUSPICIOUS -> Triple("#3A1E0A", "#F97316", "#FB923C")
            VerdictLevel.DANGER -> Triple("#3A0F14", "#EF4444", "#F87171")
        }
        cardResult.background = box(bg, border, 14, 2)
        tvStatusBadge.text = res.badge
        tvStatusBadge.setTextColor(Color.parseColor(accent))
        tvRiskScore.text = "Risk: ${res.score}/100"
        tvSummary.text = res.summary

        val w = res.score.coerceIn(0, 100).toFloat()
        barFill.layoutParams = LinearLayout.LayoutParams(0, MATCH, w)
        barEmpty.layoutParams = LinearLayout.LayoutParams(0, MATCH, 100f - w)
        barFill.background = box(accent, accent, 6, 0)

        if (!res.previewLabel.isNullOrBlank() && !res.previewValue.isNullOrBlank()) {
            tvPreviewLabel.text = res.previewLabel; tvPreviewValue.text = res.previewValue
            previewBox.visibility = View.VISIBLE
        } else previewBox.visibility = View.GONE

        if (res.rules.isNotEmpty()) {
            tvRulesHeader.visibility = View.VISIBLE
            tvRules.text = res.rules.joinToString("\n") { "• $it" }
            tvRules.visibility = View.VISIBLE
        } else {
            tvRulesHeader.visibility = View.GONE; tvRules.visibility = View.GONE
        }

        if (currentMode == ScanMode.PHONE && lastPhoneHash != null) {
            btnReportPhone.text = if (reportedHashes().contains(lastPhoneHash)) "Remove Local Report" else "Report This Number"
            btnReportPhone.visibility = View.VISIBLE
        } else btnReportPhone.visibility = View.GONE

        btnCall1930.visibility = if (res.showHelpline) View.VISIBLE else View.GONE
        cardResult.visibility = View.VISIBLE
    }

    private fun togglePhoneReport() {
        val h = lastPhoneHash ?: return
        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val set = HashSet(prefs.getStringSet(KEY_REPORTED_HASHES, emptySet()).orEmpty())
        val msg = if (set.remove(h)) "Removed from your local report list." else { set.add(h); "Reported locally (SHA-256 hash only)." }
        prefs.edit().putStringSet(KEY_REPORTED_HASHES, set).apply()
        toast(msg); performScan()
    }

    private fun reportedHashes(): Set<String> =
        getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getStringSet(KEY_REPORTED_HASHES, emptySet()).orEmpty()

    private fun leetVariants(s: String): List<String> {
        val b = s.lowercase(Locale.ROOT).replace('0', 'o').replace('@', 'a').replace('4', 'a')
            .replace('3', 'e').replace('5', 's').replace('$', 's').replace("rn", "m")
        return listOf(b.replace('1', 'l'), b.replace('1', 'i'))
    }

    private fun normalizeDigits(raw: String): String? {
        var d = raw.trim().replace(Regex("[\\s\\-().]"), "")
        if (d.startsWith("+")) d = d.substring(1) else if (d.startsWith("00")) d = d.substring(2)
        if (d.isEmpty() || !d.all { it.isDigit() }) return null
        if (d.length == 10 && d[0] in '6'..'9') d = "91$d"
        else if (d.length == 11 && d[0] == '0' && d[1] in '6'..'9') d = "91${d.substring(1)}"
        return if (d.length in 8..15) d else null
    }

    private fun sha256(v: String): String =
        MessageDigest.getInstance("SHA-256").digest(v.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

    private fun dial1930() {
        try { startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:1930"))) }
        catch (_: ActivityNotFoundException) { toast("Could not open dialer. Please dial 1930 manually.") }
    }

    private fun showPrivacyDialog() {
        AlertDialog.Builder(this)
            .setTitle("World Safe — Privacy Policy")
            .setMessage(
                "• On-Device Scanning: Links, messages, and phone numbers are checked directly on your device.\n\n" +
                "• No External Raw Storage: Plain phone numbers, messages, and URLs are not saved on external servers.\n\n" +
                "• Hashed Local Reports: Reported numbers are stored on this device only as SHA-256 hashes.\n\n" +
                "• Safety Tip: This scanner detects common scam patterns and known official domains. Always verify payments in official apps."
            )
            .setPositiveButton("Close", null).show()
    }

    private fun tv(t: String, sp: Float, hex: String, bold: Boolean = false) = TextView(this).apply {
        text = t; textSize = sp; setTextColor(Color.parseColor(hex))
        if (bold) setTypeface(null, Typeface.BOLD)
    }
    private fun tab(label: String, onClick: () -> Unit) = tv(label, 14f, COL_TEXT_SECONDARY, true).apply {
        gravity = Gravity.CENTER; layoutParams = LinearLayout.LayoutParams(0, dp(42), 1f)
        setOnClickListener { onClick() }
    }
    private fun miniBtn(label: String, onClick: () -> Unit) = tv(label, 12f, "#BFDBFE", true).apply {
        background = box(COL_BLUE_BADGE_BG, "#2563EB", 8, 1)
        setPadding(dp(12), dp(5), dp(12), dp(5))
        layoutParams = lp(WRAP, WRAP)
        setOnClickListener { onClick() }
    }
    private fun toast(m: String) = Toast.makeText(this, m, Toast.LENGTH_SHORT).show()
    private fun dp(v: Int) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()
    private fun lp(w: Int, h: Int, left: Int = 0, top: Int = 0, bottom: Int = 0) =
        LinearLayout.LayoutParams(w, h).apply { setMargins(dp(left), dp(top), 0, dp(bottom)) }
    private fun box(fill: String, stroke: String, r: Int, s: Int) = GradientDrawable().apply {
        setColor(Color.parseColor(fill)); cornerRadius = dp(r).toFloat()
        if (s > 0) setStroke(dp(s), Color.parseColor(stroke))
    }

    private val MATCH = LinearLayout.LayoutParams.MATCH_PARENT
    private val WRAP = LinearLayout.LayoutParams.WRAP_CONTENT
}
