package com.worldsafe.app

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.res.ColorStateList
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
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.annotation.Keep
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.AppCompatButton
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import com.google.android.play.core.integrity.IntegrityManagerFactory
import com.google.android.play.core.integrity.StandardIntegrityManager.PrepareIntegrityTokenRequest
import com.google.android.play.core.integrity.StandardIntegrityManager.StandardIntegrityTokenProvider
import com.google.android.play.core.integrity.StandardIntegrityManager.StandardIntegrityTokenRequest
import com.google.gson.Gson
import com.google.gson.annotations.SerializedName
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import retrofit2.Response
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import retrofit2.http.Body
import retrofit2.http.Header
import retrofit2.http.POST
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume

private const val DEBUG_BASE_URL = "http://10.0.2.2:3000/"
private const val PROD_BASE_URL = "https://REPLACE-WITH-YOUR-API-DOMAIN.com/"
private const val PRIVACY_POLICY_URL = "https://REPLACE-WITH-YOUR-PRIVACY-POLICY-URL.com/privacy"
private const val GOOGLE_CLOUD_PROJECT_NUMBER = 123456789012L

@Keep
data class UrlScanRequest(@SerializedName("url") val url: String)

@Keep
data class SmsScanRequest(
    @SerializedName("message") val message: String,
    @SerializedName("sender_id") val senderId: String? = null
)

@Keep
data class PhoneScanRequest(
    @SerializedName("phone") val phone: String,
    @SerializedName("context_message") val contextMessage: String? = null
)

@Keep
data class AiVerification(
    @SerializedName("checked") val checked: Boolean? = null,
    @SerializedName("note") val note: String? = null
)

@Keep
data class ScanResponse(
    @SerializedName("final_url") val finalUrl: String? = null,
    @SerializedName("risk_score") val riskScore: Int? = null,
    @SerializedName("status_badge") val statusBadge: String? = null,
    @SerializedName("color") val color: String? = null,
    @SerializedName("action") val action: String? = null,
    @SerializedName("message") val message: String? = null,
    @SerializedName("triggered_rules") val triggeredRules: List<String?>? = null,
    @SerializedName("ai_verification") val aiVerification: AiVerification? = null
)

@Keep
data class ApiError(@SerializedName("error") val error: String? = null)

interface WorldSafeApi {
    @POST("api/v1/scan/url")
    suspend fun scanUrl(
        @Header("X-Play-Integrity-Token") integrityToken: String?,
        @Body body: UrlScanRequest
    ): Response<ScanResponse>

    @POST("api/v1/scan/sms")
    suspend fun scanSms(
        @Header("X-Play-Integrity-Token") integrityToken: String?,
        @Body body: SmsScanRequest
    ): Response<ScanResponse>

    @POST("api/v1/scan/phone")
    suspend fun scanPhone(
        @Header("X-Play-Integrity-Token") integrityToken: String?,
        @Body body: PhoneScanRequest
    ): Response<ScanResponse>
}

object PlayIntegrityHelper {
    @Volatile
    private var tokenProvider: StandardIntegrityTokenProvider? = null

    fun warmUp(context: Context) {
        val manager = IntegrityManagerFactory.createStandard(context.applicationContext)
        val request = PrepareIntegrityTokenRequest.builder()
            .setCloudProjectNumber(GOOGLE_CLOUD_PROJECT_NUMBER)
            .build()

        manager.prepareIntegrityToken(request)
            .addOnSuccessListener { provider -> tokenProvider = provider }
            .addOnFailureListener { tokenProvider = null }
    }

    private suspend fun prepareOnDemand(context: Context): StandardIntegrityTokenProvider? =
        suspendCancellableCoroutine { cont ->
            val manager = IntegrityManagerFactory.createStandard(context.applicationContext)
            val request = PrepareIntegrityTokenRequest.builder()
                .setCloudProjectNumber(GOOGLE_CLOUD_PROJECT_NUMBER)
                .build()

            manager.prepareIntegrityToken(request)
                .addOnSuccessListener { provider ->
                    tokenProvider = provider
                    if (cont.isActive) cont.resume(provider)
                }
                .addOnFailureListener {
                    tokenProvider = null
                    if (cont.isActive) cont.resume(null)
                }
                .addOnCanceledListener {
                    if (cont.isActive) cont.resume(null)
                }
        }

