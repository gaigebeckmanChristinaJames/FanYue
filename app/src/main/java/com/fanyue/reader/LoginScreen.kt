package com.fanyue.reader

import android.annotation.SuppressLint
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView

/**
 * 站内登录：直接开番茄网页登录页，登录完成后从 CookieManager 读取 Cookie 并持久化。
 * 之后所有请求都带这份 Cookie（与 POf-L 下载器的思路一致）。
 */
@SuppressLint("SetJavaScriptEnabled")
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LoginScreen(onBack: () -> Unit, onSaved: (String) -> Unit) {
    val ctx = LocalContext.current
    var host by remember { mutableStateOf("fanqienovel.com") }
    var msg by remember { mutableStateOf<String?>(null) }

    Scaffold(topBar = {
        TopAppBar(title = {
            Column {
                Text("番茄账号登录", fontSize = 15.sp, modifier = Modifier)
                Text("登录后付费/锁定章才能读到，搜索也更稳", fontSize = 11.sp)
            }
        }, navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.Filled.ArrowBack, "返回") } },
            actions = {
                IconButton(onClick = {
                    val cm = CookieManager.getInstance()
                    val merged = mergeCookies(cm, listOf(
                        "https://$host", "https://fanqienovel.com", "https://passport.snssdk.com", "https://snssdk.com"
                    ))
                    val c = merged
                    if (c.isBlank()) {
                        msg = "还没登录：页面上先完成手机号/抖音登录，再点这里"
                    } else {
                        val needed = c.contains("sessionid") || c.contains("sid_") || c.contains("passport")
                        onSaved(c)
                        msg = if (needed) "已保存登录态" else "已保存 Cookie（未发现登录字段，可能只拿到游客态）"
                    }
                }) { Icon(Icons.Filled.Check, "保存登录态") }
            })
    }) { pad ->
        Box(Modifier.padding(pad).fillMaxSize()) {
            AndroidView(factory = { c ->
                CookieManager.getInstance().setAcceptCookie(true)
                WebView(c).apply {
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.userAgentString = settings.userAgentString
                    webViewClient = object : WebViewClient() {
                        override fun onPageFinished(view: WebView?, url: String?) {
                            url?.let { u ->
                                runCatching { Uri.parse(u).host?.let { h -> if (h.isNotBlank()) host = h } }
                            }
                        }
                    }
                    loadUrl(LOGIN_URL)
                }
            }, modifier = Modifier.fillMaxSize())
            if (msg != null) {
                Surface(Modifier.align(androidx.compose.ui.Alignment.BottomCenter).padding(16.dp),
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.inverseSurface) {
                    Text(msg!!, Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        color = MaterialTheme.colorScheme.inverseOnSurface, fontSize = 12.sp)
                }
            }
        }
    }
}

private const val LOGIN_URL = "https://passport.snssdk.com/passport/login/?aid=1967&service=https%3A%2F%2Ffanqienovel.com%2F"

/** 把多个域下的 Cookie 按 name 去重合并成一条 Cookie 头 */
private fun mergeCookies(cm: CookieManager, urls: List<String>): String {
    val map = LinkedHashMap<String, String>()
    for (u in urls) {
        val raw = runCatching { cm.getCookie(u) }.getOrNull().orEmpty()
        if (raw.isBlank()) continue
        for (part in raw.split(";")) {
            val kv = part.trim()
            if (kv.isEmpty()) continue
            val name = kv.substringBefore("=").trim()
            if (name.isBlank()) continue
            map[name] = kv
        }
    }
    return map.values.joinToString("; ")
}

/** 退出登录：清 Cookie */
fun clearCookie() {
    val cm = CookieManager.getInstance()
    cm.removeAllCookies(null)
    cm.flush()
    Fanqie.cookie = ""
}
