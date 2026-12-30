package com.haradashinya.clipboardsync

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import java.io.ByteArrayOutputStream
import java.io.File

const val MAX_BYTES = 50 * 1024 * 1024
const val TYPE_PNG = "image/png"
const val TYPE_TEXT = "text/plain; charset=utf-8"

class Clip(val type: String, val data: ByteArray) {
    fun describe() = if (type == TYPE_PNG) "画像 ${data.size / 1024} KB" else "テキスト"
}

/** PC から受け取ったものに付ける印。これが付いていれば送り返さない。 */
private const val LABEL = "clipboard-sync"

/** クリップボードの中身を送れる形にする。送らないものなら null。重いのでメインスレッドでは呼ばない。 */
fun toClip(context: Context, clip: ClipData): Clip? {
    val desc = clip.description
    if (desc.label == LABEL) return null
    // パスワード管理アプリなどが「秘密」と印を付けたものは送らない
    if (desc.extras?.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE) == true) return null
    if (clip.itemCount == 0) return null

    val item = clip.getItemAt(0)
    item.uri?.let { uri ->
        val type = context.contentResolver.getType(uri)
            ?: (0 until desc.mimeTypeCount).map(desc::getMimeType).firstOrNull { it.startsWith("image/") }
        if (type?.startsWith("image/") == true) return Clip(TYPE_PNG, readPng(context, uri, type))
        if (uri.scheme == "content") return null // 画像以外のファイルは対象外
    }
    val text = item.coerceToText(context)?.toString().orEmpty()
    return if (text.isEmpty()) null else Clip(TYPE_TEXT, text.toByteArray())
}

private fun readPng(context: Context, uri: Uri, type: String): ByteArray {
    val png = if (type == TYPE_PNG) {
        context.contentResolver.openInputStream(uri)!!.use { it.readBytes() }
    } else {
        // 相手が PNG だけを受け付けるので変換する
        val source = ImageDecoder.createSource(context.contentResolver, uri)
        val bitmap = ImageDecoder.decodeBitmap(source) { decoder, _, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        }
        ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
    }
    require(png.size <= MAX_BYTES) { "画像が大きすぎます" }
    return png
}

/** 受け取った内容をクリップボードに入れる。書き込みはアプリが裏にいてもできる。 */
fun applyClip(context: Context, clip: Clip) {
    val data = if (clip.type == TYPE_PNG) {
        val dir = File(context.cacheDir, "images").apply { mkdirs() }
        // 貼り付け中かもしれないので、直前の数枚は残す
        dir.listFiles()?.sortedByDescending { it.lastModified() }?.drop(4)?.forEach { it.delete() }
        val name = "${System.currentTimeMillis()}.png"
        File(dir, name).writeBytes(clip.data)
        ClipData(LABEL, arrayOf(TYPE_PNG), ClipData.Item(ImageProvider.uriFor(name)))
    } else {
        ClipData.newPlainText(LABEL, clip.data.toString(Charsets.UTF_8))
    }
    context.getSystemService(ClipboardManager::class.java).setPrimaryClip(data)
}