    suspend fun getToken(context: Context, requestPayload: String): String? =
        withTimeoutOrNull(5000L) {
            val provider = tokenProvider ?: prepareOnDemand(context) ?: return@withTimeoutOrNull null
            val requestHash = MessageDigest.getInstance("SHA-256")
                .digest(requestPayload.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }

            val tokenReq = StandardIntegrityTokenRequest.builder()
                .setRequestHash(requestHash)
                .build()

            suspendCancellableCoroutine { cont ->
                provider.request(tokenReq)
                    .addOnSuccessListener { res -> if (cont.isActive) cont.resume(res.token()) }
                    .addOnFailureListener {
                        tokenProvider = null
                        if (cont.isActive) cont.resume(null)
                    }
                    .addOnCanceledListener { if (cont.isActive) cont.resume(null) }
            }
        }
}

class MainActivity : AppCompatActivity() {

    private enum class ScanMode(val maxMainLen: Int) { LINK(2048), SMS(2000), PHONE(30) }

    companion object {
        private const val STATE_MODE = "state_mode"
        private const val STATE_MAIN = "state_main"
        private const val STATE_EXTRA = "state_extra"
        private const val STATE_RESULT_JSON = "state_result_json"
    }

    private val gson = Gson()
    private var currentMode = ScanMode.LINK
    private var lastResult: ScanResponse? = null
    private var scanJob: Job? = null
    private var cachedApi: WorldSafeApi? = null

