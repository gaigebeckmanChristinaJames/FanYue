package com.fanyue.reader

import android.annotation.SuppressLint
import android.content.Context
import android.os.Bundle
import android.view.ViewGroup
import android.webkit.WebView
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jsoup.Jsoup
import java.io.File

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = Prefs(this)
        setContent {
            FanYueTheme(prefs.dark) { AppRoot(prefs) }
        }
    }
}

@Composable
fun FanYueTheme(dark: Boolean, content: @Composable () -> Unit) {
    val colors = if (dark) darkColorScheme(
        primary = Color(0xFFFF6B6B), background = Color(0xFF121212), surface = Color(0xFF1C1C1E),
        surfaceVariant = Color(0xFF262629)
    ) else lightColorScheme(
        primary = Color(0xFFFF4D4F), background = Color(0xFFFFFFFF), surface = Color(0xFFFFFFFF),
        surfaceVariant = Color(0xFFF4F5F7)
    )
    MaterialTheme(colorScheme = colors, content = content)
}

private data class UiState(
    val tab: Int = 0,
    val detail: BookDetail? = null,
    val readerBook: ShelfBook? = null,
    val readerIndex: Int = 0,
    val login: Boolean = false,
    val toast: String? = null
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppRoot(prefs: Prefs) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    Fanqie.cookie = prefs.cookie
    var state by remember { mutableStateOf(UiState()) }
    val shelf = remember { mutableStateListOf<ShelfBook>().also { it.addAll(Store.load(ctx)) } }
    var busy by remember { mutableStateOf<String?>(null) }
    var searchQuery by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<SearchItem>>(emptyList()) }
    var searched by remember { mutableStateOf(false) }

    fun toast(msg: String) { state = state.copy(toast = msg) }

    fun addToShelf(d: BookDetail) {
        val existing = shelf.indexOfFirst { it.bookId == d.bookId }
        val item = ShelfBook(d.bookId, d.name, d.author, d.cover, d.intro, d.chapters.size, 0, d.chapters)
        if (existing >= 0) shelf[existing] = shelf[existing].copy(chapters = d.chapters, chapterCount = d.chapters.size)
        else shelf.add(0, item)
        Store.save(ctx, shelf)
    }

    if (state.login) {
        LoginScreen(onBack = { state = state.copy(login = false) }, onSaved = { c ->
            prefs.cookie = c
            Fanqie.cookie = c
            state = state.copy(login = false, toast = "登录态已保存，重新打开书籍即可")
        })
        return
    }

    // 阅读器打开时进入全屏阅读界面
    val rb = state.readerBook
    if (rb != null) {
        ReaderScreen(
            book = rb, index = state.readerIndex, prefs = prefs,
            onIndex = { i ->
                val ni = i.coerceIn(0, rb.chapters.lastIndex)
                state = state.copy(readerIndex = ni)
                val pos = shelf.indexOfFirst { it.bookId == rb.bookId }
                if (pos >= 0) {
                    shelf[pos] = shelf[pos].copy(lastChapter = ni)
                    rb.lastChapter = ni
                    Store.save(ctx, shelf)
                }
            },
            onBack = { state = state.copy(readerBook = null) },
            onSaveProgress = { i -> Store.save(ctx, shelf) },
            toast = ::toast
        )
        ToastHost(state.toast) { state = state.copy(toast = null) }
        return
    }

    Scaffold(
        topBar = {
            TopAppBar(title = {
                Column {
                    Text(if (state.detail == null) "番阅" else state.detail!!.name, fontWeight = FontWeight.SemiBold)
                    if (state.detail == null) Text("番茄书库 · 搜索下载阅读", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }, navigationIcon = {
                if (state.detail != null) IconButton(onClick = { state = state.copy(detail = null) }) {
                    Icon(Icons.Filled.ArrowBack, "返回")
                }
            }, actions = {
                if (state.detail != null) {
                    IconButton(onClick = {
                        val d = state.detail!!
                        addToShelf(d); toast("已加入书架")
                    }) { Icon(Icons.Filled.BookmarkAdd, "收藏") }
                }
            })
        },
        bottomBar = {
            if (state.detail == null) NavigationBar {
                val items = listOf(
                    Triple("首页", Icons.Filled.Home, 0),
                    Triple("榜单", Icons.Filled.LocalFireDepartment, 1),
                    Triple("书架", Icons.Filled.MenuBook, 2),
                    Triple("我的", Icons.Filled.Person, 3)
                )
                items.forEach { (label, icon, idx) ->
                    NavigationBarItem(
                        selected = state.tab == idx,
                        onClick = { state = state.copy(tab = idx) },
                        icon = { Icon(icon, label) },
                        label = { Text(label) }
                    )
                }
            }
        }
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            val d = state.detail
            if (d != null) {
                DetailScreen(d, busy, onOpen = { i ->
                    if (shelf.none { it.bookId == d.bookId }) addToShelf(d)
                    val sb = shelf.first { it.bookId == d.bookId }
                    state = state.copy(readerBook = sb, readerIndex = i)
                }, onAdd = { addToShelf(d); toast("已加入书架") }, onDownloadAll = {
                    scope.launch {
                        addToShelf(d)
                        val total = d.chapters.size
                        var ok = 0
                        for ((i, ch) in d.chapters.withIndex()) {
                            busy = "下载中 ${i + 1}/$total（${((i * 100) / total)}%）"
                            val f = Store.chapterFile(ctx, d.bookId, ch.id)
                            if (f.exists() && f.length() > 100) { ok++; continue }
                            var content: ChapterContent? = null
                            repeat(2) {
                                if (content == null) content = runCatching { Fanqie.chapter(ch.id) }.getOrNull()
                            }
                            val cc = content ?: continue
                            ok++
                            withContext(Dispatchers.IO) { f.writeText(cc.html) }
                            val fu = cc.fontUrl
                            if (fu != null) {
                                val ff = File(Store.bookDir(ctx, d.bookId), "font.txt")
                                if (!ff.exists()) withContext(Dispatchers.IO) { ff.writeText(fu) }
                            }
                        }
                        busy = null
                        toast("已缓存 $ok/$total 章到本机")
                    }
                }, onExport = { fmt ->
                    scope.launch {
                        busy = "导出中"
                        val r = runCatching {
                            when (fmt) {
                                "epub" -> exportEpub(ctx, d)
                                "txt" -> exportTxt(ctx, d)
                                else -> exportBook(ctx, d)
                            }
                        }.getOrNull()
                        busy = null
                        toast(r ?: "导出失败：先缓存几章再导出")
                    }
                })
            } else when (state.tab) {
                0 -> HomeScreen(onOpen = { id ->
                    scope.launch {
                        busy = "读取详情"
                        val d = runCatching { Fanqie.detail(id) }.getOrNull()
                        busy = null
                        if (d != null) state = state.copy(detail = d) else toast("详情读取失败，检查网络")
                    }
                }, setBusy = { busy = it }, onSearch = { state = state.copy(tab = 4) })
                1 -> RankScreen(onOpen = { id ->
                    scope.launch {
                        busy = "读取详情"
                        val d = runCatching { Fanqie.detail(id) }.getOrNull()
                        busy = null
                        if (d != null) state = state.copy(detail = d) else toast("详情读取失败")
                    }
                }, setBusy = { busy = it })
                2 -> LibraryScreen(shelf, onOpen = { b ->
                    state = state.copy(readerBook = b, readerIndex = b.lastChapter)
                }, onRemove = { b ->
                    shelf.remove(b); Store.save(ctx, shelf); toast("已移出书架")
                })
                3 -> MineScreen(
                    prefs = prefs, ctx = ctx, toast = ::toast,
                    onClear = { shelf.clear(); Store.save(ctx, shelf); toast("书架已清空") },
                    loggedIn = Fanqie.cookie.isNotBlank(),
                    onLogin = { state = state.copy(login = true) },
                    onLogout = {
                        clearCookie(); prefs.cookie = ""
                        toast("已退出番茄账号")
                    }
                )
                4 -> SearchScreen(searchQuery, { searchQuery = it }, results, searched, busy, onSearch = {
                    val directId = Regex("(\\d{15,19})").find(searchQuery)?.groupValues?.get(1)
                    if (directId != null) {
                        scope.launch {
                            busy = "读取详情"
                            val d = runCatching { Fanqie.detail(directId) }.getOrNull()
                            busy = null
                            if (d != null) state = state.copy(detail = d) else toast("这个书籍 ID 打不开，检查网络")
                        }
                    } else scope.launch {
                        busy = "搜索中"
                        results = runCatching { Fanqie.search(searchQuery) }.getOrDefault(emptyList())
                        searched = true; busy = null
                    }
                }, onOpen = { item ->
                    scope.launch {
                        busy = "读取详情"
                        val d = runCatching { Fanqie.detail(item.bookId) }.getOrNull()
                        busy = null
                        if (d != null) state = state.copy(detail = d) else toast("详情读取失败，检查网络")
                    }
                }, onBack = { state = state.copy(tab = 0) })
            }
            if (busy != null) {
                Surface(Modifier.align(Alignment.BottomCenter).padding(16.dp), shape = RoundedCornerShape(24.dp),
                    color = MaterialTheme.colorScheme.primaryContainer) {
                    Row(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(10.dp)); Text(busy!!)
                    }
                }
            }
            ToastHost(state.toast) { state = state.copy(toast = null) }
        }
    }
}

