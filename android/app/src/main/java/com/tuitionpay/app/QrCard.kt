package com.tuitionpay.app

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.res.ResourcesCompat
import java.io.File
import java.io.FileOutputStream

/**
 * v1.4.0 branded QR card — one design, three places: Settings (general,
 * no locked amount), Collect (amount + student locked in the QR), and the
 * exported Share/Download image (full card rendered on Canvas at 1080px
 * wide, never a bare QR). The card itself is always light so the QR stays
 * scannable in dark mode too.
 */
object QrCardColors {
    val DeepGreen = Color(0xFF17562F)
    val Mustard = Color(0xFFE8A317)
    val Cream = Color(0xFFFBF7EC)
    val Ink = Color(0xFF1C2420)
    val Muted = Color(0xFF5F6D64)
    val PaleOnGreen = Color(0xFFCFE3D4)
    val Line = Color(0xFFE3DCC8)
}

val CLASS_NAME_EN: String = BuildConfig.CLASS_NAME_EN
val CLASS_NAME_GU: String = BuildConfig.CLASS_NAME_GU
const val GREETING_GU = "જય સ્વામિનારાયણ"
const val GREETING_EN = "Jay Swaminarayan"
const val SCAN_EN = "Scan with any UPI app to pay"
const val SCAN_GU = "ચૂકવવા માટે કોઈપણ UPI એપથી સ્કેન કરો"

/** Everything one card shows. amount=null -> general card (no am=). */
class QrCardData {
    var upiId = ""; var holderName = ""
    var amount: Int? = null; var studentName = ""; var note = "Fees"
    val holder: String get() = holderName.ifBlank { CLASS_NAME_EN }
    val link: String get() = upiLink(upiId, holder, amount, note)
}

fun qrCardData(vm: AppVm, amount: Int? = null, studentName: String = "",
               note: String = "Fees"): QrCardData = QrCardData().apply {
    upiId = vm.upiId; holderName = vm.holderName
    this.amount = amount; this.studentName = studentName; this.note = note
}

