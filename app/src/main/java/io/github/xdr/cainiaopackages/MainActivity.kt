package io.github.xdr.cainiaopackages

import android.Manifest
import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.Bundle
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.edit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

private const val LOGIN_URL = "https://h5.m.taobao.com/mlapp/olist.html"

class ParcelApplication : android.app.Application(), coil.ImageLoaderFactory {
    override fun newImageLoader() = coil.ImageLoader.Builder(this).okHttpClient(parcelHttp).build()
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        WebAccounts.cleanup(applicationContext)
        setContent {
            ParcelTheme {
                Surface(Modifier.fillMaxSize()) { ParcelApp() }
            }
        }
    }
}

internal fun copy(c: Context, value: String) {
    if (value.isBlank()) return
    (c.getSystemService(ClipboardManager::class.java) ?: return).setPrimaryClip(ClipData.newPlainText("包裹信息", value))
    if (Build.VERSION.SDK_INT < 33) Toast.makeText(c, "已复制", Toast.LENGTH_SHORT).show()
}

internal fun message(e: Exception) = when (e) {
    is SessionRequired -> e.message.orEmpty()
    is CarrierSessionRequired -> e.message.orEmpty()
    is ApiFailure -> e.message.orEmpty()
    else -> "网络或本地数据异常，请稍后重试"
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ParcelApp() {
    val activityContext = LocalContext.current
    val c = activityContext.applicationContext
    val colors = LocalParcelColors.current
    val scope = rememberCoroutineScope()
    var snapshot by remember { mutableStateOf<Snapshot?>(null) }
    var login by remember { mutableStateOf(false) }
    var account by remember { mutableStateOf(false) }
    var confirmLogout by remember { mutableStateOf<Channel?>(null) }
    var carrierLogin by remember { mutableStateOf<Channel?>(null) }
    var initialQuery by remember { mutableStateOf<ManualParcel?>(null) }
    var queryOpen by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<Parcel?>(null) }
    var copyParcel by remember { mutableStateOf<Parcel?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    var tab by remember { mutableStateOf(Tab.ACTIVE) }
    var channel by remember { mutableStateOf<Channel?>(null) }
    val listState = rememberLazyListState()
    var pulling by remember { mutableStateOf(false) }
    LaunchedEffect(pulling) { if (pulling) { delay(450); pulling = false } }
    var search by remember { mutableStateOf("") }
    var filters by remember { mutableStateOf<Filters>(emptyMap()) }
    var showFilters by remember { mutableStateOf(false) }
    var accounts by remember { mutableStateOf<Map<Channel, String>>(emptyMap()) }
    var states by remember { mutableStateOf<Map<Channel, AccountState>>(emptyMap()) }
    val prefs = remember { c.getSharedPreferences("settings", Context.MODE_PRIVATE) }
    var compact by remember { mutableStateOf(prefs.getBoolean("compact", false)) }
    var stationGrouping by remember { mutableStateOf(prefs.getBoolean("stationGrouping", false)) }
    var choosing by remember { mutableStateOf(false) }
    var chosen by remember { mutableStateOf<List<String>>(emptyList()) }
    var copyDialog by remember { mutableStateOf<Pair<Int, String>?>(null) }
    var noteParcel by remember { mutableStateOf<Parcel?>(null) }
    var noteText by remember { mutableStateOf("") }
    var confirmArchive by remember { mutableStateOf(false) }
    var toast by remember { mutableStateOf<String?>(null) }
    var toastJob by remember { mutableStateOf<Job?>(null) }

    DisposableEffect(Unit) { onDispose { toastJob?.cancel() } }

    fun showToast(msg: String) {
        toast = msg
        toastJob?.cancel()
        toastJob = scope.launch {
            delay(1800)
            toast = null
        }
    }

    LaunchedEffect(tab, channel, search, filters) { listState.scrollToItem(0) }

    fun toggle(no: String) {
        if (no.isBlank()) return
        val key = AccountPolicy.normalized(no)
        chosen = if (chosen.any { AccountPolicy.normalized(it) == key }) {
            chosen.filter { AccountPolicy.normalized(it) != key }
        } else {
            AccountPolicy.numbers(chosen + no)
        }
    }

    fun stopChoosing() { choosing = false; chosen = emptyList() }

    LaunchedEffect(accounts) {
        stopChoosing()
        noteParcel = null
        copyParcel = null
        confirmArchive = false
    }

    val loggedIn = accounts.isNotEmpty()
    val expiredCount = states.values.count { it == AccountState.EXPIRED }
    var background by remember { mutableStateOf(ParcelNotifications.enabled(c)) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }

    suspend fun restore() {
        val (ids, checks, cache) = withContext(Dispatchers.IO) {
            Triple(ParcelRepository.accounts(c), ParcelRepository.states(c), ParcelRepository.cached(c))
        }
        if (accounts != ids) {
            selected = null; initialQuery = null; filters = emptyMap(); search = ""; showFilters = false
        }
        accounts = ids; states = checks; snapshot = cache
    }

    fun refresh(only: Channel? = null, full: Boolean = false, manual: Boolean = false) {
        if (busy || (!manual && accounts.isEmpty())) return
        busy = true; error = ""
        scope.launch {
            try {
                snapshot = if (manual) ParcelRepository.refreshManual(c)
                else ParcelRepository.refresh(c, only, full) { progress ->
                    val checks = ParcelRepository.states(c)
                    withContext(Dispatchers.Main) { snapshot = progress; states = checks }
                }
                error = snapshot?.warnings.orEmpty().joinToString("\n")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = message(e)
                restore()
            } finally {
                states = withContext(Dispatchers.IO) { ParcelRepository.states(c) }
                busy = false
                pulling = false
            }
        }
    }

    fun loginFor(ch: Channel) {
        if (!busy) {
            if (ch == Channel.TAOBAO) login = true else carrierLogin = ch
        }
    }

    fun closeLogin(done: Channel? = null) {
        login = false
        carrierLogin = null
        scope.launch {
            restore()
            if (done != null) {
                filters = emptyMap(); tab = Tab.ACTIVE; channel = null; search = ""
                if (done in accounts) refresh(done) else error = "未检测到登录状态，请在官方网页完成登录"
            }
        }
    }

    LaunchedEffect(Unit) { restore(); if (accounts.isNotEmpty()) refresh() }
    val resuming = rememberUpdatedState(!busy && !login && carrierLogin == null && !queryOpen)
    DisposableEffect(activityContext) {
        val owner = activityContext as? androidx.lifecycle.LifecycleOwner
        var paused = false
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_PAUSE) paused = true
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME && paused && resuming.value) {
                paused = false
                scope.launch { restore() }
            }
        }
        owner?.lifecycle?.addObserver(observer)
        onDispose { owner?.lifecycle?.removeObserver(observer) }
    }

    BackHandler(login || carrierLogin != null || queryOpen || selected != null || account || choosing) {
        when {
            login || carrierLogin != null -> closeLogin()
            queryOpen -> { queryOpen = false; states = ParcelRepository.states(c) }
            selected != null -> { selected = null; states = ParcelRepository.states(c) }
            account -> account = false
            choosing -> stopChoosing()
        }
    }

    carrierLogin?.let { ch ->
        val site = WebSite.forChannel(ch)
        when {
            ch == Channel.PDD -> PddLoginScreen(onCancel = { closeLogin() }, onDone = { closeLogin(ch) })
            site != null && ch != Channel.ZTO -> WebAccountLogin(site, onCancel = { closeLogin() }, onDone = { closeLogin(ch) })
            else -> CarrierLoginScreen(ch, onCancel = { closeLogin() }, onDone = { closeLogin(ch) })
        }
        return
    }
    if (login) {
        LoginScreen(onCancel = { closeLogin() }, onDone = {
            CookieManager.getInstance().flush()
            SessionLedger.reset(c, Channel.TAOBAO)
            closeLogin(Channel.TAOBAO)
        })
        return
    }

    fun openQuery(item: ManualParcel? = null) { initialQuery = item; queryOpen = true }
    fun removeManual(no: String) {
        scope.launch { snapshot = ParcelRepository.update(c) { it.copy(manual = it.manual.filter { m -> m.mailNo != no }) } }
    }

    if (queryOpen) {
        QueryScreen(
            initialQuery,
            snapshot?.recent.orEmpty(),
            onBack = { queryOpen = false; states = ParcelRepository.states(c) },
            onQuery = { no ->
                val result = ParcelRepository.manual(c, no)
                snapshot = result.first
                result.second
            },
            onClear = { scope.launch { snapshot = ParcelRepository.update(c) { it.copy(recent = emptyList()) } } },
            onRemove = { number -> scope.launch { snapshot = ParcelRepository.update(c) { it.copy(recent = it.recent - number) } } }
        )
        return
    }
    selected?.let { p ->
        DetailScreen(p, onBack = { selected = null; states = ParcelRepository.states(c) })
        return
    }
    if (account) {
        AccountScreen(
            accounts = accounts.keys,
            states = states,
            busy = busy,
            background = background,
            updated = snapshot?.updated ?: 0L,
            lastSync = snapshot?.lastSync.orEmpty(),
            pending = snapshot?.pending.orEmpty(),
            compact = compact,
            groupStations = stationGrouping,
            onCompact = { compact = it; prefs.edit { putBoolean("compact", it) } },
            onGroupStations = { stationGrouping = it; prefs.edit { putBoolean("stationGrouping", it) } },
            onRefresh = { target, full -> refresh(target, full) },
            onBack = { account = false },
            onLogin = { loginFor(it) },
            onBackground = { enabled ->
                background = enabled
                ParcelNotifications.setEnabled(c, enabled)
                if (enabled && Build.VERSION.SDK_INT >= 33) permission.launch(Manifest.permission.POST_NOTIFICATIONS)
            },
            onLogout = { confirmLogout = it }
        )
        confirmLogout?.let { ch ->
            AlertDialog(
                onDismissRequest = { confirmLogout = null },
                title = { Text("退出" + ch.label + "登录？") },
                text = { Text("将停止此渠道同步并清理其缓存。手动输入的运单号和最近查询会保留，其他渠道保持登录。") },
                dismissButton = { TextButton(onClick = { confirmLogout = null }) { Text("取消") } },
                confirmButton = {
                    TextButton(onClick = {
                        confirmLogout = null
                        busy = true
                        scope.launch {
                            try {
                                ParcelRepository.logout(c, ch)
                                restore()
                                error = ""
                                if (accounts.isEmpty()) {
                                    ParcelNotifications.setEnabled(c, false)
                                    background = false
                                }
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                error = message(e)
                            } finally {
                                busy = false
                            }
                        }
                    }) { Text("退出登录", color = colors.statusDanger) }
                }
            )
        }
        if (error.isNotBlank()) {
            AlertDialog(
                onDismissRequest = { error = "" },
                title = { Text("提示") },
                text = { Text(error) },
                confirmButton = { TextButton(onClick = { error = "" }) { Text("确定") } }
            )
        }
        return
    }

    val notes = snapshot?.notes.orEmpty()
    val view = remember(snapshot, search, filters, channel, stationGrouping) {
        ParcelList(snapshot, search, filters, channel, stationGrouping)
    }
    val groups = remember(view, tab) { view.groups(tab) }
    val counts = remember(view, tab) { view.channelCounts(tab) }
    val visibleNumbers = remember(view, tab, choosing) {
        if (!choosing) emptyList() else AccountPolicy.numbers(
            if (tab == Tab.MANUAL) view.manual.map { it.mailNo }
            else groups.flatMap { it.second }.map { it.mailNo }
        )
    }
    val selectedKeys = remember(chosen) { chosen.map(AccountPolicy::normalized).toSet() }
    val visibleKeys = remember(visibleNumbers) { visibleNumbers.map(AccountPolicy::normalized).toSet() }
    val allSelected = visibleNumbers.isNotEmpty() && visibleNumbers.all { AccountPolicy.normalized(it) in selectedKeys }
    val pickupCodes = if (choosing) AccountPolicy.codes(chosen, snapshot?.parcels.orEmpty()) else emptyList()
    val archivable = if (choosing) AccountPolicy.archived(chosen, snapshot?.parcels.orEmpty()) else emptySet()
    val archivedCount = snapshot?.archived.orEmpty().size

    Scaffold(
        containerColor = colors.canvas,
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        if (choosing) "已选 ${chosen.size}" else "我的快递",
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                navigationIcon = {
                    if (!choosing) {
                        TextButton(onClick = { account = true }) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                Text("账号", fontWeight = FontWeight.SemiBold)
                                if (expiredCount > 0) {
                                    Box(Modifier.size(7.dp).background(colors.statusAmber, CircleShape))
                                }
                            }
                        }
                    }
                },
                actions = {
                    if (choosing) {
                        TextButton(onClick = { stopChoosing() }) { Text("取消") }
                        TextButton(
                            onClick = {
                                chosen = if (allSelected) chosen.filterNot { AccountPolicy.normalized(it) in visibleKeys }
                                else AccountPolicy.numbers(chosen + visibleNumbers)
                            },
                            enabled = visibleNumbers.isNotEmpty()
                        ) { Text(if (allSelected) "取消全选" else "全选") }
                    } else {
                        TextButton(onClick = { choosing = true }) { Text("多选") }
                        TextButton(onClick = { openQuery() }) { Text("查件") }
                    }
                }
            )
        },
        bottomBar = {
            if (choosing) {
                Surface(color = colors.card, tonalElevation = 3.dp) {
                    Column {
                        HorizontalDivider(color = colors.divider)
                        Row(
                            Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 8.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            TextButton(onClick = { chosen = emptyList() }) { Text("清空") }
                            Button(
                                onClick = {
                                    val count = chosen.size
                                    copy(c, chosen.joinToString("\n"))
                                    stopChoosing()
                                    copyDialog = count to "运单号"
                                },
                                enabled = chosen.isNotEmpty(),
                                shape = RoundedCornerShape(12.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = colors.brandButton, contentColor = Color.White)
                            ) { Text("复制单号") }
                            TextButton(
                                onClick = {
                                    val count = pickupCodes.size
                                    copy(c, pickupCodes.joinToString("\n"))
                                    stopChoosing()
                                    copyDialog = count to "取件码"
                                },
                                enabled = pickupCodes.isNotEmpty()
                            ) { Text("取件码") }
                            TextButton(onClick = { confirmArchive = true }, enabled = archivable.isNotEmpty() && !busy) { Text("归档") }
                        }
                    }
                }
            }
        }
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            Column(Modifier.fillMaxSize().background(colors.canvas)) {
                OutlinedTextField(
                    value = search,
                    onValueChange = { search = it },
                    singleLine = true,
                    placeholder = { Text(if (tab == Tab.MANUAL) "搜索手动运单" else "运单号、商品、驿站或备注") },
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                    trailingIcon = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (search.isNotEmpty()) {
                                TextButton(onClick = { search = "" }, contentPadding = PaddingValues(horizontal = 4.dp)) {
                                    Text("×", color = colors.textSecondary)
                                }
                            }
                            TextButton(onClick = { showFilters = true }, enabled = tab != Tab.MANUAL) {
                                val count = filters.values.sumOf { it.size }
                                Text(
                                    if (count == 0) "筛选" else "筛选 · $count",
                                    color = if (count == 0) colors.textSecondary else colors.brand,
                                    fontWeight = if (count == 0) FontWeight.Normal else FontWeight.SemiBold
                                )
                            }
                        }
                    }
                )

                ParcelTabs(
                    view = view,
                    tab = tab,
                    channel = channel,
                    counts = counts,
                    accounts = accounts.keys,
                    states = states,
                    onTab = { tab = it },
                    onChannel = { channel = if (channel == it) null else it },
                    onLogin = { loginFor(it) }
                )

                PullToRefreshBox(
                    isRefreshing = pulling,
                    onRefresh = {
                        if (!busy && (loggedIn || tab == Tab.MANUAL)) {
                            pulling = true
                            refresh(manual = tab == Tab.MANUAL)
                        }
                    },
                    modifier = Modifier.weight(1f)
                ) {
                    LazyColumn(
                        Modifier.fillMaxSize(),
                        state = listState,
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        // 1. Sync Error Banner
                        if (error.isNotBlank() && tab != Tab.MANUAL) {
                            item(key = "error-banner") {
                                Card(
                                    Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(14.dp),
                                    colors = CardDefaults.cardColors(containerColor = colors.statusAmberSurface),
                                    border = BorderStroke(0.75.dp, colors.statusAmberBorder)
                                ) {
                                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                            Text("同步提示", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = colors.statusAmber, modifier = Modifier.weight(1f))
                                            TextButton(onClick = { error = "" }, contentPadding = PaddingValues(horizontal = 6.dp)) {
                                                Text("×", color = colors.textSecondary)
                                            }
                                        }
                                        Meta(error)
                                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                            if (loggedIn) {
                                                FilledTonalButton(onClick = { refresh() }, enabled = !busy, shape = RoundedCornerShape(12.dp)) {
                                                    Text("重试同步", color = colors.statusAmber)
                                                }
                                            }
                                            if (expiredCount > 0) {
                                                FilledTonalButton(onClick = { account = true }, shape = RoundedCornerShape(12.dp)) {
                                                    Text("账号管理", color = colors.brand)
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        // 2. Active Filter Pill Bar
                        if (filters.isNotEmpty() && tab != Tab.MANUAL) {
                            item(key = "filter-bar") {
                                Surface(
                                    Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(12.dp),
                                    color = colors.brandSoft,
                                    border = BorderStroke(0.75.dp, colors.brandBorder)
                                ) {
                                    Row(Modifier.padding(horizontal = 14.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                                        Text(
                                            "已筛选 ${filters.values.sumOf { it.size }} 项 · 共 ${view.scopedCount} 件",
                                            Modifier.weight(1f),
                                            style = MaterialTheme.typography.bodySmall,
                                            fontWeight = FontWeight.Medium
                                        )
                                        TextButton(onClick = { showFilters = true }) { Text("调整", color = colors.brand) }
                                        TextButton(onClick = { filters = emptyMap() }) { Text("清除", color = colors.textSecondary) }
                                    }
                                }
                            }
                        }

                        // 3. Glance Overview & Sync Status Bar
                        if (tab != Tab.MANUAL && loggedIn) {
                            if ((tab == Tab.ACTIVE || tab == Tab.ALL) && filters.isEmpty() && search.isBlank()) {
                                item(key = "overview") { ParcelOverview(view, tab) { tab = it } }
                            }
                            item(key = "sync-status") {
                                SyncStatusBar(
                                    busy = busy,
                                    pending = snapshot?.pending.orEmpty(),
                                    updated = snapshot?.updated ?: 0L,
                                    expiredCount = expiredCount,
                                    onOpenAccounts = { account = true },
                                    onRefresh = { refresh() }
                                )
                            }
                        }

                        // 4. Official Pickup Apps card on READY tab
                        if (tab == Tab.READY && !choosing) {
                            item(key = "pickup-apps") { OfficialPickupApps() }
                        }

                        // 5. Feed Content
                        if (tab == Tab.MANUAL) {
                            if (view.manual.isEmpty()) {
                                item(key = "manual-empty") {
                                    ParcelEmptyCard(
                                        badgeText = "查",
                                        title = if (search.isBlank()) "还没有手动查询记录" else "没有匹配的手动运单",
                                        message = if (search.isBlank()) "输入运单号查询物流，成功查到的包裹会自动保存在这里方便追踪。" else "试试更换搜索关键词。",
                                        actionTitle = if (search.isBlank()) "查询快递单号" else null,
                                        onAction = if (search.isBlank()) ({ openQuery() }) else null
                                    )
                                }
                            } else {
                                item(key = "manual-header") {
                                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        ParcelSectionHeader(title = "手动查询", count = view.manual.size, accent = colors.brand) {
                                            Surface(
                                                shape = RoundedCornerShape(50),
                                                color = colors.brandSoft,
                                                modifier = Modifier.clip(RoundedCornerShape(50)).clickable(enabled = !busy) { refresh(manual = true) }
                                            ) {
                                                Text(
                                                    if (busy) "刷新中…" else "↻ 全部刷新",
                                                    Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
                                                    style = MaterialTheme.typography.labelMedium,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = colors.brand
                                                )
                                            }
                                        }
                                        OutlinedButton(onClick = { openQuery() }, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp)) {
                                            Text("添加手动查件")
                                        }
                                    }
                                }
                                items(view.manual, key = { "manual:" + it.mailNo }, contentType = { "manual" }) { m ->
                                    Card(
                                        onClick = { if (choosing) toggle(m.mailNo) else openQuery(m) },
                                        modifier = Modifier.fillMaxWidth(),
                                        shape = RoundedCornerShape(16.dp),
                                        colors = CardDefaults.cardColors(containerColor = colors.card),
                                        border = BorderStroke(0.75.dp, colors.cardBorder)
                                    ) {
                                        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            if (choosing) Checkbox(AccountPolicy.normalized(m.mailNo) in selectedKeys, { toggle(m.mailNo) })
                                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                                    Text(
                                                        m.mailNo,
                                                        Modifier.weight(1f),
                                                        fontFamily = FontFamily.Monospace,
                                                        fontWeight = FontWeight.SemiBold,
                                                        style = MaterialTheme.typography.titleSmall,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                    if (m.trace.status.isNotBlank()) ParcelBadge(m.trace.status, colors.brand)
                                                }
                                                val sub = listOf(m.trace.company, ParcelFormatting.relativeTime(m.updated))
                                                    .filter { it.isNotBlank() }
                                                    .joinToString(" · ")
                                                if (sub.isNotBlank()) Meta(sub)
                                                val latest = m.trace.nodes.firstOrNull()?.text.orEmpty()
                                                if (latest.isNotBlank()) {
                                                    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(9.dp), color = colors.subtleInset) {
                                                        Text(latest, Modifier.padding(horizontal = 10.dp, vertical = 7.dp), maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
                                                    }
                                                } else {
                                                    Meta("刷新后查看当前轨迹")
                                                }
                                            }
                                            if (!choosing) {
                                                Box {
                                                    var open by remember { mutableStateOf(false) }
                                                    TextButton(onClick = { open = true }, contentPadding = PaddingValues(horizontal = 6.dp)) {
                                                        Text("⋯", style = MaterialTheme.typography.titleMedium, color = colors.textSecondary)
                                                    }
                                                    DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                                                        val fields = listOf(
                                                            "运单号" to m.mailNo,
                                                            "快递公司" to m.trace.company,
                                                            "物流信息" to m.trace.nodes.firstOrNull()?.text.orEmpty()
                                                        )
                                                        for ((name, value) in fields) {
                                                            if (value.isNotBlank()) {
                                                                DropdownMenuItem(text = { Text("复制$name") }, onClick = {
                                                                    open = false
                                                                    copy(c, value)
                                                                    showToast("已复制$name")
                                                                })
                                                            }
                                                        }
                                                        DropdownMenuItem(text = { Text("多选运单号") }, onClick = { open = false; choosing = true; toggle(m.mailNo) })
                                                        DropdownMenuItem(text = { Text("删除记录", color = colors.statusDanger) }, onClick = { open = false; removeManual(m.mailNo) })
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        } else if (!loggedIn) {
                            item(key = "onboarding") {
                                ParcelEmptyCard(
                                    badgeText = "包",
                                    title = "连接你的快递账号",
                                    message = "统一追踪淘宝、京东、拼多多、顺丰、丰巢、中通、圆通等 9 大渠道，凭据仅保存于本机。",
                                    actionTitle = "去连接账号",
                                    onAction = { account = true }
                                )
                            }
                        } else {
                            val renderSection: LazyListScope.(String, List<Parcel>, Color, Boolean, Boolean) -> Unit = { title, items, accent, showStationToggle, showCompactToggle ->
                                if (items.isNotEmpty()) {
                                    item(key = "sec-$title") {
                                        ParcelSectionHeader(title = title, count = items.size, accent = accent) {
                                            when {
                                                showStationToggle && items.size > 1 -> {
                                                    Surface(
                                                        shape = RoundedCornerShape(50),
                                                        color = if (stationGrouping) colors.statusReadySurface else colors.muted,
                                                        modifier = Modifier.clip(RoundedCornerShape(50)).clickable {
                                                            stationGrouping = !stationGrouping
                                                            prefs.edit { putBoolean("stationGrouping", stationGrouping) }
                                                        }
                                                    ) {
                                                        Text(
                                                            if (stationGrouping) "按驿站" else "按时间",
                                                            Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                                            style = MaterialTheme.typography.labelSmall,
                                                            fontWeight = FontWeight.Medium,
                                                            color = if (stationGrouping) colors.statusReady else colors.textSecondary
                                                        )
                                                    }
                                                }
                                                showCompactToggle && items.size > 1 -> {
                                                    Surface(
                                                        shape = RoundedCornerShape(50),
                                                        color = colors.muted,
                                                        modifier = Modifier.clip(RoundedCornerShape(50)).clickable {
                                                            compact = !compact
                                                            prefs.edit { putBoolean("compact", compact) }
                                                        }
                                                    ) {
                                                        Text(
                                                            if (compact) "标准视图" else "紧凑视图",
                                                            Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                                            style = MaterialTheme.typography.labelSmall,
                                                            fontWeight = FontWeight.Medium,
                                                            color = colors.textSecondary
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                    if (showStationToggle && stationGrouping) {
                                        view.stationGroups.forEach { (stationName, stationParcels) ->
                                            item(key = "st-$stationName") {
                                                Row(
                                                    Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 2.dp),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                                ) {
                                                    Text(stationName, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, color = colors.textPrimary)
                                                    Text("${stationParcels.size} 件", style = MaterialTheme.typography.labelSmall, color = colors.textSecondary)
                                                }
                                            }
                                            items(stationParcels, key = { it.id }, contentType = { "parcel" }) { p ->
                                                ParcelCard(
                                                    p = p,
                                                    onClick = { if (choosing) toggle(p.mailNo) else selected = p },
                                                    onLong = { if (choosing) toggle(p.mailNo) else copyParcel = p },
                                                    compact = compact,
                                                    note = notes[p.id].orEmpty(),
                                                    choosing = choosing,
                                                    checked = AccountPolicy.normalized(p.mailNo) in selectedKeys,
                                                    onCopied = { showToast(it) }
                                                )
                                            }
                                        }
                                    } else {
                                        items(items, key = { it.id }, contentType = { if (compact && it.signed) "compact" else "parcel" }) { p ->
                                            ParcelCard(
                                                p = p,
                                                onClick = { if (choosing) toggle(p.mailNo) else selected = p },
                                                onLong = { if (choosing) toggle(p.mailNo) else copyParcel = p },
                                                compact = compact,
                                                note = notes[p.id].orEmpty(),
                                                choosing = choosing,
                                                checked = AccountPolicy.normalized(p.mailNo) in selectedKeys,
                                                onCopied = { showToast(it) }
                                            )
                                        }
                                    }
                                }
                            }

                            val isEmptyTab = when (tab) {
                                Tab.ACTIVE -> view.activeCount == 0
                                Tab.ALL -> view.scopedCount == 0
                                Tab.READY -> view.ready.isEmpty()
                                Tab.TRANSIT -> view.transitCount == 0
                                Tab.SIGNED -> view.signed.isEmpty()
                                Tab.FRIEND -> view.friends.isEmpty()
                                Tab.SENT -> view.sent.isEmpty()
                                Tab.MANUAL -> true
                            }

                            if (isEmptyTab) {
                                item(key = "empty-scope") {
                                    EmptyScopeCard(
                                        busy = busy,
                                        tab = tab,
                                        channel = channel,
                                        state = channel?.let { states[it] ?: AccountState.NOT_LOGGED_IN },
                                        view = view,
                                        search = search,
                                        filters = filters,
                                        onShowAll = { tab = Tab.ALL },
                                        onOpenAccounts = { account = true },
                                        onLogin = { loginFor(it) },
                                        onRefreshChannel = { refresh(it) },
                                        onClearFilters = { filters = emptyMap(); search = "" }
                                    )
                                }
                            } else {
                                when (tab) {
                                    Tab.ACTIVE -> {
                                        renderSection("待取件", view.ready, colors.statusReady, true, false)
                                        renderSection("派送中", view.delivering, colors.statusTransit, false, false)
                                        renderSection("运输中", view.transit, colors.statusTransit, false, false)
                                    }
                                    Tab.ALL -> {
                                        renderSection("待取件", view.ready, colors.statusReady, true, false)
                                        renderSection("派送中", view.delivering, colors.statusTransit, false, false)
                                        renderSection("运输中", view.transit, colors.statusTransit, false, false)
                                        renderSection("已签收", view.signed, colors.textSecondary, false, true)
                                        renderSection("我寄出的", view.sent, colors.statusAmber, false, false)
                                    }
                                    Tab.READY -> renderSection("待取件", view.ready, colors.statusReady, true, false)
                                    Tab.TRANSIT -> {
                                        renderSection("派送中", view.delivering, colors.statusTransit, false, false)
                                        renderSection("运输中", view.transit, colors.statusTransit, false, false)
                                    }
                                    Tab.SIGNED -> renderSection("已签收", view.signed, colors.textSecondary, false, true)
                                    Tab.FRIEND -> renderSection("亲友件", view.friends, colors.statusFriend, false, false)
                                    Tab.SENT -> renderSection("我寄出的", view.sent, colors.statusAmber, false, false)
                                    Tab.MANUAL -> Unit
                                }
                            }

                            if ((tab == Tab.SIGNED || tab == Tab.SENT) && archivedCount > 0) {
                                item(key = "restore-archived") {
                                    OutlinedButton(
                                        onClick = {
                                            scope.launch {
                                                snapshot = ParcelRepository.update(c) { it.copy(archived = emptySet()) }
                                            }
                                        },
                                        modifier = Modifier.fillMaxWidth(),
                                        shape = RoundedCornerShape(14.dp),
                                        border = BorderStroke(0.85.dp, colors.brandBorder)
                                    ) {
                                        Text("恢复已归档的 $archivedCount 件签收包裹", Modifier.padding(vertical = 4.dp), color = colors.brand)
                                    }
                                }
                            }
                        }
                    }
                }
            }

            toast?.let { msg ->
                CopyToastBanner(
                    message = msg,
                    modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 20.dp, start = 20.dp, end = 20.dp)
                )
            }
        }
    }

    if (showFilters) {
        FilterSheet(
            parcels = view.options,
            initial = filters,
            onDismiss = { showFilters = false },
            onApply = { filters = it; tab = Tab.ALL; showFilters = false }
        )
    }

    copyParcel?.let { p ->
        AlertDialog(
            onDismissRequest = { copyParcel = null },
            title = { Text("包裹操作") },
            text = {
                Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                    if (p.mailNo.isNotBlank()) {
                        TextButton(onClick = { choosing = true; chosen = AccountPolicy.numbers(chosen + p.mailNo); copyParcel = null }) {
                            Text("多选运单号")
                        }
                    }
                    TextButton(onClick = { noteText = notes[p.id].orEmpty(); noteParcel = p; copyParcel = null }) { Text("编辑备注") }
                    p.fields().forEach { (label, value) ->
                        TextButton(onClick = { copy(c, value); showToast("已复制$label"); copyParcel = null }) { Text("复制$label") }
                    }
                    TextButton(onClick = {
                        copy(c, p.fields().joinToString("\n") { it.first + "：" + it.second })
                        showToast("已复制包裹摘要")
                        copyParcel = null
                    }) { Text("复制包裹摘要", fontWeight = FontWeight.SemiBold) }
                    if (p.signed) {
                        TextButton(onClick = {
                            scope.launch { snapshot = ParcelRepository.update(c) { it.copy(archived = it.archived + p.id) } }
                            copyParcel = null
                        }) { Text("归档隐藏") }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { copyParcel = null }) { Text("关闭") } }
        )
    }

    noteParcel?.let { p ->
        AlertDialog(
            onDismissRequest = { noteParcel = null },
            title = { Text("包裹备注") },
            text = { OutlinedTextField(noteText, { noteText = it.take(160) }, label = { Text("最多 160 字") }) },
            confirmButton = {
                TextButton(onClick = {
                    val value = noteText.trim()
                    val key = snapshot?.account
                    scope.launch {
                        snapshot = ParcelRepository.update(c) { s ->
                            if (s.account != key) s else s.copy(notes = if (value.isEmpty()) s.notes - p.id else s.notes + (p.id to value))
                        }
                    }
                    noteParcel = null
                }) { Text("保存") }
            },
            dismissButton = { TextButton(onClick = { noteParcel = null }) { Text("取消") } }
        )
    }

    copyDialog?.let { (count, kind) ->
        AlertDialog(
            onDismissRequest = { copyDialog = null },
            title = { Text("已复制 $count 个$kind") },
            text = { Text("每行一个，可直接粘贴到其他应用。") },
            confirmButton = { TextButton(onClick = { copyDialog = null }) { Text("确定") } }
        )
    }

    if (confirmArchive) {
        AlertDialog(
            onDismissRequest = { confirmArchive = false },
            title = { Text("归档所选已签收包裹？") },
            text = { Text("未签收和手动查询记录不受影响，可在签收分类恢复。") },
            confirmButton = {
                TextButton(onClick = {
                    val ids = archivable
                    val key = snapshot?.account
                    scope.launch {
                        snapshot = ParcelRepository.update(c) { s ->
                            if (s.account != key) s else s.copy(archived = s.archived + ids)
                        }
                    }
                    confirmArchive = false
                    stopChoosing()
                }) { Text("归档已签收包裹", color = colors.statusDanger) }
            },
            dismissButton = { TextButton(onClick = { confirmArchive = false }) { Text("取消") } }
        )
    }
}

@Composable
private fun EmptyScopeCard(
    busy: Boolean,
    tab: Tab,
    channel: Channel?,
    state: AccountState?,
    view: ParcelList,
    search: String,
    filters: Filters,
    onShowAll: () -> Unit,
    onOpenAccounts: () -> Unit,
    onLogin: (Channel) -> Unit,
    onRefreshChannel: (Channel) -> Unit,
    onClearFilters: () -> Unit
) {
    val colors = LocalParcelColors.current
    when {
        busy -> {
            Card(
                Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = colors.card),
                border = BorderStroke(0.75.dp, colors.cardBorder)
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 32.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = colors.brand)
                    Spacer(Modifier.width(10.dp))
                    Meta("正在加载包裹数据…")
                }
            }
        }
        tab == Tab.ACTIVE && channel == null && search.isBlank() && filters.isEmpty() && view.totalCount > 0 -> {
            ParcelEmptyCard(
                badgeText = "✓",
                title = "暂无进行中的包裹",
                message = "当前没有待取件、派送中或运输中的包裹，历史与寄件共 ${view.totalCount} 件。",
                actionTitle = "查看全部 ${view.totalCount} 件",
                onAction = onShowAll
            )
        }
        tab == Tab.SENT && channel == null && search.isBlank() && filters.isEmpty() -> {
            ParcelEmptyCard(
                badgeText = "寄",
                title = "暂无寄件记录",
                message = "登录中通或圆通账号后，你寄出的包裹会自动汇总在这里。",
                tint = colors.statusAmber,
                actionTitle = "管理账号",
                onAction = onOpenAccounts
            )
        }
        channel != null && state != null && view.channelTotal(channel) == 0 && search.isBlank() && filters.isEmpty() -> {
            when (state) {
                AccountState.NOT_LOGGED_IN -> ParcelEmptyCard(
                    badgeText = channel.label.take(1),
                    title = "尚未登录${channel.title}",
                    message = "连接${channel.title}账号后，相关包裹和物流将自动同步。",
                    tint = colors.channelColor(channel),
                    actionTitle = "登录${channel.title}",
                    onAction = { onLogin(channel) }
                )
                AccountState.EXPIRED -> ParcelEmptyCard(
                    badgeText = "!",
                    title = "${channel.title}登录已过期",
                    message = "同步已暂停，重新登录后即可恢复最新包裹动态。",
                    tint = colors.statusAmber,
                    actionTitle = "重新登录${channel.title}",
                    onAction = { onLogin(channel) }
                )
                AccountState.SAVED -> ParcelEmptyCard(
                    badgeText = "↻",
                    title = "${channel.title}凭据待验证",
                    message = "下拉刷新或点击下方按钮同步，验证账号登录状态。",
                    actionTitle = "立即同步",
                    onAction = { onRefreshChannel(channel) }
                )
                AccountState.FAILED -> ParcelEmptyCard(
                    badgeText = "!",
                    title = "${channel.title}同步失败",
                    message = "请检查网络状态后重试，本地已缓存数据不受影响。",
                    tint = colors.statusAmber,
                    actionTitle = "重新同步",
                    onAction = { onRefreshChannel(channel) }
                )
                AccountState.VERIFIED, AccountState.PARTIAL -> ParcelEmptyCard(
                    badgeText = channel.label.take(1),
                    title = "${channel.title}暂无包裹",
                    message = "当前没有可显示的包裹记录，可下拉刷新获取最新状态。"
                )
            }
        }
        channel != null && tab != Tab.ALL && view.channelTotal(channel) > 0 -> {
            val total = view.channelTotal(channel)
            ParcelEmptyCard(
                badgeText = channel.label.take(1),
                title = "${channel.label}暂无「${tab.label}」包裹",
                message = "该渠道在其他状态下共有 $total 件包裹。",
                actionTitle = "查看${channel.label}全部 $total 件",
                onAction = onShowAll
            )
        }
        search.isNotBlank() || filters.isNotEmpty() -> {
            if (tab != Tab.ALL && view.totalCount > 0) {
                ParcelEmptyCard(
                    badgeText = "筛",
                    title = "「${tab.label}」中无匹配包裹",
                    message = "在「全部」分类中找到 ${view.totalCount} 件匹配包裹。",
                    actionTitle = "查看全部 ${view.totalCount} 件",
                    onAction = onShowAll
                )
            } else {
                ParcelEmptyCard(
                    badgeText = "筛",
                    title = "没有匹配的包裹",
                    message = "试试更换关键词，或清除当前的筛选条件。",
                    actionTitle = if (filters.isEmpty()) null else "清除筛选",
                    onAction = if (filters.isEmpty()) null else onClearFilters
                )
            }
        }
        else -> {
            ParcelEmptyCard(
                badgeText = "包",
                title = "暂无${if (tab == Tab.ALL) "" else tab.label}包裹",
                message = "下拉刷新同步最新物流动态。"
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun FilterSheet(parcels: List<Parcel>, initial: Filters, onDismiss: () -> Unit, onApply: (Filters) -> Unit) {
    val colors = LocalParcelColors.current
    var draft by remember { mutableStateOf(initial) }
    val selectedTotal = draft.values.sumOf { it.size }
    val matchCount = parcels.count(draft::matches)

    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = colors.canvas) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).navigationBarsPadding()) {
            Row(Modifier.fillMaxWidth().padding(bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("筛选包裹", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                TextButton(onClick = onDismiss) { Text("取消") }
            }
            Column(Modifier.weight(1f, false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                FilterGroup.entries.forEach { group ->
                    val options = (group.options(parcels) + draft[group].orEmpty()).distinct()
                    if (options.isNotEmpty()) {
                        val activeInGroup = draft[group].orEmpty().size
                        Card(
                            Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(16.dp),
                            colors = CardDefaults.cardColors(containerColor = colors.card),
                            border = BorderStroke(0.75.dp, colors.cardBorder)
                        ) {
                            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text(group.label, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                                    if (activeInGroup > 0) {
                                        Surface(shape = RoundedCornerShape(50), color = colors.brandSoft) {
                                            Text(
                                                "已选 $activeInGroup",
                                                Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = FontWeight.SemiBold,
                                                color = colors.brand
                                            )
                                        }
                                    }
                                    Spacer(Modifier.weight(1f))
                                    if (activeInGroup > 0) {
                                        Text(
                                            "清除",
                                            Modifier.clickable { draft = draft - group }.padding(horizontal = 4.dp, vertical = 2.dp),
                                            style = MaterialTheme.typography.labelMedium,
                                            color = colors.textSecondary
                                        )
                                    }
                                }
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    options.forEach { option ->
                                        val active = option in draft[group].orEmpty()
                                        FilterChip(
                                            selected = active,
                                            onClick = {
                                                val values = if (active) draft[group].orEmpty() - option else draft[group].orEmpty() + option
                                                draft = if (values.isEmpty()) draft - group else draft + (group to values)
                                            },
                                            label = { Text(option) }
                                        )
                                    }
                                }
                                if (group == FilterGroup.TRADE) {
                                    Meta("仅适用于淘宝、天猫、闲鱼订单。需有明确交易状态，物流签收不等于确认收货。")
                                }
                            }
                        }
                    }
                }
            }
            HorizontalDivider(Modifier.padding(top = 12.dp), color = colors.divider)
            Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(
                    onClick = { draft = emptyMap() },
                    enabled = selectedTotal > 0,
                    shape = RoundedCornerShape(13.dp)
                ) { Text(if (selectedTotal == 0) "重置" else "重置 ($selectedTotal)", Modifier.padding(vertical = 4.dp)) }
                Button(
                    onClick = { onApply(draft) },
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(13.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = colors.brandButton, contentColor = Color.White)
                ) { Text("查看 $matchCount 件包裹", Modifier.padding(vertical = 4.dp), fontWeight = FontWeight.SemiBold) }
            }
        }
    }
}

// Official Taobao login page requires JavaScript; navigation is locked to https://*.taobao.com,
// with file/content access disabled, mixed content blocked, and no JavaScript bridge exposed.
@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun LoginScreen(onCancel: () -> Unit, onDone: () -> Unit) {
    var notice by remember { mutableStateOf("") }
    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(12.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            TextButton(onClick = onCancel) { Text("取消") }
            Button(onClick = onDone) { Text("登录完成") }
        }
        if (notice.isNotBlank()) Text(notice, style = MaterialTheme.typography.bodySmall)
        AndroidView(factory = { c ->
            WebView(c).apply {
                CookieManager.getInstance().setAcceptCookie(true)
                settings.javaScriptEnabled = true; settings.domStorageEnabled = true
                settings.allowFileAccess = false; settings.allowContentAccess = false
                settings.mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                        if (!request.isForMainFrame) return false
                        val url = request.url; val host = url.host?.lowercase(Locale.ROOT).orEmpty()
                        val allowed = url.scheme == "https" && (host == "taobao.com" || host.endsWith(".taobao.com"))
                        if (!allowed) notice = "登录跳转至未验证域名，已阻止。"
                        return !allowed
                    }
                    override fun onRenderProcessGone(view: WebView, detail: android.webkit.RenderProcessGoneDetail): Boolean {
                        (view.parent as? android.view.ViewGroup)?.removeView(view)
                        view.destroy()
                        notice = "登录页面渲染进程异常退出，请取消后重试。"
                        return true
                    }
                }
                loadUrl(LOGIN_URL)
            }
        }, modifier = Modifier.fillMaxWidth().weight(1f), onRelease = { it.stopLoading(); it.destroy() })
    }
}