@Composable
fun ToastHost(msg: String?, clear: () -> Unit) {
    if (msg == null) return
    LaunchedEffect(msg) { kotlinx.coroutines.delay(1800); clear() }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
        Surface(Modifier.padding(bottom = 84.dp), shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.inverseSurface) {
            Text(msg, Modifier.padding(horizontal = 16.dp, vertical = 10.dp), color = MaterialTheme.colorScheme.inverseOnSurface)
        }
    }
}

@Composable
fun LibraryScreen(shelf: List<ShelfBook>, onOpen: (ShelfBook) -> Unit, onRemove: (ShelfBook) -> Unit) {
    if (shelf.isEmpty()) {
        EmptyHint(Icons.Filled.MenuBook, "书架还是空的", "去「搜索」里找一本，或粘贴书籍链接")
        return
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        items(shelf, key = { it.bookId }) { b ->
            BookCard(b.name, b.author, b.cover, b.intro, "${b.chapterCount} 章", onClick = { onOpen(b) }, onLong = { onRemove(b) })
        }
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun BookCard(name: String, author: String, cover: String, intro: String, tag: String, onClick: () -> Unit,
             modifier: Modifier = Modifier.fillMaxWidth(), onLong: (() -> Unit)? = null) {
    Card(shape = RoundedCornerShape(20.dp), modifier = modifier.combinedClickable(onClick = onClick, onLongClick = onLong)) {
        Row(Modifier.padding(12.dp)) {
            Box(Modifier.size(64.dp, 88.dp).clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceVariant)) {
                if (cover.isNotBlank()) AsyncImage(model = cover, contentDescription = name, modifier = Modifier.fillMaxSize())
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(name, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(author, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                Spacer(Modifier.height(6.dp))
                Text(intro.replace("\n", " "), fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(6.dp))
                AssistChip(onClick = onClick, label = { Text(tag, fontSize = 11.sp) })
            }
        }
    }
}

@Composable
fun EmptyHint(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, sub: String) {
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(icon, null, Modifier.size(64.dp), tint = MaterialTheme.colorScheme.outline)
        Spacer(Modifier.height(12.dp))
        Text(title, fontWeight = FontWeight.SemiBold)
        Text(sub, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
fun SearchScreen(q: String, onQ: (String) -> Unit, results: List<SearchItem>, searched: Boolean, busy: String?, onSearch: () -> Unit, onOpen: (SearchItem) -> Unit, onBack: () -> Unit) {
    Column(Modifier.fillMaxSize().padding(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.Filled.ArrowBack, "返回") }
            Text("搜索", fontWeight = FontWeight.SemiBold)
        }
        OutlinedTextField(
            value = q, onValueChange = onQ, singleLine = true, modifier = Modifier.fillMaxWidth(),
            placeholder = { Text("书名 / 作者，或粘贴书籍链接") },
            leadingIcon = { Icon(Icons.Filled.Search, null) },
            shape = RoundedCornerShape(16.dp)
        )
        Spacer(Modifier.height(8.dp))
        Button(onClick = onSearch, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp), enabled = q.isNotBlank()) {
            Text(if (busy == "搜索中") "搜索中…" else "搜索")
        }
        Spacer(Modifier.height(10.dp))
        if (results.isNotEmpty()) {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                items(results) { r ->
                    BookCard(r.name, r.author, r.cover, r.intro, r.bookId, onClick = { onOpen(r) })
                }
            }
        } else if (searched) {
            EmptyHint(Icons.Filled.SearchOff, "没有结果", "换个关键词，或直接粘贴 fanqienovel.com/page/xxxx 的链接")
        }
    }
}

@Composable
fun RankScreen(onOpen: (String) -> Unit, setBusy: (String?) -> Unit) {
    val scope = rememberCoroutineScope()
    var groups by remember { mutableStateOf<List<Pair<String, List<Fanqie.RankBook>>>>(emptyList()) }
    var sel by remember { mutableStateOf(0) }
    var err by remember { mutableStateOf<String?>(null) }

    fun load() {
        scope.launch {
            setBusy("加载榜单")
            groups = runCatching { Fanqie.ranks() }.getOrDefault(emptyList())
            setBusy(null)
            sel = 0
            err = if (groups.isEmpty()) "榜单接口没有返回数据" else null
        }
    }
    LaunchedEffect(Unit) { load() }

    Column(Modifier.fillMaxSize()) {
        if (groups.isNotEmpty()) {
            ScrollableTabRow(selectedTabIndex = sel.coerceIn(0, groups.lastIndex), edgePadding = 12.dp) {
                groups.forEachIndexed { i, g ->
                    Tab(selected = sel == i, onClick = { sel = i }, text = { Text(g.first.ifBlank { "榜 ${i + 1}" }) })
                }
            }
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                val books = groups.getOrNull(sel)?.second.orEmpty()
                itemsIndexed(books) { i, b ->
                    Row(Modifier.fillMaxWidth().clickable { onOpen(b.bookId) }) {
                        Text("${i + 1}", Modifier.width(28.dp), fontWeight = FontWeight.Bold,
                            color = if (i < 3) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.outline)
                        BookCard(
                            name = b.name, author = b.author, cover = b.cover,
                            intro = listOfNotNull(b.category, b.score.takeIf { it.isNotBlank() && it != "0" }?.let { "★$it" }, b.words,
                                b.chapters.takeIf { it > 0 }?.let { "$it 章" }).joinToString(" · "),
                            tag = b.category.ifBlank { "榜单" },
                            onClick = { onOpen(b.bookId) }, modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        } else {
            Column(Modifier.fillMaxSize().padding(20.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(Icons.Filled.LocalFireDepartment, null, Modifier.size(56.dp), tint = MaterialTheme.colorScheme.outline)
                Spacer(Modifier.height(10.dp))
                Text(err ?: "加载榜单…", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(14.dp))
                Button(onClick = { load() }, shape = RoundedCornerShape(12.dp)) { Text("重试") }
            }
        }
    }
}

@Composable
fun MineScreen(prefs: Prefs, ctx: Context, toast: (String) -> Unit, onClear: () -> Unit,
               loggedIn: Boolean, onLogin: () -> Unit, onLogout: () -> Unit) {
    val scope = rememberCoroutineScope()
    var font by remember { mutableStateOf(prefs.fontSize) }
    var dark by remember { mutableStateOf(prefs.dark) }
    var diag by remember { mutableStateOf<String?>(null) }
    var loginState by remember { mutableStateOf(loggedIn) }
    LaunchedEffect(loggedIn) { loginState = loggedIn }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
        Text("番茄账号", fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(6.dp))
        Card(shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(14.dp)) {
                Text(if (loginState) "已登录（请求已带 Cookie）" else "未登录：付费章只能读到预览", fontSize = 13.sp)
                Spacer(Modifier.height(8.dp))
                Row {
                    if (!loginState) Button(onClick = onLogin, shape = RoundedCornerShape(12.dp)) { Text("登录番茄账号") }
                    else OutlinedButton(onClick = { onLogout(); loginState = false }, shape = RoundedCornerShape(12.dp)) { Text("退出登录") }
                }
            }
        }
        Spacer(Modifier.height(16.dp))
        Text("阅读设置", fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(8.dp))
        Text("字号 $font", fontSize = 13.sp)
        Slider(value = font.toFloat(), onValueChange = { font = it.toInt(); prefs.fontSize = it.toInt() }, valueRange = 12f..34f)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("深色模式", Modifier.weight(1f))
            Switch(checked = dark, onCheckedChange = { dark = it; prefs.dark = it })
        }
        Spacer(Modifier.height(16.dp))
        Text("诊断", fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(8.dp))
        Button(onClick = {
            scope.launch { diag = "检测中…"; diag = Fanqie.diagnose(ctx) }
        }, shape = RoundedCornerShape(14.dp)) { Text("网络自检") }
        if (diag != null) {
            Surface(Modifier.fillMaxWidth().padding(top = 10.dp), shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
                Text(diag!!, Modifier.padding(12.dp), fontSize = 12.sp)
            }
        }
        Spacer(Modifier.height(16.dp))
        Text("书架", fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(8.dp))
        OutlinedButton(onClick = onClear) { Text("清空书架") }
        Spacer(Modifier.height(20.dp))
        Text("关于", fontWeight = FontWeight.SemiBold)
        Text("番阅 1.0.2 · UI 参考 轻小说文库 2.0，数据来自番茄小说网页公开页面。仅用于个人备份阅读，请遵守平台条款。",
            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
fun DetailScreen(d: BookDetail, busy: String?, onOpen: (Int) -> Unit, onAdd: () -> Unit, onDownloadAll: () -> Unit, onExport: (String) -> Unit) {
    val ctx = LocalContext.current
    var showExport by remember { mutableStateOf(false) }
    if (showExport) {
        AlertDialog(onDismissRequest = { showExport = false }, title = { Text("导出格式") },
            text = {
                Column {
                    Text("HTML：内嵌番茄字体，浏览器打开字形正确", fontSize = 13.sp)
                    Text("EPUB：放进阅读器，同样内嵌字体", fontSize = 13.sp)
                    Text("TXT：纯文本，免费章可读；含混淆字形的会提示失败", fontSize = 13.sp)
                }
            },
            confirmButton = {
                Row {
                    TextButton(onClick = { showExport = false; onExport("txt") }) { Text("TXT") }
                    TextButton(onClick = { showExport = false; onExport("html") }) { Text("HTML") }
                    TextButton(onClick = { showExport = false; onExport("epub") }) { Text("EPUB") }
                }
            })
    }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.padding(16.dp)) {
            Box(Modifier.size(92.dp, 128.dp).clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surfaceVariant)) {
                if (d.cover.isNotBlank()) AsyncImage(model = d.cover, contentDescription = d.name, modifier = Modifier.fillMaxSize())
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(d.name, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(d.author, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(6.dp))
                Text("共 ${d.chapters.size} 章", fontSize = 12.sp)
                Spacer(Modifier.height(8.dp))
                Row {
                    Button(onClick = { if (d.chapters.isNotEmpty()) onOpen(0) }, shape = RoundedCornerShape(12.dp)) { Text("开始阅读") }
                    Spacer(Modifier.width(8.dp))
                    OutlinedButton(onClick = onAdd, shape = RoundedCornerShape(12.dp)) { Text("加入书架") }
                }
            }
        }
        Text(d.intro.replace("\\n", "\n"), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp), maxLines = 5, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(10.dp))
        Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("目录", fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            TextButton(onClick = onDownloadAll, enabled = busy == null) { Text(if (busy == null) "缓存全书" else busy) }
            TextButton(onClick = { showExport = true }, enabled = busy == null) { Text("导出") }
        }
        HorizontalDivider()
        LazyColumn(Modifier.weight(1f)) {
            itemsIndexed(d.chapters) { i, c ->
                val cached = Store.chapterFile(ctx, d.bookId, c.id).let { it.exists() && it.length() > 100 }
                Row(Modifier.fillMaxWidth().clickable { onOpen(i) }.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(c.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 14.sp, modifier = Modifier.weight(1f))
                    if (cached) Icon(Icons.Filled.DownloadDone, null, Modifier.size(14.dp), tint = MaterialTheme.colorScheme.primary)
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant)
            }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReaderScreen(book: ShelfBook, index: Int, prefs: Prefs, onIndex: (Int) -> Unit, onBack: () -> Unit, onSaveProgress: (Int) -> Unit, toast: (String) -> Unit) {
    val ctx = LocalContext.current
    val idx = index
    var html by remember { mutableStateOf<String?>(null) }
    var fontUrl by remember { mutableStateOf<String?>(null) }
    var err by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(idx) {
        html = null; err = null
        if (book.chapters.isEmpty()) { err = "这本书还没有目录"; return@LaunchedEffect }
        val ch = book.chapters[idx.coerceIn(0, book.chapters.lastIndex)]
        val cached = Store.chapterFile(ctx, book.bookId, ch.id)
        if (cached.exists() && cached.length() > 100) {
            html = cached.readText()
            fontUrl = runCatching { File(Store.bookDir(ctx, book.bookId), "font.txt").readText() }.getOrNull()
        } else {
            val c = runCatching { Fanqie.chapter(ch.id) }.getOrNull()
            if (c == null) err = "正文加载失败，检查网络" else {
                html = c.html; fontUrl = c.fontUrl
                runCatching { cached.writeText(c.html) }
                if (c.fontUrl != null) runCatching { File(Store.bookDir(ctx, book.bookId), "font.txt").writeText(c.fontUrl) }
            }
        }
    }

    Scaffold(topBar = {
        TopAppBar(title = {
            Column {
                Text(book.name, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                Text(book.chapters.getOrNull(idx)?.title ?: "", fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }, navigationIcon = { IconButton(onClick = { onSaveProgress(idx); onBack() }) { Icon(Icons.Filled.ArrowBack, "返回") } },
            actions = {
                IconButton(onClick = { onIndex(idx - 1) }, enabled = idx > 0) { Icon(Icons.Filled.ChevronLeft, "上一章") }
                IconButton(onClick = { onIndex(idx + 1) }, enabled = idx < book.chapters.lastIndex) { Icon(Icons.Filled.ChevronRight, "下一章") }
            })
    }, bottomBar = {
        Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface).padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("${idx + 1}/${book.chapters.size}", fontSize = 12.sp)
            var fs by remember { mutableStateOf(prefs.fontSize.toFloat()) }
            Slider(value = fs, onValueChange = { fs = it; prefs.fontSize = it.toInt() }, valueRange = 12f..30f, modifier = Modifier.weight(1f).padding(horizontal = 12.dp))
        }
    }) { pad ->
        Box(Modifier.padding(pad).fillMaxSize()) {
            val content = html
            if (content == null) {
                if (err != null) EmptyHint(Icons.Filled.CloudOff, "加载失败", err!!)
                else Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator(); Spacer(Modifier.height(10.dp)); Text("正在取正文…", fontSize = 12.sp)
                }
            } else {
                AndroidView(factory = { c ->
                    WebView(c).apply {
                        layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                        setBackgroundColor(0)
                        settings.javaScriptEnabled = false
                        settings.textZoom = 100
                    }
                }, update = { wv ->
                    val dark = prefs.dark
                    val fg = if (dark) "#E7E9EE" else "#20242B"
                    val bg = if (dark) "#101114" else "#FCFCFD"
                    val face = if (fontUrl != null) "@font-face{font-family:FP;src:url('${fontUrl}') format('woff2');} body{font-family:FP,serif;}" else "body{font-family:serif;}"
                    val css = """
                        <style>$face
                        body{color:$fg;background:$bg;font-size:${prefs.fontSize}px;line-height:${prefs.lineHeight};
                        margin:0;padding:16px 18px 80px 18px;word-wrap:break-word;}
                        p{margin:0 0 0.9em 0;text-indent:2em;}
                        img{max-width:100%;height:auto;}
                        </style>
                    """.trimIndent()
                    wv.loadDataWithBaseURL("https://fanqienovel.com/", css + content, "text/html", "utf-8", null)
                })
                // 上下滚动到底自动下一章
                Row(Modifier.align(Alignment.BottomEnd).padding(16.dp)) {
                    if (idx > 0) FilledIconButton(onClick = { onIndex(idx - 1) }) { Icon(Icons.Filled.NavigateBefore, null) }
                    Spacer(Modifier.width(8.dp))
                    if (idx < book.chapters.lastIndex) FilledIconButton(onClick = { onIndex(idx + 1) }) { Icon(Icons.Filled.NavigateNext, null) }
                }
            }
        }
    }
}

/** 把已缓存的章节打包成一个自包含 HTML（内嵌番茄混淆字体，浏览器里显示正常） */
suspend fun exportBook(ctx: Context, d: BookDetail): String? = withContext(Dispatchers.IO) {
    val dir = Store.bookDir(ctx, d.bookId)
    val cached = d.chapters.filter { Store.chapterFile(ctx, d.bookId, it.id).let { f -> f.exists() && f.length() > 100 } }
    if (cached.isEmpty()) return@withContext null
    val fontUrl = runCatching { File(dir, "font.txt").readText().trim() }.getOrNull()
    val fontB64 = fontUrl?.let { u -> runCatching { Fanqie.getBytes(u) }.getOrNull() }
        ?.takeIf { it.isNotEmpty() }
        ?.let { android.util.Base64.encodeToString(it, android.util.Base64.NO_WRAP) }
    val face = if (fontB64 != null) "@font-face{font-family:FP;src:url(data:font/woff2;base64,$fontB64) format('woff2');}" else ""
    val sb = StringBuilder()
    sb.append("<!doctype html><html><head><meta charset='utf-8'><meta name='viewport' content='width=device-width,initial-scale=1'>")
    sb.append("<title>").append(d.name).append("</title><style>")
    sb.append(face)
    sb.append("body{font-family:FP,serif;max-width:760px;margin:0 auto;padding:16px;line-height:1.8;color:#222}")
    sb.append("h1{text-align:center;font-size:22px}h2{font-size:15px;color:#666;margin-top:2em}")
    sb.append("p{margin:0 0 .9em;text-indent:2em}img{max-width:100%}</style></head><body>")
    sb.append("<h1>").append(d.name).append("</h1>")
    for (c in cached) {
        sb.append("<h2>").append(c.title.replace("<", "&lt;")).append("</h2>")
        sb.append(Store.chapterFile(ctx, d.bookId, c.id).readText())
    }
    sb.append("</body></html>")
    val outDir = File(ctx.getExternalFilesDir(android.os.Environment.DIRECTORY_DOWNLOADS) ?: ctx.filesDir, "番阅")
    outDir.mkdirs()
    val out = File(outDir, d.name.replace("/", "_") + ".html")
    out.writeText(sb.toString())
    "已导出到 Download/Android/data/${ctx.packageName}/files/Download/番阅/${out.name}（${cached.size} 章）"
}

/** 打包 EPUB：章节 + 内嵌番茄字体，阅读器里字形正确 */
suspend fun exportEpub(ctx: Context, d: BookDetail): String? = withContext(Dispatchers.IO) {
    val dir = Store.bookDir(ctx, d.bookId)
    val cached = d.chapters.filter { Store.chapterFile(ctx, d.bookId, it.id).let { f -> f.exists() && f.length() > 100 } }
    if (cached.isEmpty()) return@withContext null
    val fontBytes = runCatching {
        val u = File(dir, "font.txt").readText().trim()
        Fanqie.getBytes(u)
    }.getOrNull()?.takeIf { it.isNotEmpty() }

    val outDir = File(ctx.getExternalFilesDir(android.os.Environment.DIRECTORY_DOWNLOADS) ?: ctx.filesDir, "番阅")
    outDir.mkdirs()
    val out = File(outDir, d.name.replace("/", "_") + ".epub")
    java.util.zip.ZipOutputStream(out.outputStream().buffered()).use { zip ->
        // mimetype 必须第一个、不压缩
        val mime = "application/epub+zip".toByteArray()
        val crc = java.util.zip.CRC32().apply { update(mime) }.value
        zip.putNextEntry(java.util.zip.ZipEntry("mimetype").apply {
            method = java.util.zip.ZipEntry.STORED; size = mime.size.toLong(); this.crc = crc
        })
        zip.write(mime); zip.closeEntry()
        fun text(name: String, content: String) {
            zip.putNextEntry(java.util.zip.ZipEntry(name)); zip.write(content.toByteArray(Charsets.UTF_8)); zip.closeEntry()
        }
        text("META-INF/container.xml", """<?xml version="1.0" encoding="UTF-8"?>
<container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
  <rootfiles><rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/></rootfiles>
</container>""")

        val items = StringBuilder()
        val navs = StringBuilder()
        val files = StringBuilder()
        for ((i, c) in cached.withIndex()) {
            val name = "ch$i.xhtml"
            val raw = Store.chapterFile(ctx, d.bookId, c.id).readText()
            text("OEBPS/$name", """<?xml version="1.0" encoding="UTF-8"?>
<html xmlns="http://www.w3.org/1999/xhtml"><head><meta charset="utf-8"/><title>${c.title.replace("<", "&lt;")}</title>
<link rel="stylesheet" type="text/css" href="style.css"/></head><body><h2>${c.title.replace("<", "&lt;")}</h2>$raw</body></html>""")
            items.append("<item id=\"ch$i\" href=\"$name\" media-type=\"application/xhtml+xml\"/>\n")
            navs.append("<li><a href=\"$name\">${c.title.replace("<", "&lt;")}</a></li>\n")
            files.append("<itemref idref=\"ch$i\"/>\n")
        }
        if (fontBytes != null) {
            zip.putNextEntry(java.util.zip.ZipEntry("OEBPS/font.woff2")); zip.write(fontBytes); zip.closeEntry()
            items.append("<item id=\"font\" href=\"font.woff2\" media-type=\"font/woff2\"/>\n")
        }
        text("OEBPS/style.css", "@font-face{font-family:FP;src:url(font.woff2) format('woff2');}" +
            "body{font-family:FP,serif;line-height:1.8;margin:1em}p{margin:0 0 .9em;text-indent:2em}h2{font-size:1.1em;margin:1.6em 0 .6em}")
        text("OEBPS/nav.xhtml", """<?xml version="1.0" encoding="UTF-8"?>
<html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops"><head><meta charset="utf-8"/><title>目录</title></head>
<body><nav epub:type="toc"><h1>${d.name.replace("<", "&lt;")}</h1><ul>
$navs</ul></nav></body></html>""")
        text("OEBPS/content.opf", """<?xml version="1.0" encoding="UTF-8"?>
<package xmlns="http://www.idpf.org/2007/opf" version="3.0" unique-identifier="bookid">
<metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
<dc:identifier id="bookid">urn:uuid:${d.bookId}-fanyue</dc:identifier>
<dc:title>${d.name.replace("<", "&lt;")}</dc:title><dc:creator>${d.author.replace("<", "&lt;")}</dc:creator>
<dc:language>zh-CN</dc:language></metadata>
<manifest><item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/>
<item id="css" href="style.css" media-type="text/css"/>
$items</manifest><spine>
$files</spine></package>""")
    }
    "已导出 EPUB：Download/Android/data/${ctx.packageName}/files/Download/番阅/${out.name}（${cached.size} 章）"
}

/** TXT 导出：只在正文里没有混淆私用区字符时可用（免费章多数仍混淆，会明确报错） */
suspend fun exportTxt(ctx: Context, d: BookDetail): String = withContext(Dispatchers.IO) {
    val cached = d.chapters.filter { Store.chapterFile(ctx, d.bookId, it.id).let { f -> f.exists() && f.length() > 100 } }
    if (cached.isEmpty()) throw IllegalStateException("还没缓存章节")
    val sb = StringBuilder()
    sb.append(d.name).append("\n").append(d.author).append("\n\n")
    var obf = 0
    for (c in cached) {
        val html = Store.chapterFile(ctx, d.bookId, c.id).readText()
        if (Fanqie.hasObfuscation(html)) { obf++; continue }
        sb.append(c.title).append("\n\n")
        sb.append(Jsoup.parse(html).text().replace("\u00a0", " ")).append("\n\n")
    }
    if (obf > 0) throw IllegalStateException("有 $obf 章正文仍是番茄混淆字形，TXT 会乱码，改用 EPUB/HTML")
    val outDir = File(ctx.getExternalFilesDir(android.os.Environment.DIRECTORY_DOWNLOADS) ?: ctx.filesDir, "番阅")
    outDir.mkdirs()
    val out = File(outDir, d.name.replace("/", "_") + ".txt")
    out.writeText(sb.toString())
    "已导出 TXT：Download/番阅/${out.name}（${cached.size} 章）"
}

/** 首页：搜索入口 + 推荐榜书目（番茄风格纵向列表） */
@Composable
fun HomeScreen(onOpen: (String) -> Unit, setBusy: (String?) -> Unit, onSearch: () -> Unit) {
    val scope = rememberCoroutineScope()
    var list by remember { mutableStateOf<List<Fanqie.RankBook>>(emptyList()) }
    var err by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        setBusy("加载推荐")
        val g = runCatching { Fanqie.ranks() }.getOrDefault(emptyList())
        list = g.firstOrNull()?.second.orEmpty()
        setBusy(null)
        if (list.isEmpty()) err = "推荐接口没返回数据，下拉重试"
    }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Surface(onClick = onSearch, shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surfaceVariant,
                modifier = Modifier.weight(1f).height(44.dp)) {
                Row(Modifier.padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Search, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.width(8.dp))
                    Text("搜书名、作者，或粘贴书籍链接", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Spacer(Modifier.width(8.dp))
            TextButton(onClick = onSearch) { Text("搜索") }
        }
        if (list.isEmpty()) {
            Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                Text(err ?: "加载中…", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(12.dp))
                OutlinedButton(onClick = {
                    scope.launch {
                        setBusy("加载推荐")
                        list = runCatching { Fanqie.ranks() }.getOrDefault(emptyList()).firstOrNull()?.second.orEmpty()
                        setBusy(null)
                        err = if (list.isEmpty()) "还是没有数据，去「我的」跑一次网络自检" else null
                    }
                }) { Text("重试") }
            }
        } else {
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)) {
                item {
                    Row(Modifier.padding(vertical = 8.dp)) {
                        Text("热门推荐", fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                    }
                }
                itemsIndexed(list) { i, b -> BookRow(i + 1, b, onOpen) }
            }
        }
    }
}

@Composable
fun BookRow(rank: Int, b: Fanqie.RankBook, onOpen: (String) -> Unit) {
    Row(Modifier.fillMaxWidth().clickable { onOpen(b.bookId) }.padding(vertical = 8.dp)) {
        Text("$rank", Modifier.width(22.dp).padding(top = 6.dp), fontSize = 13.sp,
            fontWeight = FontWeight.Bold, color = if (rank <= 3) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline)
        Box(Modifier.size(56.dp, 76.dp).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surfaceVariant)) {
            if (b.cover.isNotBlank()) AsyncImage(model = b.cover, contentDescription = b.name, modifier = Modifier.fillMaxSize())
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f).padding(top = 2.dp)) {
            Text(b.name, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(3.dp))
            Text(b.author, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            Spacer(Modifier.height(3.dp))
            Text(listOfNotNull(b.category, b.score.takeIf { it.isNotBlank() && it != "0" }?.let { "★$it" }, b.words)
                .joinToString(" · "), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        }
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f))
}