@Composable
fun BrandedQrCard(vm: AppVm, data: QrCardData, modifier: Modifier = Modifier) {
    val bmp = remember(data.link) { qrBitmap(data.link, 640) }
    Column(modifier.fillMaxWidth()
        .clip(RoundedCornerShape(18.dp))
        .background(QrCardColors.Cream)
        .border(1.dp, QrCardColors.Line, RoundedCornerShape(18.dp))) {
        // Header: deep green + mustard rule
        Column(Modifier.fillMaxWidth().background(QrCardColors.DeepGreen)
            .padding(horizontal = 18.dp, vertical = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally) {
            Text("$GREETING_GU  •  $GREETING_EN", color = QrCardColors.Mustard,
                fontSize = 12.5.sp, lineHeight = 17.sp, fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center, maxLines = 1,
                overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(3.dp))
            Text("TuitionPay", color = Color.White, fontSize = 25.sp,
                lineHeight = 30.sp, fontWeight = FontWeight.Bold, maxLines = 1)
            Text(if (vm.gu) CLASS_NAME_GU else CLASS_NAME_EN,
                color = Color.White, fontSize = 16.sp, lineHeight = 21.sp,
                fontWeight = FontWeight.Bold, textAlign = TextAlign.Center,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(if (vm.gu) CLASS_NAME_EN else CLASS_NAME_GU,
                color = QrCardColors.PaleOnGreen, fontSize = 12.5.sp,
                lineHeight = 17.sp, fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center, maxLines = 1,
                overflow = TextOverflow.Ellipsis)
        }
        Box(Modifier.fillMaxWidth().height(5.dp).background(QrCardColors.Mustard))
        Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally) {
            if (data.amount != null && data.amount!! > 0) {
                Text(money(data.amount!!), color = QrCardColors.DeepGreen,
                    fontSize = 34.sp, lineHeight = 40.sp,
                    fontWeight = FontWeight.Bold, maxLines = 1)
                if (data.studentName.isNotBlank())
                    Text(data.studentName, color = QrCardColors.Ink,
                        fontSize = 15.sp, lineHeight = 20.sp,
                        fontWeight = FontWeight.Bold, textAlign = TextAlign.Center,
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(12.dp))
            }
            // White QR area with quiet zone — always light, dark-mode safe.
            Box(Modifier.background(Color.White, RoundedCornerShape(14.dp))
                .border(1.5.dp, QrCardColors.Mustard, RoundedCornerShape(14.dp))
                .padding(14.dp)) {
                if (bmp != null) Image(bmp.asImageBitmap(), "UPI QR",
                    Modifier.size(208.dp))
            }
            Spacer(Modifier.height(13.dp))
            Text(data.holder, color = QrCardColors.Ink, fontSize = 15.5.sp,
                lineHeight = 21.sp, fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center, maxLines = 2,
                overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(6.dp))
            Box(Modifier.background(QrCardColors.DeepGreen, RoundedCornerShape(99.dp))
                .padding(horizontal = 14.dp, vertical = 6.dp)) {
                Text(data.upiId, color = Color.White, fontSize = 13.5.sp,
                    lineHeight = 18.sp, fontWeight = FontWeight.Bold, maxLines = 1,
                    overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.height(11.dp))
            Text(if (vm.gu) SCAN_GU else SCAN_EN, color = QrCardColors.DeepGreen,
                fontSize = 13.5.sp, lineHeight = 18.sp,
                fontWeight = FontWeight.Bold, textAlign = TextAlign.Center,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(if (vm.gu) SCAN_EN else SCAN_GU, color = QrCardColors.Muted,
                fontSize = 12.sp, lineHeight = 16.sp,
                fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        // Footer
        Box(Modifier.fillMaxWidth().background(QrCardColors.DeepGreen)
            .padding(horizontal = 18.dp, vertical = 9.dp),
            contentAlignment = Alignment.Center) {
            Text("$GREETING_GU  •  TuitionPay", color = QrCardColors.PaleOnGreen,
                fontSize = 11.5.sp, lineHeight = 15.sp,
                fontWeight = FontWeight.SemiBold, maxLines = 1,
                overflow = TextOverflow.Ellipsis)
        }
    }
}

/* ---------------- exported card image (Canvas, 1080px wide) ---------------- */

private fun cardTypeface(ctx: Context, bold: Boolean): Typeface {
    val res = if (bold) R.font.noto_sans_gujarati_bold
              else R.font.noto_sans_gujarati_semibold
    return try {
        ResourcesCompat.getFont(ctx, res)
            ?: if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
    } catch (e: Exception) {
        if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
    }
}

/** Render the same branded card as a 1080px-wide PNG bitmap. */
fun renderQrCardBitmap(ctx: Context, vm: AppVm, data: QrCardData): Bitmap {
    val w = 1080
    val hasAmount = data.amount != null && data.amount!! > 0
    val h = if (hasAmount) 1740 else 1540
    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val cv = Canvas(bmp)
    val green = 0xFF17562F.toInt(); val mustard = 0xFFE8A317.toInt()
    val cream = 0xFFFBF7EC.toInt(); val ink = 0xFF1C2420.toInt()
    val muted = 0xFF5F6D64.toInt(); val pale = 0xFFCFE3D4.toInt()
    val white = android.graphics.Color.WHITE
    val bold = cardTypeface(ctx, true); val semi = cardTypeface(ctx, false)
    val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }

    fun drawText(s: String, cx: Float, y: Float, size: Float, color: Int,
                 face: Typeface, maxWidth: Float = w - 120f) {
        text.color = color; text.typeface = face; text.textSize = size
        // Shrink to fit — long holder / student / UPI names never overflow.
        while (text.measureText(s) > maxWidth && text.textSize > 22f)
            text.textSize -= 2f
        cv.drawText(s, cx, y, text)
    }
    fun roundRect(l: Float, t: Float, r: Float, b: Float, rad: Float, color: Int) {
        fill.color = color; fill.style = Paint.Style.FILL
        cv.drawRoundRect(RectF(l, t, r, b), rad, rad, fill)
    }

    // Card body + header + footer (clipped to the card outline)
    roundRect(0f, 0f, w.toFloat(), h.toFloat(), 48f, cream)
    cv.save()
    val clip = android.graphics.Path().apply {
        addRoundRect(RectF(0f, 0f, w.toFloat(), h.toFloat()), 48f, 48f,
            android.graphics.Path.Direction.CW) }
    cv.clipPath(clip)
    fill.color = green; cv.drawRect(0f, 0f, w.toFloat(), 330f, fill)
    fill.color = mustard; cv.drawRect(0f, 330f, w.toFloat(), 344f, fill)
    fill.color = green; cv.drawRect(0f, h - 84f, w.toFloat(), h.toFloat(), fill)
    cv.restore()
    // Border
    fill.color = 0xFFE3DCC8.toInt(); fill.style = Paint.Style.STROKE
    fill.strokeWidth = 3f
    cv.drawRoundRect(RectF(2f, 2f, w - 2f, h - 2f), 48f, 48f, fill)
    fill.style = Paint.Style.FILL

    val cx = w / 2f
    drawText("$GREETING_GU  •  $GREETING_EN", cx, 74f, 40f, mustard, bold)
    drawText("TuitionPay", cx, 158f, 78f, white, bold)
    drawText(if (vm.gu) CLASS_NAME_GU else CLASS_NAME_EN, cx, 228f, 50f, white, bold)
    drawText(if (vm.gu) CLASS_NAME_EN else CLASS_NAME_GU, cx, 284f, 40f, pale, semi)

    var y = 344f
    if (hasAmount) {
        drawText(money(data.amount!!), cx, y + 108f, 104f, green, bold)
        y += 128f
        if (data.studentName.isNotBlank()) {
            drawText(data.studentName, cx, y + 52f, 48f, ink, bold)
            y += 72f
        }
    }
    // QR: white box + quiet zone, modules drawn unfiltered (crisp scan)
    val qrSize = 620
    val boxPad = 44
    val boxSize = qrSize + boxPad * 2
    val boxLeft = (w - boxSize) / 2f
    val boxTop = y + 44f
    roundRect(boxLeft, boxTop, boxLeft + boxSize, boxTop + boxSize, 36f, white)
    fill.color = mustard; fill.style = Paint.Style.STROKE; fill.strokeWidth = 5f
    cv.drawRoundRect(RectF(boxLeft, boxTop, boxLeft + boxSize, boxTop + boxSize),
        36f, 36f, fill)
    fill.style = Paint.Style.FILL
    val qr = qrBitmap(data.link, qrSize)
    if (qr != null) {
        val qrPaint = Paint().apply { isFilterBitmap = false; isAntiAlias = false }
        cv.drawBitmap(qr, null,
            Rect((boxLeft + boxPad).toInt(), (boxTop + boxPad).toInt(),
                (boxLeft + boxPad + qrSize).toInt(),
                (boxTop + boxPad + qrSize).toInt()), qrPaint)
    }
    var ty = boxTop + boxSize + 72f
    drawText(data.holder, cx, ty, 50f, ink, bold); ty += 34f
    // UPI ID pill (width follows the text, capped to the card)
    text.typeface = bold; text.textSize = 44f
    while (text.measureText(data.upiId) > w - 260f && text.textSize > 24f)
        text.textSize -= 2f
    val pillW = text.measureText(data.upiId) + 84f
    roundRect(cx - pillW / 2f, ty, cx + pillW / 2f, ty + 76f, 38f, green)
    drawText(data.upiId, cx, ty + 52f, text.textSize, white, bold, w - 200f)
    ty += 76f + 62f
    drawText(if (vm.gu) SCAN_GU else SCAN_EN, cx, ty, 44f, green, bold); ty += 56f
    drawText(if (vm.gu) SCAN_EN else SCAN_GU, cx, ty, 38f, muted, semi)
    drawText("$GREETING_GU  •  TuitionPay", cx, h - 30f, 36f, pale, semi)
    return bmp
}

fun qrCardFile(ctx: Context, vm: AppVm, data: QrCardData, fileName: String): File {
    val bmp = renderQrCardBitmap(ctx, vm, data)
    val dir = File(ctx.cacheDir, "qr").apply { mkdirs() }
    val f = File(dir, fileName)
    FileOutputStream(f).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    return f
}

/** Save the full QR card PNG to Pictures/ShreeHari. API 29+: MediaStore,
 *  no permission. Pre-29: app-specific external Pictures (no permission).
 *  Throws on failure; caller catches and shows a friendly message. */
fun downloadQrCard(ctx: Context, vm: AppVm, data: QrCardData, fileName: String) {
    val f = qrCardFile(ctx, vm, data, fileName)
    if (Build.VERSION.SDK_INT >= 29) {
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            put(MediaStore.Images.Media.RELATIVE_PATH,
                Environment.DIRECTORY_PICTURES + "/ShreeHari")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val uri = ctx.contentResolver.insert(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            ?: throw IllegalStateException("pictures")
        try {
            ctx.contentResolver.openOutputStream(uri)?.use { it.write(f.readBytes()) }
                ?: throw IllegalStateException("pictures")
        } catch (e: Exception) {
            try { ctx.contentResolver.delete(uri, null, null) } catch (_: Exception) { }
            throw e
        }
        values.clear(); values.put(MediaStore.Images.Media.IS_PENDING, 0)
        ctx.contentResolver.update(uri, values, null, null)
    } else {
        val dir = File(ctx.getExternalFilesDir(Environment.DIRECTORY_PICTURES)
            ?: ctx.cacheDir, "ShreeHari").apply { mkdirs() }
        f.copyTo(File(dir, fileName), overwrite = true)
    }
}

fun qrCardFileName(studentName: String = ""): String {
    val slug = studentName.lowercase().replace(Regex("[^a-z0-9]+"), "-")
        .trim('-').take(40)
    return if (slug.isBlank()) "tuitionpay-qr-card.png"
           else "tuitionpay-qr-$slug.png"
}
