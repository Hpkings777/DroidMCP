package com.droidmcp.agent.security

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import com.droidmcp.agent.accessibility.RawUiNode

/**
 * On-device privacy redactor that strips passwords, 6-digit OTPs, and Luhn-valid payment card
 * numbers before accessibility trees, screen text, or screenshots leave the device.
 */
object SensitiveDataRedactor {

    const val MASK_PASSWORD = "[REDACTED_PASSWORD]"
    const val MASK_OTP = "[REDACTED_OTP]"
    const val MASK_CARD = "[REDACTED_CARD]"

    private val OTP_CONTEXT_REGEX = Regex(
        """\b(?:otp|code|verification|verify|passcode|pin|2fa|two[- ]factor|auth(?:entication)?|one[- ]time|security)\b""",
        RegexOption.IGNORE_CASE
    )
    private val SIX_DIGIT_OTP_REGEX = Regex("""(?<!\d)\d{6}(?!\d)""")
    private val CARD_CANDIDATE_REGEX = Regex("""(?<!\d)(?:\d[ -]?){13,19}(?!\d)""")

    fun redactText(text: String?, isPasswordField: Boolean = false): String? {
        if (text == null) return null
        if (text.isBlank()) return text
        if (isPasswordField) return MASK_PASSWORD

        var out = redactPaymentCards(text)
        if (OTP_CONTEXT_REGEX.containsMatchIn(out)) {
            out = SIX_DIGIT_OTP_REGEX.replace(out, MASK_OTP)
        }
        return out
    }

    fun redactPaymentCards(input: String): String {
        return CARD_CANDIDATE_REGEX.replace(input) { match ->
            val raw = match.value
            val digits = raw.filter { it.isDigit() }
            if (digits.length in 13..19 && isValidLuhn(digits)) {
                MASK_CARD
            } else {
                raw
            }
        }
    }

    fun isValidLuhn(digits: String): Boolean {
        if (digits.length !in 13..19 || digits.any { !it.isDigit() }) return false
        var sum = 0
        var doubleNext = false
        for (i in digits.length - 1 downTo 0) {
            var d = digits[i] - '0'
            if (doubleNext) {
                d *= 2
                if (d > 9) d -= 9
            }
            sum += d
            doubleNext = !doubleNext
        }
        return sum % 10 == 0
    }

    fun redactRawNodes(roots: List<RawUiNode>): List<RawUiNode> = roots.map { redactNode(it) }

    private fun redactNode(node: RawUiNode): RawUiNode {
        val redactedText = redactText(node.text, isPasswordField = node.password)
        val redactedDesc = redactText(node.contentDescription, isPasswordField = node.password)
        val redactedChildren = if (node.children.isEmpty()) emptyList() else node.children.map { redactNode(it) }
        return node.copy(
            text = redactedText,
            contentDescription = redactedDesc,
            children = redactedChildren
        )
    }

    fun collectPasswordRects(roots: List<RawUiNode>): List<Rect> {
        val rects = mutableListOf<Rect>()
        fun walk(node: RawUiNode) {
            if (node.password && node.visibleToUser && node.bounds.width > 4 && node.bounds.height > 4) {
                rects.add(Rect(node.bounds.left, node.bounds.top, node.bounds.right, node.bounds.bottom))
            }
            node.children.forEach { walk(it) }
        }
        roots.forEach { walk(it) }
        return rects
    }

    /**
     * Paints opaque privacy shields over every password-field rectangle on a screenshot [Bitmap]
     * prior to encoding so sensitive password inputs are never sent to remote models or mirrors.
     */
    fun maskRectsOnBitmap(
        source: Bitmap,
        rects: List<Rect>,
        screenWidthPx: Int = source.width,
        screenHeightPx: Int = source.height
    ): Bitmap {
        if (rects.isEmpty() || source.width <= 0 || source.height <= 0) return source
        val mutable = if (source.isMutable) source else source.copy(Bitmap.Config.ARGB_8888, true)
        val canvas = Canvas(mutable)
        val scaleX = if (screenWidthPx > 0) mutable.width.toFloat() / screenWidthPx.toFloat() else 1f
        val scaleY = if (screenHeightPx > 0) mutable.height.toFloat() / screenHeightPx.toFloat() else 1f

        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(248, 18, 22, 30)
            style = Paint.Style.FILL
        }
        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(140, 148, 163, 184)
            style = Paint.Style.STROKE
            strokeWidth = 2f
        }
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(215, 226, 232, 240)
            textAlign = Paint.Align.CENTER
            textSize = (mutable.height * 0.016f).coerceIn(16f, 32f)
        }

        val pad = 4f
        for (r in rects) {
            val left = (r.left * scaleX - pad).coerceIn(0f, mutable.width.toFloat())
            val top = (r.top * scaleY - pad).coerceIn(0f, mutable.height.toFloat())
            val right = (r.right * scaleX + pad).coerceIn(left, mutable.width.toFloat())
            val bottom = (r.bottom * scaleY + pad).coerceIn(top, mutable.height.toFloat())
            if (right - left <= 2f || bottom - top <= 2f) continue
            val rectF = RectF(left, top, right, bottom)
            canvas.drawRoundRect(rectF, 10f, 10f, fillPaint)
            canvas.drawRoundRect(rectF, 10f, 10f, borderPaint)
            if (rectF.height() >= 22f && rectF.width() >= 64f) {
                val baseline = rectF.centerY() - ((textPaint.descent() + textPaint.ascent()) / 2f)
                canvas.drawText("••••••", rectF.centerX(), baseline, textPaint)
            }
        }
        return mutable
    }
}
