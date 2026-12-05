package com.example.morningconnect

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * 오늘의 룩 사진 → 5부위 색. 사진을 긴 변 1024px JPEG 로 줄여 우리 서버(Cloudflare Worker, server/)로 보내고
 * 서버가 Claude 로 색을 알아내 돌려줌. API 키는 서버에만 있음. 사진은 어디에도 저장하지 않음.
 */
object LookFromPhoto {
    private const val ENDPOINT = "https://morningconnect-look.morningconnect.workers.dev/look"
    private const val MAX_SIDE = 1024
    private const val JPEG_QUALITY = 85

    /** 화면에 그대로 보여줄 수 있는 실패 이유 */
    class Failure(message: String) : Exception(message)

    suspend fun analyze(context: Context, uri: Uri): ColorStripLook = withContext(Dispatchers.IO) {
        val jpeg = shrink(context, uri) ?: throw Failure("사진을 열 수 없어요")
        val body = try {
            post(jpeg)
        } catch (e: IOException) {
            throw Failure("인터넷 연결을 확인해 주세요")
        }
        val o = JSONObject(body)
        fun part(key: String) = o.optString(key).takeIf { !o.isNull(key) }
            ?.let { ColorStripLook.SHORT_NAMES.indexOf(it) }?.takeIf { it >= 0 }
        // 가방 종류: 서버 값(backpack/shoulder/hand) → ColorStripLook.BAG_STYLES 번호
        fun style(key: String, default: Int) = when (o.optString(key)) {
            "backpack" -> ColorStripLook.BACKPACK
            "shoulder" -> ColorStripLook.SHOULDER
            "hand" -> ColorStripLook.HAND
            else -> default
        }
        ColorStripLook(
            part("top"), part("bottom"), part("shoes"), part("bag"), part("hat"),
            bagStyle = style("bag_style", ColorStripLook.BACKPACK),
            bag2 = part("bag2"), bag2Style = style("bag2_style", ColorStripLook.HAND),
        )
    }

    private fun post(jpeg: ByteArray): String {
        val conn = URL(ENDPOINT).openConnection() as HttpURLConnection
        try {
            conn.requestMethod = "POST"
            conn.connectTimeout = 10_000
            conn.readTimeout = 60_000  // Claude 가 사진을 보는 데 몇 초 걸림
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "image/jpeg")
            conn.setFixedLengthStreamingMode(jpeg.size)
            conn.outputStream.use { it.write(jpeg) }
            val code = conn.responseCode
            if (code == 200) return conn.inputStream.bufferedReader().use { it.readText() }
            throw Failure(
                when (code) {
                    429, 503 -> "지금은 사용하는 사람이 많아요. 잠시 후 다시 해 주세요"
                    413 -> "사진이 너무 커요"
                    422 -> "이 사진은 분석할 수 없어요. 다른 사진으로 해 주세요"
                    else -> "색을 알아보지 못했어요. 잠시 후 다시 해 주세요"
                }
            )
        } finally {
            conn.disconnect()
        }
    }

    // 긴 변 MAX_SIDE 로 줄이고 사진 방향(EXIF)대로 돌려 JPEG 로
    private fun shrink(context: Context, uri: Uri): ByteArray? {
        val cr = context.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        // 크기만 읽기: 이때 decodeStream 은 항상 null 을 돌려주므로 결과가 아니라 bounds 로 판단
        val stream = cr.openInputStream(uri) ?: return null
        stream.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= MAX_SIDE) sample *= 2
        val decoded = cr.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
        } ?: return null

        val rotation = try {
            cr.openInputStream(uri)?.use {
                when (ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                    ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                    ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                    ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                    else -> 0f
                }
            } ?: 0f
        } catch (e: IOException) { 0f }

        val scale = minOf(1f, MAX_SIDE.toFloat() / maxOf(decoded.width, decoded.height))
        val m = Matrix().apply { postScale(scale, scale); postRotate(rotation) }
        val out = Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, m, true)
        return ByteArrayOutputStream().use { bytes ->
            out.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, bytes)
            if (out !== decoded) out.recycle()
            decoded.recycle()
            bytes.toByteArray()
        }
    }
}