    private lateinit var modeGroup: RadioGroup
    private lateinit var rbLink: RadioButton
    private lateinit var rbSms: RadioButton
    private lateinit var rbPhone: RadioButton
    private lateinit var etMainInput: EditText
    private lateinit var etExtraInput: EditText
    private lateinit var btnScan: AppCompatButton
    private lateinit var progressBar: ProgressBar
    private lateinit var cardResult: LinearLayout
    private lateinit var tvStatusBadge: TextView
    private lateinit var tvRiskScore: TextView
    private lateinit var tvActionMessage: TextView
    private lateinit var tvFinalUrl: TextView
    private lateinit var tvRulesHeader: TextView
    private lateinit var tvTriggeredRules: TextView
    private lateinit var tvAiNote: TextView
    private lateinit var btnReport1930: AppCompatButton

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        PlayIntegrityHelper.warmUp(this)

        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = true
            isAppearanceLightNavigationBars = true
        }

        setContentView(buildUi())

        if (savedInstanceState != null) {
            val savedModeName = savedInstanceState.getString(STATE_MODE)
            val restoredMode = ScanMode.values().find { it.name == savedModeName } ?: ScanMode.LINK
            checkModeSilently(restoredMode)
            applyMode(restoredMode, clearInputs = false)
            etMainInput.setText(savedInstanceState.getString(STATE_MAIN).orEmpty())
            etExtraInput.setText(savedInstanceState.getString(STATE_EXTRA).orEmpty())
            savedInstanceState.getString(STATE_RESULT_JSON)?.let { json ->
                runCatching { gson.fromJson(json, ScanResponse::class.java) }.getOrNull()?.let { renderResult(it) }
            }
        } else {
            checkModeSilently(ScanMode.LINK)
            applyMode(ScanMode.LINK, clearInputs = true)
        }

        attachModeListener()
        btnScan.setOnClickListener { performScan() }
        btnReport1930.setOnClickListener { openCyberHelplineDialer() }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(STATE_MODE, currentMode.name)
        outState.putString(STATE_MAIN, etMainInput.text?.toString().orEmpty())
        outState.putString(STATE_EXTRA, etExtraInput.text?.toString().orEmpty())
        lastResult?.let { outState.putString(STATE_RESULT_JSON, gson.toJson(it)) }
    }

    private fun getOrCreateApi(context: Context): WorldSafeApi? {
        cachedApi?.let { return it }
        val isDebuggable = (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
        val baseUrl = if (isDebuggable) DEBUG_BASE_URL else PROD_BASE_URL

        if (!isDebuggable && (!baseUrl.startsWith("https://") || baseUrl.contains("REPLACE-WITH-"))) {
            showErrorToast("Release build ke liye valid HTTPS API URL set karein.")
            return null
        }

        val okHttp = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .writeTimeout(10, TimeUnit.SECONDS)
            .build()

        return Retrofit.Builder()
            .baseUrl(baseUrl)
            .client(okHttp)
            .addConverterFactory(GsonConverterFactory.create())
            .build()
            .create(WorldSafeApi::class.java)
            .also { cachedApi = it }
    }

    private fun buildUi(): ScrollView {
        val scroll = ScrollView(this).apply {
            setBackgroundColor(Color.parseColor("#F5F7FA"))
            isFillViewport = true
            clipToPadding = false
        }
        ViewCompat.setOnApplyWindowInsetsListener(scroll) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(20), dp(20), dp(24))
        }

        val tvTitle = TextView(this).apply {
            text = "WORLD SAFE"
            textSize = 26f
            setTextColor(Color.parseColor("#0F172A"))
            setTypeface(null, Typeface.BOLD)
        }
        val tvSubtitle = TextView(this).apply {
            text = "Stay Alert. Stay Safe."
            textSize = 14f
            setTextColor(Color.parseColor("#475569"))
            setPadding(0, dp(2), 0, dp(18))
        }

        val radioTint = ColorStateList(
            arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf(-android.R.attr.state_checked)),
            intArrayOf(Color.parseColor("#0F172A"), Color.parseColor("#64748B"))
        )
        rbLink = createModeRadio("Link", radioTint)
        rbSms = createModeRadio("SMS", radioTint)
        rbPhone = createModeRadio("Phone", radioTint)

        modeGroup = RadioGroup(this).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(rbLink); addView(rbSms); addView(rbPhone)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(14) }
        }

        etMainInput = EditText(this).apply {
            maxLines = 4; textSize = 15f
            setTextColor(Color.parseColor("#0F172A"))
            setHintTextColor(Color.parseColor("#64748B"))
            background = roundedBox("#FFFFFF", "#CBD5E1", 10, 1)
            setPadding(dp(14), dp(12), dp(14), dp(12))
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        }
        etExtraInput = EditText(this).apply {
            maxLines = 3; textSize = 14f; visibility = View.GONE
            setTextColor(Color.parseColor("#0F172A"))
            setHintTextColor(Color.parseColor("#64748B"))
            background = roundedBox("#FFFFFF", "#CBD5E1", 10, 1)
            setPadding(dp(14), dp(12), dp(14), dp(12))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(12) }
        }

        btnScan = AppCompatButton(this).apply {
            text = "Scan Now"; textSize = 16f; isAllCaps = false; setTextColor(Color.WHITE)
            background = roundedBox("#0F172A", "#0F172A", 12, 0)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(52)).apply { topMargin = dp(16) }
        }

        val tvPrivacyNote = TextView(this).apply {
            text = "Privacy: Sirf scan ke liye paste kiya gaya text/link/number HTTPS se server par check hota hai; raw data save nahi hota."
            textSize = 12f; setTextColor(Color.parseColor("#64748B")); setPadding(dp(2), dp(8), dp(2), 0)
        }
        val tvPrivacyLink = TextView(this).apply {
            text = "Privacy Policy dekhein"; textSize = 12f
            setTextColor(Color.parseColor("#2563EB")); setTypeface(null, Typeface.BOLD)
            setPadding(dp(2), dp(6), dp(2), 0)
            setOnClickListener { openPrivacyPolicy() }
        }

        progressBar = ProgressBar(this).apply {
            visibility = View.GONE
            indeterminateTintList = ColorStateList.valueOf(Color.parseColor("#0F172A"))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { gravity = Gravity.CENTER_HORIZONTAL; topMargin = dp(16) }
        }

        val headerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        }
        tvStatusBadge = TextView(this).apply {
            textSize = 17f; setTypeface(null, Typeface.BOLD); setPadding(0, 0, dp(8), 0)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        tvRiskScore = TextView(this).apply {
            textSize = 14f; setTextColor(Color.parseColor("#1E293B")); setTypeface(null, Typeface.BOLD)
        }
        headerRow.addView(tvStatusBadge); headerRow.addView(tvRiskScore)

        tvActionMessage = TextView(this).apply { textSize = 14f; setTextColor(Color.parseColor("#334155")); setPadding(0, dp(8), 0, 0) }
        tvFinalUrl = TextView(this).apply { textSize = 12f; setTextColor(Color.parseColor("#475569")); visibility = View.GONE; setPadding(0, dp(8), 0, 0) }
        tvRulesHeader = TextView(this).apply { text = "Triggered Rules:"; textSize = 13f; setTextColor(Color.parseColor("#0F172A")); setTypeface(null, Typeface.BOLD); visibility = View.GONE; setPadding(0, dp(12), 0, 0) }
        tvTriggeredRules = TextView(this).apply { textSize = 13f; setTextColor(Color.parseColor("#334155")); visibility = View.GONE; setPadding(0, dp(4), 0, 0) }
        tvAiNote = TextView(this).apply { textSize = 12f; setTextColor(Color.parseColor("#4F46E5")); setTypeface(null, Typeface.ITALIC); visibility = View.GONE; setPadding(0, dp(10), 0, 0) }

        btnReport1930 = AppCompatButton(this).apply {
            text = "Call 1930 Cyber Helpline"; isAllCaps = false; visibility = View.GONE; setTextColor(Color.WHITE)
            background = roundedBox("#DC2626", "#DC2626", 10, 0)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(14) }
        }

        cardResult = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; visibility = View.GONE
            setPadding(dp(18), dp(18), dp(18), dp(18))
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(20) }
            addView(headerRow); addView(tvActionMessage); addView(tvFinalUrl)
            addView(tvRulesHeader); addView(tvTriggeredRules); addView(tvAiNote); addView(btnReport1930)
        }

        root.addView(tvTitle); root.addView(tvSubtitle); root.addView(modeGroup)
        root.addView(etMainInput); root.addView(etExtraInput); root.addView(btnScan)
        root.addView(tvPrivacyNote); root.addView(tvPrivacyLink); root.addView(progressBar); root.addView(cardResult)
        scroll.addView(root)
        return scroll
    }

    private fun createModeRadio(label: String, tint: ColorStateList) = RadioButton(this).apply {
        id = View.generateViewId(); text = label; textSize = 15f
        setTextColor(Color.parseColor("#0F172A")); buttonTintList = tint; setPadding(dp(2), 0, dp(16), 0)
    }

    private fun checkModeSilently(mode: ScanMode) {
        modeGroup.check(when (mode) { ScanMode.LINK -> rbLink.id; ScanMode.SMS -> rbSms.id; ScanMode.PHONE -> rbPhone.id })
    }

    private fun attachModeListener() {
        modeGroup.setOnCheckedChangeListener { _, checkedId ->
            val mode = when (checkedId) { rbSms.id -> ScanMode.SMS; rbPhone.id -> ScanMode.PHONE; else -> ScanMode.LINK }
            if (mode != currentMode) applyMode(mode, clearInputs = true)
        }
    }

    private fun applyMode(mode: ScanMode, clearInputs: Boolean) {
        scanJob?.cancel(); setLoading(false); currentMode = mode; etMainInput.error = null
        if (clearInputs) { lastResult = null; cardResult.visibility = View.GONE; etMainInput.setText(""); etExtraInput.setText("") }
        when (mode) {
            ScanMode.LINK -> {
                etMainInput.hint = "Suspicious link paste karein (e.g. bit.ly/...)"
                etMainInput.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
                etMainInput.gravity = Gravity.CENTER_VERTICAL or Gravity.START
                etExtraInput.visibility = View.GONE
            }
            ScanMode.SMS -> {
                etMainInput.hint = "SMS ya WhatsApp message paste karein"
                etMainInput.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
                etMainInput.gravity = Gravity.TOP or Gravity.START
                etExtraInput.hint = "Sender ID (optional)"
                etExtraInput.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
                etExtraInput.filters = arrayOf(InputFilter.LengthFilter(30))
                etExtraInput.visibility = View.VISIBLE
            }
            ScanMode.PHONE -> {
                etMainInput.hint = "Phone number dalein (e.g. +91 9876543210)"
                etMainInput.inputType = InputType.TYPE_CLASS_PHONE
                etMainInput.gravity = Gravity.CENTER_VERTICAL or Gravity.START
                etExtraInput.hint = "Call/SMS context (optional, e.g. RBI KYC)"
                etExtraInput.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
                etExtraInput.filters = arrayOf(InputFilter.LengthFilter(500))
                etExtraInput.visibility = View.VISIBLE
            }
        }
        etMainInput.filters = arrayOf(InputFilter.LengthFilter(mode.maxMainLen))
    }

    private fun performScan() {
        val mainText = etMainInput.text?.toString()?.trim().orEmpty()
        val extraText = etExtraInput.text?.toString()?.trim().orEmpty()
        if (mainText.isEmpty()) {
            etMainInput.error = when (currentMode) {
                ScanMode.LINK -> "Pehle URL enter karein."
                ScanMode.SMS -> "Pehle message enter karein."
                ScanMode.PHONE -> "Pehle phone number enter karein."
            }
            return
        }

        val api = getOrCreateApi(this) ?: return
        scanJob?.cancel()
        scanJob = lifecycleScope.launch {
            setLoading(true)
            try {
                val token = PlayIntegrityHelper.getToken(this@MainActivity, "${currentMode.name}:$mainText")
                val response = when (currentMode) {
                    ScanMode.LINK -> api.scanUrl(token, UrlScanRequest(mainText))
                    ScanMode.SMS -> api.scanSms(token, SmsScanRequest(mainText, extraText.ifBlank { null }))
                    ScanMode.PHONE -> api.scanPhone(token, PhoneScanRequest(mainText, extraText.ifBlank { null }))
                }
                if (response.isSuccessful && response.body() != null) {
                    renderResult(response.body()!!)
                } else {
                    val errMsg = runCatching { gson.fromJson(response.errorBody()?.string(), ApiError::class.java)?.error }.getOrNull()
                    showErrorToast(errMsg ?: "Scan failed (${response.code()}).")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: UnknownHostException) {
                showErrorToast("Internet ya server connect nahi ho raha.")
            } catch (_: ConnectException) {
                showErrorToast("Backend server reachable nahi hai.")
            } catch (_: SocketTimeoutException) {
                showErrorToast("Server response timeout ho gaya.")
            } catch (_: Exception) {
                showErrorToast("Scan mein error aaya. Dobara try karein.")
            } finally {
                setLoading(false)
            }
        }
    }

    private fun renderResult(res: ScanResponse) {
        lastResult = res
        val (bg, border, badgeColor) = when (res.color?.uppercase()) {
            "GREEN" -> Triple("#ECFDF5", "#10B981", "#047857")
            "RED" -> Triple("#FEF2F2", "#EF4444", "#B91C1C")
            "ORANGE" -> Triple("#FFF7ED", "#F97316", "#C2410C")
            else -> Triple("#F1F5F9", "#94A3B8", "#334155")
        }
        cardResult.background = roundedBox(bg, border, 14, 2)
        tvStatusBadge.text = res.statusBadge ?: "UNVERIFIED / CAUTION"
        tvStatusBadge.setTextColor(Color.parseColor(badgeColor))
        tvRiskScore.text = "Score: ${res.riskScore ?: 0}/100"
        tvActionMessage.text = res.message ?: "Apni taraf se verify karein."

        if (!res.finalUrl.isNullOrBlank()) {
            tvFinalUrl.text = "Scanned URL: ${res.finalUrl}"
            tvFinalUrl.visibility = View.VISIBLE
        } else tvFinalUrl.visibility = View.GONE

        val rules = res.triggeredRules?.filterNotNull().orEmpty()
        if (rules.isNotEmpty()) {
            tvRulesHeader.visibility = View.VISIBLE
            tvTriggeredRules.text = rules.joinToString("\n") { "• $it" }
            tvTriggeredRules.visibility = View.VISIBLE
        } else {
            tvRulesHeader.visibility = View.GONE
            tvTriggeredRules.visibility = View.GONE
        }

        val note = res.aiVerification?.note
        if (!note.isNullOrBlank()) {
            tvAiNote.text = "AI Note: $note"
            tvAiNote.visibility = View.VISIBLE
        } else tvAiNote.visibility = View.GONE

        btnReport1930.visibility = if (res.action == "BLOCK_AND_REPORT_1930") View.VISIBLE else View.GONE
        cardResult.visibility = View.VISIBLE
    }

    private fun setLoading(loading: Boolean) {
        progressBar.visibility = if (loading) View.VISIBLE else View.GONE
        btnScan.isEnabled = !loading
        btnScan.alpha = if (loading) 0.6f else 1.0f
    }

    private fun openCyberHelplineDialer() {
        try {
            startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:1930")))
        } catch (_: ActivityNotFoundException) {
            showErrorToast("Dialer open nahi hua. Manually 1930 dial karein.")
        }
    }

    private fun openPrivacyPolicy() {
        if (PRIVACY_POLICY_URL.contains("REPLACE-WITH-")) {
            showErrorToast("Privacy Policy URL abhi set nahi hai.")
            return
        }
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(PRIVACY_POLICY_URL)))
        } catch (_: ActivityNotFoundException) {
            showErrorToast("Browser open nahi hua.")
        }
    }

    private fun showErrorToast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
    private fun dp(value: Int) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value.toFloat(), resources.displayMetrics).toInt()
    private fun roundedBox(fillHex: String, strokeHex: String, radiusDp: Int, strokeDp: Int) = GradientDrawable().apply {
        setColor(Color.parseColor(fillHex))
        cornerRadius = dp(radiusDp).toFloat()
        if (strokeDp > 0) setStroke(dp(strokeDp), Color.parseColor(strokeHex))
    }
}
