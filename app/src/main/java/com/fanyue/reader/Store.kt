package com.fanyue.reader

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class ShelfBook(
    val bookId: String,
    val name: String,
    val author: String,
    val cover: String,
    val intro: String,
    val chapterCount: Int,
    var lastChapter: Int = 0,
    val chapters: List<Chapter> = emptyList()
)

object Store {
    private fun file(ctx: Context) = File(ctx.filesDir, "shelf.json")
    fun bookDir(ctx: Context, bookId: String) = File(ctx.filesDir, "books/$bookId").apply { mkdirs() }
    fun chapterFile(ctx: Context, bookId: String, itemId: String) = File(bookDir(ctx, bookId), "$itemId.html")

    fun load(ctx: Context): MutableList<ShelfBook> {
        val f = file(ctx)
        if (!f.exists()) return mutableListOf()
        return runCatching {
            val arr = JSONArray(f.readText())
            val out = ArrayList<ShelfBook>()
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val chs = ArrayList<Chapter>()
                val ca = o.optJSONArray("chapters")
                if (ca != null) for (j in 0 until ca.length()) {
                    val c = ca.getJSONObject(j)
                    chs.add(Chapter(c.optString("id"), c.optString("title")))
                }
                out.add(
                    ShelfBook(
                        o.optString("bookId"), o.optString("name"), o.optString("author"),
                        o.optString("cover"), o.optString("intro"), o.optInt("chapterCount"),
                        o.optInt("lastChapter"), chs
                    )
                )
            }
            out
        }.getOrDefault(mutableListOf())
    }

    fun save(ctx: Context, books: List<ShelfBook>) {
        val arr = JSONArray()
        for (b in books) {
            val o = JSONObject()
                .put("bookId", b.bookId).put("name", b.name).put("author", b.author)
                .put("cover", b.cover).put("intro", b.intro)
                .put("chapterCount", b.chapterCount).put("lastChapter", b.lastChapter)
            val ca = JSONArray()
            b.chapters.forEach { ca.put(JSONObject().put("id", it.id).put("title", it.title)) }
            o.put("chapters", ca)
            arr.put(o)
        }
        runCatching { file(ctx).writeText(arr.toString()) }
    }
}

class Prefs(ctx: Context) {
    private val sp = ctx.getSharedPreferences("fanyue", Context.MODE_PRIVATE)
    var fontSize: Int
        get() = sp.getInt("fontSize", 18)
        set(v) = sp.edit().putInt("fontSize", v).apply()
    var dark: Boolean
        get() = sp.getBoolean("dark", false)
        set(v) = sp.edit().putBoolean("dark", v).apply()
    var lineHeight: Float
        get() = sp.getFloat("lineHeight", 1.7f)
        set(v) = sp.edit().putFloat("lineHeight", v).apply()
    var cookie: String
        get() = sp.getString("cookie", "").orEmpty()
        set(v) = sp.edit().putString("cookie", v).apply()
    var lastExport: String?
        get() = sp.getString("lastExport", null)
        set(v) = sp.edit().putString("lastExport", v).apply()
}
